# Avatar Ping VPN

An Android subscription client for managing VLESS, VMess, Trojan and Shadowsocks servers. Built with Kotlin, Jetpack Compose, Room, DataStore and OkHttp. The interface supports Persian and English.

## Features

- Import HTTPS subscriptions in plain text or Base64 format.
- Manage local sources and optionally synchronize a remote source manifest.
- Measure server TCP connection latency and organize servers by location.
- Connect through Xray-core and a hev-socks5-tunnel TUN bridge when the native libraries are included in the APK.

## Build

The project uses JDK 21, the Gradle wrapper and Android SDK 37.0. JDK 21 is required for the API 36 Robolectric tests. A normal Android Studio build without the native libraries can run the interface and subscription tools, but cannot establish a VPN connection.

The **Android build** GitHub Actions workflow builds the native libraries, runs unit tests and produces a debug APK as a workflow artifact. Run it from the Actions tab or push a change to `main` or a `fix/` branch.

To build a VPN-enabled APK locally on Linux or macOS, install Go 1.24.6, Android SDK 37.0 and NDK 27.2.12479018. Set `ANDROID_HOME` and `ANDROID_NDK_HOME` to their installation directories, then run

```bash
bash scripts/build-xray-aar.sh
bash scripts/build-hevtun.sh
bash scripts/verify-native-libs.sh
bash gradlew testDebugUnitTest assembleDebug
```

The generated APK is in `app/build/outputs/apk/debug/`. Native libraries are generated locally and are excluded from Git. On Windows, use a Linux environment with the Android toolchain or the GitHub Actions workflow for the native build.

Release signing is optional. Provide the existing signing key through `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD` and optionally `KEY_ALIAS` before running `assembleRelease`. Without a key, the release APK is unsigned. Keep the key and passwords private. An update to an installed APK must use the same application ID and signing key.

## Remote sources

Set `Config.SOURCES_URL` in `app/src/main/java/com/example/Config.kt` to an HTTPS manifest URL. Leave it empty to use only sources added in the app. A manifest has this format

```json
{
  "version": 1,
  "sources": [
    { "name": "Main", "url": "https://example.com/subscription.txt", "enabled": true }
  ]
}
```

Remote sources are synchronized from the manifest. Local sources remain under the user's control. Failed or unrecognized subscription responses retain the previous cached servers. HTTPS redirects to HTTP are disabled.

## Privacy and troubleshooting

Subscription URLs and server configurations are stored in the app's Room database. Treat them as credentials. Android backup is disabled, and HTTP request logging is not enabled. Do not share configuration links or signing keys in public issues.

If the app reports that the VPN core is not installed, build the native libraries before building the APK. If a connection fails, check the server link, VPN permission and supported device architecture. A successful TCP ping only confirms that the server port is reachable.
