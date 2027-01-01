"""Payment ledger for a closed draft. NOT wired into the live application.

All quote and transfer inputs must come from trusted server-side
adapters, never an Android request. Do not initialize this against live data
until the payment design and reconciliation worker have been reviewed.
"""
from dataclasses import dataclass
from decimal import Decimal, InvalidOperation, ROUND_CEILING, localcontext
import hashlib
import re
import secrets
import time


GIB = 1024 ** 3
PLANS = {50: 100, 100: 200}  # GiB: USD cents
UNITS = {"TRX": 10 ** 6, "DOGE": 10 ** 8}
PREFIX = {"TRX": 0x41, "DOGE": 0x1e}  # native mainnet P2PKH addresses
B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
TXID = re.compile(r"[0-9a-fA-F]{64}")
MAX_INT = 2 ** 63 - 1


class PaymentError(ValueError):
    pass


class OpenInvoiceError(PaymentError):
    def __init__(self, invoice):
        super().__init__("an open invoice already exists")
        self.invoice = dict(invoice)


def validate_address(asset, address):
    if (asset not in UNITS or not isinstance(address, str) or
            not 25 <= len(address) <= 40 or any(c not in B58 for c in address)):
        raise PaymentError("invalid receiving address")
    n = 0
    for c in address:
        n = n * 58 + B58.index(c)
    raw = b"\0" * (len(address) - len(address.lstrip("1"))) + n.to_bytes((n.bit_length() + 7) // 8, "big")
    if (len(raw) != 25 or raw[0] != PREFIX[asset] or
            hashlib.sha256(hashlib.sha256(raw[:-4]).digest()).digest()[:4] != raw[-4:]):
        raise PaymentError("wrong network or invalid checksum")
    return address


@dataclass(frozen=True)
class Quote:
    usd_per_coin: str
    observed_at: int


@dataclass(frozen=True)
class Transfer:
    """A normalized native transfer observed by a trusted chain adapter.

    'finalized' is NOT a user assertion. The future adapter must verify chain
    status, genuine native transfer, output/contract type, recipient and amount.
    """
    asset: str
    txid: str
    output_index: int
    destination: str
    amount_units: int
    included_at: int
    finalized: bool
    confirmations: int


class PaymentLedger:
    def __init__(self, store, *, clock=time.time, ttl=900, max_quote_age=120,
                 doge_confirmations=6):
        if (type(ttl) is not int or not 60 <= ttl <= 3600 or
                type(max_quote_age) is not int or not 1 <= max_quote_age <= 600 or
                type(doge_confirmations) is not int or doge_confirmations < 6):
            raise PaymentError("invalid payment policy")
        self.store, self.clock = store, clock
        self.ttl, self.max_quote_age = ttl, max_quote_age
        self.doge_confirmations = doge_confirmations
        with store.connect() as db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS payment_invoices (
                    id TEXT PRIMARY KEY,
                    account_id TEXT NOT NULL REFERENCES accounts(id),
                    asset TEXT NOT NULL, destination TEXT NOT NULL,
                    amount_units INTEGER NOT NULL CHECK(amount_units > 0),
                    usd_cents INTEGER NOT NULL, quota_bytes INTEGER NOT NULL,
                    rate TEXT NOT NULL, rate_at INTEGER NOT NULL,
                    created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL,
                    state TEXT NOT NULL CHECK(state IN ('awaiting','verified')),
                    UNIQUE(asset, destination, amount_units)
                );
                CREATE INDEX IF NOT EXISTS payment_account_state
                    ON payment_invoices(account_id,state,expires_at);
                CREATE TABLE IF NOT EXISTS payment_observations (
                    asset TEXT NOT NULL, txid TEXT NOT NULL, output_index INTEGER NOT NULL,
                    invoice_id TEXT REFERENCES payment_invoices(id),
                    destination TEXT NOT NULL, amount_units INTEGER NOT NULL,
                    included_at INTEGER NOT NULL, result TEXT NOT NULL,
                    PRIMARY KEY(asset,txid,output_index)
                );
                CREATE TABLE IF NOT EXISTS payment_credit_intents (
                    invoice_id TEXT PRIMARY KEY REFERENCES payment_invoices(id),
                    account_id TEXT NOT NULL REFERENCES accounts(id),
                    quota_bytes INTEGER NOT NULL,
                    created_at INTEGER NOT NULL
                );
            """)

    @staticmethod
    def _open_invoice(db, account_id, plan_gib, asset, destination, now):
        previous = db.execute("""SELECT * FROM payment_invoices WHERE account_id=?
            AND state='awaiting' AND expires_at>=?""", (account_id, now)).fetchone()
        if previous:
            if (previous["asset"] == asset and previous["destination"] == destination and
                    previous["quota_bytes"] == plan_gib * GIB):
                return dict(previous)
            raise OpenInvoiceError(previous)
        return None

    def open_invoice(self, account_id, plan_gib, asset, destination):
        """Read-only fast path. The write transaction checks again before inserting."""
        with self.store.connect() as db:
            return self._open_invoice(db, account_id, plan_gib, asset, destination, int(self.clock()))

    def create_invoice(self, account_id, plan_gib, asset, destination, quote):
        """Reserve a never-reused exact amount on a dedicated receiving address.

        The shared-address mode is only a draft for a controlled pilot.
        A future endpoint must authenticate the account, rate limit invoice
        creation, and use configured receiving addresses and server quotes.
        """
        if (type(plan_gib) is not int or plan_gib not in PLANS or
                not isinstance(asset, str) or asset not in UNITS):
            raise PaymentError("unsupported plan or asset")
        validate_address(asset, destination)
        now = int(self.clock())
        if (not isinstance(quote, Quote) or type(quote.observed_at) is not int or
                not now - self.max_quote_age <= quote.observed_at <= now or
                not isinstance(quote.usd_per_coin, str) or len(quote.usd_per_coin) > 64):
            raise PaymentError("stale or invalid quote")
        try:
            rate = Decimal(quote.usd_per_coin)
            if not rate.is_finite() or not Decimal("0.00000001") <= rate <= Decimal("1000000"):
                raise PaymentError("invalid exchange rate")
            with localcontext() as ctx:
                ctx.prec = 90
                exact = Decimal(PLANS[plan_gib]) * UNITS[asset] / (100 * rate)
                base = int(exact.to_integral_value(rounding=ROUND_CEILING))
                # Cap the total deviation from the USD price at 0.5%.
                ceiling = min(MAX_INT, int(exact * Decimal("1.005")))
        except (InvalidOperation, OverflowError) as exc:
            raise PaymentError("invalid exchange rate") from exc
        with self.store.transaction() as db:
            account = db.execute("SELECT provisioned FROM accounts WHERE id=?", (account_id,)).fetchone()
            if not account or account["provisioned"] != 1:
                raise PaymentError("provisioned account required")
            previous = self._open_invoice(db, account_id, plan_gib, asset, destination, now)
            if previous:
                return previous
            # Find the first free integer amount without an unbounded loop.
            candidate = base
            for row in db.execute("""SELECT amount_units FROM payment_invoices
                    WHERE asset=? AND destination=? AND amount_units BETWEEN ? AND ?
                    ORDER BY amount_units""", (asset, destination, base, ceiling)):
                if row["amount_units"] != candidate:
                    break
                candidate += 1
            if not 0 < candidate <= ceiling:
                raise PaymentError("no available exact amount")
            invoice_id = secrets.token_hex(24)
            db.execute("INSERT INTO payment_invoices VALUES (?,?,?,?,?,?,?,?,?,?,?,'awaiting')",
                       (invoice_id, account_id, asset, destination, candidate,
                        PLANS[plan_gib], plan_gib * GIB, str(rate), quote.observed_at,
                        now, now + self.ttl))
            return dict(db.execute("SELECT * FROM payment_invoices WHERE id=?", (invoice_id,)).fetchone())

    def get_invoice(self, account_id, invoice_id):
        with self.store.connect() as db:
            invoice = db.execute("SELECT * FROM payment_invoices WHERE id=? AND account_id=?",
                                 (invoice_id, account_id)).fetchone()
            return dict(invoice) if invoice else None

    def observe(self, transfer):
        """Record a finalized exact payment once, or flag mismatches for review.

        No actual quota change: a verified invoice creates one durable *intent*,
        not a completed credit. A separate reconciliation worker must apply the intent to 3x-ui and
        verify the result.
        """
        if not isinstance(transfer, Transfer):
            raise PaymentError("invalid transfer")
        t = transfer
        if (not isinstance(t.asset, str) or t.asset not in UNITS
                or not isinstance(t.txid, str) or not TXID.fullmatch(t.txid)
                or type(t.output_index) is not int or not 0 <= t.output_index <= MAX_INT
                or (t.asset == "TRX" and t.output_index != 0)
                or type(t.amount_units) is not int or not 0 < t.amount_units <= MAX_INT
                or type(t.included_at) is not int or not 0 < t.included_at <= int(self.clock())
                or type(t.confirmations) is not int or t.confirmations < 0
                or type(t.finalized) is not bool):
            raise PaymentError("invalid transfer")
        validate_address(t.asset, t.destination)
        if not t.finalized or (t.asset == "DOGE" and t.confirmations < self.doge_confirmations):
            return "waiting_finality"
        key = (t.asset, t.txid.lower(), t.output_index)
        with self.store.transaction() as db:
            existing = db.execute("""SELECT * FROM payment_observations
                WHERE asset=? AND txid=? AND output_index=?""", key).fetchone()
            if existing:
                if any(existing[k] != getattr(t, k) for k in ("destination", "amount_units", "included_at")):
                    raise PaymentError("conflicting chain observation")
                return existing["result"]
            invoice = db.execute("""SELECT * FROM payment_invoices
                WHERE asset=? AND destination=? AND amount_units=?""",
                                 (t.asset, t.destination, t.amount_units)).fetchone()
            result = "review_unmatched"
            if invoice:
                if not invoice["created_at"] <= t.included_at <= invoice["expires_at"]:
                    result = "review_outside_window"
                elif invoice["state"] != "awaiting":
                    result = "review_already_paid"
                else:
                    result = "verified"
                    db.execute("UPDATE payment_invoices SET state='verified' WHERE id=?", (invoice["id"],))
                    db.execute("INSERT INTO payment_credit_intents VALUES (?,?,?,?)",
                               (invoice["id"], invoice["account_id"], invoice["quota_bytes"], int(self.clock())))
            db.execute("INSERT INTO payment_observations VALUES (?,?,?,?,?,?,?,?)",
                       (*key, invoice["id"] if invoice else None, t.destination, t.amount_units,
                        t.included_at, result))
            return result
