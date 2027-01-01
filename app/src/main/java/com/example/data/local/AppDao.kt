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

    @Query("SELECT * FROM subscription_sources WHERE id = :sourceId LIMIT 1")
    suspend fun getSourceById(sourceId: Long): SubscriptionSourceEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSource(source: SubscriptionSourceEntity): Long

    @Update
    suspend fun updateSource(source: SubscriptionSourceEntity)

    @Query("UPDATE subscription_sources SET enabled = :enabled WHERE id = :sourceId")
    suspend fun setSourceEnabled(sourceId: Long, enabled: Boolean)

    @Query("UPDATE subscription_sources SET name = :name WHERE url = :url")
    suspend fun updateSourceNameByUrl(url: String, name: String)

    @Query("UPDATE subscription_sources SET serverCount = :count, lastUpdatedMillis = :timestamp, lastError = :error WHERE id = :sourceId")
    suspend fun updateSourceSyncMeta(sourceId: Long, count: Int, timestamp: Long, error: String?)

    @Query("DELETE FROM subscription_sources WHERE id = :sourceId")
    suspend fun deleteSourceById(sourceId: Long)

    @Query(
        """
        SELECT s.* FROM server_configs s
        INNER JOIN subscription_sources src ON s.sourceId = src.id
        WHERE src.enabled = 1
        ORDER BY CASE WHEN src.origin = 'LOCAL' THEN 0 ELSE 1 END, s.locationNameEn ASC, s.remark ASC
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

    @Update
    suspend fun updateServers(servers: List<ServerConfigEntity>)

    @Query("DELETE FROM server_configs WHERE id = :id")
    suspend fun deleteServerById(id: Long)

    @Query("DELETE FROM server_configs WHERE sourceId = :sourceId")
    suspend fun deleteServersForSource(sourceId: Long)

    @Query("UPDATE server_configs SET latencyMs = :latencyMs, lastPingMillis = :timestamp WHERE id = :serverId")
    suspend fun updateServerLatency(serverId: Long, latencyMs: Int, timestamp: Long)

    @Transaction
    suspend fun replaceManagedSource(servers: List<ServerConfigEntity>, now: Long): Int {
        val old = getSourceByUrl(MANAGED_SOURCE_URL)
        check(old == null || old.origin == SourceOrigin.MANAGED.name)
        if (servers.isEmpty()) {
            old?.let { deleteSourceById(it.id) }
            return 0
        }
        val id = old?.id ?: insertSource(SubscriptionSourceEntity(
            name = "Avatar Ping", url = MANAGED_SOURCE_URL,
            origin = SourceOrigin.MANAGED.name, enabled = false,
        ))
        check(id > 0)
        val count = replaceServersForSource(id, servers.map { it.copy(sourceId = id) })
        check(count > 0)
        updateSourceSyncMeta(id, count, now, null)
        setSourceEnabled(id, true)
        return count
    }

    @Transaction
    suspend fun insertDirectConfig(source: SubscriptionSourceEntity, server: ServerConfigEntity): Long {
        val id = insertSource(source)
        if (id == -1L) return id
        check(insertServersIgnore(listOf(server.copy(sourceId = id))).single() != -1L)
        return id
    }

    @Transaction
    suspend fun replaceServersForSource(sourceId: Long, newServers: List<ServerConfigEntity>): Int {
        val previous = getServersForSource(sourceId).associateBy { it.fingerprint }
        val incoming = newServers.distinctBy { it.fingerprint }
        val fingerprints = incoming.mapTo(HashSet()) { it.fingerprint }
        previous.values.filter { it.fingerprint !in fingerprints }.forEach { deleteServerById(it.id) }
        val updates = incoming.mapNotNull { server ->
            previous[server.fingerprint]?.let { old ->
                server.copy(id = old.id, latencyMs = old.latencyMs, lastPingMillis = old.lastPingMillis)
            }
        }
        if (updates.isNotEmpty()) updateServers(updates)
        val additions = incoming.filter { it.fingerprint !in previous }
        val inserted = if (additions.isEmpty()) 0 else insertServersIgnore(additions).count { it != -1L }
        return updates.size + inserted
    }
}

data class ServerLatencyTuple(
    val fingerprint: String,
    val latencyMs: Int?,
    val lastPingMillis: Long,
)
