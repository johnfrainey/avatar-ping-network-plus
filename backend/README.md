# Avatar Ping — account backend (phase 1, test only)

Lightweight Python 3.12 / SQLite WSGI API for the Android application. No panel
admin token is transmitted to the APK. Payments are **disabled**, no funds are
accepted, and no Android account UI is wired yet.

## Contract
All paths are relative to the intended HTTPS API origin
`https://api.avatar-ping.com`. The production hostname has not been provisioned
or verified by this code.

* `GET /healthz`: process liveness only (not a live panel or SMTP check).
* `POST /v1/auth/code`: JSON `{"email":"person@example.test"}`; delivers an
  expiring, one-use email code. Rate limited; no passwords sent to application.
* `POST /v1/auth/verify`: JSON `{"email":"person@example.test","code":"123456"}`;
  returns an opaque 30-day session token. Store securely on device, never log it.
* `POST /v1/auth/logout`: invalidates that session.
* `POST /v1/account/provision`: creates the logged-in account's single 3x-ui
  client attached to explicitly allowed inbounds. Idempotent; retry after a 503.
* `GET /v1/account`: current shared quota/used/remaining bytes after provisioning,
  backed by panel counters. New accounts receive 5 x 1024^3 bytes (5 GiB); existing account grants are immutable.
  The initial grant is immutable per account; changing FREE_GIB affects only
  newly verified accounts.
* `GET /v1/account/configs`: returns only authenticated user's VLESS URLs.
  No shared bootstrap subscription is returned. Disabled/depleted clients
  receive no configs.
* Account routes require `Authorization: Bearer <access_token>`.
* Payment endpoints deliberately do not exist. `payments_enabled: false`.

