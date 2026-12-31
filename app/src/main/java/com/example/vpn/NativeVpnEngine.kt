package com.example.vpn

import android.content.Context
import com.example.data.local.ServerConfigEntity
import com.example.vpn.config.CoreConfig
import hev.htproxy.TProxyService
import java.io.File
import java.net.ServerSocket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import xraybridge.Controller
import xraybridge.EventListener
import xraybridge.NetworkProvider
import xraybridge.SingController
import xraybridge.SocketProtector
import xraybridge.Xraybridge

class NativeVpnEngine(context: Context) : VpnCoreEngine {
    private val app = context.applicationContext
    private val mutableStatus = MutableStateFlow<VpnConnectionStatus>(VpnConnectionStatus.Disconnected)
    override val status = mutableStatus.asStateFlow()
    private var xray: Controller? = null
    private var sing: SingController? = null
    private var hevRunning = false
    private var provider: NetworkProvider? = null
    private val directory get() = File(app.noBackupFilesDir, "vpn-runtime").apply { mkdirs() }
    override fun isCoreAvailable(core: CoreType): Boolean = runCatching {
        Xraybridge.getVersion().isNotBlank() && (core != CoreType.XRAY || TProxyService.ensureLoaded())
    }.getOrDefault(false)

    override fun beginConnection() { mutableStatus.value = VpnConnectionStatus.Connecting }
    override fun reportFailure(reason: VpnFailure) { mutableStatus.value = VpnConnectionStatus.Error(reason) }
    override fun reportUnavailable() { mutableStatus.value = VpnConnectionStatus.NotInstalled() }

    @Synchronized
    override fun start(config: ServerConfigEntity, tunFd: Int, service: AvatarPingVpnService, core: CoreType) {
        closeResources()
        mutableStatus.value = VpnConnectionStatus.Connecting
        var failure = VpnFailure.CORE_START
        try {
            require(tunFd >= 0)
            if (!isCoreAvailable(core)) {
                reportUnavailable()
                return
            }
            val network = object : NetworkProvider {
                override fun protectSocket(fd: Long) = service.protect(fd.toInt())
                override fun networkSnapshot() = service.networkSnapshot()
            }
            provider = network
            when (core) {
                CoreType.XRAY -> {
                    val port = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
                    failure = VpnFailure.CONFIGURATION
                    val json = CoreConfig.xray(config, port)
                    Xraybridge.validateConfig(json)
                    failure = VpnFailure.CORE_START
                    Xraybridge.initEnv(directory.absolutePath, "")
                    Xraybridge.registerSocketProtector(object : SocketProtector {
                        override fun protectSocket(fd: Long) = service.protect(fd.toInt())
                    })
                    val controller = Xraybridge.newController(object : EventListener {
                        override fun onStateChanged(state: String?, detail: String?) = Unit
                        override fun onLog(level: String?, message: String?) = Unit
                    })
                    xray = controller
                    controller.start(json)
                    failure = VpnFailure.TUN_BRIDGE
                    val yaml = File(directory, "hevtun.yml")
                    yaml.writeText("""
                        tunnel:
                          name: tun0
                          mtu: 1500
                          multi-queue: false
                          ipv4: 198.18.0.1
                          ipv6: fd00:8::1
                          icmp: 'off'
                        socks5:
                          port: ${port}
                          address: 127.0.0.1
                          udp: 'udp'
                        misc:
                          task-stack-size: 81920
                          connect-timeout: 5000
                          read-write-timeout: 60000
                          log-level: none
                    """.trimIndent())
                    TProxyService.TProxyStartService(yaml.absolutePath, tunFd)
                    hevRunning = true
                }
                CoreType.SING_BOX -> {
                    failure = VpnFailure.CONFIGURATION
                    val json = CoreConfig.sing(config)
                    failure = VpnFailure.CORE_START
                    val controller = Xraybridge.newSingController(directory.absolutePath)
                    sing = controller
                    controller.start(json, tunFd, network)
                }
            }
            mutableStatus.value = VpnConnectionStatus.Connected(config.remark)
        } catch (_: Throwable) {
            closeResources()
            reportFailure(failure)
        }
    }

    @Synchronized
    override fun networkChanged() { runCatching { sing?.updateNetwork() } }

    @Synchronized
    override fun stop() {
        closeResources()
        if (mutableStatus.value !is VpnConnectionStatus.Error &&
            mutableStatus.value !is VpnConnectionStatus.NotInstalled) {
            mutableStatus.value = VpnConnectionStatus.Disconnected
        }
    }

    private fun closeResources() {
        if (hevRunning) runCatching { TProxyService.TProxyStopService() }
        hevRunning = false
        runCatching { xray?.stop() }
        xray = null
        runCatching { sing?.stop() }
        sing = null
        runCatching { Xraybridge.clearSocketProtector() }
        provider = null
    }
}
