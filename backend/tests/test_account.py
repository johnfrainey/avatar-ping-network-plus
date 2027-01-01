import io
import json
import tempfile
import unittest
from pathlib import Path

from app import ApiError, GIB, Service, Store, create_app
from panel import PanelError


class Mailer:
    def __init__(self):
        self.sent = {}

    def send(self, address, code):
        self.sent[address] = code


class FakePanel:
    def __init__(self):
        self.rows, self.counters = {}, {}
        self.creates = self.attaches = 0
        self.partial = False

    def lookup(self, email):
        return self.rows.get(email)

    def create(self, account):
        self.creates += 1
        email = account["panel_email"]
        ids = json.loads(account["inbound_ids"])
        assert email not in self.rows
        self.rows[email] = {"client": {
            "email": email, "uuid": account["panel_uuid"], "subId": account["sub_id"],
            "totalGB": account["grant_bytes"], "enable": True,
        }, "inboundIds": ids[:1] if self.partial else ids}
        self.counters[email] = {"email": email, "enable": True, "up": 0, "down": 0,
                                "total": account["grant_bytes"]}
        if self.partial:
            raise PanelError("partial")

    def attach(self, email, ids):
        self.attaches += 1
        self.rows[email]["inboundIds"].extend(sorted(ids))

    def traffic(self, email):
        return self.counters[email]

    def links(self, account):
        return [f"vless://{account['panel_uuid']}@fixture.test:1234?security=reality"]


class AccountTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.now = 100_000
        self.store = Store(str(Path(self.tmp.name) / "accounts.sqlite"))
        self.mailer, self.panel = Mailer(), FakePanel()
        self.service = Service(self.store, self.panel, self.mailer,
                               "test-secret-only-123456789012345678901234", [1, 3, 4],
                               clock=lambda: self.now)

    def sign_in(self, email="a@example.test"):
        self.service.request_code(email, "192.0.2.1")
        token = self.service.verify(email, self.mailer.sent[email], "192.0.2.1")["access_token"]
        return "Bearer " + token

    def test_shared_five_gib_grant_and_refresh(self):
        auth = self.sign_in()
        a = self.service.authenticate(auth)
        self.assertEqual(a["grant_bytes"], 5 * GIB)
        self.assertNotIn("a@example.test", a["panel_email"])
        self.assertEqual(self.panel.creates, 0)
        self.assertEqual(self.service.account_status(a)["status"], "not_provisioned")
        self.service.provision(a)
        a = self.service.authenticate(auth)
        self.assertEqual(self.panel.rows[a["panel_email"]]["inboundIds"], [1, 3, 4])
        self.assertEqual(self.panel.creates, 1)
        self.panel.counters[a["panel_email"]]["up"] = GIB
        self.panel.counters[a["panel_email"]]["down"] = 2 * GIB
        self.service.provision(a)
        self.assertEqual(self.panel.creates, 1)
        status = self.service.account_status(a)
        self.assertEqual(status["remaining_bytes"], 2 * GIB)
        self.assertFalse(status["payments_enabled"])
        self.assertEqual(len(self.service.configs(a)["configs"]), 1)
        self.panel.counters[a["panel_email"]]["down"] = 10 * GIB
        self.assertEqual(self.service.configs(a)["configs"], [])

    def test_snapshot_checks_panel_once_and_never_returns_inactive_links(self):
        auth = self.sign_in()
        account = self.service.authenticate(auth)
        self.assertEqual(self.service.snapshot(account)["configs"], [])
        self.service.provision(account)
        account = self.service.authenticate(auth)
        from unittest.mock import patch
        with patch.object(self.panel, "lookup", wraps=self.panel.lookup) as lookup, \
             patch.object(self.panel, "traffic", wraps=self.panel.traffic) as traffic, \
             patch.object(self.panel, "links", wraps=self.panel.links) as links:
            snap = self.service.snapshot(account)
            self.assertEqual(snap["summary"]["remaining_bytes"], 5 * GIB)
            self.assertEqual(len(snap["configs"]), 1)
            self.assertEqual((lookup.call_count, traffic.call_count, links.call_count), (1, 1, 1))
            self.panel.counters[account["panel_email"]]["down"] = 5 * GIB
            self.assertEqual(self.service.snapshot(account)["configs"], [])
            self.assertEqual(links.call_count, 1)

    def test_relogin_keeps_identity_and_original_grant(self):
        old = self.service.authenticate(self.sign_in())
        self.service.provision(old)
        self.now += 70
        self.service.free_bytes = 20 * GIB
        new = self.service.authenticate(self.sign_in())
        self.assertEqual(old["id"], new["id"])
        self.assertEqual(old["panel_uuid"], new["panel_uuid"])
        self.assertEqual(new["grant_bytes"], 5 * GIB)
        self.service.provision(new)
        self.assertEqual(self.panel.creates, 1)

    def test_partial_provision_reconciles_without_duplicate(self):
        self.panel.partial = True
        a = self.service.authenticate(self.sign_in())
        self.service.provision(a)
        self.assertEqual(self.panel.creates, 1)
        self.assertEqual(self.panel.attaches, 1)
        self.assertEqual(self.panel.rows[a["panel_email"]]["inboundIds"], [1, 3, 4])

    def test_never_recreate_previously_provisioned_deleted_user(self):
        auth = self.sign_in()
        a = self.service.authenticate(auth)
        self.service.provision(a)
        self.panel.rows.clear()
        with self.assertRaises(PanelError):
            self.service.provision(a)
        self.assertEqual(self.panel.creates, 1)

    def test_reject_identity_mismatch(self):
        a = self.service.authenticate(self.sign_in())
        self.panel.create(a)
        self.panel.rows[a["panel_email"]]["client"]["uuid"] = "someone-else"
        with self.assertRaises(PanelError):
            self.service.provision(a)

    def test_wrong_code_attempts_expiry_replay(self):
        e = "a@example.test"
        self.service.request_code(e, "192.0.2.1")
        code = self.mailer.sent[e]
        bad = "999999" if code != "999999" else "000000"
        for _ in range(5):
            with self.assertRaises(ApiError):
                self.service.verify(e, bad, "192.0.2.1")
        with self.assertRaises(ApiError):
            self.service.verify(e, code, "192.0.2.1")
        self.now += 70
        self.service.request_code(e, "192.0.2.1")
        code = self.mailer.sent[e]
        self.now += 601
        with self.assertRaises(ApiError):
            self.service.verify(e, code, "192.0.2.1")
        self.now += 70
        self.service.request_code(e, "192.0.2.1")
        code = self.mailer.sent[e]
        self.service.verify(e, code, "192.0.2.1")
        with self.assertRaises(ApiError):
            self.service.verify(e, code, "192.0.2.1")

    def test_resend_throttle_and_logout(self):
        auth = self.sign_in()
        self.service.request_code("b@example.test", "192.0.2.1")
        with self.assertRaises(ApiError) as cm:
            self.service.request_code("b@example.test", "192.0.2.1")
        self.assertEqual(cm.exception.status, 429)
        self.service.logout(auth)
        with self.assertRaises(ApiError):
            self.service.authenticate(auth)

    def test_user_isolation_and_http_no_payment_endpoint(self):
        app = create_app(self.service)

        def call(method, path, auth=None, payload=None):
            raw = json.dumps(payload).encode() if payload is not None else b""
            env = {"REQUEST_METHOD": method, "PATH_INFO": path,
                   "CONTENT_TYPE": "application/json", "CONTENT_LENGTH": str(len(raw)),
                   "wsgi.input": io.BytesIO(raw), "HTTP_AUTHORIZATION": auth,
                   "REMOTE_ADDR": "192.0.2.2"}
            meta = []
            result = json.loads(b"".join(app(env, lambda s, h: meta.extend([s,h]))))
            self.assertIn(("Cache-Control", "no-store"), meta[1])
            return int(meta[0].split()[0]), result

        token_a, token_b = self.sign_in(), self.sign_in("b@example.test")
        self.assertEqual(call("POST", "/v1/account/provision")[0], 401)
        self.assertEqual(call("POST", "/v1/account/provision", token_a)[0], 200)
        self.assertEqual(call("GET", "/v1/account", token_b)[1]["status"], "not_provisioned")
        self.assertEqual(call("GET", "/v1/account/snapshot")[0], 401)
        self.assertEqual(call("GET", "/v1/account/snapshot", token_b)[1]["configs"], [])
        snapshot = call("GET", "/v1/account/snapshot", token_a)[1]
        self.assertFalse(snapshot["summary"]["payments_enabled"])
        self.assertEqual(len(snapshot["configs"]), 1)
        self.assertEqual(call("GET", "/v1/account/configs", token_b)[0], 409)
        a = self.service.authenticate(token_a)
        cfg = call("GET", "/v1/account/configs", token_a)
        self.assertEqual(cfg[0], 200)
        self.assertIn(a["panel_uuid"], cfg[1]["configs"][0])
        self.assertEqual(call("POST", "/v1/payments/credit", token_a, {"amount": 100})[0], 404)

    def test_closed_preview_blocks_otp_verify_and_existing_sessions(self):
        outsider = self.sign_in("outsider@example.test")
        self.service.request_code("pending@example.test", "192.0.2.1")
        pending_code = self.mailer.sent["pending@example.test"]
        self.service = Service(self.store, self.panel, self.mailer,
                               "test-secret-only-123456789012345678901234", [1, 3, 4],
                               clock=lambda: self.now, allowed_emails=["A@example.test"])
        with self.assertRaises(ApiError) as cm:
            self.service.request_code("blocked@example.test", "192.0.2.1")
        self.assertEqual(cm.exception.status, 403)
        self.assertNotIn("blocked@example.test", self.mailer.sent)
        with self.assertRaises(ApiError) as cm:
            self.service.verify("pending@example.test", pending_code, "192.0.2.1")
        self.assertEqual(cm.exception.status, 403)
        with self.assertRaises(ApiError) as cm:
            self.service.authenticate(outsider)
        self.assertEqual(cm.exception.status, 401)
        allowed = self.service.authenticate(self.sign_in("a@example.test"))
        self.assertEqual(allowed["grant_bytes"], 5 * GIB)
        self.service.allowed_emails = frozenset()
        with self.assertRaises(ApiError) as cm:
            self.service.request_code("a@example.test", "192.0.2.1")
        self.assertEqual(cm.exception.status, 403)

    def test_session_expiry(self):
        token = self.sign_in()
        self.now += 30 * 86400 + 1
        with self.assertRaises(ApiError):
            self.service.authenticate(token)


if __name__ == "__main__":
    unittest.main()
