package com.example.data.local

import android.content.Context
import com.example.vpn.CoreType
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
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

data class UserPreferences(
    val core: CoreType = CoreType.XRAY,
    val language: AppLanguage = AppLanguage.PERSIAN,
    val autoUpdateOnLaunch: Boolean = true,
    val selectedServerId: Long? = null,
    val lastSyncTimeMillis: Long = 0L,
    val lastSyncError: String? = null,
)

class PreferencesRepository(private val context: Context) {
    private object Keys {
        val CORE = stringPreferencesKey("core")
        val LANGUAGE = stringPreferencesKey("language")
        val AUTO_UPDATE_ON_LAUNCH = booleanPreferencesKey("auto_update_on_launch")
        val SELECTED_SERVER_ID = longPreferencesKey("selected_server_id")
        val LAST_SYNC_TIME_MILLIS = longPreferencesKey("last_sync_time_millis")
        val LAST_SYNC_ERROR = stringPreferencesKey("last_sync_error")
    }

    val preferencesFlow: Flow<UserPreferences> = context.appDataStore.data.map { prefs ->
        UserPreferences(
            core = CoreType.entries.firstOrNull { it.name == prefs[Keys.CORE] } ?: CoreType.XRAY,
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE]),
            autoUpdateOnLaunch = prefs[Keys.AUTO_UPDATE_ON_LAUNCH] ?: true,
            selectedServerId = prefs[Keys.SELECTED_SERVER_ID],
            lastSyncTimeMillis = prefs[Keys.LAST_SYNC_TIME_MILLIS] ?: 0L,
            lastSyncError = prefs[Keys.LAST_SYNC_ERROR]?.takeIf { it.isNotBlank() },
        )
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
