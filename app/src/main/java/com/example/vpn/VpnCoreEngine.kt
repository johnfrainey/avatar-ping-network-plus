package com.example.vpn

import com.example.data.local.ServerConfigEntity
import kotlinx.coroutines.flow.StateFlow

enum class CoreType { XRAY, SING_BOX }

sealed interface VpnConnectionStatus {
    data object Disconnected : VpnConnectionStatus
    data object Connecting : VpnConnectionStatus
    data class Connected(val serverName: String) : VpnConnectionStatus
    data class NotInstalled(val message: String = DEFAULT_NOT_INSTALLED_MESSAGE) : VpnConnectionStatus
    data class Error(val message: String) : VpnConnectionStatus
    companion object {
        const val DEFAULT_NOT_INSTALLED_MESSAGE = "VPN core not installed"
    }
}

interface VpnCoreEngine {
    val isCoreInstalled: Boolean
    val status: StateFlow<VpnConnectionStatus>
    fun start(config: ServerConfigEntity, tunFd: Int, service: AvatarPingVpnService, core: CoreType)
    fun networkChanged()
    fun stop()
}
