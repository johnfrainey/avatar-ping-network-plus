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
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Owns the TUN descriptor and serializes native start/stop operations. */
class AvatarPingVpnService : VpnService() {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var tunInterface: ParcelFileDescriptor? = null
    private val engine: VpnCoreEngine
        get() = (application as AvatarPingApp).container.vpnCoreEngine

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val serverId = intent.getLongExtra(EXTRA_SERVER_ID, -1L)
                promoteToForeground("Connecting")
                worker.execute { startTunnel(serverId, startId) }
            }
            ACTION_STOP -> worker.execute {
                closeTunnel()
                finishService(startId)
            }
            else -> finishService(startId)
        }
        return START_NOT_STICKY
    }

    private fun startTunnel(serverId: Long, startId: Int) {
        closeTunnel()
        try {
            if (!engine.isCoreInstalled) {
                engine.fail("VPN core not installed")
                finishService(startId)
                return
            }
            val server = kotlinx.coroutines.runBlocking {
                (application as AvatarPingApp).container.database.appDao().getServerById(serverId)
            } ?: error("Server not found")
            tunInterface = Builder()
                .setSession(getString(R.string.app_name))
                .addAddress("10.0.0.2", 24)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")
                .setMtu(1500)
                .establish() ?: error("VPN permission was revoked")
            engine.start(server, tunInterface!!.fd) { fd -> protect(fd) }
            if (engine.status.value is VpnConnectionStatus.Connected) {
                main.post { updateNotification("Connected") }
            } else {
                closeTun()
                finishService(startId)
            }
        } catch (_: Exception) {
            engine.fail("Could not establish the VPN tunnel. Check VPN permission and server settings.")
            closeTun()
            finishService(startId)
        }
    }

    private fun closeTun() {
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun closeTunnel() {
        engine.stop()
        closeTun()
    }

    private fun finishService(startId: Int) {
        main.post {
            if (stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onRevoke() {
        if (!worker.isShutdown) worker.execute { closeTunnel() }
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        if (!worker.isShutdown) {
            worker.execute { closeTunnel() }
            worker.shutdown()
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
        runCatching { manager.notify(NOTIFICATION_ID, buildNotification(statusText)) }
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
            .setOngoing(true)
            .setAutoCancel(false)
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
