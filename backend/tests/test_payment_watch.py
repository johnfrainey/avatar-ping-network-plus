from pathlib import Path
import tempfile
import unittest

from app import GIB, Store, Service
from payment_credit import CreditReconciler
from payment_ledger import PaymentLedger, Quote, Transfer
from payment_providers import ProviderError
from payment_watch import PreviewWatcher
from test_account import Mailer
from test_payment_credit import CreditPanel
from test_payment_ledger import fixture_address


class FakeProvider:
    def __init__(self):
        self.transfers = []
        self.calls = 0
        self.offline = False

    def candidates(self, destination, start, end):
        self.calls += 1
        if self.offline:
            raise ProviderError("fixture offline")
        return [t.txid for t in self.transfers]

    def verify(self, txid, destination):
        return [t for t in self.transfers if t.txid == txid]


class WatchTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.now = 1_000_000
        store = Store(str(Path(tmp.name) / "test.sqlite"))
        self.panel, mailer = CreditPanel(), Mailer()
        self.service = Service(store, self.panel, mailer,
                               "fixture-secret-1234567890123456789012", [1, 2, 27],
                               clock=lambda: self.now, allowed_emails=["a@example.test"])
        self.service.request_code("a@example.test", "192.0.2.1")
        token = self.service.verify("a@example.test", mailer.sent["a@example.test"],
                                    "192.0.2.1")["access_token"]
        self.auth = "Bearer " + token
        self.service.provision(self.service.authenticate(self.auth))
        self.account = self.service.authenticate(self.auth)
        self.ledger = PaymentLedger(store, clock=lambda: self.now)
        self.credit = CreditReconciler(self.service, clock=lambda: self.now)
        self.destinations = {"TRX": fixture_address(0x41), "DOGE": fixture_address(0x1e)}
        self.providers = {k: FakeProvider() for k in self.destinations}
        self.watch = PreviewWatcher(self.service, self.ledger, self.providers, self.destinations)

    def invoice_and_transfer(self, asset, plan, txid):
        address = self.destinations[asset]
        invoice = self.ledger.create_invoice(self.account["id"], plan, asset, address, Quote("0.25", self.now))
        transfer = Transfer(asset, txid, 0, address, invoice["amount_units"], self.now, True, 6)
        self.providers[asset].transfers = [transfer]
        return invoice

    def test_both_coins_match_then_same_account_credited_only_once(self):
        first = self.invoice_and_transfer("TRX", 50, "ab" * 32)
        self.assertEqual(self.watch.observe_once()["verified"], 1)
        self.assertEqual(self.panel.adjustments, 0)
        self.assertEqual(self.credit.process(first["id"]), "applied")
        second = self.invoice_and_transfer("DOGE", 100, "cc" * 32)
        self.assertEqual(self.watch.observe_once()["verified"], 1)
        self.assertEqual(self.credit.process(second["id"]), "applied")
        self.assertEqual(self.watch.observe_once()["verified"], 0)
        self.assertEqual(self.credit.process(second["id"]), "applied")
        self.assertEqual(self.panel.adjustments, 2)
        status = self.service.account_status(self.service.authenticate(self.auth))
        self.assertEqual(status["remaining_bytes"], 155 * GIB)

    def test_provider_outage_is_not_success_then_recovers(self):
        invoice = self.invoice_and_transfer("DOGE", 50, "ab" * 32)
        self.providers["DOGE"].offline = True
        self.assertEqual(self.watch.observe_once(), {"verified": 0, "review": 0, "unavailable": ["DOGE"]})
        self.assertEqual(self.ledger.get_invoice(self.account["id"], invoice["id"])["state"], "awaiting")
        self.providers["DOGE"].offline = False
        self.assertEqual(self.watch.observe_once()["verified"], 1)

    def test_requires_single_allowlisted_account(self):
        self.service.allowed_emails = None
        with self.assertRaises(ValueError):
            PreviewWatcher(self.service, self.ledger, self.providers, self.destinations)
