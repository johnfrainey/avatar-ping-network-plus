"""Singleton background worker for an explicitly enabled closed payment preview."""
import fcntl
import os
import sys
import time

from app import create_from_env


def main():
    application = create_from_env()
    runtime = getattr(application, "payment_runtime", None)
    if runtime is None:
        raise SystemExit("payment runtime is disabled or incompletely configured")
    if not runtime.credit_enabled:
        raise SystemExit("automatic quota credit is disabled; refusing to start payment worker")
    lock_path = os.environ.get("PAYMENT_WORKER_LOCK", "/var/lib/avatar-ping/payment-worker.lock")
    flags = os.O_CREAT | os.O_RDWR | getattr(os, "O_NOFOLLOW", 0)
    fd = os.open(lock_path, flags, 0o600)
    try:
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise SystemExit("another payment worker already holds the lock") from None
        interval = int(os.environ.get("PAYMENT_POLL_SECONDS", "20"))
        if not 10 <= interval <= 300:
            raise SystemExit("PAYMENT_POLL_SECONDS must be 10..300")
        while True:
            try:
                runtime.poll_once()
            except Exception:
                # Never print provider URLs, API keys, wallet data or panel responses.
                print("payment poll failed; durable records retained for reconciliation", file=sys.stderr, flush=True)
            time.sleep(interval)
    finally:
        os.close(fd)


if __name__ == "__main__":
    main()
