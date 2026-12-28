# Avatar Ping Free VPN

A native Android subscription client built with Kotlin, Jetpack Compose and Material 3. The dark interface defaults to Persian with right-to-left layout and also supports English.

## Current scope

The app manages V2Ray/Xray subscriptions and measures TCP connection latency. The VPN engine is deliberately a placeholder. The connection screen reports **VPN core not installed** and never claims a working tunnel. No native binaries are included.

## Remote sources

Set the single `Config.SOURCES_URL` constant in `app/src/main/java/com/example/Config.kt` to the HTTPS URL of a JSON manifest you host.

```json
{
  "version": 1,
  "sources": [
    { "name": "Main", "url": "https://example.com/sub.txt", "enabled": true }
  ]
}
```

The owner can change the hosted manifest to add, disable or remove sources without publishing another APK. On launch, when auto-update is enabled, and when the user presses Update, the app synchronizes the manifest and refreshes enabled subscriptions. Removed or disabled remote sources disappear. Local sources remain under the user's control.

An empty URL disables remote manifest fetching. Failed requests and unrecognized subscription responses retain the last successful cached servers and display an error. An explicitly empty manifest source list removes all remote sources.

## Subscriptions and screens

Subscriptions can be plain text or Base64, with one VMess, VLESS, Trojan or Shadowsocks link per line. Invalid entries are skipped and duplicate configurations are removed. Locations come from the remark's flag or country name when recognizable. Otherwise the location is Unknown.

Home shows the connection state and selected server. Servers can be searched, grouped and sorted by TCP ping. Sources supports local HTTPS links and refresh. Settings includes language and auto-update preferences.

TCP ping measures a TCP socket connection to the server. It does not verify VPN connectivity.

## Build

Use JDK 21, Android SDK 37.0 and the Gradle wrapper. Run

```bash
bash gradlew testDebugUnitTest assembleDebug
```

The debug APK is in `app/build/outputs/apk/debug/`. The **Android preview build** workflow also produces an APK artifact. Release signing requires your own keystore. Keep signing credentials private.

## VPN integration

`VpnCoreEngine` defines the start, stop and status boundary. `NotInstalledEngine` is the default. `AvatarPingVpnService` provides the Android VPN service and foreground notification, and does not establish a TUN interface while the core is absent.

To add a working tunnel in Android Studio later

1. Build or obtain a compatible AndroidLibXrayLite `libv2ray.aar` and a compatible tun2socks bridge for the device ABIs. Place the libraries in the app module and add their Gradle dependencies.
2. Implement `VpnCoreEngine` to translate the selected configuration into Xray JSON, start the core and forward the TUN descriptor through tun2socks. Protect outbound sockets with `VpnService.protect` to prevent routing loops.
3. Update the service to establish the TUN only after a real engine is available. Release resources on stop or failure and report Connected only after startup succeeds.
4. Replace `NotInstalledEngine` in `AppContainer` with the real implementation. Test on physical devices before distributing a VPN-enabled build.

## Privacy

The app has no ads, analytics or configuration logging. Subscription URLs and configurations are stored in the app's local Room database. Android backup is disabled. Use HTTPS for manifests and subscriptions and avoid sharing credentials publicly.
