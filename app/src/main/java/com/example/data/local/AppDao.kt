package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {
    @Query("SELECT * FROM subscription_sources ORDER BY origin DESC, id ASC")
    fun observeAllSources(): Flow<List<SubscriptionSourceEntity>>

    @Query("SELECT * FROM subscription_sources")
    suspend fun getAllSources(): List<SubscriptionSourceEntity>

    @Query("SELECT * FROM subscription_sources WHERE origin = :origin")
    suspend fun getSourcesByOrigin(origin: String): List<SubscriptionSourceEntity>

    @Query("SELECT * FROM subscription_sources WHERE url = :url LIMIT 1")
    suspend fun getSourceByUrl(url: String): SubscriptionSourceEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSource(source: SubscriptionSourceEntity): Long

    @Update
    suspend fun updateSource(source: SubscriptionSourceEntity)

    @Query("UPDATE subscription_sources SET enabled = :enabled WHERE id = :sourceId")
    suspend fun setSourceEnabled(sourceId: Long, enabled: Boolean)

    @Query("UPDATE subscription_sources SET serverCount = :count, lastUpdatedMillis = :timestamp, lastError = :error WHERE id = :sourceId")
    suspend fun updateSourceSyncMeta(sourceId: Long, count: Int, timestamp: Long, error: String?)

    @Query("DELETE FROM subscription_sources WHERE id = :sourceId")
    suspend fun deleteSourceById(sourceId: Long)

    @Query(
        """
        SELECT s.* FROM server_configs s
        INNER JOIN subscription_sources src ON s.sourceId = src.id
        WHERE src.enabled = 1
        ORDER BY s.locationNameEn ASC, s.remark ASC
        """
    )
    fun observeEnabledServers(): Flow<List<ServerConfigEntity>>

    @Query(
        """
        SELECT s.* FROM server_configs s
        INNER JOIN subscription_sources src ON s.sourceId = src.id
        WHERE src.enabled = 1
        """
    )
    suspend fun getEnabledServers(): List<ServerConfigEntity>

    @Query("SELECT * FROM server_configs WHERE sourceId = :sourceId")
    suspend fun getServersForSource(sourceId: Long): List<ServerConfigEntity>

    @Query("SELECT * FROM server_configs WHERE id = :serverId LIMIT 1")
    suspend fun getServerById(serverId: Long): ServerConfigEntity?

    @Query("SELECT fingerprint, latencyMs, lastPingMillis FROM server_configs")
    suspend fun getAllLatencies(): List<ServerLatencyTuple>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertServersIgnore(servers: List<ServerConfigEntity>): List<Long>

    @Query("DELETE FROM server_configs WHERE sourceId = :sourceId")
    suspend fun deleteServersForSource(sourceId: Long)

    @Query("UPDATE server_configs SET latencyMs = :latencyMs, lastPingMillis = :timestamp WHERE id = :serverId")
    suspend fun updateServerLatency(serverId: Long, latencyMs: Int, timestamp: Long)

    @Transaction
    suspend fun replaceServersForSource(sourceId: Long, newServers: List<ServerConfigEntity>): Int {
        deleteServersForSource(sourceId)
        if (newServers.isEmpty()) return 0
        val insertedIds = insertServersIgnore(newServers)
        return insertedIds.count { it != -1L }
    }
}

data class ServerLatencyTuple(
    val fingerprint: String,
    val latencyMs: Int?,
    val lastPingMillis: Long,
)
