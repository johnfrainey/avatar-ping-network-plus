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
    private val container get() = (application as AvatarPingApp).container
    private val engine get() = container.vpnCoreEngine
    private val connectivity get() = requireNotNull(getSystemService(ConnectivityManager::class.java))
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { engine.networkChanged() }
        override fun onLost(network: Network) { engine.networkChanged() }
        override fun onLinkPropertiesChanged(network: Network, properties: android.net.LinkProperties) { engine.networkChanged() }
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
            val server = try { container.database.appDao().getServerById(id) } catch (_: Exception) { null }
            val preferences = try { container.preferencesRepository.preferencesFlow.first() } catch (_: Exception) { null }
            val core = preferences?.core
            synchronized(lock) {
                if (ticket != generation.get()) return@synchronized
                engine.stop()
                runCatching { tun?.close() }; tun = null
                if (server == null || preferences == null || core == null || !engine.isCoreAvailable(core)) {
                    when {
                        server == null -> engine.reportFailure(VpnFailure.SERVER_NOT_FOUND)
                        core == null -> engine.reportFailure(VpnFailure.SERVICE)
                        else -> engine.reportUnavailable()
                    }
                    stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                    return@synchronized
                }
                engine.beginConnection()
                try {
                    val builder = Builder().setSession(getString(R.string.app_name)).setMtu(1500)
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
                    engine.start(server, tun!!.fd, this@AvatarPingVpnService, core)
                    if (engine.status.value !is VpnConnectionStatus.Connected) {
                        runCatching { tun?.close() }; tun = null
                        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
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
            }.sortedByDescending { it.second }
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
