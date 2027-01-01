"""Operator-only single or batched attachment for a closed preview account.

Never exposes an HTTP admin endpoint, resets traffic, creates clients, or changes quota.
Run with the private systemd environment as the avatar-ping service user.
Default is plan-only. Stop the account backend (not Xray/3x-ui) for --apply.
"""
import argparse
import fcntl
import json
import os
import sqlite3
import subprocess
import sys
import time
from pathlib import Path
from contextlib import closing

from app import GIB, Service, Store, email_address, number
from panel import Panel, PanelError


class ExpansionError(Exception):
    pass


def read_account(service, email):
    normalized = email_address(email)
    if service.allowed_emails is None or normalized not in service.allowed_emails:
        raise ExpansionError("only an explicitly allowlisted test email may be expanded")
    with service.store.connect() as db:
        row = db.execute("SELECT * FROM accounts WHERE email=?", (normalized,)).fetchone()
    if row is None or not row["provisioned"]:
        raise ExpansionError("existing provisioned account required")
    return dict(row)


def parse_ids(raw):
    values = json.loads(raw)
    if not isinstance(values, list) or not values or any(type(i) is not int or i <= 0 for i in values):
        raise ExpansionError("invalid stored inbound IDs")
    return set(values)


def journal_for(store, account_id):
    with store.connect() as db:
        if db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='inbound_expansion'").fetchone() is None:
            return None
        row = db.execute("SELECT * FROM inbound_expansion WHERE account_id=?", (account_id,)).fetchone()
    return dict(row) if row else None


def snapshot(service, account):
    client, actual = service.validate_identity(account, service.panel.lookup(account["panel_email"]))
    traffic = service.panel.traffic(account["panel_email"])
    if not isinstance(traffic, dict) or traffic.get("email") != account["panel_email"]:
        raise ExpansionError("unexpected traffic identity")
    quota, up, down = number(client.get("totalGB")), number(traffic.get("up")), number(traffic.get("down"))
    if number(traffic.get("total")) != quota:
        raise ExpansionError("panel quota and traffic disagree")
    if client.get("enable") is not True or traffic.get("enable") is not True or up + down >= quota:
        raise ExpansionError("account must be active with remaining traffic")
    return actual, quota, up, down


def report(state, old_ids, target_ids, actual, quota, up, down, links):
    return {
        "status": state, "previous_inbounds": sorted(old_ids), "target_inbounds": sorted(target_ids),
        "panel_inbounds": sorted(actual), "quota_gib": round(quota / GIB, 3),
        "used_gib": round((up + down) / GIB, 3), "remaining_gib": round((quota - up - down) / GIB, 3),
        "configurations": links,
    }


