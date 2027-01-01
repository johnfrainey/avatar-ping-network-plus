"""All transfers, addresses and prices below are synthetic. No payment is sent."""
from dataclasses import replace
import hashlib
from pathlib import Path
import tempfile
import unittest

from app import Store, GIB
from payment_ledger import B58, PaymentError, PaymentLedger, Quote, Transfer


def fixture_address(prefix, mark=7):
    raw = bytes([prefix]) + bytes([mark]) * 20
    n = int.from_bytes(raw + hashlib.sha256(hashlib.sha256(raw).digest()).digest()[:4], "big")
    result = ""
    while n:
        n, remainder = divmod(n, 58)
        result = B58[remainder] + result
    return result


class PaymentTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.store = Store(str(Path(tmp.name) / "test.sqlite"))
        with self.store.transaction() as db:
            for name in ("a", "b", "c"):
                db.execute("INSERT INTO accounts VALUES (?,?,?,?,?,?,?,?)",
                           (name, name + "@fixture.test", name, name, name, 10 * GIB,
                            "[1,2]", 0 if name == "c" else 1))
        self.now = 100000
        self.ledger = PaymentLedger(self.store, clock=lambda: self.now)
        self.trx = fixture_address(0x41)
        self.doge = fixture_address(0x1e)

    def invoice(self, account="a", plan=50, asset="TRX"):
        return self.ledger.create_invoice(account, plan, asset,
            self.trx if asset == "TRX" else self.doge, Quote("0.25", self.now))

    def transfer(self, invoice, **changes):
        return replace(Transfer(invoice["asset"], "abcdef" * 10 + "abcd", 0,
            invoice["destination"], invoice["amount_units"], self.now, True, 6), **changes)

    def intents(self):
        with self.store.connect() as db:
            return [dict(r) for r in db.execute("SELECT * FROM payment_credit_intents")]

    def test_plans_exact_base_units_and_account_identity(self):
        invoice = self.invoice()
        other = self.invoice("b", 100, "DOGE")
        self.assertEqual(invoice["amount_units"], 4_000_000)
        self.assertEqual(other["amount_units"], 800_000_000)
        self.assertEqual(invoice["quota_bytes"], 50 * GIB)
        self.assertEqual(other["quota_bytes"], 100 * GIB)
        self.assertIsNone(self.ledger.get_invoice("b", invoice["id"]))
        self.assertEqual(self.ledger.get_invoice("a", invoice["id"]), invoice)
        with self.assertRaises(PaymentError):
            self.invoice("c")
        self.assertEqual(self.intents(), [])

    def test_unique_amounts_and_repeated_request(self):
        a = self.invoice()
        b = self.invoice("b")
        self.assertEqual(a["id"], self.invoice()["id"])
        self.assertEqual(b["amount_units"], a["amount_units"] + 1)
        with self.assertRaises(PaymentError):
            self.invoice(plan=100)
        self.now += 901
        new = self.invoice()
        self.assertEqual(new["amount_units"], b["amount_units"] + 1)

    def test_no_credit_until_finalized_and_one_intent_only(self):
        invoice = self.invoice()
        t = self.transfer(invoice)
        self.assertEqual(self.ledger.observe(replace(t, finalized=False)), "waiting_finality")
        self.assertEqual(self.intents(), [])
        self.assertEqual(self.ledger.observe(t), "verified")
        reopened = PaymentLedger(self.store, clock=lambda: self.now)
        self.assertEqual(reopened.observe(replace(t, txid=t.txid.upper())), "verified")
        self.assertEqual(reopened.observe(replace(t, txid="2" * 64)), "review_already_paid")
        self.assertEqual(len(self.intents()), 1)
        self.assertEqual(self.intents()[0]["account_id"], "a")
        self.assertEqual(self.intents()[0]["quota_bytes"], 50 * GIB)
        # The prototype never modifies account grants nor contacts the panel.
        with self.store.connect() as db:
            self.assertEqual(db.execute("SELECT grant_bytes FROM accounts WHERE id='a'").fetchone()[0], 10 * GIB)

    def test_doge_requires_confirmation_depth_and_records_output_identity(self):
        a = self.invoice(asset="DOGE")
        b = self.invoice("b", 100, "DOGE")
        t = self.transfer(a)
        self.assertEqual(self.ledger.observe(replace(t, confirmations=5)), "waiting_finality")
        self.assertEqual(self.ledger.observe(t), "verified")
        with self.assertRaises(PaymentError):
            self.ledger.observe(replace(t, amount_units=b["amount_units"]))
        self.assertEqual(self.ledger.observe(replace(t, amount_units=b["amount_units"], output_index=1)), "verified")
        self.assertEqual(len(self.intents()), 2)

    def test_late_payment_review_and_on_time_confirmed_later(self):
        a = self.invoice()
        b = self.invoice("b")
        t = self.transfer(b)
        self.now += 901
        self.assertEqual(self.ledger.observe(self.transfer(a, txid="7" * 64)), "review_outside_window")
        self.assertEqual(self.ledger.observe(t), "verified")
        self.assertEqual([x["account_id"] for x in self.intents()], ["b"])

    def test_wrong_amount_destination_and_prior_transfer_are_never_credited(self):
        a = self.invoice()
        for i, changes in enumerate((
            {"amount_units": a["amount_units"] - 1},
            {"destination": fixture_address(0x41, 8)},
            {"included_at": self.now - 1},
        )):
            expected = "review_outside_window" if i == 2 else "review_unmatched"
            self.assertEqual(self.ledger.observe(self.transfer(a, txid=str(i) * 64, **changes)), expected)
        self.assertEqual(self.intents(), [])

    def test_invalid_rates_addresses_plans_and_transfers(self):
        for q in (Quote("NaN", self.now), Quote("0", self.now),
                  Quote("0.25", self.now - 121), Quote("0.25", self.now + 1)):
            with self.assertRaises(PaymentError):
                self.ledger.create_invoice("a", 50, "TRX", self.trx, q)
        with self.assertRaises(PaymentError):
            self.ledger.create_invoice("a", 50, "TRX", self.doge, Quote("0.25", self.now))
        with self.assertRaises(PaymentError):
            self.invoice(plan=51)
        a = self.invoice()
        for change in ({"amount_units": -1}, {"amount_units": True}, {"output_index": 1},
                       {"txid": "fake"}, {"finalized": 1}, {"included_at": self.now + 1}):
            with self.assertRaises(PaymentError):
                self.ledger.observe(self.transfer(a, **change))
        self.assertEqual(self.intents(), [])
