import json
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from panel import Panel, PanelError


class Fixture(BaseHTTPRequestHandler):
    calls = []
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.reply()

    def do_POST(self):
        self.reply()

    def reply(self):
        if self.headers.get("Authorization") != "Bearer synthetic-test-token":
            self.send_error(401)
            return
        body = self.rfile.read(int(self.headers.get("Content-Length", "0")))
        self.calls.append((self.command, self.path, json.loads(body) if body else None))
        if self.path.endswith("/get/missing"):
            obj = {"success": False, "msg": "Obtain (record not found)", "obj": None}
        elif self.path.endswith("/get/ambiguous"):
            obj = {"success": False, "msg": "Operation (record not found while checking a permission)", "obj": None}
        elif self.path.endswith("/get/nonempty"):
            obj = {"success": False, "msg": "Obtain (record not found)", "obj": {"client": {}}}
        elif self.path.endswith("/get/failure"):
            obj = {"success": False, "msg": "database locked"}
        elif self.path.endswith("/inbounds/get/2"):
            obj = {"success": True, "obj": {"id": 2, "protocol": "vless", "enable": True,
                                             "settings": "must not be returned"}}
        elif "/links/" in self.path:
            obj = {"success": True, "obj": [
                "vless://test-id@local.test:1234", "vless://other-id@local.test:1234",
                "https://example.test/cannot-be-a-config", "vless://test-id@local.test:1234",
            ]}
        elif self.path.endswith("/add"):
            obj = {"success": True, "obj": {}}
        else:
            obj = {"success": True, "obj": {"client": {"email": "test"}, "inboundIds": [1]}}
        data = json.dumps(obj).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


class AdapterTests(unittest.TestCase):
    def setUp(self):
        Fixture.calls.clear()
        server = ThreadingHTTPServer(("127.0.0.1", 0), Fixture)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.panel = Panel(f"http://127.0.0.1:{server.server_port}/hidden", "synthetic-test-token")

    def test_actual_http_wire_contract(self):
        self.assertIsNone(self.panel.lookup("missing"))
        for name in ("failure", "ambiguous", "nonempty"):
            with self.subTest(name=name), self.assertRaises(PanelError):
                self.panel.lookup(name)
        account = {"panel_email": "test", "panel_uuid": "test-id", "sub_id": "opaque",
                   "grant_bytes": 10737418240, "inbound_ids": "[1,3]"}
        self.panel.create(account)
        method, path, body = Fixture.calls[-1]
        self.assertEqual(method, "POST")
        self.assertEqual(path, "/hidden/panel/api/clients/add")
        self.assertEqual(body["client"]["totalGB"], 10737418240)
        self.assertEqual(body["inboundIds"], [1, 3])
        self.assertEqual(body["client"]["reset"], 0)
        self.assertEqual(self.panel.links(account), ["vless://test-id@local.test:1234"])
        self.assertEqual(self.panel.inbound(2), {"id": 2, "protocol": "vless", "enable": True})
        self.assertEqual(Fixture.calls[-1][1], "/hidden/panel/api/inbounds/get/2")

    def test_single_account_quota_adjust_wire_contract(self):
        amount = 50 * 1024 ** 3
        self.panel.extend_quota("avatar-fixture", amount)
        self.assertEqual(Fixture.calls[-1],
                         ("POST", "/hidden/panel/api/clients/bulkAdjust",
                          {"emails": ["avatar-fixture"], "addBytes": amount}))
        with self.assertRaises(ValueError):
            self.panel.extend_quota("non-managed", amount)
        with self.assertRaises(ValueError):
            self.panel.extend_quota("avatar-fixture", -amount)

    def test_reject_cleartext_remote_panel(self):
        with self.assertRaises(ValueError):
            Panel("http://fixture.test", "fake")


if __name__ == "__main__":
    unittest.main()
