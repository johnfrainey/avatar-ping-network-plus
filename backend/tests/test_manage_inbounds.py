import tempfile
import unittest
from pathlib import Path

from app import GIB, Service, Store
from manage_inbounds import ExpansionError, expand, journal_for
from test_account import FakePanel, Mailer
from panel import PanelError


class MultiPanel(FakePanel):
    def __init__(self):
        super().__init__()
        self.fail_after = False
        self.bad_links = False
        self.reset_counters = False
        self.protocol = "vless"

    def inbound(self, inbound_id):
        return {"id": inbound_id, "protocol": self.protocol, "enable": True}

    def attach(self, email, ids):
        super().attach(email, ids)
        if self.reset_counters:
            self.counters[email]["up"] = self.counters[email]["down"] = 0
        if self.fail_after:
            raise PanelError("simulated lost response")

    def links(self, account):
        ids = self.rows[account["panel_email"]]["inboundIds"]
        if self.bad_links and len(ids) > 1:
            ids = ids[:1]
        return [f"vless://{account['panel_uuid']}@fixture.test:{10000 + i}?type=tcp" for i in ids]


class ExpansionTests(unittest.TestCase):
    def setUp(self):
        t = tempfile.TemporaryDirectory()
        self.addCleanup(t.cleanup)
        self.path = Path(t.name)
        self.panel, self.mailer = MultiPanel(), Mailer()
        self.email = "approved@example.test"
        self.service = Service(Store(str(self.path / "db.sqlite")), self.panel, self.mailer,
                               "test-secret-only-12345678901234567890", [1], allowed_emails=[self.email])
        self.service.request_code(self.email, "192.0.2.1")
        self.token = "Bearer " + self.service.verify(self.email, self.mailer.sent[self.email],
                                                     "192.0.2.1")["access_token"]
        self.account = self.service.authenticate(self.token)
        self.service.provision(self.account)
        self.account = self.service.authenticate(self.token)
        self.traffic = self.panel.counters[self.account["panel_email"]]
        self.traffic["up"], self.traffic["down"] = GIB // 4, GIB // 2

    def stored(self):
        return self.service.authenticate(self.token)

    def test_plan_is_nonmutating_and_apply_preserves_quota_identity(self):
        plan = expand(self.service, self.email, 2)
        self.assertEqual(plan["status"], "ready")
        self.assertEqual(plan["target_inbounds"], [1, 2])
        self.assertEqual(self.panel.attaches, 0)
        self.assertEqual(self.stored()["inbound_ids"], "[1]")
        self.assertIsNone(journal_for(self.service.store, self.account["id"]))
        self.assertFalse(list(self.path.glob("*.bak")))
        result = expand(self.service, self.email, 2, True)
        self.assertEqual(result["status"], "attached")
        self.assertEqual(result["configurations"], 2)
        self.assertEqual(result["remaining_gib"], 9.25)
        after = self.stored()
        for key in ("id", "panel_uuid", "panel_email", "sub_id", "grant_bytes"):
            self.assertEqual(after[key], self.account[key])
        self.assertEqual(after["inbound_ids"], "[1, 2]")
        self.assertEqual(self.panel.creates, 1)
        self.assertEqual(self.panel.attaches, 1)
        self.assertEqual(self.service.account_status(after)["remaining_bytes"], 10 * GIB - 3 * GIB // 4)
        self.assertEqual(len(self.service.configs(after)["configs"]), 2)
        self.assertEqual(len(list(self.path.glob("*.bak"))), 1)
        self.assertIsNone(journal_for(self.service.store, self.account["id"]))
        self.assertEqual(expand(self.service, self.email, 2, True)["status"], "already_attached")
        self.assertEqual(self.panel.attaches, 1)

    def test_resume_journal_without_duplicate_attach(self):
        self.panel.bad_links = True
        with self.assertRaises(ExpansionError):
            expand(self.service, self.email, 2, True)
        self.assertEqual(self.stored()["inbound_ids"], "[1]")
        self.assertEqual(self.panel.attaches, 1)
        self.assertIsNotNone(journal_for(self.service.store, self.account["id"]))
        self.panel.bad_links = False
        self.assertEqual(expand(self.service, self.email, 2)["status"], "pending_retry")
        self.assertEqual(expand(self.service, self.email, 2, True)["status"], "attached")
        self.assertEqual(self.panel.attaches, 1)

    def test_refuse_reset_and_keep_durable_original_baseline(self):
        self.panel.reset_counters = True
        with self.assertRaises(ExpansionError):
            expand(self.service, self.email, 2, True)
        self.assertEqual(self.stored()["inbound_ids"], "[1]")
        j = journal_for(self.service.store, self.account["id"])
        self.assertEqual(j["up"], GIB // 4)
        with self.assertRaises(ExpansionError):
            expand(self.service, self.email, 2, True)
        self.assertEqual(self.panel.attaches, 1)

    def test_lost_response_is_read_back_and_reconciled(self):
        self.panel.fail_after = True
        self.assertEqual(expand(self.service, self.email, 2, True)["status"], "attached")
        self.assertEqual(self.panel.attaches, 1)

    def test_batch_expansion_uses_single_attach_and_keeps_same_quota(self):
        plan = expand(self.service, self.email, [1, 2, 3])
        self.assertEqual(plan["target_inbounds"], [1, 2, 3])
        self.assertEqual(self.panel.attaches, 0)
        result = expand(self.service, self.email, [1, 2, 3], True)
        self.assertEqual(result["configurations"], 3)
        self.assertEqual(result["remaining_gib"], 9.25)
        self.assertEqual(self.stored()["inbound_ids"], "[1, 2, 3]")
        self.assertEqual(self.panel.attaches, 1)
        self.assertEqual(self.panel.creates, 1)

    def test_existing_single_id_journal_schema_is_upgraded(self):
        with self.service.store.transaction() as db:
            db.execute("""CREATE TABLE inbound_expansion (
                account_id TEXT PRIMARY KEY, previous_ids TEXT NOT NULL, new_id INTEGER NOT NULL,
                quota INTEGER NOT NULL, up INTEGER NOT NULL, down INTEGER NOT NULL
            )""")
        self.assertEqual(expand(self.service, self.email, [2, 3], True)["configurations"], 3)
        with self.service.store.connect() as db:
            names = {row["name"] for row in db.execute("PRAGMA table_info(inbound_expansion)")}
        self.assertIn("new_ids", names)

    def test_batch_resume_after_partial_attach_does_not_repeat_attached_ids(self):
        orig = self.panel.attach
        def partial(email, ids):
            self.assertEqual(set(ids), {2, 3, 4})
            orig(email, {2, 3})
            raise PanelError("partial")
        self.panel.attach = partial
        with self.assertRaises(ExpansionError):
            expand(self.service, self.email, [2, 3, 4], True)
        self.assertEqual(self.stored()["inbound_ids"], "[1]")
        j = journal_for(self.service.store, self.account["id"])
        self.assertEqual(j["new_ids"], "[2, 3, 4]")
        def retry(email, ids):
            self.assertEqual(set(ids), {4})
            orig(email, ids)
        self.panel.attach = retry
        self.assertEqual(expand(self.service, self.email, [2, 3, 4], True)["configurations"], 4)
        self.assertEqual(self.panel.attaches, 2)

    def test_reject_wrong_protocol_and_unapproved_email(self):
        self.panel.protocol = "vmess"
        with self.assertRaises(ExpansionError):
            expand(self.service, self.email, 2, True)
        with self.assertRaises(ExpansionError):
            expand(self.service, "stranger@example.test", 2, True)
        self.assertEqual(self.panel.attaches, 0)
        self.assertEqual(self.stored()["inbound_ids"], "[1]")
