import io
import json
import tempfile
import unittest
from pathlib import Path

from app import Service, Store, create_app
from payment_ledger import Quote
from payment_runtime import PaymentRuntime, create_payment_runtime
from test_account import FakePanel, Mailer
from test_payment_ledger import fixture_address


class Quotes:
    def __init__(self, now):
        self.now = now
        self.calls = []
    def quote(self, asset):
        self.calls.append(asset)
        return Quote("0.25", self.now)

class NoopProvider:
    def candidates(self, destination, start, end):
        return []
    def verify(self, txid, destination):
        return []

class RuntimeApiTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.now = 100_000
        self.store = Store(str(Path(tmp.name) / "accounts.sqlite"))
        self.panel, self.mailer = FakePanel(), Mailer()
        self.email = "preview@example.test"
        self.service = Service(self.store, self.panel, self.mailer,
            "runtime-test-secret-123456789012345678901234", [1],
            clock=lambda: self.now, allowed_emails=[self.email])
        self.service.request_code(self.email, "192.0.2.1")
        token = self.service.verify(self.email, self.mailer.sent[self.email], "192.0.2.1")["access_token"]
        self.auth = "Bearer " + token
        account = self.service.authenticate(self.auth)
        self.service.provision(account)
        self.trx = fixture_address(0x41)
        self.doge = fixture_address(0x1e)
        providers = {"TRX": NoopProvider(), "DOGE": NoopProvider()}
        self.runtime = PaymentRuntime(self.service, email=self.email,
            destinations={"TRX": self.trx, "DOGE": self.doge},
            quote_provider=Quotes(self.now), providers=providers,
            credit_enabled=False, clock=lambda: self.now)

    def call(self, app, method, path, auth=None, payload=None):
        raw = json.dumps(payload).encode() if payload is not None else b""
        env = {"REQUEST_METHOD": method, "PATH_INFO": path,
               "CONTENT_TYPE": "application/json", "CONTENT_LENGTH": str(len(raw)),
               "wsgi.input": io.BytesIO(raw), "HTTP_AUTHORIZATION": auth,
               "REMOTE_ADDR": "192.0.2.2"}
        meta = []
        result = json.loads(b"".join(app(env, lambda status, headers: meta.extend([status, headers]))))
        self.assertIn(("Cache-Control", "no-store"), meta[1])
        return int(meta[0].split()[0]), result

    def test_authenticated_invoice_create_and_status(self):
        app = create_app(self.service, payment_runtime=self.runtime)
        self.runtime.create_invoice(self.service.authenticate(self.auth),
                                    {"plan_gib": 50, "asset": "TRX"})
        status, invoice = self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                    {"plan_gib": 50, "asset": "TRX"})
        self.assertEqual(status, 200)
        self.assertEqual(invoice["asset"], "TRX")
        self.assertEqual(invoice["network"], "TRON")
        self.assertEqual(invoice["amount"], "4.000000")
        self.assertEqual(invoice["plan_gib"], 50)
        status, account = self.call(app, "GET", "/v1/account", self.auth)
        self.assertEqual(status, 200)
        self.assertTrue(account["payments_enabled"])
        status, current = self.call(app, "GET", "/v1/payments/invoices/" + invoice["id"], self.auth)
        self.assertEqual(status, 200)
        self.assertEqual(current["state"], "awaiting")
        self.assertEqual(self.call(app, "GET", "/v1/payments/invoices/" + invoice["id"], None)[0], 401)

    def test_invoice_body_is_strict_and_disabled_api_is_absent(self):
        app = create_app(self.service, payment_runtime=self.runtime)
        self.assertEqual(self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                   {"plan_gib": 50, "asset": "TRX", "destination": self.trx})[0], 400)
        disabled = create_app(self.service)
        self.assertEqual(self.call(disabled, "POST", "/v1/payments/invoices", self.auth,
                                   {"plan_gib": 50, "asset": "TRX"})[0], 404)

    def test_invoice_preview_can_run_without_credit_worker(self):
        env = {
            "PAYMENTS_ENABLED": "true",
            "PAYMENT_CREDIT_ENABLED": "false",
            "PAYMENT_PREVIEW_EMAIL": self.email,
            "PAYMENT_TRX_ADDRESS": self.trx,
            "PAYMENT_DOGE_ADDRESS": self.doge,
            "COINGECKO_DEMO_API_KEY": "fixture-coingecko-key",
            "TRONGRID_API_KEY": "fixture-trongrid-key",
        }
        runtime = create_payment_runtime(self.service, env=env)
        self.assertIsNotNone(runtime)
        self.assertFalse(runtime.credit_enabled)
        self.assertIsNone(runtime.credit)
        with self.assertRaisesRegex(RuntimeError, "automatic quota credit is disabled"):
            runtime.poll_once()

    def test_credit_flag_rejects_invalid_value(self):
        env = {
            "PAYMENTS_ENABLED": "true",
            "PAYMENT_CREDIT_ENABLED": "sometimes",
            "PAYMENT_PREVIEW_EMAIL": self.email,
            "PAYMENT_TRX_ADDRESS": self.trx,
            "PAYMENT_DOGE_ADDRESS": self.doge,
            "COINGECKO_DEMO_API_KEY": "fixture-coingecko-key",
            "TRONGRID_API_KEY": "fixture-trongrid-key",
        }
        with self.assertRaisesRegex(ValueError, "must be true or false"):
            create_payment_runtime(self.service, env=env)

    def test_open_invoice_reuses_without_quotes_and_conflict_can_switch_after_expiry(self):
        app = create_app(self.service, payment_runtime=self.runtime)
        payload = {"plan_gib": 50, "asset": "TRX"}
        status, first = self.call(app, "POST", "/v1/payments/invoices", self.auth, payload)
        self.assertEqual(status, 200)
        for _ in range(4):
            self.assertEqual(self.call(app, "POST", "/v1/payments/invoices", self.auth, payload), (200, first))
        status, conflict = self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                     {"plan_gib": 50, "asset": "DOGE"})
        self.assertEqual(status, 409)
        self.assertEqual(conflict["error"], "invoice_already_open")
        self.assertEqual(conflict["invoice"], first)
        self.assertEqual(self.runtime.quotes.calls, ["TRX"])
        self.now += 901
        self.runtime.quotes.now = self.now
        status, doge = self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                 {"plan_gib": 50, "asset": "DOGE"})
        self.assertEqual(status, 200)
        self.assertEqual(doge["network"], "Dogecoin")
        self.assertEqual(doge["amount"], "4.00000000")
        self.assertEqual(self.runtime.quotes.calls, ["TRX", "DOGE"])

    def test_new_invoice_creation_is_rate_limited(self):
        app = create_app(self.service, payment_runtime=self.runtime)
        self.now = 100800
        for _ in range(3):
            self.runtime.quotes.now = self.now
            self.assertEqual(self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                       {"plan_gib": 50, "asset": "TRX"})[0], 200)
            self.now += 901
        self.runtime.quotes.now = self.now
        self.assertEqual(self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                   {"plan_gib": 50, "asset": "TRX"})[0], 429)

    def test_reopening_invoice_requests_are_still_ip_rate_limited(self):
        app = create_app(self.service, payment_runtime=self.runtime)
        for _ in range(10):
            self.assertEqual(self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                       {"plan_gib": 50, "asset": "TRX"})[0], 200)
        self.assertEqual(self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                   {"plan_gib": 50, "asset": "TRX"})[0], 429)
        self.assertEqual(self.runtime.quotes.calls, ["TRX"])

    def test_quote_outage_has_safe_distinct_error(self):
        from payment_providers import ProviderError
        def unavailable(asset):
            raise ProviderError("not public")
        self.runtime.quotes.quote = unavailable
        app = create_app(self.service, payment_runtime=self.runtime)
        self.assertEqual(self.call(app, "POST", "/v1/payments/invoices", self.auth,
                                   {"plan_gib": 50, "asset": "DOGE"}), (503, {"error": "quote_unavailable"}))


if __name__ == "__main__":
    unittest.main()
