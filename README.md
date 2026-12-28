# Avatar Ping VPN

A native Android V2Ray/Xray subscription client built with Kotlin, Jetpack Compose (Material 3), Room, DataStore, and OkHttp.

- **UI Language:** Persian (RTL) default, English (LTR) secondary
- **Theme:** Dark obsidian telemetry theme
- **Privacy:** No ads, no analytics, no config or traffic logging, HTTPS-only network calls

---

## 1. Remote Subscription Management

All remote sources are controlled from a single constant in `app/src/main/java/com/example/Config.kt`:

```kotlin
const val SOURCES_URL: String = "https://example.com/avatar-ping/sources.json"
```

Host a static HTTPS JSON document matching this schema (for example on GitHub Pages, Cloudflare R2/Workers, or any HTTPS server):

```json
{
  "version": 1,
  "sources": [
    { "name": "Main", "url": "https://example.com/sub.txt", "enabled": true },
    { "name": "Backup", "url": "https://example.com/backup.txt", "enabled": false }
  ]
}
```

### Sync behavior
- **On launch** (when *Auto-update on launch* is enabled) and when pressing **Update**, the app fetches `SOURCES_URL`.
- **Full sync for remote sources:** remote sources removed from the JSON or marked `"enabled": false` are removed/disabled and their configs disappear from the server list.
- **Offline cache:** if fetching `SOURCES_URL` or a subscription fails, the last successful cache is retained and an error banner is displayed.
- **Local sources are protected:** users can add, toggle, refresh, and delete their own HTTPS links under **Sources**. Remote sync never deletes or modifies local sources.
- Leaving `SOURCES_URL` empty or unreachable never crashes the app.

---

## 2. Supported Subscription Formats

- Plain-text or Base64-encoded subscriptions (standard or URL-safe, padded or unpadded)
- Protocols: `vmess://`, `vless://`, `trojan://`, `ss://` (SIP002 & legacy)
- Invalid lines are skipped safely without crashing
- Duplicate configs are removed using a canonical SHA-256 fingerprint
- **Locations** are derived strictly from flag emojis or explicit country names/codes in the remark; otherwise displayed as **Unknown** (`نامشخص`). Locations are never invented.
- **Latency** is measured concurrently via raw TCP socket connect time (`host:port`) with a configurable timeout and labeled **TCP ping**.

---

## 3. Plugging in `AndroidLibXrayLite` (`libv2ray.aar`) and `tun2socks`

This project deliberately ships with `NotInstalledEngine`, which:
- Always reports `VPN core not installed`
- Never fakes a `Connected` state
- Never opens a TUN interface via `VpnService.Builder.establish()`

To enable real tunneling in **Android Studio** on your local machine:

### Step 1: Add the native AAR libraries
1. Obtain or build `libv2ray.aar` from **AndroidLibXrayLite** (e.g. `2dust/AndroidLibXrayLite`) using `gomobile`.
2. Obtain or build a `tun2socks` bridge (for example `hev-socks5-tunnel` or `go-tun2socks`) compiled for `arm64-v8a`, `armeabi-v7a`, and `x86_64`.
3. Place the `.aar` files into `app/libs/` and add them to `app/build.gradle.kts`:

```kotlin
dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
}
```

### Step 2: Implement `VpnCoreEngine`
Create a real implementation such as `XrayCoreEngine.kt` implementing `com.example.vpn.VpnCoreEngine`:

```kotlin
class XrayCoreEngine(private val context: Context) : VpnCoreEngine {
    override val isCoreInstalled: Boolean = true

    private val _status = MutableStateFlow<VpnConnectionStatus>(VpnConnectionStatus.Disconnected)
    override val status: StateFlow<VpnConnectionStatus> = _status.asStateFlow()

    override fun start(config: ServerConfigEntity, tunFd: Int) {
        _status.value = VpnConnectionStatus.Connecting
        // 1. Convert config.rawUri into a valid Xray JSON outbound configuration
        //    with a local SOCKS5 inbound (e.g. 127.0.0.1:10808).
        // 2. Initialize libv2ray core controller and start with the generated JSON.
        // 3. Start tun2socks pointing at tunFd and local SOCKS5 127.0.0.1:10808.
        // 4. Register VpnService.protect(socketFd) callback to prevent routing loops.
        // 5. Update _status.value = VpnConnectionStatus.Connected(config.remark)
        //    only after both Xray core and tun2socks confirm startup.
    }

    override fun stop() {
        // 1. Stop tun2socks.
        // 2. Stop libv2ray core controller.
        // 3. Set _status.value = VpnConnectionStatus.Disconnected
    }
}
```

### Step 3: Wire `AvatarPingVpnService`
In `app/src/main/java/com/example/vpn/AvatarPingVpnService.kt`:
1. Inside `handleStartRequest(serverId)`, once `engine.isCoreInstalled` is `true`:
   - Fetch the selected `ServerConfigEntity` from Room by `serverId`.
   - Call `Builder().setSession(...).addAddress("10.0.0.2", 24).addRoute("0.0.0.0", 0).addDnsServer("1.1.1.1").setMtu(1500).establish()`.
   - Exclude the app itself (`addDisallowedApplication(packageName)`) or protect outbound sockets via `protect(fd)` so core traffic does not loop into the TUN interface.
   - Pass `tunInterface!!.fd` into `engine.start(config, tunFd)`.
   - Keep the foreground notification ongoing while connected.

### Step 4: Swap the engine in `AppContainer`
In `app/src/main/java/com/example/AvatarPingApp.kt`, replace:

```kotlin
val vpnCoreEngine: VpnCoreEngine = NotInstalledEngine()
```

with:

```kotlin
val vpnCoreEngine: VpnCoreEngine = XrayCoreEngine(application)
```

---

## 4. Security & Privacy Notes
- `android:usesCleartextTraffic="false"` enforces HTTPS at the OS level.
- `UrlValidator` rejects non-HTTPS URLs and `SubscriptionFetcher` blocks redirects to HTTP.
- No HTTP body/URL logging interceptor is installed.
- `android:allowBackup="false"` prevents automatic cloud backup of user subscription URLs.
