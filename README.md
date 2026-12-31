# Avatar Ping Free VPN

A free, native Android VPN subscription client built with Kotlin, Jetpack Compose and Material 3. The interface supports Persian (RTL) and English.

## Features

- Xray and sing-box engines, selectable in Settings
- VMess, VLESS, Trojan and Shadowsocks subscriptions
- Remote source synchronization, local sources and offline caching
- Country grouping, search, sorting and concurrent TCP ping
- Android VPN permission, foreground service and protected outbound sockets
- No ads or analytics

TCP ping measures a TCP connection to the server. A successful ping does not establish that the VPN configuration works.

## Sources

The owner can host an HTTPS manifest with this format

```json
{"version":1,"sources":[{"name":"Main","url":"https://example.com/sub.txt","enabled":true}]}
```

A direct HTTPS subscription returning plain text or Base64 is also supported as a single source. On refresh, removed or disabled remote sources are removed locally. Failed fetches preserve the last successful cache. User-added sources remain independent.

Set the owner endpoint using the `VPN_SOURCES_URL` GitHub Actions secret. An empty value leaves remote synchronization disabled. Keep private upstream subscriptions in a backend secret store. A URL embedded in an APK can be extracted even when hidden from the interface and source repository. Server credentials delivered to a client can also be extracted. For stronger access control, use an authenticated backend with revocable per-user access and rotate exposed credentials.

## Build

Requirements are JDK 21, Android SDK 37, NDK 28.0.13004108 and Go 1.27.0. Set `ANDROID_NDK_HOME`, then run

```bash
bash scripts/build-bridge.sh
bash scripts/build-hev.sh
bash scripts/verify-native.sh
bash gradlew testDebugUnitTest assembleDebug
```

The bridge builds Xray and sing-box into one Android library. The TUN-to-SOCKS bridge is used by Xray. Native binaries are generated during the build and are not committed. See the pinned versions in `native/bridge/go.mod` and the build scripts.

## Signed releases

The GitHub Actions workflow builds a preview on branch pushes. A tag named `v*` builds, tests, signs and publishes the release APK together with corresponding source. Configure these repository Actions secrets before creating a release tag

- `ANDROID_KEYSTORE_BASE64` for the base64-encoded signing keystore
- `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_PASSWORD` for the keystore and key
- `ANDROID_KEY_ALIAS` for the signing alias, defaulting to `upload`
- `VPN_SOURCES_URL` for the HTTPS source endpoint

Encode the **original** signing keystore on your own machine; do not create a replacement signing key for an existing app. For example, in PowerShell on Windows:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path "path-to-existing.jks").Path)) | Set-Clipboard
```

Paste the result directly into the repository's `ANDROID_KEYSTORE_BASE64` Actions secret (Settings → Secrets and variables → Actions), then clear the clipboard. On Linux, use `base64 -w0 path-to-existing.jks` and copy its output securely. Do not paste raw binary, a filename, a shell command, or quoted Base64. Keep the other signing secrets unchanged unless you know they are incorrect.

Tagged builds now check the existing keystore and private key before native compilation, accept ordinary line wrapping / CRLF in Base64, and verify the final APK signature before publishing. If the preflight fails, correct the named secret in GitHub and retry. Never distribute the preview APK as a signed release. If a failed tag predates the workflow fix, create a new release tag on the reviewed fixed commit rather than moving the old tag.

Run the preflight regression test locally with JDK 21 and GNU coreutils (Linux or WSL):

```bash
bash scripts/test-release-keystore.sh
```

Before publishing, install the preview on a physical Android device (using dedicated non-production test VPN credentials), verify connecting and disconnecting with both Xray and sing-box, check connectivity and DNS while connected, exercise Wi-Fi/mobile transitions, test invalid configs and denied VPN permission, and ensure the VPN notification disappears after disconnect. Confirm the release signing certificate matches the previous publicly distributed APK, if any.

Never commit a keystore, password or subscription URL. Android updates require the same application ID and signing certificate as the installed app, with a higher version code. A Play upload key may differ from the app signing key used on devices.

## Privacy and limitations

The UI does not display stored source URLs or server addresses. The app needs the server configuration to connect, so a technically skilled user can inspect traffic or app storage. Local configuration data is stored in the app's private database and Android backup is disabled. Avoid sharing private links publicly.

Supported transport options include TCP, WebSocket, gRPC and HTTP upgrade, with TLS and Reality where supported by the selected core. Unsupported options fail startup. Test connections on physical devices before broad distribution.

## License

Avatar Ping Free VPN is distributed under GPL-3.0-or-later. See `LICENSE`. Third-party components retain their respective licenses. Xray uses MPL-2.0, sing-box uses GPL-3.0-or-later, and hev-socks5-tunnel and its submodules have their own license files. The release workflow attaches corresponding source and build scripts.
