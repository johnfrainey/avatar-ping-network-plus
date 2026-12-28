package com.example.vpn

import android.content.Context
import com.example.vpn.config.AppSettings
import com.example.vpn.config.ConfigParser
import com.example.vpn.config.ParseResult
import com.example.vpn.config.XrayJsonBuilder
import com.example.data.local.ServerConfigEntity
import hev.htproxy.TProxyService
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import xraybridge.Controller
import xraybridge.EventListener
import xraybridge.SocketProtector
import xraybridge.Xraybridge

object VpnEngineFactory {
    fun create(context: Context): VpnCoreEngine = NativeVpnCoreEngine(context.applicationContext)
}

private class NativeVpnCoreEngine(private val context: Context) : VpnCoreEngine {
    override val isCoreInstalled: Boolean
        get() = runCatching { Xraybridge.getVersion().isNotBlank() && TProxyService.ensureLoaded() }
            .getOrDefault(false)

    private val mutableStatus = MutableStateFlow<VpnConnectionStatus>(VpnConnectionStatus.Disconnected)
    override val status = mutableStatus.asStateFlow()
    private var controller: Controller? = null
    private var tunnelStarted = false

    @Synchronized
    override fun start(config: ServerConfigEntity, tunFd: Int, protectSocket: (Int) -> Boolean) {
        stopResources()
        mutableStatus.value = VpnConnectionStatus.Connecting
        try {
            require(tunFd >= 0 && isCoreInstalled)
            val parsed = ConfigParser.parse(config.rawUri) as? ParseResult.Success
                ?: error("Invalid or unsupported server configuration")
            val settings = AppSettings()
            val built = XrayJsonBuilder.buildClientConfigWithMeta(parsed.profile, settings)
            Xraybridge.initEnv(File(context.filesDir, "xray-assets").absolutePath, "")
            Xraybridge.registerSocketProtector(object : SocketProtector {
                override fun protectSocket(fd: Long): Boolean = protectSocket(fd.toInt())
            })
            Xraybridge.validateConfig(built.configJson)
            val listener = object : EventListener {
                override fun onStateChanged(state: String?, detail: String?) = Unit
                override fun onLog(level: String?, message: String?) = Unit
            }
            val core = Xraybridge.newController(listener)
            controller = core
            core.start(built.configJson)
            val yaml = File(context.cacheDir, "hevtun.yml")
            yaml.writeText("""
                tunnel:
                  name: tun0
                  mtu: 1500
                  multi-queue: false
                  ipv4: 198.18.0.1
                  icmp: 'off'
                socks5:
                  port: ${built.socksPort}
                  address: 127.0.0.1
                  udp: 'udp'
                misc:
                  task-stack-size: 81920
                  connect-timeout: 5000
                  read-write-timeout: 60000
                  log-level: warn
            """.trimIndent())
            TProxyService.TProxyStartService(yaml.absolutePath, tunFd)
            tunnelStarted = true
            mutableStatus.value = VpnConnectionStatus.Connected(config.remark)
        } catch (_: Throwable) {
            stopResources()
            mutableStatus.value = VpnConnectionStatus.Error(
                "Could not start the VPN core. Check the server configuration and native libraries.",
            )
        }
    }

    @Synchronized
    override fun stop() {
        stopResources()
        if (mutableStatus.value !is VpnConnectionStatus.Error) {
            mutableStatus.value = VpnConnectionStatus.Disconnected
        }
    }

    @Synchronized
    override fun fail(message: String) {
        stopResources()
        mutableStatus.value = VpnConnectionStatus.Error(message)
    }

    private fun stopResources() {
        if (tunnelStarted) runCatching { TProxyService.TProxyStopService() }
        tunnelStarted = false
        runCatching { controller?.stop() }
        controller = null
        runCatching { Xraybridge.clearSocketProtector() }
    }
}
