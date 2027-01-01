"""Simulated panel and durable SQLite credit recovery. No real mutations."""
from pathlib import Path
import tempfile
import unittest

from app import GIB, Service, Store
from panel import PanelError
from payment_credit import CreditError, CreditReconciler
from payment_ledger import PaymentLedger, Quote, Transfer
from test_account import FakePanel, Mailer
from test_payment_ledger import fixture_address


class CreditPanel(FakePanel):
    def __init__(self):
        super().__init__()
        self.adjustments = 0
        self.mode = "success"

    def extend_quota(self, email, add_bytes):
        self.adjustments += 1
        if self.mode == "lost_before":
            raise PanelError("timeout")
        client = self.rows[email]["client"]
        traffic = self.counters[email]
        quota = client["totalGB"]
        depleted = quota <= traffic["up"] + traffic["down"]
        client["totalGB"] += add_bytes
        traffic["total"] += add_bytes
        if depleted and traffic["up"] + traffic["down"] < traffic["total"]:
            client["enable"] = traffic["enable"] = True
        if self.mode == "reset":
            traffic["down"] = 0
        if self.mode == "lost_after":
            raise PanelError("timeout")


class CreditTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.now = 100_000
        self.store = Store(str(Path(tmp.name) / "test.sqlite"))
        self.panel, self.mailer = CreditPanel(), Mailer()
        self.service = Service(self.store, self.panel, self.mailer,
                               "fixture-secret-1234567890123456789012", [1, 2, 27],
                               clock=lambda: self.now)
        self.service.request_code("a@example.test", "192.0.2.1")
        token = self.service.verify("a@example.test", self.mailer.sent["a@example.test"],
                                    "192.0.2.1")["access_token"]
        self.auth = "Bearer " + token
        self.service.provision(self.service.authenticate(self.auth))
        self.account = self.service.authenticate(self.auth)
        self.email = self.account["panel_email"]
        self.ledger = PaymentLedger(self.store, clock=lambda: self.now)
        self.credit = CreditReconciler(self.service, clock=lambda: self.now)
        self.trx = fixture_address(0x41)

    def paid(self, plan=50, txid="ab"*32):
        invoice = self.ledger.create_invoice(self.account["id"], plan, "TRX",
                                             self.trx, Quote("0.25", self.now))
        self.assertEqual(self.ledger.observe(Transfer("TRX", txid, 0, self.trx,
            invoice["amount_units"], self.now, True, 1)), "verified")
        return invoice["id"]

    def test_success_same_account_all_inbounds_no_reset_and_second_invoice(self):
        self.panel.counters[self.email]["down"] = 2 * GIB
        i = self.paid()
        self.assertEqual(self.credit.process(i), "applied")
        self.assertEqual(self.credit.process(i), "applied")
        self.assertEqual(self.panel.adjustments, 1)
        self.assertEqual(self.panel.rows[self.email]["inboundIds"], [1, 2, 27])
        self.assertEqual(self.panel.rows[self.email]["client"]["uuid"], self.account["panel_uuid"])
        self.assertEqual(self.panel.rows[self.email]["client"]["subId"], self.account["sub_id"])
        status = self.service.account_status(self.service.authenticate(self.auth))
        self.assertEqual(status["used_bytes"], 2 * GIB)
        self.assertEqual(status["remaining_bytes"], 58 * GIB)
        self.assertEqual(status["initial_grant_bytes"], 10 * GIB)
        self.assertEqual(self.credit.process(self.paid(100, "bc"*32)), "applied")
        self.assertEqual(self.panel.counters[self.email]["total"], 160 * GIB)

    def test_lost_response_after_write_reconciles_and_never_adds_twice(self):
        i = self.paid()
        self.panel.mode = "lost_after"
        self.assertEqual(self.credit.process(i), "applied")
        resumed = CreditReconciler(self.service, clock=lambda: self.now)
        self.assertEqual(resumed.process(i), "applied")
        self.assertEqual(self.panel.adjustments, 1)

    def test_lost_before_write_not_retried_blocks_subsequent_intent(self):
        i = self.paid()
        self.panel.mode = "lost_before"
        self.assertEqual(self.credit.process(i), "pending_review")
        self.panel.mode = "success"
        self.assertEqual(self.credit.process(i), "pending_review")
        self.assertEqual(self.credit.process(self.paid(100, "bc"*32)), "blocked_pending_credit")
        self.assertEqual(self.panel.adjustments, 1)
        self.assertEqual(self.panel.counters[self.email]["total"], 10 * GIB)

    def test_delayed_panel_commit_can_reconcile_without_retry(self):
        i = self.paid()
        self.panel.mode = "lost_before"
        self.assertEqual(self.credit.process(i), "pending_review")
        self.panel.rows[self.email]["client"]["totalGB"] = 60 * GIB
        self.panel.counters[self.email]["total"] = 60 * GIB
        self.assertEqual(self.credit.process(i), "applied")
        self.assertEqual(self.panel.adjustments, 1)

    def test_depleted_resumes_but_manual_disable_stays_disabled(self):
        client = self.panel.rows[self.email]["client"]
        traffic = self.panel.counters[self.email]
        traffic["down"] = 10 * GIB
        client["enable"] = traffic["enable"] = False
        self.assertEqual(self.credit.process(self.paid()), "applied")
        self.assertTrue(traffic["enable"])
        self.assertEqual(traffic["down"], 10 * GIB)
        client["enable"] = traffic["enable"] = False
        self.assertEqual(self.credit.process(self.paid(100, "bc"*32)), "applied")
        self.assertFalse(traffic["enable"])

    def test_counter_reset_and_quota_drift_not_reported_success(self):
        i = self.paid()
        self.panel.counters[self.email]["total"] = 11 * GIB
        self.panel.rows[self.email]["client"]["totalGB"] = 11 * GIB
        self.assertEqual(self.credit.process(i), "blocked_quota_mismatch")
        self.assertEqual(self.panel.adjustments, 0)
        self.panel.counters[self.email]["total"] = 10 * GIB
        self.panel.rows[self.email]["client"]["totalGB"] = 10 * GIB
        self.panel.counters[self.email]["down"] = GIB
        self.panel.mode = "reset"
        self.assertEqual(self.credit.process(i), "pending_review")
        self.assertEqual(self.credit.process(i), "pending_review")
        self.assertEqual(self.panel.adjustments, 1)

    def test_missing_verified_intent_or_identity_disagreement(self):
        with self.assertRaises(CreditError):
            self.credit.process("invalid")
        i = self.paid()
        self.panel.rows[self.email]["client"]["uuid"] = "wrong"
        self.assertEqual(self.credit.process(i), "blocked_panel")
        self.assertEqual(self.panel.adjustments, 0)
