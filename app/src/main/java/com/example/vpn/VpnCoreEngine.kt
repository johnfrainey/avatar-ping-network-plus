package com.example.vpn

import com.example.data.local.ServerConfigEntity
import kotlinx.coroutines.flow.StateFlow

/**
 * Explicit runtime status exposed by any [VpnCoreEngine] implementation.
 */
sealed interface VpnConnectionStatus {
    data object Disconnected : VpnConnectionStatus
    data object Connecting : VpnConnectionStatus
    data class Connected(val serverName: String) : VpnConnectionStatus
    data class NotInstalled(val message: String = DEFAULT_NOT_INSTALLED_MESSAGE) : VpnConnectionStatus
    data class Error(val message: String) : VpnConnectionStatus

    companion object {
        const val DEFAULT_NOT_INSTALLED_MESSAGE: String = "VPN core not installed"
    }
}

/**
 * Pluggable V2Ray/Xray core engine boundary.
 *
 * Replace [NotInstalledEngine] with a real implementation backed by `AndroidLibXrayLite`
 * (`libv2ray.aar`) and a `tun2socks` bridge once compiled in Android Studio (see `README.md`).
 */
interface VpnCoreEngine {
    /**
     * Returns true only when a real native VPN/proxy core is linked and ready to consume a TUN fd.
     * When false, [AvatarPingVpnService] will NOT call `VpnService.Builder.establish()`.
     */
    val isCoreInstalled: Boolean

    val status: StateFlow<VpnConnectionStatus>

    /**
     * Starts the proxy/VPN core using the selected [config] and the established TUN file
     * descriptor [tunFd] (or -1 if running without a TUN interface).
     */
    fun start(config: ServerConfigEntity, tunFd: Int, protectSocket: (Int) -> Boolean)

    /**
     * Stops any active tunnel session and releases native resources.
     */
    fun stop()

    fun fail(message: String)
}
