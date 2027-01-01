"""Draft single-host payment reconciliation. Not connected to app or a worker.

One additive panel request maximum per durable journal. No retry of a request
that might have applied. Requires a controlled test account and operator review
before this module may be connected to a live panel.
"""
import fcntl
import json
import os
import time

from app import GIB, number
from panel import PanelError
from payment_ledger import MAX_INT


class CreditError(Exception):
    pass


class CreditReconciler:
    def __init__(self, service, *, clock=time.time):
        self.service = service
        self.store, self.panel, self.clock = service.store, service.panel, clock
        # The existing DB and directory must already be private. Hold this
        # single-host lock through durable writes, panel calls and read-back.
        self.lockfile = str(self.store.path) + ".credit.lock"
        with self.store.connect() as db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS payment_credit_journal (
                    invoice_id TEXT PRIMARY KEY REFERENCES payment_credit_intents(invoice_id),
                    account_id TEXT NOT NULL REFERENCES accounts(id),
                    original_bytes INTEGER NOT NULL,
                    target_bytes INTEGER NOT NULL,
                    original_up INTEGER NOT NULL,
                    original_down INTEGER NOT NULL,
                    original_active INTEGER NOT NULL,
                    state TEXT NOT NULL CHECK(state IN ('attempted','applied')),
                    attempted_at INTEGER NOT NULL,
                    applied_at INTEGER
                );
                CREATE UNIQUE INDEX IF NOT EXISTS payment_single_pending_credit
                    ON payment_credit_journal(account_id) WHERE state='attempted';
            """)

    def snapshot(self, account):
        client, actual = self.service.validate_identity(account, self.panel.lookup(account["panel_email"]))
        if actual != set(json.loads(account["inbound_ids"])):
            raise CreditError("inbound mismatch")
        traffic = self.panel.traffic(account["panel_email"])
        if not isinstance(traffic, dict) or traffic.get("email") != account["panel_email"]:
            raise CreditError("traffic identity mismatch")
        quota = number(client.get("totalGB"))
        if quota <= 0 or number(traffic.get("total")) != quota:
            raise CreditError("quota records disagree")
        if type(client.get("enable")) is not bool or type(traffic.get("enable")) is not bool:
            raise CreditError("invalid enable flags")
        return quota, number(traffic.get("up")), number(traffic.get("down")), (
            client["enable"] and traffic["enable"])

    def process(self, invoice_id):
        """Return applied, pending_review, or blocked. Never expose as HTTP.

        The caller must have verified native-chain evidence. It must also ensure
        no concurrent manual panel quota/counter changes or inbound migrations
        occur for the test account.
        """
        fd = os.open(self.lockfile, os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            return self._process(invoice_id)
        finally:
            os.close(fd)

    def _process(self, invoice_id):
        with self.store.connect() as db:
            intent = db.execute("""SELECT i.*, p.state AS invoice_state, p.account_id AS invoice_owner,
                p.quota_bytes AS invoice_quota FROM payment_credit_intents i
                JOIN payment_invoices p ON p.id=i.invoice_id WHERE i.invoice_id=?""", (invoice_id,)).fetchone()
            if (not intent or intent["invoice_state"] != "verified"
                    or intent["account_id"] != intent["invoice_owner"]
                    or intent["quota_bytes"] != intent["invoice_quota"]
                    or intent["quota_bytes"] not in (50 * GIB, 100 * GIB)):
                raise CreditError("valid verified invoice required")
            evidence = db.execute("""SELECT COUNT(*) FROM payment_observations
                WHERE invoice_id=? AND result='verified'""", (invoice_id,)).fetchone()[0]
            if evidence != 1:
                raise CreditError("exactly one verified chain observation required")
            account = db.execute("SELECT * FROM accounts WHERE id=?", (intent["account_id"],)).fetchone()
            if not account or not account["provisioned"]:
                raise CreditError("provisioned account required")
            account = dict(account)
            if self.service.allowed_emails is not None and account["email"] not in self.service.allowed_emails:
                raise CreditError("account is outside the closed preview")
            journal = db.execute("SELECT * FROM payment_credit_journal WHERE invoice_id=?", (invoice_id,)).fetchone()
            if journal and journal["state"] == "applied":
                return "applied"
            pending = db.execute("""SELECT invoice_id FROM payment_credit_journal
                WHERE account_id=? AND state='attempted'""", (account["id"],)).fetchone()
            if pending and pending["invoice_id"] != invoice_id:
                return "blocked_pending_credit"
            previously_credited = db.execute("""SELECT COALESCE(SUM(target_bytes-original_bytes),0)
                FROM payment_credit_journal WHERE account_id=? AND state='applied'""", (account["id"],)).fetchone()[0]
        expected = account["grant_bytes"] + previously_credited
        # Do not set or change the initial grant: it remains the trial amount.
        try:
            observed = self.snapshot(account)
        except (PanelError, CreditError):
            return "pending_review" if journal else "blocked_panel"
        if journal:
            # An attempted operation may have completed even when no reply was
            # received. No second additive request, even if quota is unchanged.
            return self._reconcile(account, journal, observed)
        quota, up, down, active = observed
        target = expected + intent["quota_bytes"]
        if quota != expected or not 0 < expected < target <= MAX_INT:
            return "blocked_quota_mismatch"
        with self.store.transaction() as db:
            # Commit the uncertain/attempted state BEFORE network mutation.
            db.execute("INSERT INTO payment_credit_journal VALUES(?,?,?,?,?,?,?,'attempted',?,NULL)",
                       (invoice_id, account["id"], quota, target, up, down, int(active), int(self.clock())))
            journal = dict(db.execute("SELECT * FROM payment_credit_journal WHERE invoice_id=?", (invoice_id,)).fetchone())
        try:
            self.panel.extend_quota(account["panel_email"], intent["quota_bytes"])
        except PanelError:
            pass  # No retry; read back exact state.
        try:
            observed = self.snapshot(account)
        except (PanelError, CreditError):
            return "pending_review"
        return self._reconcile(account, journal, observed)

    def _reconcile(self, account, journal, observed):
        quota, up, down, active = observed
        if (quota != journal["target_bytes"] or up < journal["original_up"]
                or down < journal["original_down"]):
            return "pending_review"
        # A disabled client which was below quota should not be force-enabled.
        # bulkAdjust owns its depletion/manual-disable distinction.
        if (not journal["original_active"]
                and journal["original_up"] + journal["original_down"] < journal["original_bytes"]
                and active):
            return "pending_review"
        with self.store.transaction() as db:
            db.execute("""UPDATE payment_credit_journal SET state='applied', applied_at=?
                       WHERE invoice_id=? AND state='attempted'""", (int(self.clock()), journal["invoice_id"]))
        return "applied"
