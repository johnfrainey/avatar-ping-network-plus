package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.example.AvatarPingApp
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Skeleton [VpnService] ready to host a real `AndroidLibXrayLite` (`libv2ray.aar`) + `tun2socks`
 * engine.
 *
 * While [VpnCoreEngine.isCoreInstalled] is false (the default [NotInstalledEngine]), this service
 * explicitly does NOT call `Builder().establish()` and instead updates engine status to
 * [VpnConnectionStatus.NotInstalled] and displays a clear foreground notification before stopping.
 */
class AvatarPingVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunInterface: ParcelFileDescriptor? = null

    private val engine: VpnCoreEngine
        get() = (application as AvatarPingApp).container.vpnCoreEngine

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val serverId = intent.getLongExtra(EXTRA_SERVER_ID, -1L)
                promoteToForeground(getString(R.string.vpn_notification_not_installed))
                handleStartRequest(serverId)
            }

            else -> {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStartRequest(serverId: Long) {
        if (!engine.isCoreInstalled) {
            // Do NOT establish a TUN interface when no native VPN core is installed.
            serviceScope.launch {
                val server = if (serverId > 0L) {
                    (application as AvatarPingApp).container.database.appDao().getServerById(serverId)
                } else {
                    null
                }
                if (server != null) {
                    engine.start(server, tunFd = -1)
                } else {
                    engine.stop()
                }
            }
            updateNotification(getString(R.string.vpn_notification_not_installed))
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
            return
        }

        // Integration hook for AndroidLibXrayLite (libv2ray.aar) + tun2socks:
        // 1. Resolve the selected ServerConfigEntity from Room by serverId.
        // 2. Build and establish the TUN interface ONLY when the real core is linked:
        //    val builder = Builder()
        //        .setSession(getString(R.string.app_name))
        //        .addAddress("10.0.0.2", 24)
        //        .addRoute("0.0.0.0", 0)
        //        .addDnsServer("1.1.1.1")
        //        .setMtu(1500)
        //    tunInterface = builder.establish()
        // 3. Call engine.start(config, tunInterface!!.fd)
        // See README.md for step-by-step Android Studio integration instructions.
        stopTunnel()
    }

    private fun stopTunnel() {
        engine.stop()
        try {
            tunInterface?.close()
        } catch (_: Exception) {
            // Ignore close errors
        } finally {
            tunInterface = null
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        try {
            tunInterface?.close()
        } catch (_: Exception) {
            // Ignore close errors
        }
        super.onDestroy()
    }

    private fun promoteToForeground(statusText: String) {
        val notification = buildNotification(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(statusText: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(statusText))
    }

    private fun buildNotification(statusText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, AvatarPingVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vpn)
            .setContentTitle(getString(R.string.vpn_notification_title))
            .setContentText(statusText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(false)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.vpn_notification_stop), stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.vpn_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.vpn_notification_channel_desc)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_START = "com.example.vpn.ACTION_START"
        const val ACTION_STOP = "com.example.vpn.ACTION_STOP"
        const val EXTRA_SERVER_ID = "extra_server_id"
        private const val NOTIFICATION_CHANNEL_ID = "avatar_ping_vpn_status"
        private const val NOTIFICATION_ID = 1001
    }
}
