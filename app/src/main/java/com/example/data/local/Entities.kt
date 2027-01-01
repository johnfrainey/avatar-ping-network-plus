package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SourceOrigin {
    REMOTE,
    LOCAL,
    MANAGED,
}

enum class VpnProtocol(val schemePrefix: String, val displayLabel: String) {
    VMESS("vmess://", "VMESS"),
    VLESS("vless://", "VLESS"),
    TROJAN("trojan://", "TROJAN"),
    SHADOWSOCKS("ss://", "SS"),
    ;

    companion object {
        fun fromScheme(raw: String): VpnProtocol? {
            val lower = raw.trim().lowercase()
            return entries.firstOrNull { lower.startsWith(it.schemePrefix) }
        }
    }
}

@Entity(
    tableName = "subscription_sources",
    indices = [Index(value = ["url"], unique = true)],
)
data class SubscriptionSourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val url: String,
    val origin: String, // SourceOrigin.name
    val enabled: Boolean = true,
    val serverCount: Int = 0,
    val lastUpdatedMillis: Long = 0L,
    val lastError: String? = null,
)

const val MANAGED_SOURCE_URL = "managed-account:avatar"

val SubscriptionSourceEntity.isDirectConfig: Boolean
    get() = origin == SourceOrigin.LOCAL.name && url.startsWith("local-config:")

@Entity(
    tableName = "server_configs",
    foreignKeys = [
        ForeignKey(
            entity = SubscriptionSourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["sourceId"]),
        Index(value = ["sourceId", "fingerprint"], unique = true),
    ],
)
data class ServerConfigEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceId: Long,
    val fingerprint: String,
    val protocol: String, // VpnProtocol.name
    val remark: String,
    val host: String,
    val port: Int,
    val locationCode: String, // ISO 3166-1 alpha-2 or "UNKNOWN"
    val locationNameEn: String, // English name or "Unknown"
    val locationNameFa: String, // Persian name or "نامشخص"
    val flagEmoji: String, // Flag emoji or empty string if unknown
    val rawUri: String,
    val latencyMs: Int? = null, // null = untested, -1 = timeout/unreachable, >=0 = ms
    val lastPingMillis: Long = 0L,
)
