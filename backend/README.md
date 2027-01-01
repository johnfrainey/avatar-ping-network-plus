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
  backed by panel counters. Initial grant is 10 x 1024^3 bytes (10 GiB).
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

## Payment phase (not implemented)
Before exposing wallet addresses or accepting payments: implement durable
user-bound invoices, exchange-rate expiry, exact integer base units, verified
chain transaction recipient/amount/network/confirmations, one-time transaction
claims, and idempotent panel quota updates with durable reconciliation. Test
both coins on non-production fixtures and a controlled real end-to-end flow.
Never store the receiving wallets' seed phrases or private keys in the API or
app. A static receiving address alone cannot establish which account paid.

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
