"""Avatar Ping account API, phase 1. Production deployment requires TLS, SMTP and panel credentials."""
import hashlib
import hmac
import json
import os
import re
import secrets
import smtplib
import sqlite3
import ssl
import threading
import time
import uuid
from contextlib import contextmanager
from email.message import EmailMessage
from http import HTTPStatus

from panel import Panel, PanelError
from payment_ledger import OpenInvoiceError, PaymentError
from payment_providers import ProviderError

GIB = 1024 ** 3
OTP_TTL = 600
SESSION_TTL = 30 * 24 * 3600
EMAIL_RE = re.compile(r"^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+$")
TOKEN_RE = re.compile(r"^[A-Za-z0-9_-]{43}$")


class ApiError(Exception):
    def __init__(self, status, code):
        self.status = status
        self.code = code


def email_address(value):
    if not isinstance(value, str) or len(value) > 254 or not EMAIL_RE.fullmatch(value):
        raise ApiError(400, "invalid_email")
    return value.lower()


def number(value):
    if type(value) is not int or value < 0:
        raise PanelError("unexpected numeric traffic field")
    return value


class Store:
    def __init__(self, path):
        self.path = path
        with self.connect() as db:
            db.executescript("""
                PRAGMA journal_mode=WAL;
                CREATE TABLE IF NOT EXISTS accounts (
                    id TEXT PRIMARY KEY, email TEXT NOT NULL UNIQUE,
                    panel_email TEXT NOT NULL UNIQUE, panel_uuid TEXT NOT NULL UNIQUE,
                    sub_id TEXT NOT NULL UNIQUE, grant_bytes INTEGER NOT NULL,
                    inbound_ids TEXT NOT NULL, provisioned INTEGER NOT NULL DEFAULT 0
                );
                CREATE TABLE IF NOT EXISTS challenges (
                    email TEXT PRIMARY KEY, digest TEXT NOT NULL, expires INTEGER NOT NULL,
                    attempts INTEGER NOT NULL, sent_at INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS sessions (
                    digest TEXT PRIMARY KEY, account_id TEXT NOT NULL REFERENCES accounts(id),
                    expires INTEGER NOT NULL
                );
                CREATE TABLE IF NOT EXISTS limits (
                    key TEXT NOT NULL, bucket INTEGER NOT NULL, count INTEGER NOT NULL,
                    PRIMARY KEY(key,bucket)
                );
            """)
        os.chmod(path, 0o600)

    @contextmanager
    def connect(self):
        db = sqlite3.connect(self.path, timeout=8, isolation_level=None)
        db.row_factory = sqlite3.Row
        db.execute("PRAGMA foreign_keys=ON")
        try:
            yield db
        finally:
            db.close()

    @contextmanager
    def transaction(self):
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            try:
                yield db
            except BaseException:
                db.rollback()
                raise
            else:
                db.commit()


class SmtpMailer:
    def __init__(self, host, port, username, password, sender, mode):
        if not all((host, username, password, sender)) or mode not in ("starttls", "ssl"):
            raise ValueError("SMTP credentials and explicit TLS mode required")
        self.host, self.port = host, port
        self.username, self.password, self.sender, self.mode = username, password, sender, mode

    def send(self, address, code):
        msg = EmailMessage()
        msg["From"], msg["To"], msg["Subject"] = self.sender, address, "Avatar Ping verification code"
        msg.set_content(f"Avatar Ping: {code}\nThis code expires in 10 minutes. Do not share it.\n"
                        "کد ورود آواتار پینگ؛ آن را در اختیار دیگران قرار ندهید.")
        tls = ssl.create_default_context()
        if self.mode == "ssl":
            with smtplib.SMTP_SSL(self.host, self.port, timeout=12, context=tls) as smtp:
                smtp.login(self.username, self.password)
                smtp.send_message(msg)
        else:
            with smtplib.SMTP(self.host, self.port, timeout=12) as smtp:
                smtp.ehlo()
                smtp.starttls(context=tls)
                smtp.ehlo()
                smtp.login(self.username, self.password)
                smtp.send_message(msg)