The adapter follows the [v3.13.5 panel API reference](https://github.com/MHSanaei/3x-ui/blob/v3.13.5/docs/content/docs/en/reference/api/clients.mdx),
not legacy per-inbound addClient calls. It uses synthetic panel identifiers,
stable UUID and subId, creates a single shared client record, reconciles partial
creation, refuses mismatched identities and never resets an existing quota on
login or retry. Real panel configuration and quota enforcement remain untested.
Inbounds must be VLESS. Ensure the panel advertises the correct public server
hostnames and transport parameters; locally generated links with loopback hosts
must not be used in the Android app.

## Closed Android preview

Deployed instances accept account requests only for the comma-separated
`ACCOUNT_TEST_EMAILS` in the private server environment file (empty or omitted
means all logins are denied). Both OTP issuance and verification are restricted;
existing sessions of removed addresses cannot access account routes. Use the
same verified email as the earlier panel test to retain its existing quota.
No public-registration switch is provided in this preview.

Set the allowlist before enabling the HTTPS `/v1/` proxy. First test a valid
but unlisted address (for example `outsider@example.invalid`) locally and
expect HTTP 403 with `registration_closed`, without email delivery. Verify
the allowed account on the phone. Do not place test emails in GitHub.

## Local tests — no network credentials or real email
```
cd backend
python3 -m unittest discover -s tests -v
```
Fixture tests exercise real HTTP wire shapes and simulated account provisioning,
not a live 3x-ui or Android phone. SMTP transport and HTTPS deployment must still
be tested. Email verification limits repeat signup but cannot prove a unique
person; aliases, disposable mailboxes and many accounts remain abuse risks.

## Ubuntu 24.04 staged deployment
1. Check existing reverse proxy/listeners first (`sudo ss -ltnp`). Back up the
   panel and database before creating a dedicated test inbound. Never bind over
   existing panel/subscription ports, and do not expose the panel-facing API.
2. Create an unprivileged `avatar-ping` service account and install Python 3.12
   and the distribution Gunicorn package. Place the backend under
   `/opt/avatar-ping/backend` with read-only code ownership. Check that
   `/usr/bin/gunicorn` is installed (adjust the unit if different).
3. Copy the environment template to `/etc/avatar-ping/backend.env`, root-owned
   mode 0600. Generate AUTH_SECRET with `openssl rand -hex 32`, configure private
   panel URL and a newly issued API token, approved test inbound ID(s), and TLS
   SMTP credentials. Do not commit any of these or send them in chat.
4. Review the systemd unit; port 8765 must be free and must stay loopback-only.
   The one-worker setting is important; multiple workers would need
   cross-process provisioning coordination. The state directory is private and
   must be backed up consistently using SQLite's backup facility.
5. Configure the existing HTTPS reverse proxy with a dedicated vhost for
   `api.avatar-ping.com`. The example is not a drop-in if TLS/443 already
   belongs to the panel: use its existing proxy or plan a separate listener.
   Use a valid certificate and overwrite X-Real-IP, never trust a
   client-supplied forwarding header. Validate syntax before reload. Do not
   expose the loopback Gunicorn port or activate public registration yet.
6. In a restricted test environment, confirm SMTP code delivery, reject wrong
   code, create a single test account, confirm the panel quota & UUID, test two
   inbounds with shared traffic and read-back once the test client has used
   data. Re-login and verify that no additional free quota appears. Test disabled
   and depleted clients, and panel/SMTP outages. Do not test with a production
   customer or delete existing users.
7. Review privacy/abuse controls, SMTP delivery, backups, service recovery and
   quota semantics before opening registration. Integrate Android only after
   this contract passes on the real server.

## Payment phase — closed preview only

The branch `feature/payment-api-preview` adds an opt-in invoice facade and a
singleton polling worker, but production payments remain disabled. Invoice
preview and automatic quota credit are now separate controls:
`PAYMENTS_ENABLED=true` constructs the restricted invoice API and advertises
`payments_enabled: true`; `PAYMENT_CREDIT_ENABLED=true` separately enables
the chain watcher and 3x-ui quota reconciler. The latter must remain false
until provider preflight and controlled 3x-ui reconciliation are complete.

**Invoice-only mode is for closed UI/API testing, not for accepting funds.**
With `PAYMENTS_ENABLED=true` and `PAYMENT_CREDIT_ENABLED=false`, a single
allowlisted test account can create and inspect invoices, but no worker will
monitor transfers or credit quota. Do not send cryptocurrency to these test
invoices. The worker refuses to start unless credit is explicitly enabled.

When explicitly enabled, the preview requires exactly one matching email in
`ACCOUNT_TEST_EMAILS` and `PAYMENT_PREVIEW_EMAIL`, both native mainnet receiving
addresses, a CoinGecko Demo key, and a TronGrid key. The Dogecoin adapter uses
BlockCypher's public read API. The app accepts only `plan_gib` and `asset`;
price, destination, chain evidence and quota are server-derived.

Before enabling either payment flag, copy the provider keys and the two receiving
addresses into the root-owned server environment file (GitHub Actions Secrets do
not automatically reach the VPS). Run `python3 payment_preflight.py` from the
backend directory as the service account with that environment loaded. This is
read-only: it checks address formats, fresh CoinGecko quotes and provider history
API reachability; it does not test a real transfer or panel quota adjustment.

* `POST /v1/payments/invoices` with `{\"plan_gib\":50,\"asset\":\"TRX\"}`
  or plan 100 / asset `DOGE`; requires the account session and is rate-limited.
* `GET /v1/payments/invoices/<invoice_id>` returns only that account's invoice
  status (`awaiting`, `verified`, `credited`, `review` or `expired`).
* `GET /v1/account` advertises `payments_enabled` only when the preview runtime
  is fully configured.

Install `deploy/avatar-ping-payments.service` only after reviewing its user,
paths, environment file, filesystem permissions and systemd sandbox. The
worker polls chain providers and invokes the additive quota reconciler; it
must remain stopped while `PAYMENT_CREDIT_ENABLED=false`. Never run more than
one worker. The lock file prevents concurrent local instances.

**Static-address attribution is not production-safe.** Exact amounts can
collide with exchange withdrawals, late or mistaken transfers need operator
review, and provider history/confirmation limits are finite. The adapters
trust third-party APIs rather than independently validating consensus. The
3x-ui `bulkAdjust` timeout and depletion/reactivation behavior require a
controlled test account. Do not accept public funds, enable broad registration,
or publish a payment APK until unique per-invoice attribution, provider
resilience/reorg handling, refunds/support, and real panel behavior have been
reviewed and tested.

Never store a wallet seed phrase or private key. Keep receiving addresses and
provider keys in the root-owned server environment file; never place them in
source control, GitHub Actions logs, or the Android APK.

## Operator-only multi-inbound expansion (closed preview)

The backend stores the approved inbounds for each existing account. Editing
`INBOUND_IDS` affects new accounts, not existing ones. Do not manually change
an existing client's attachments in the panel without reconciling the backend.

`manage_inbounds.py --email <approved-test-email> --add-id <id>` is a plan-only
operator command using the existing private systemd environment. Use
`--add-ids 2,3,4` to plan an explicitly approved batch; all targets are
checked before any panel mutation. It verifies
the account, current attachments, active VLESS target, identity, quota, counters
and available configuration links. It prints only IDs and aggregate quota/counts.

To apply, disconnect the test VPN, arrange a maintenance window (3x-ui may
reload Xray and briefly affect existing connections), and stop only the
`avatar-ping` account backend, not the panel or Xray. Run the same command
with `--apply` as the backend service user, using systemd-run and the existing
EnvironmentFile. Apply writes a private SQLite backup and a durable migration
journal before asking the panel to attach exactly the missing approved inbounds in one request.
It never creates a client, resets traffic, changes identity or writes quota.
Only after panel read-back, unchanged quota, nondecreasing counters and
sufficient VLESS links (maximum 100 in the preview) does it update the stored inbound list. If partially
applied, retry the same plan; do not reset the account or create another client.
Restart the account backend after a successful apply. No public endpoint exposes
the operation or the subscription URL. Validate real traffic on both inbounds
in the phone app before extending to additional inbounds.
