package com.example.vpn

import com.example.data.local.ServerConfigEntity
import kotlinx.coroutines.flow.StateFlow

enum class CoreType { XRAY, SING_BOX }

enum class VpnFailure { SERVER_NOT_FOUND, CONFIGURATION, NETWORK, ENDPOINT_DNS, TUN, CORE_START, TUN_BRIDGE, SERVICE }

sealed interface VpnConnectionStatus {
    data object Disconnected : VpnConnectionStatus
    data object Connecting : VpnConnectionStatus
    data class Connected(val serverName: String) : VpnConnectionStatus
    data class NotInstalled(val message: String = DEFAULT_NOT_INSTALLED_MESSAGE) : VpnConnectionStatus
    data class Error(val reason: VpnFailure) : VpnConnectionStatus
    companion object {
        const val DEFAULT_NOT_INSTALLED_MESSAGE = "VPN core not installed"
    }
}

interface VpnCoreEngine {
    fun isCoreAvailable(core: CoreType): Boolean
    val status: StateFlow<VpnConnectionStatus>
    val traffic: StateFlow<SessionTraffic>
    fun sampleTraffic()
    fun setNetworkCheck(check: NetworkCheck)
    fun beginConnection()
    fun reportFailure(reason: VpnFailure)
    fun reportUnavailable()
    fun start(config: ServerConfigEntity, endpoint: String, tunFd: Int, service: AvatarPingVpnService, core: CoreType)
    fun networkChanged()
    fun stop()
}
