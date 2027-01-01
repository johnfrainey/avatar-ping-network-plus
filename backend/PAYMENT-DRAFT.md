# Payment ledger: offline draft only

**Do not deploy or accept payments from users.** The account API still has no
payment endpoints and reports payments disabled. The module is not imported by
the application and never modifies panel or account grants. Existing users,
configuration links and the public release remain unchanged. All tests use
synthetic wallet addresses, exchange rates and transactions.

## Intended product contract

- Existing 10 GiB trial remains a single account-wide allowance across inbounds.
- Proposed top-ups: USD 1 for 50 GiB; USD 2 for 100 GiB.
- Native TRX on TRON and native DOGE on Dogecoin (not wrapped tokens or USDT).
- Top up the same account and client identity rather than creating a new client.
- Never disclose private panel credentials or request a wallet seed/private key.
- Actual public receiving addresses are deliberately not in this draft.

USD pricing, receiving-address allocation and confirmation policy must be
approved before implementation of real payment adapters.

## What the prototype checks

The ledger records an account-bound quote in integer atomic units (TRX: 10^6,
DOGE: 10^8), a short validity window, a unique receiving reference and a durable
observation identity. For the proposed dedicated shared-address pilot, that
reference is the asset, destination and exact amount. The amount is rounded up,
with a maximum 0.5% total deviation from the quote. Expired references are never
reassigned. Each provisioned account can have at most one live awaiting invoice;
a duplicate request for that invoice returns its existing reference.

The observer requires normalized native transfers from a **future trusted
server-side adapter**, not data submitted by the paying user. It checks the chain
asset, network-specific address checksum, amount, time window and output/contract
index. Only finalized evidence is processed; the test policy also requires six
DOGE confirmations. These are pilot assumptions, not assurances of finality.
A matching transfer and its single credit intent are committed atomically.
Replayed observations are idempotent. A late, conflicting, duplicate or unmatched
payment never creates another intent. Unmatched observations need a separately
authenticated operator review workflow, with clear customer support and refund
policy before launch.

**Shared-address exact amounts do not prove payer identity.** A mistaken amount
could match a different user's invoice, withdrawals from exchanges may round
amounts, and independently made transfers could collide. A public transaction
ID is never proof of ownership. Prefer unique per-invoice receiving addresses
from a reviewed watch-only or payment-provider setup; no spending key should
exist on the API server. If a dedicated shared-address pilot is chosen, disclose
these limitations, ensure no personal or unrelated transfers go to the addresses,
and test payment resolution/late/refund cases. Do not treat this prototype as a
production implementation.

## Required next stages

1. Decide allocation method and configure business-only receive addresses
   securely server-side. Select a reliable read-only chain data source and a
   server-side price provider. Validate native chain, recipient, amount in base
   units, success, canonical inclusion and confirmation depth independently;
   support downtime, pagination, finality delays, reorgs and reconciliation.
   TRON official reference: https://developers.tron.network/docs/exchangewallet-integrate-with-the-tron-network
   Dogecoin Core official repository: https://github.com/dogecoin/dogecoin
2. Review exact 3x-ui v3.13.5 absolute/additive quota semantics. Implement a durable
   per-account credit journal: capture original quota and exact target, serialize
   panel changes, preserve UUID/subId/inbounds/counters, verify target after
   application, and update local grant only once. A timeout is not proof of failure.
   Never blindly repeat an additive increase after an ambiguous response. Do not
   reactivate manually suspended clients. Require manual reconciliation if panel
   state is uncertain. Test interruptions at every step, including quota exhaustion
   and multiple different paid invoices.
3. Add authenticated, rate-limited invoice creation/status API, private worker,
   monitoring, backups, no-cache rules and customer-visible states. No public
   user endpoint may mark a payment verified or specify a destination or rate.
   Verify CDN TLS and trusted client IP extraction before opening registration.
4. Add the payment UI only once the backend is ready; show native asset/network,
   exact amount, expiry, fees and confirmation status with copy/QR, no misleading
   success message. Test end-to-end with controlled test accounts and payment
   fixtures; real transfers only with the owner's express approval. Verify both
   chains, retries, accidental wrong amount and same-account shared quota changes.
   Review applicable merchant, privacy, compliance and support responsibilities.
   Release only after the owner confirms both payment paths.

## Local checks

From the backend directory:

    python -m unittest discover -s tests -v

The ledger test suite does not contact a blockchain, a payment provider, a
wallet, or 3x-ui.
