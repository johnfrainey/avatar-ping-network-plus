package com.example.data.local

import android.content.Context
import com.example.vpn.CoreType
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "avatar_ping_preferences",
)

enum class AppLanguage(val code: String) {
    PERSIAN("fa"),
    ENGLISH("en"),
    ;

    companion object {
        fun fromCode(code: String?): AppLanguage {
            return entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: PERSIAN
        }
    }
}

enum class RoutingMode { ALL, BYPASS_SELECTED, ONLY_SELECTED }

data class DnsSettings(val primary: String = "1.1.1.1", val secondary: String = "8.8.8.8") {
    fun valid(): Boolean = isNumericAddress(primary) && (secondary.isBlank() || isNumericAddress(secondary))
    fun addresses(): List<String> = listOf(primary.trim(), secondary.trim()).filter { it.isNotEmpty() }.distinct()

    companion object {
        fun isNumericAddress(input: String): Boolean {
            val value = input.trim()
            if (':' in value) {
                // Only IPv6 literal syntax: never resolve a hostname to validate a setting.
                return value.matches(Regex("[0-9a-fA-F:.]+")) &&
                    runCatching { java.net.InetAddress.getByName(value); true }.getOrDefault(false)
            }
            val parts = value.split('.')
            return parts.size == 4 && parts.all { part ->
                part.isNotEmpty() && part.all { it in '0'..'9' } &&
                    (part == "0" || !part.startsWith('0')) && (part.toIntOrNull()?.let { it in 0..255 } == true)
            }
        }
    }
}

data class AppRouting(val mode: RoutingMode = RoutingMode.ALL, val packages: Set<String> = emptySet()) {
    fun valid() = mode == RoutingMode.ALL || packages.isNotEmpty()
}

data class UserPreferences(
    val core: CoreType = CoreType.XRAY,
    val language: AppLanguage = AppLanguage.PERSIAN,
    val autoUpdateOnLaunch: Boolean = true,
    val selectedServerId: Long? = null,
    val lastSyncTimeMillis: Long = 0L,
    val lastSyncError: String? = null,
    val dns: DnsSettings = DnsSettings(),
    val routing: AppRouting = AppRouting(),
)

class PreferencesRepository(private val context: Context) {
    private object Keys {
        val CORE = stringPreferencesKey("core")
        val LANGUAGE = stringPreferencesKey("language")
        val AUTO_UPDATE_ON_LAUNCH = booleanPreferencesKey("auto_update_on_launch")
        val SELECTED_SERVER_ID = longPreferencesKey("selected_server_id")
        val LAST_SYNC_TIME_MILLIS = longPreferencesKey("last_sync_time_millis")
        val LAST_SYNC_ERROR = stringPreferencesKey("last_sync_error")
        val DNS_PRIMARY = stringPreferencesKey("dns_primary")
        val DNS_SECONDARY = stringPreferencesKey("dns_secondary")
        val ROUTING_MODE = stringPreferencesKey("routing_mode")
        val ROUTING_PACKAGES = stringSetPreferencesKey("routing_packages")
    }

    val preferencesFlow: Flow<UserPreferences> = context.appDataStore.data.map { prefs ->
        UserPreferences(
            core = CoreType.entries.firstOrNull { it.name == prefs[Keys.CORE] } ?: CoreType.XRAY,
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE]),
            autoUpdateOnLaunch = prefs[Keys.AUTO_UPDATE_ON_LAUNCH] ?: true,
            selectedServerId = prefs[Keys.SELECTED_SERVER_ID],
            lastSyncTimeMillis = prefs[Keys.LAST_SYNC_TIME_MILLIS] ?: 0L,
            lastSyncError = prefs[Keys.LAST_SYNC_ERROR]?.takeIf { it.isNotBlank() },
            dns = DnsSettings(prefs[Keys.DNS_PRIMARY] ?: "1.1.1.1", prefs[Keys.DNS_SECONDARY] ?: "8.8.8.8"),
            routing = AppRouting(
                RoutingMode.entries.firstOrNull { it.name == prefs[Keys.ROUTING_MODE] } ?: RoutingMode.ALL,
                prefs[Keys.ROUTING_PACKAGES].orEmpty(),
            ),
        )
    }

    suspend fun setDns(dns: DnsSettings) {
        require(dns.valid())
        context.appDataStore.edit {
            it[Keys.DNS_PRIMARY] = dns.primary.trim()
            it[Keys.DNS_SECONDARY] = dns.secondary.trim()
        }
    }

    suspend fun setRouting(routing: AppRouting) {
        require(routing.valid())
        context.appDataStore.edit {
            it[Keys.ROUTING_MODE] = routing.mode.name
            it[Keys.ROUTING_PACKAGES] = routing.packages
        }
    }

    suspend fun setCore(core: CoreType) {
        context.appDataStore.edit { it[Keys.CORE] = core.name }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.appDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setAutoUpdateOnLaunch(enabled: Boolean) {
        context.appDataStore.edit { it[Keys.AUTO_UPDATE_ON_LAUNCH] = enabled }
    }

    suspend fun setSelectedServerId(serverId: Long?) {
        context.appDataStore.edit { prefs ->
            if (serverId == null) {
                prefs.remove(Keys.SELECTED_SERVER_ID)
            } else {
                prefs[Keys.SELECTED_SERVER_ID] = serverId
            }
        }
    }

    suspend fun updateSyncResult(timestampMillis: Long?, error: String?) {
        context.appDataStore.edit { prefs ->
            if (timestampMillis != null && timestampMillis > 0L) {
                prefs[Keys.LAST_SYNC_TIME_MILLIS] = timestampMillis
            }
            if (error.isNullOrBlank()) {
                prefs.remove(Keys.LAST_SYNC_ERROR)
            } else {
                prefs[Keys.LAST_SYNC_ERROR] = error
            }
        }
    }
}
