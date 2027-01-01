package com.example

import android.app.Application
import com.example.data.local.AppDatabase
import com.example.data.local.AccountSessionStore
import com.example.data.remote.AccountApi
import com.example.data.local.PreferencesRepository
import com.example.data.ping.TcpPingTester
import com.example.data.remote.SubscriptionFetcher
import com.example.data.repository.VpnDataRepository
import com.example.vpn.NativeVpnEngine
import com.example.vpn.VpnCoreEngine

/**
 * Manual dependency container keeping all wiring simple, explicit, and test-friendly.
 */
class AppContainer(application: Application) {
    val accountSessions by lazy { AccountSessionStore(application) }
    val accountApi by lazy { AccountApi() }
    val database: AppDatabase = AppDatabase.create(application)
    val preferencesRepository: PreferencesRepository = PreferencesRepository(application)
    val subscriptionFetcher: SubscriptionFetcher = SubscriptionFetcher()
    val tcpPingTester: TcpPingTester = TcpPingTester()
    val vpnCoreEngine: VpnCoreEngine = NativeVpnEngine(application)

    val repository: VpnDataRepository = VpnDataRepository(
        dao = database.appDao(),
        preferences = preferencesRepository,
        fetcher = subscriptionFetcher,
        pingTester = tcpPingTester,
        managedMode = Config.ACCOUNT_MODE,
    )
}

class AvatarPingApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
