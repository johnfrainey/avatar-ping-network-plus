package com.example.vpn

import android.content.Context

object VpnEngineFactory {
    fun create(context: Context): VpnCoreEngine = NotInstalledEngine()
}
