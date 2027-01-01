# Managed account preview
This is a draft, not a production release. Requires the backend from PR #6 deployed at
`https://api.avatar-ping.com` with a valid public TLS certificate. No panel token,
SMTP password, shared subscription URL, receiving address or wallet key belongs in the APK.

The Android build enables the feature only with `AVATAR_ACCOUNT_MODE=true`; on the
feature PR CI uses this mode, and its debug APK has a separate application ID suffix
`.accountpreview`. Install alongside the stable release rather than replacing it.
The Account tab provides email OTP, automatic provisioning, quota refresh and logout.
It uses real server byte counts, displayed in binary GB (GiB). Manual QR/local
sources are separate and retained; the legacy shared remote sources aren't used in account mode.
A local account logout stops the active VPN, clears managed configs and invalidates the stored session;
remote revocation is attempted separately and failure is reported.

## Before release (operator and phone)
- Check the backend health endpoint over valid HTTPS, without insecure TLS overrides.
- Sign in with a test email; verify 10 GiB and one managed configuration.
- Connect and transfer test data; refresh quota and check actual counters in 3x-ui.
- Disconnect VPN before retrying an account request if its route is no longer working.
- Reinstall/relogin with the same email, verify no new quota and same panel client.
- Check logout, invalid code, expired session, server unavailable and exhausted quota.
- Confirm unrelated local QR/imported sources remain available and no shared manifest exists in the preview.
- Confirm transport and shared quota across all selected inbounds before enabling additional inbounds.
- Keep payment disabled until independently verified chain-based invoice and idempotent
  quota-credit workflow has passed end-to-end tests.

Do not publish a production tag until these checks are complete.
