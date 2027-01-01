package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import com.example.data.local.RoutingMode
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import com.example.AvatarPingApp
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicInteger

class AvatarPingVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = AtomicInteger()
    private val lock = Any()
    private var tun: ParcelFileDescriptor? = null
    @Volatile private var upstreamNetwork: Network? = null
    private val container get() = (application as AvatarPingApp).container
    private val engine get() = container.vpnCoreEngine
    private val connectivity get() = requireNotNull(getSystemService(ConnectivityManager::class.java))
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { refreshUnderlyingNetwork() }
        override fun onLost(network: Network) { refreshUnderlyingNetwork() }
        override fun onLinkPropertiesChanged(network: Network, properties: android.net.LinkProperties) { refreshUnderlyingNetwork() }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { refreshUnderlyingNetwork() }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            requireNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.vpn_notification_channel_name), NotificationManager.IMPORTANCE_LOW))
        }
        runCatching {
            connectivity.registerNetworkCallback(NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), callback)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopTunnel(); return START_NOT_STICKY }
        if (intent?.action != ACTION_START) { stopSelf(); return START_NOT_STICKY }
        val id = intent.getLongExtra(EXTRA_SERVER_ID, -1)
        val ticket = generation.incrementAndGet()
        val notification = notification(getString(R.string.vpn_notification_title))
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(1001, notification)
        } catch (_: Exception) {
            engine.reportFailure(VpnFailure.SERVICE)
            stopSelf()
            return START_NOT_STICKY
        }
        engine.beginConnection()
        scope.launch {
            val server = try { container.repository.getConnectableServer(id) } catch (_: Exception) { null }
            val preferences = try { container.preferencesRepository.preferencesFlow.first() } catch (_: Exception) { null }
            val core = preferences?.core
            // Resolve the proxy endpoint using a non-VPN Android Network, before
            // the VPN's DNS and default routes can recursively capture this lookup.
            val physical = findUnderlyingNetwork()
            val endpoint = if (server != null && physical != null) runCatching {
                physical.getAllByName(server.host.trim('[', ']'))
                    .firstOrNull { !it.isAnyLocalAddress && !it.isLoopbackAddress }?.hostAddress?.substringBefore('%')
            }.getOrNull() else null
            synchronized(lock) {
                if (ticket != generation.get()) return@synchronized
                engine.stop()
                runCatching { tun?.close() }; tun = null
                if (server == null || preferences == null || core == null || physical == null ||
                    endpoint.isNullOrBlank() || !engine.isCoreAvailable(core)) {
                    when {
                        server == null -> engine.reportFailure(VpnFailure.SERVER_NOT_FOUND)
                        core == null -> engine.reportFailure(VpnFailure.SERVICE)
                        physical == null -> engine.reportFailure(VpnFailure.NETWORK)
                        endpoint.isNullOrBlank() -> engine.reportFailure(VpnFailure.ENDPOINT_DNS)
                        else -> engine.reportUnavailable()
                    }
                    stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                    return@synchronized
                }
                engine.beginConnection()
                upstreamNetwork = physical
                try {
                    val builder = Builder().setSession(getString(R.string.app_name)).setMtu(1500)
                        .setUnderlyingNetworks(arrayOf(physical))
                        .addAddress("10.8.0.2", 24).addRoute("0.0.0.0", 0)
                        .addAddress("fd00:8::2", 64).addRoute("::", 0)
                    require(preferences.dns.valid() && preferences.routing.valid())
                    preferences.dns.addresses().forEach { builder.addDnsServer(it) }
                    val routing = preferences.routing
                    if (routing.mode != RoutingMode.ALL) {
                        var applied = 0
                        routing.packages.forEach { packageName ->
                            try {
                                if (routing.mode == RoutingMode.ONLY_SELECTED) builder.addAllowedApplication(packageName)
                                else builder.addDisallowedApplication(packageName)
                                applied++
                            } catch (_: PackageManager.NameNotFoundException) {
                                // An application may have been uninstalled since settings were saved.
                            }
                        }
                        // Never fall back silently to routing every app in allow-list mode.
                        require(routing.mode != RoutingMode.ONLY_SELECTED || applied > 0)
                    }
                    tun = builder.establish() ?: error("VPN permission unavailable")
                    engine.start(server, endpoint, tun!!.fd, this@AvatarPingVpnService, core)
                    if (engine.status.value !is VpnConnectionStatus.Connected) {
                        runCatching { tun?.close() }; tun = null
                        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                    } else {
                        startSessionSampling(ticket)
                        val appRouted = when (routing.mode) {
                            RoutingMode.ALL -> true
                            RoutingMode.ONLY_SELECTED -> packageName in routing.packages
                            RoutingMode.BYPASS_SELECTED -> packageName !in routing.packages
                        }
                        verifyTunnel(ticket, appRouted)
                    }
                } catch (_: Exception) {
                    runCatching { tun?.close() }; tun = null
                    engine.stop()
                    engine.reportFailure(VpnFailure.TUN)
                    stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun isUnderlyingNetwork(network: Network): Boolean =
        connectivity.getNetworkCapabilities(network)?.let {
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        } == true

    /** Never use the VPN itself as the upstream network or endpoint resolver. */
    private fun findUnderlyingNetwork(): Network? {
        connectivity.activeNetwork?.takeIf(::isUnderlyingNetwork)?.let { return it }
        upstreamNetwork?.takeIf(::isUnderlyingNetwork)?.let { return it }
        return connectivity.allNetworks.filter(::isUnderlyingNetwork).maxByOrNull {
            if (connectivity.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) 1 else 0
        }
    }

    private fun refreshUnderlyingNetwork() {
        val next = findUnderlyingNetwork()
        if ((upstreamNetwork != null || engine.status.value is VpnConnectionStatus.Connected) && next != upstreamNetwork) {
            upstreamNetwork = next
            runCatching { setUnderlyingNetworks(next?.let { arrayOf(it) }) }
        }
        engine.networkChanged()
    }

    /**
     * Core outbound sockets alone are protected from routing recursively into
     * our VPN. Binding the duplicate descriptor selects the same physical
     * network used for endpoint resolution. The original FD remains Go-owned.
     */
    fun protectOutboundSocket(fd: Int): Boolean {
        val network = upstreamNetwork?.takeIf(::isUnderlyingNetwork) ?: findUnderlyingNetwork() ?: return false
        if (!protect(fd)) return false
        // On Android builds which reject explicit binding, keep the socket
        // protected; it still uses the system's non-VPN network.
        runCatching {
            ParcelFileDescriptor.fromFd(fd).use { duplicate ->
                network.bindSocket(duplicate.fileDescriptor)
            }
        }
        return protect(fd)
    }

    private fun startSessionSampling(ticket: Int) {
        scope.launch {
            while (isActive && ticket == generation.get() && engine.status.value is VpnConnectionStatus.Connected) {
                synchronized(lock) {
                    if (ticket == generation.get()) engine.sampleTraffic()
                }
                delay(1000)
            }
        }
    }

    /**
     * An HTTPS response is checked through an explicitly VPN-transport Network,
     * not via an unprotected fallback or by just reaching the server's TCP port.
     * Split-tunnel exclusions are respected; no protected/direct probe is made.
     */
    private fun verifyTunnel(ticket: Int, appRouted: Boolean) {
        scope.launch {
            var check = NetworkCheck.NOT_TESTED
            if (appRouted) {
                val vpn = awaitVpnNetwork(ticket)
                if (vpn != null) {
                    check = if (probeVpn(vpn)) NetworkCheck.VERIFIED else NetworkCheck.NO_RESPONSE
                } else if (ticket == generation.get()) {
                    check = NetworkCheck.NO_RESPONSE
                }
            }
            synchronized(lock) {
                if (ticket == generation.get()) engine.setNetworkCheck(check)
            }
        }
    }

    private suspend fun awaitVpnNetwork(ticket: Int): Network? {
        repeat(12) {
            if (ticket != generation.get()) return null
            val active = connectivity.activeNetwork
            if (active != null && connectivity.getNetworkCapabilities(active)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return active
            // Android may not promote a newly created VPN to the active network
            // immediately. Only an actual visible VPN network is acceptable.
            val vpn = connectivity.allNetworks.firstOrNull {
                connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
            if (vpn != null) return vpn
            delay(500)
        }
        return null
    }

    private fun probeVpn(network: Network): Boolean {
        fun request(url: String, expected: Int): Boolean = runCatching {
            val connection = network.openConnection(URL(url), Proxy.NO_PROXY) as HttpURLConnection
            try {
                connection.connectTimeout = 5000
                connection.readTimeout = 5000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.requestMethod = "GET"
                connection.setRequestProperty("Connection", "close")
                connection.responseCode == expected
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
        // Alternate independently operated HTTPS endpoints reduce false negatives.
        return request("https://www.gstatic.com/generate_204", 204) ||
            request("https://www.cloudflare.com/cdn-cgi/trace", 200)
    }

    /** Network metadata is supplied to sing-box for routing and handover. */
    fun networkSnapshot(): String {
        val result = JSONObject()
        val interfaces = JSONArray()
        var defaultName = ""
        var defaultIndex = -1
        var metered = false
        runCatching {
            val networks = connectivity.allNetworks.mapNotNull { network ->
                val caps = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@mapNotNull null
                val links = connectivity.getLinkProperties(network) ?: return@mapNotNull null
                val name = links.interfaceName ?: return@mapNotNull null
                val iface = NetworkInterface.getByName(name) ?: return@mapNotNull null
                val type = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 1
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 2
                    else -> 3
                }
                val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                val flags = OsConstants.IFF_UP or OsConstants.IFF_RUNNING or
                    (if (iface.isLoopback) OsConstants.IFF_LOOPBACK else 0) or
                    (if (iface.isPointToPoint) OsConstants.IFF_POINTOPOINT else 0) or
                    (if (iface.supportsMulticast()) OsConstants.IFF_MULTICAST else 0)
                val info = JSONObject().put("Index", iface.index).put("MTU", iface.mtu.coerceAtLeast(0))
                    .put("Name", name).put("Flags", flags).put("Type", type).put("Metered", isMetered)
                    .put("Addresses", JSONArray(iface.interfaceAddresses.map { "${it.address.hostAddress?.substringBefore('%')}/${it.networkPrefixLength}" }))
                    .put("DNS", JSONArray(links.dnsServers.mapNotNull { it.hostAddress }))
                    .put("Gateway", JSONArray(links.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress }))
                Triple(info, caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED), isMetered)
            }.sortedWith(compareByDescending<Triple<JSONObject, Boolean, Boolean>> {
                it.first.getString("Name") == upstreamNetwork?.let(connectivity::getLinkProperties)?.interfaceName
            }.thenByDescending { it.second })
            networks.forEach { interfaces.put(it.first) }
            networks.firstOrNull()?.let {
                defaultName = it.first.getString("Name")
                defaultIndex = it.first.getInt("Index")
                metered = it.third
            }
        }
        return result.put("DefaultName", defaultName).put("DefaultIndex", defaultIndex)
            .put("Metered", metered).put("Interfaces", interfaces).toString()
    }

    private fun stopTunnel() {
        generation.incrementAndGet()
        synchronized(lock) {
            engine.stop()
            runCatching { tun?.close() }; tun = null
            upstreamNetwork = null
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onRevoke() { stopTunnel(); super.onRevoke() }
    override fun onDestroy() {
        stopTunnel()
        runCatching { connectivity.unregisterNetworkCallback(callback) }
        scope.cancel()
        super.onDestroy()
    }
    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, AvatarPingVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_vpn)
            .setContentTitle(getString(R.string.vpn_notification_title)).setContentText(text)
            .setContentIntent(open).setOngoing(true).addAction(0, getString(R.string.vpn_notification_stop), stop).build()
    }
    companion object {
        const val ACTION_START = "com.example.vpn.ACTION_START"
        const val ACTION_STOP = "com.example.vpn.ACTION_STOP"
        const val EXTRA_SERVER_ID = "extra_server_id"
        private const val CHANNEL = "avatar_ping_vpn_status"
    }
}
