"""Authenticated invoice facade for a single-account closed payment preview.

This module is deliberately opt-in. It never accepts client-supplied prices,
destinations, transaction evidence or quota amounts.
"""
import os
import re
import time
from decimal import Decimal

from payment_credit import CreditReconciler
from payment_ledger import PaymentError, PaymentLedger, UNITS, validate_address
from payment_providers import CoinGecko, Dogecoin, ProviderError, TronGrid
from payment_watch import PreviewWatcher


class PaymentRuntime:
    def __init__(self, service, *, email, destinations, quote_provider,
                 providers, credit_enabled=False, clock=time.time):
        allowed = service.allowed_emails
        if allowed is None or len(allowed) != 1 or email not in allowed:
            raise ValueError("payment preview must be restricted to exactly one allowlisted account")
        if set(destinations) != set(UNITS) or set(providers) != set(UNITS):
            raise ValueError("both native payment networks must be configured")
        for asset, address in destinations.items():
            validate_address(asset, address)
        self.service = service
        self.email = email
        self.destinations = dict(destinations)
        self.quotes = quote_provider
        self.providers = dict(providers)
        self.ledger = PaymentLedger(service.store, clock=clock)
        self.watcher = PreviewWatcher(service, self.ledger, self.providers, self.destinations)
        self.credit_enabled = bool(credit_enabled)
        self.credit = CreditReconciler(service, clock=clock) if self.credit_enabled else None

    def invoice_selection(self, account, payload):
        if account.get("email") != self.email or not account.get("provisioned"):
            raise PaymentError("payment account is not eligible")
        if not isinstance(payload, dict):
            raise PaymentError("invalid invoice request")
        plan = payload.get("plan_gib")
        asset = payload.get("asset")
        if type(plan) is not int or plan not in (50, 100) or not isinstance(asset, str) or asset not in UNITS:
            raise PaymentError("unsupported plan or asset")
        return plan, asset

    def existing_invoice(self, account, payload):
        plan, asset = self.invoice_selection(account, payload)
        invoice = self.ledger.open_invoice(account["id"], plan, asset, self.destinations[asset])
        return self.public_invoice(invoice) if invoice else None

    def create_invoice(self, account, payload):
        plan, asset = self.invoice_selection(account, payload)
        previous = self.existing_invoice(account, payload)
        if previous:
            return previous
        quote = self.quotes.quote(asset)
        invoice = self.ledger.create_invoice(
            account["id"], plan, asset, self.destinations[asset], quote)
        return self.public_invoice(invoice)

    def public_invoice(self, invoice):
        units = UNITS[invoice["asset"]]
        amount = Decimal(invoice["amount_units"]) / Decimal(units)
        decimals = 6 if invoice["asset"] == "TRX" else 8
        return {
            "id": invoice["id"],
            "asset": invoice["asset"],
            "network": "TRON" if invoice["asset"] == "TRX" else "Dogecoin",
            "destination": invoice["destination"],
            "amount_units": invoice["amount_units"],
            "amount": f"{amount:.{decimals}f}",
            "plan_gib": invoice["quota_bytes"] // (1024 ** 3),
            "price_usd": f"{invoice['usd_cents'] / 100:.2f}",
            "expires_at": invoice["expires_at"],
            "state": invoice["state"],
        }

    def invoice_status(self, account, invoice_id):
        if account.get("email") != self.email:
            return None
        if not isinstance(invoice_id, str) or not re.fullmatch(r"[0-9a-f]{48}", invoice_id):
            return None
        invoice = self.ledger.get_invoice(account["id"], invoice_id)
        if not invoice:
            return None
        result = self.public_invoice(invoice)
        with self.service.store.connect() as db:
            has_journal = db.execute(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='payment_credit_journal'"
            ).fetchone()
            journal = (db.execute(
                "SELECT state FROM payment_credit_journal WHERE invoice_id=?",
                (invoice_id,)).fetchone() if has_journal else None)
        if journal and journal["state"] == "applied":
            state = "credited"
        elif journal and journal["state"] == "attempted":
            state = "review"
        elif invoice["state"] == "verified":
            state = "verified"
        elif invoice["expires_at"] < int(self.ledger.clock()):
            state = "expired"
        else:
            state = "awaiting"
        result["state"] = state
        return result

    def poll_once(self):
        """Called only by the separate, explicitly enabled singleton worker."""
        if not self.credit_enabled or self.credit is None:
            raise RuntimeError("automatic quota credit is disabled")
        observed = self.watcher.observe_once()
        with self.service.store.connect() as db:
            intents = [r["invoice_id"] for r in db.execute(
                "SELECT invoice_id FROM payment_credit_intents ORDER BY created_at")]
        outcomes = {}
        for invoice_id in intents:
            try:
                outcomes[invoice_id] = self.credit.process(invoice_id)
            except Exception:
                # Keep the durable intent for operator reconciliation; do not log secrets.
                outcomes[invoice_id] = "pending_review"
        return {"observed": observed, "credits": outcomes}


def create_payment_runtime(service, *, env=os.environ):
    """Construct only when explicitly enabled; fail closed on partial config."""
    if env.get("PAYMENTS_ENABLED", "").lower() != "true":
        return None
    credit_enabled = env.get("PAYMENT_CREDIT_ENABLED", "false").lower() == "true"
    if env.get("PAYMENT_CREDIT_ENABLED", "false").lower() not in ("true", "false"):
        raise ValueError("PAYMENT_CREDIT_ENABLED must be true or false")
    email = env.get("PAYMENT_PREVIEW_EMAIL", "").strip().lower()
    if not email or service.allowed_emails is None or service.allowed_emails != frozenset((email,)):
        raise ValueError("payment preview requires exactly one matching ACCOUNT_TEST_EMAILS entry")
    destinations = {
        "TRX": env.get("PAYMENT_TRX_ADDRESS", "").strip(),
        "DOGE": env.get("PAYMENT_DOGE_ADDRESS", "").strip(),
    }
    key_cg = env.get("COINGECKO_DEMO_API_KEY", "")
    key_tron = env.get("TRONGRID_API_KEY", "")
    if not key_cg or not key_tron or not all(destinations.values()):
        raise ValueError("payment provider credentials and receiving addresses are required")
    quote = CoinGecko(key_cg)
    providers = {"TRX": TronGrid(key_tron), "DOGE": Dogecoin()}
    return PaymentRuntime(service, email=email, destinations=destinations,
                          quote_provider=quote, providers=providers,
                          credit_enabled=credit_enabled)
