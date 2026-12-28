package com.example.vpn

import com.example.data.local.ServerConfigEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Placeholder [VpnCoreEngine] used when native V2Ray/Xray (`libv2ray.aar`) and `tun2socks`
 * libraries are not bundled.
 *
 * It intentionally NEVER establishes a TUN interface, NEVER logs config payloads, and NEVER
 * reports [VpnConnectionStatus.Connected].
 */
class NotInstalledEngine : VpnCoreEngine {
    override val isCoreInstalled: Boolean = false

    private val _status = MutableStateFlow<VpnConnectionStatus>(
        VpnConnectionStatus.NotInstalled(VpnConnectionStatus.DEFAULT_NOT_INSTALLED_MESSAGE),
    )
    override val status: StateFlow<VpnConnectionStatus> = _status.asStateFlow()

    override fun start(config: ServerConfigEntity, tunFd: Int, protectSocket: (Int) -> Boolean) {
        _status.value = VpnConnectionStatus.NotInstalled(
            VpnConnectionStatus.DEFAULT_NOT_INSTALLED_MESSAGE,
        )
    }

    override fun stop() {
        _status.value = VpnConnectionStatus.NotInstalled(
            VpnConnectionStatus.DEFAULT_NOT_INSTALLED_MESSAGE,
        )
    }

    override fun fail(message: String) = stop()
}