class Service:
    def __init__(self, store, panel, mailer, secret, inbound_ids, free_gib=5, clock=time.time,
                 allowed_emails=None, public_registration=False):
        if len(secret) < 32:
            raise ValueError("AUTH_SECRET must be at least 32 characters of random entropy")
        if type(free_gib) is not int or not 1 <= free_gib <= 100:
            raise ValueError("FREE_GIB must be 1..100")
        if not inbound_ids or any(type(i) is not int or i <= 0 for i in inbound_ids):
            raise ValueError("INBOUND_IDS must contain explicitly approved positive IDs")
        self.store, self.panel, self.mailer = store, panel, mailer
        self.secret = secret.encode()
        self.inbound_ids = sorted(set(inbound_ids))
        self.free_bytes, self.clock = free_gib * GIB, clock
        # None is only used by isolated service fixtures; deployment supplies a set.
        # An empty deployed set denies every login rather than opening public registration.
        self.allowed_emails = (None if allowed_emails is None else
                               frozenset(email_address(e) for e in allowed_emails))
        self.public_registration = bool(public_registration)
        # Single production Gunicorn worker, threaded. Keep provisioning serialized.
        self.provision_lock = threading.Lock()

    def digest(self, kind, value):
        return hmac.new(self.secret, (kind + "\0" + value).encode(), hashlib.sha256).hexdigest()

    def rate(self, db, key, now, maximum, seconds):
        bucket = now // seconds
        digest = self.digest("rate", key)
        db.execute("INSERT OR IGNORE INTO limits VALUES(?,?,0)", (digest, bucket))
        r = db.execute("SELECT count FROM limits WHERE key=? AND bucket=?", (digest, bucket)).fetchone()
        if r["count"] >= maximum:
            return False
        db.execute("UPDATE limits SET count=count+1 WHERE key=? AND bucket=?", (digest, bucket))
        return True

    def login_email(self, value):
        email = email_address(value)
        if (not self.public_registration and self.allowed_emails is not None
                and email not in self.allowed_emails):
            raise ApiError(403, "registration_closed")
        return email

    def request_code(self, email, ip):
        email = self.login_email(email)
        now = int(self.clock())
        code = f"{secrets.randbelow(1_000_000):06d}"
        digest = self.digest("otp", email + "\0" + code)
        with self.store.transaction() as db:
            # All limits use hour buckets so old records can be pruned.
            db.execute("DELETE FROM limits WHERE bucket < ?", (now // 3600 - 48,))
            db.execute("DELETE FROM sessions WHERE expires <= ?", (now,))
            db.execute("DELETE FROM challenges WHERE expires <= ?", (now,))
            old = db.execute("SELECT sent_at FROM challenges WHERE email=?", (email,)).fetchone()
            allowed = all((self.rate(db, "send:email:" + email, now, 5, 3600),
                           self.rate(db, "send:ip:" + ip, now, 20, 3600),
                           self.rate(db, "send:global", now, 100, 3600)))
            if not allowed or (old and now - old["sent_at"] < 60):
                raise ApiError(429, "try_later")
            db.execute("INSERT OR REPLACE INTO challenges VALUES(?,?,?,0,?)",
                       (email, digest, now + OTP_TTL, now))
        try:
            self.mailer.send(email, code)
        except (OSError, smtplib.SMTPException):
            with self.store.transaction() as db:
                db.execute("DELETE FROM challenges WHERE email=? AND digest=?", (email, digest))
            raise ApiError(503, "mail_unavailable") from None
        return {"status": "sent", "expires_in": OTP_TTL}

    def verify(self, email, code, ip):
        email = self.login_email(email)
        if not isinstance(code, str) or not re.fullmatch(r"[0-9]{6}", code):
            raise ApiError(400, "invalid_code")
        now = int(self.clock())
        raw_token = secrets.token_urlsafe(32)
        error = None
        with self.store.transaction() as db:
            allowed = all((self.rate(db, "verify:email:" + email, now, 20, 3600),
                           self.rate(db, "verify:ip:" + ip, now, 100, 3600)))
            row = db.execute("SELECT * FROM challenges WHERE email=?", (email,)).fetchone()
            if not allowed:
                error = ApiError(429, "try_later")
            elif not row or row["expires"] <= now or row["attempts"] >= 5:
                error = ApiError(400, "invalid_code")
            else:
                db.execute("UPDATE challenges SET attempts=attempts+1 WHERE email=?", (email,))
                if not hmac.compare_digest(row["digest"], self.digest("otp", email + "\0" + code)):
                    error = ApiError(400, "invalid_code")
                else:
                    db.execute("DELETE FROM challenges WHERE email=?", (email,))
                    account = db.execute("SELECT * FROM accounts WHERE email=?", (email,)).fetchone()
                    if account is None:
                        aid = uuid.uuid4().hex
                        db.execute("INSERT INTO accounts VALUES(?,?,?,?,?,?,?,0)",
                                   (aid, email, "avatar-" + aid, str(uuid.uuid4()),
                                    secrets.token_hex(16), self.free_bytes, json.dumps(self.inbound_ids)))
                    else:
                        aid = account["id"]
                    db.execute("INSERT INTO sessions VALUES(?,?,?)",
                               (self.digest("session", raw_token), aid, now + SESSION_TTL))
        if error:
            raise error
        return {"access_token": raw_token, "expires_in": SESSION_TTL}

    def authenticate(self, authorization):
        if not isinstance(authorization, str) or not authorization.startswith("Bearer "):
            raise ApiError(401, "authentication_required")
        raw = authorization[7:]
        if not TOKEN_RE.fullmatch(raw):
            raise ApiError(401, "authentication_required")
        with self.store.connect() as db:
            row = db.execute("""
                SELECT a.* FROM accounts a JOIN sessions s ON s.account_id=a.id
                WHERE s.digest=? AND s.expires>?
            """, (self.digest("session", raw), int(self.clock()))).fetchone()
        if (not row or (not self.public_registration and self.allowed_emails is not None
                        and row["email"] not in self.allowed_emails)):
            raise ApiError(401, "authentication_required")
        return dict(row)

    def logout(self, authorization):
        self.authenticate(authorization)
        with self.store.transaction() as db:
            db.execute("DELETE FROM sessions WHERE digest=?", (self.digest("session", authorization[7:]),))
        return {"status": "signed_out"}

    def validate_identity(self, account, payload):
        if payload is None:
            raise PanelError("client missing")
        c = payload["client"]
        if (c.get("email") != account["panel_email"] or c.get("uuid") != account["panel_uuid"]
                or c.get("subId") != account["sub_id"]):
            raise PanelError("client identity mismatch")
        if number(c.get("totalGB")) == 0:
            raise PanelError("unlimited quota unexpectedly configured")
        ids = payload.get("inboundIds")
        if not isinstance(ids, list) or any(type(i) is not int for i in ids):
            raise PanelError("invalid inbound list")
        return c, set(ids)

    def provision(self, account):
        with self.provision_lock:
            # Re-read the durable state after waiting for another request.
            with self.store.connect() as db:
                account = dict(db.execute("SELECT * FROM accounts WHERE id=?", (account["id"],)).fetchone())
            required = set(json.loads(account["inbound_ids"]))
            obj = self.panel.lookup(account["panel_email"])
            if obj is None:
                if account["provisioned"]:
                    # Never give a fresh quota after an admin deletion or DB loss.
                    raise PanelError("previously provisioned client missing")
                try:
                    self.panel.create(account)
                except PanelError:
                    # Creation can have partially succeeded; read back before any retry.
                    pass
                obj = self.panel.lookup(account["panel_email"])
            client, actual = self.validate_identity(account, obj)
            if not account["provisioned"] and client["totalGB"] != account["grant_bytes"]:
                raise PanelError("initial quota mismatch")
            if actual - required:
                raise PanelError("unexpected inbound attachment")
            missing = required - actual
            if missing:
                if account["provisioned"]:
                    raise PanelError("existing account configuration changed")
                self.panel.attach(account["panel_email"], missing)
                obj = self.panel.lookup(account["panel_email"])
                client, actual = self.validate_identity(account, obj)
                if actual != required or client["totalGB"] != account["grant_bytes"]:
                    raise PanelError("incomplete provisioning")
            with self.store.transaction() as db:
                db.execute("UPDATE accounts SET provisioned=1 WHERE id=?", (account["id"],))
        return {"status": "provisioned"}

    def account_status(self, account):
        result = {"email": account["email"], "initial_grant_bytes": account["grant_bytes"],
                  "status": "not_provisioned", "payments_enabled": False}
        if not account["provisioned"]:
            return result
        c, ids = self.validate_identity(account, self.panel.lookup(account["panel_email"]))
        if ids != set(json.loads(account["inbound_ids"])):
            raise PanelError("existing account configuration changed")
        t = self.panel.traffic(account["panel_email"])
        if not isinstance(t, dict) or t.get("email") != account["panel_email"]:
            raise PanelError("unexpected traffic payload")
        up, down = number(t.get("up")), number(t.get("down"))
        limit = number(c.get("totalGB"))
        if number(t.get("total")) != limit:
            raise PanelError("panel quota and traffic totals disagree")
        result.update(status="active" if c.get("enable") is True and t.get("enable") is True else "disabled",
                      quota_bytes=limit, used_bytes=up+down, remaining_bytes=max(0, limit-up-down),
                      upload_bytes=up, download_bytes=down)
        return result

    def _active_configs(self, account, status):
        if status["status"] != "active" or status["remaining_bytes"] <= 0:
            return []
        return self.panel.links(account)

    def configs(self, account):
        if not account["provisioned"]:
            raise ApiError(409, "provisioning_required")
        return {"configs": self._active_configs(account, self.account_status(account))}

    def snapshot(self, account):
        # One fresh identity/quota check and at most one link request.
        status = self.account_status(account)
        return {"summary": status, "configs": self._active_configs(account, status)}


def create_app(service, trust_local_proxy=False, payment_runtime=None):
    def app(env, start_response):
        method, path = env.get("REQUEST_METHOD"), env.get("PATH_INFO")
        auth = env.get("HTTP_AUTHORIZATION")
        ip = env.get("REMOTE_ADDR", "unknown")
        if trust_local_proxy and ip in ("127.0.0.1", "::1"):
            # Nginx must overwrite—not append—the forwarded address.
            ip = env.get("HTTP_X_REAL_IP", ip)[:64]
        status = 200
        try:
            if method == "GET" and path == "/healthz":
                result = {"status": "ok"}
            elif method == "POST" and path in ("/v1/auth/code", "/v1/auth/verify"):
                if env.get("CONTENT_TYPE", "").split(";")[0] != "application/json":
                    raise ApiError(415, "json_required")
                try:
                    size = int(env.get("CONTENT_LENGTH") or "0")
                    if not 1 <= size <= 4096:
                        raise ApiError(413, "invalid_body_size")
                    body = json.loads(env["wsgi.input"].read(size))
                    if not isinstance(body, dict):
                        raise ValueError()
                except (ValueError, UnicodeError):
                    raise ApiError(400, "invalid_json") from None
                if path.endswith("/code"):
                    result = service.request_code(body.get("email"), ip)
                else:
                    result = service.verify(body.get("email"), body.get("code"), ip)
            elif method == "POST" and path == "/v1/auth/logout":
                result = service.logout(auth)
            elif method == "POST" and path == "/v1/account/provision":
                result = service.provision(service.authenticate(auth))
            elif method == "GET" and path == "/v1/account":
                result = service.account_status(service.authenticate(auth))
                result["payments_enabled"] = payment_runtime is not None
            elif method == "GET" and path == "/v1/account/snapshot":
                result = service.snapshot(service.authenticate(auth))
                result["summary"]["payments_enabled"] = payment_runtime is not None
            elif method == "GET" and path == "/v1/account/configs":
                result = service.configs(service.authenticate(auth))
            elif payment_runtime is not None and method == "POST" and path == "/v1/payments/invoices":
                account = service.authenticate(auth)
                if env.get("CONTENT_TYPE", "").split(";")[0] != "application/json":
                    raise ApiError(415, "json_required")
                try:
                    size = int(env.get("CONTENT_LENGTH") or "0")
                    if not 1 <= size <= 1024:
                        raise ApiError(413, "invalid_body_size")
                    body = json.loads(env["wsgi.input"].read(size))
                    if not isinstance(body, dict) or set(body) != {"plan_gib", "asset"}:
                        raise ValueError()
                except (ValueError, UnicodeError):
                    raise ApiError(400, "invalid_json") from None
                now = int(service.clock())
                # Limit all requests by IP, but only new invoice attempts consume
                # the account's creation budget. Reopening an invoice needs no quote.
                with service.store.transaction() as db:
                    allowed = service.rate(db, "invoice:ip:" + ip, now, 10, 3600)
                if not allowed:
                    raise ApiError(429, "try_later")
                try:
                    result = payment_runtime.existing_invoice(account, body)
                    if result is None:
                        with service.store.transaction() as db:
                            allowed = service.rate(db, "invoice:account:" + account["id"], now, 3, 3600)
                        if not allowed:
                            raise ApiError(429, "try_later")
                        result = payment_runtime.create_invoice(account, body)
                except OpenInvoiceError as exc:
                    status, result = 409, {"error": "invoice_already_open",
                                            "invoice": payment_runtime.public_invoice(exc.invoice)}
                except ProviderError:
                    raise ApiError(503, "quote_unavailable") from None
                except PaymentError:
                    raise ApiError(400, "invalid_invoice_request") from None
            elif payment_runtime is not None and method == "GET" and path.startswith("/v1/payments/invoices/"):
                account = service.authenticate(auth)
                invoice_id = path.rsplit("/", 1)[-1]
                result = payment_runtime.invoice_status(account, invoice_id)
                if result is None:
                    raise ApiError(404, "not_found")
            else:
                raise ApiError(404, "not_found")
        except ApiError as exc:
            status, result = exc.status, {"error": exc.code}
        except PanelError:
            status, result = 503, {"error": "panel_unavailable"}
        except Exception:
            # Never log or reflect bearer tokens, OTPs, raw configs or panel errors.
            status, result = 500, {"error": "internal_error"}
        raw = json.dumps(result, separators=(",", ":")).encode()
        start_response(f"{status} {HTTPStatus(status).phrase}", [
            ("Content-Type", "application/json; charset=utf-8"),
            ("Content-Length", str(len(raw))), ("Cache-Control", "no-store"),
            ("X-Content-Type-Options", "nosniff"),
        ])
        return [raw]
    return app


def create_from_env():
    mailer = SmtpMailer(os.environ["SMTP_HOST"], int(os.environ.get("SMTP_PORT", "587")),
                        os.environ["SMTP_USERNAME"], os.environ["SMTP_PASSWORD"],
                        os.environ["SMTP_FROM"], os.environ.get("SMTP_TLS", "starttls"))
    panel = Panel(os.environ["PANEL_BASE_URL"], os.environ["PANEL_API_TOKEN"])
    configured_allowlist = [e.strip() for e in os.environ.get("ACCOUNT_TEST_EMAILS", "").split(",")
                            if e.strip()]
    public_registration = os.environ.get("PUBLIC_REGISTRATION", "false").lower() == "true"
    service = Service(Store(os.environ["DB_PATH"]), panel, mailer, os.environ["AUTH_SECRET"],
                      [int(x.strip()) for x in os.environ["INBOUND_IDS"].split(",")],
                      int(os.environ.get("FREE_GIB", "5")),
                      allowed_emails=configured_allowlist or None,
                      public_registration=public_registration)
    from payment_runtime import create_payment_runtime
    payment_runtime = create_payment_runtime(service)
    application = create_app(service, trust_local_proxy=True, payment_runtime=payment_runtime)
    application.payment_runtime = payment_runtime
    return application