def backup_database(store):
    target = Path(store.path).with_name(Path(store.path).name + f".before-inbound-{time.time_ns()}.bak")
    fd = os.open(target, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    os.close(fd)
    with store.connect() as source, closing(sqlite3.connect(target)) as destination:
        source.backup(destination)
    return target


def expand(service, email, inbound_id, apply=False):
    requested = [inbound_id] if type(inbound_id) is int else inbound_id
    if (not isinstance(requested, (list, tuple, set)) or not requested
            or any(type(i) is not int or i <= 0 for i in requested)):
        raise ExpansionError("inbound IDs must be positive integers")
    account = read_account(service, email)
    old_ids = parse_ids(account["inbound_ids"])
    target_ids = old_ids | set(requested)
    additions = target_ids - old_ids
    # The current Android account API limits returned configurations to 100.
    if len(target_ids) > 100:
        raise ExpansionError("preview allows at most 100 inbounds")
    pending = journal_for(service.store, account["id"])
    actual, quota, up, down = snapshot(service, account)
    links = len(service.panel.links(account))
    if pending is None:
        if actual != old_ids:
            raise ExpansionError("unexpected panel attachments; no mutation performed")
        if not additions:
            if not len(old_ids) <= links <= 100:
                raise ExpansionError("invalid configuration count")
            return report("already_attached", old_ids, target_ids, actual, quota, up, down, links)
        if not len(old_ids) <= links <= 100:
            raise ExpansionError("existing configuration links are incomplete or exceed preview limit")
    else:
        # Resume journals created by either the single-ID or batch utility.
        pending_additions = (parse_ids(pending["new_ids"]) if pending.get("new_ids") else {pending["new_id"]})
        if parse_ids(pending["previous_ids"]) != old_ids or pending_additions != additions:
            raise ExpansionError("a different expansion is pending; do not start another")
        if not old_ids <= actual <= target_ids:
            raise ExpansionError("unexpected panel attachments during pending expansion")
        if quota != pending["quota"] or up < pending["up"] or down < pending["down"]:
            raise ExpansionError("quota or counter regression; pending record retained; inspect panel")

    for item in sorted(additions):
        inbound = service.panel.inbound(item)
        if inbound.get("protocol") != "vless" or inbound.get("enable") is not True:
            raise ExpansionError(f"target inbound {item} must be enabled and VLESS")
    if not apply:
        return report("pending_retry" if pending else "ready", old_ids, target_ids, actual, quota, up, down, links)

    if pending is None:
        backup_database(service.store)
        with service.store.transaction() as db:
            db.execute("""CREATE TABLE IF NOT EXISTS inbound_expansion (
                account_id TEXT PRIMARY KEY, previous_ids TEXT NOT NULL, new_id INTEGER NOT NULL,
                quota INTEGER NOT NULL, up INTEGER NOT NULL, down INTEGER NOT NULL, new_ids TEXT
            )""")
            # Earlier installations have the original single-ID table.
            if "new_ids" not in {row["name"] for row in db.execute("PRAGMA table_info(inbound_expansion)")}:
                db.execute("ALTER TABLE inbound_expansion ADD COLUMN new_ids TEXT")
            db.execute("""INSERT INTO inbound_expansion
                       (account_id,previous_ids,new_id,quota,up,down,new_ids) VALUES(?,?,?,?,?,?,?)""",
                       (account["id"], account["inbound_ids"], min(additions), quota, up, down,
                        json.dumps(sorted(additions))))
        pending = journal_for(service.store, account["id"])

    missing = target_ids - actual
    if missing:
        try:
            service.panel.attach(account["panel_email"], missing)
        except PanelError:
            # It might already have applied partially; inspect rather than blindly send again.
            pass
    after_ids, after_quota, after_up, after_down = snapshot(service, account)
    if after_ids != target_ids:
        raise ExpansionError("attachment not confirmed; journal retained, rerun plan")
    if after_quota != pending["quota"] or after_up < pending["up"] or after_down < pending["down"]:
        raise ExpansionError("quota or counter regression; journal retained; inspect panel")
    after_links = len(service.panel.links(account))
    if not len(target_ids) <= after_links <= 100:
        raise ExpansionError("configuration count incomplete or exceeds preview limit; journal retained")
    with service.store.transaction() as db:
        changed = db.execute("UPDATE accounts SET inbound_ids=? WHERE id=? AND inbound_ids=? AND provisioned=1",
                             (json.dumps(sorted(target_ids)), account["id"], account["inbound_ids"]))
        if changed.rowcount != 1:
            raise ExpansionError("stored account changed during expansion")
        db.execute("DELETE FROM inbound_expansion WHERE account_id=?", (account["id"],))
    return report("attached", old_ids, target_ids, after_ids, after_quota, after_up, after_down, after_links)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--email", required=True)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--add-id", type=int, help="one inbound ID")
    group.add_argument("--add-ids", help="comma-separated approved inbound IDs")
    parser.add_argument("--apply", action="store_true", help="perform the attachment; backend must be stopped")
    args = parser.parse_args()
    try:
        if args.apply:
            status = subprocess.run(["systemctl", "is-active", "avatar-ping"], capture_output=True,
                                    text=True, timeout=8, check=False).stdout.strip()
            if status != "inactive":
                raise ExpansionError("stop avatar-ping account backend before apply")
        path = os.environ["DB_PATH"]
        # Prevent concurrent operator executions; no public endpoint can invoke this utility.
        lock_path = str(Path(path).with_name("inbound-expansion.lock"))
        fd = os.open(lock_path, os.O_CREAT | os.O_RDWR, 0o600)
        with os.fdopen(fd, "w") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            service = Service(Store(path), Panel(os.environ["PANEL_BASE_URL"], os.environ["PANEL_API_TOKEN"]),
                              None, os.environ["AUTH_SECRET"],
                              [int(x.strip()) for x in os.environ["INBOUND_IDS"].split(",")],
                              int(os.environ.get("FREE_GIB", "10")),
                              allowed_emails=[e.strip() for e in os.environ.get("ACCOUNT_TEST_EMAILS", "").split(",")
                                              if e.strip()])
            try:
                ids = args.add_id if args.add_id is not None else [int(i.strip()) for i in args.add_ids.split(",")]
            except (AttributeError, ValueError):
                raise ExpansionError("enter a comma-separated list of positive inbound IDs") from None
            result = expand(service, args.email, ids, args.apply)
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0
    except ExpansionError as exc:
        print("STOP: " + str(exc), file=sys.stderr)
        return 1
    except Exception:
        # Never echo environment variables, credentials, panel response contents or raw URLs.
        print("STOP: panel, local configuration, or database verification failed; no automatic reset", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
