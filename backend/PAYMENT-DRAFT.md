# Payment backend: closed draft only

**Do not deploy or accept payments from users yet.** The branch now contains an
opt-in authenticated invoice/status API and a singleton worker/systemd template.
Both payment flags remain false in the environment template. No live provider
credentials, production addresses, worker activation, Android payment UI or
release change is included. Tests use synthetic wallet addresses, exchange rates,
blockchain results and a simulated panel.

## Approved product contract

- Existing 10 GiB trial remains a single account-wide allowance across inbounds.
- Fixed USD tariffs: USD 1 for 50 GiB; USD 2 for 100 GiB. Native coin quantity
  derives from a fresh USD quote at invoice creation.
- Native TRX on TRON and DOGE on Dogecoin (not wrapped tokens or USDT).
- The owner confirms receiving addresses are dedicated to project income.
  Actual public receiving addresses are deliberately not in source or APK.
- Top up the same account and client identity, no new subscription.
- Never disclose private panel credentials or request a wallet seed/private key.

## Implemented in draft

1. **Invoice ledger.** Native units (TRX: 10^6, DOGE: 10^8), server quote,
   15-minute window, one open invoice per account, address checksum, immutable
   unique amount, one credit intent per verified transfer. Because the pilot
   has two static addresses, the reference is the asset, destination and exact
   amount. Amount is rounded up; a maximum 0.5% difference from the quoted USD
   equivalent is reserved for disambiguation, explicitly a pilot assumption
   requiring operator approval before real use. Network fees are separate.
   Expired references are never reused.
2. **Read-only pricing and chain adapters.** CoinGecko Demo official price-by-ID
   endpoint, server-only API key, verified freshness. TronGrid mainnet
   `walletsolidity` transaction and receipt with direct native TransferContract
   validation, exact destination and execution results. BlockCypher DOGE
   mainnet detailed transaction lookup, exact P2PKH script, output index, at
   least six confirmations, rejection of known double spends and self-change.
   These adapters trust the providers; they do not independently validate
   consensus. They have not been live contract-tested. The confirmation and
   expiry policies are pilot assumptions, not guarantees.
3. **Bounded history watcher.** Polls by receiving address and matches only
   pending invoices of exactly one allowed test email. TRON paginates a bounded
   window. DOGE deliberately rejects partial/large history rather than silently
   ignoring transactions. Both verify transaction details before recording an
   intent. Seven-day retry lookback; manual catch-up needed after long delays.
   The new singleton worker polls this coordinator only when explicitly enabled.
   Out-of-window or unmatched payments never create intents.
4. **Durable quota reconciler.** 3x-ui v3.13.5 controller defines
   `POST /panel/api/clients/bulkAdjust` with `emails` and `addBytes`, an additive
   adjustment. Issue exactly one request, only after recording the original
   quota, counters and target in SQLite. Acquire single-host exclusive lock;
   read back client UUID/subId, attached inbounds, both totals and nondecreasing
   counters. An ambiguous response is reconciled only by read-back, never
   automatically retried. Pending review blocks other credits for that account.
   Do not overwrite its initial free grant or reset counters. Panel handles
   depletion auto-reactivation; the helper never issues an explicit enable or
   expiry update. An unexpectedly enabled formerly disabled nondepleted user
   is flagged. Concurrent manual panel edits/attachments are forbidden during
   the controlled payment trial. Actual panel reactivation and lost-response
   semantics still require a live authorized test.

**Shared-address exact amounts do not prove payer identity.** A mistaken amount
could match another user's invoice; exchange withdrawal rounding, third-party
payments and wallet change can collide. A transaction ID is public and never
proof of ownership. Never use personal transfers or outgoing wallet transactions
during the closed pilot. Prefer unique per-invoice addresses from a reviewed
watch-only/payment-provider setup before a multi-user rollout. A single receiving
address does not give the service access to spending. A late, underpaid,
overpaid or ambiguous payment requires an authenticated operator review and
support/refund process. Do not accept production funds with this draft.

## Required before enabling the closed pilot

- Obtain server-side CoinGecko Demo and TronGrid API keys, check their quotas and
  access on the Ubuntu server; do not send API keys over chat, expose them in
  source, Android, or URLs, or share wallet secrets. Configure dedicated public
  addresses only in the server's protected environment.
- Review the authenticated, rate-limited invoice/status API and exact status
  semantics. No API may let a user supply price, destination, confirmation,
  verified flag or direct quota edit.
- Install and review the private singleton worker service and environment
  permissions. Add monitoring, reconciliation and backup procedures and
  controlled tests using actual providers. Test both assets, stale prices,
  missing/late/incorrect transfers and panel timeout/identity anomalies. Verify
  no CDN cache and trusted client IP extraction.
- Implement Android purchase UI only after the authenticated contract works:
  exact native asset/network and amount, fee notice, expiry, copy/QR and
  confirmation/credit status.
- Real controlled transfers only with explicit owner approval; never ask for
  wallet private key or seed. Before production, review unique invoice identity,
  scalable full history, confirmation/reorg monitoring, provider resilience,
  privacy, refund/support processes, and merchant obligations. No public release
  until testing and owner approval.

## Reference contracts reviewed

- https://docs.coingecko.com/reference/simple-price
- https://docs.coingecko.com/demo/reference/authentication
- https://developers.tron.network/reference/gettransactionbyid
- https://developers.tron.network/reference/gettransactioninfobyid-1
- https://developers.tron.network/reference/get-transaction-info-by-account-address
- https://github.com/blockcypher/docs/blob/master/source/includes/_tx.md
- https://www.blockcypher.com/dev/
- https://github.com/MHSanaei/3x-ui/blob/v3.13.5/internal/web/controller/client.go

## Local checks

From the backend directory:

    python -m unittest discover -s tests -v

No test contacts a blockchain, a provider, a real wallet or 3x-ui.
