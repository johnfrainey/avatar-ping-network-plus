"""Closed single-test-account polling coordinator.

Not scheduled, exposed over HTTP, or enabled by the application. No user
supplied transaction ID is required for discovery. This bounded preview polls
only dedicated receiving addresses with outstanding invoices for the explicitly
allowlisted account. A production service needs extended catch-up, review,
reorg monitoring, and provider capacity controls.
"""
from payment_ledger import PaymentError, Transfer, validate_address
from payment_providers import ProviderError


class PreviewWatcher:
    def __init__(self, service, ledger, providers, destinations):
        if service.allowed_emails is None or len(service.allowed_emails) != 1:
            raise ValueError("payment preview requires exactly one allowlisted email")
        if set(providers) != {"TRX", "DOGE"} or set(destinations) != set(providers):
            raise ValueError("both native network adapters are required")
        for asset, address in destinations.items():
            validate_address(asset, address)
        self.service, self.ledger = service, ledger
        self.providers, self.destinations = providers, destinations

    def observe_once(self):
        """Discover and verify payments for the restricted account.

        Payments made inside the invoice window remain discoverable when network
        confirmation arrives later. Payments made outside the window are still
        recorded for operator review. Provider delays over seven days require a
        separate catch-up operation. Do not assume a successful poll proves a
        payment did not arrive.
        """
        now = int(self.ledger.clock())
        start = now - 7 * 86400
        with self.service.store.connect() as db:
            pending = [dict(r) for r in db.execute("""
                SELECT p.* FROM payment_invoices p JOIN accounts a ON a.id=p.account_id
                WHERE p.state='awaiting' AND p.created_at>=? AND a.email=?
                ORDER BY p.created_at
            """, (start, next(iter(self.service.allowed_emails))))]
        counts = {"verified": 0, "review": 0, "unavailable": []}
        for asset, provider in self.providers.items():
            address = self.destinations[asset]
            invoices = [p for p in pending if p["asset"] == asset and p["destination"] == address]
            if not invoices:
                continue
            # Include the whole invoice window, even if confirmation comes later.
            earliest = min(p["created_at"] for p in invoices)
            latest = min(now, max(p["expires_at"] for p in invoices))
            try:
                ids = provider.candidates(address, earliest, latest)
                if len(ids) > 100:
                    raise ProviderError("too many transactions for the closed preview")
                for txid in ids:
                    for transfer in provider.verify(txid, address):
                        if (not isinstance(transfer, Transfer) or transfer.asset != asset
                                or transfer.destination != address):
                            raise ProviderError("provider evidence scope mismatch")
                        # Restrict matching to the selected account and invoice set.
                        if not any(p["amount_units"] == transfer.amount_units and
                                   p["created_at"] <= transfer.included_at <= p["expires_at"]
                                   for p in invoices):
                            counts["review"] += 1
                            continue
                        state = self.ledger.observe(transfer)
                        if state == "verified":
                            counts["verified"] += 1
                        elif state.startswith("review"):
                            counts["review"] += 1
            except (ProviderError, PaymentError):
                counts["unavailable"].append(asset)
        return counts
