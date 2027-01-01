package com.example.data.repository

import com.example.Config
import com.example.data.local.AppDao
import com.example.data.local.MANAGED_SOURCE_URL
import com.example.data.local.AppLanguage
import com.example.data.local.AppRouting
import com.example.data.local.DnsSettings
import com.example.data.local.VpnProtocol
import com.example.data.local.isDirectConfig
import com.example.data.local.PreferencesRepository
import com.example.data.local.ServerConfigEntity
import com.example.data.local.SourceOrigin
import com.example.data.local.SubscriptionSourceEntity
import com.example.data.local.UserPreferences
import com.example.data.parser.SubscriptionParser
import com.example.data.ping.PingResult
import com.example.data.ping.PingTarget
import com.example.data.ping.TcpPingTester
import com.example.data.remote.FetchErrorCode
import com.example.data.remote.FetchResult
import com.example.data.remote.SubscriptionFetcher
import com.example.data.remote.UrlValidator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface AddSourceResult {
    data class Added(val sourceId: Long) : AddSourceResult
    data object InvalidUrl : AddSourceResult
    data object DuplicateUrl : AddSourceResult
}

data class SyncSummary(
    val manifestSuccess: Boolean,
    val remoteSourcesCount: Int,
    val totalServersLoaded: Int,
    val failedSourcesCount: Int,
    val errorSummary: String?,
    val timestampMillis: Long,
)

/**
 * Coordinates remote manifest synchronization, offline Room cache retention, user-owned local
 * subscription CRUD, and concurrent TCP ping updates.
 */
class VpnDataRepository(
    private val dao: AppDao,
    private val preferences: PreferencesRepository,
    private val fetcher: SubscriptionFetcher,
    private val pingTester: TcpPingTester,
    val managedMode: Boolean = false,
) {
    private val syncMutex = Mutex()

    // Never expose cached managed credentials before validation in this process.
    private val managedReady = MutableStateFlow(false)
    private fun allowed(source: SubscriptionSourceEntity, ready: Boolean): Boolean =
        when (source.origin) {
            SourceOrigin.MANAGED.name -> managedMode && ready
            SourceOrigin.REMOTE.name -> !managedMode
            SourceOrigin.LOCAL.name -> true
            else -> false
        }

    val sourcesFlow: Flow<List<SubscriptionSourceEntity>> =
        combine(dao.observeAllSources(), managedReady) { sources, ready -> sources.filter { allowed(it, ready) } }
    val enabledServersFlow: Flow<List<ServerConfigEntity>> =
        combine(dao.observeEnabledServers(), sourcesFlow) { servers, sources ->
            val ids = sources.filter { it.enabled }.map { it.id }.toSet()
            servers.filter { it.sourceId in ids }.distinctBy { it.fingerprint }
        }

    suspend fun getConnectableServer(id: Long): ServerConfigEntity? {
        val server = dao.getServerById(id) ?: return null
        val source = dao.getSourceById(server.sourceId) ?: return null
        return server.takeIf { source.enabled && allowed(source, managedReady.value) }
    }

    suspend fun prepareManagedMode() = syncMutex.withLock {
        check(managedMode)
        managedReady.value = false
        dao.getSourcesByOrigin(SourceOrigin.REMOTE.name).forEach { dao.deleteSourceById(it.id) }
        dao.getSourceByUrl(MANAGED_SOURCE_URL)?.let { dao.setSourceEnabled(it.id, false) }
    }

    suspend fun disableManagedConfigs() {
        managedReady.value = false
        syncMutex.withLock {
            dao.getSourceByUrl(MANAGED_SOURCE_URL)?.let { dao.setSourceEnabled(it.id, false) }
        }
    }

    suspend fun clearManagedConfigs() {
        managedReady.value = false
        syncMutex.withLock {
            dao.getSourcesByOrigin(SourceOrigin.MANAGED.name).forEach { dao.deleteSourceById(it.id) }
        }
    }

    suspend fun updateManagedSourceLabel(label: String) = syncMutex.withLock {
        dao.updateSourceNameByUrl(MANAGED_SOURCE_URL, label)
    }

    suspend fun replaceManagedConfigs(configs: List<String>): Int = syncMutex.withLock {
        check(managedMode)
        managedReady.value = false
        val parsed = configs.map { raw ->
            require(raw.startsWith("vless://"))
            requireNotNull(SubscriptionParser.parseSingleLine(raw))
        }
        val entities = SubscriptionParser.toEntities(0, parsed)
        check(entities.size == configs.size)
        val count = dao.replaceManagedSource(entities, System.currentTimeMillis())
        managedReady.value = count > 0
        count
    }
    val preferencesFlow: Flow<UserPreferences> = preferences.preferencesFlow

    /**
     * Full remote sync:
     * 1. Fetches JSON manifest from [Config.SOURCES_URL].
     * 2. If manifest fetch fails, preserves ALL cached remote and local sources and records error.
     * 3. If manifest succeeds, syncs remote sources strictly:
     *    - Removes remote sources absent from the manifest (CASCADE deletes their configs).
     *    - Updates enabled/name for existing remote sources; disables/clears configs for disabled ones.
     *    - Never touches or deletes LOCAL sources.
     * 4. Fetches enabled remote and local sources; on individual failure, keeps cached configs.
     */
    suspend fun syncAll(sourcesUrl: String = Config.SOURCES_URL): SyncSummary = syncMutex.withLock {
        val now = System.currentTimeMillis()
        val previousLatencies = dao.getAllLatencies().associateBy { it.fingerprint }
        var failedCount = 0
        var manifestSuccess = false
        var manifestError: String? = null

        if (managedMode) {
            dao.getSourcesByOrigin(SourceOrigin.REMOTE.name).forEach { dao.deleteSourceById(it.id) }
        }
        val manifestResult = if (managedMode || sourcesUrl.isBlank()) null else fetcher.fetchSourcesManifest(sourcesUrl)
        when (manifestResult) {
            null -> Unit
            is FetchResult.Failure -> {
                manifestSuccess = false
                manifestError = when (manifestResult.errorCode) {
                    FetchErrorCode.EMPTY_URL -> "EMPTY_SOURCES_URL"
                    FetchErrorCode.INSECURE_URL -> "INSECURE_URL"
                    FetchErrorCode.INVALID_JSON -> "INVALID_MANIFEST_JSON"
                    FetchErrorCode.HTTP_ERROR -> "HTTP_${manifestResult.detail.removePrefix("HTTP ")}"
                    FetchErrorCode.PAYLOAD_TOO_LARGE -> "PAYLOAD_TOO_LARGE"
                    FetchErrorCode.EMPTY_RESPONSE -> "EMPTY_RESPONSE"
                    FetchErrorCode.NETWORK_ERROR -> "NETWORK_UNREACHABLE"
                }
            }

            is FetchResult.Success -> {
                manifestSuccess = true
                val validRemoteItems = manifestResult.data.sources
                    .filter { UrlValidator.isValidHttpsUrl(it.url) }
                    .distinctBy { it.url.trim() }

                val manifestUrls = validRemoteItems.map { it.url.trim() }.toSet()
                val existingRemote = dao.getSourcesByOrigin(SourceOrigin.REMOTE.name)

                // Delete remote sources removed from the manifest (CASCADE deletes their configs)
                existingRemote.forEach { existing ->
                    if (existing.url !in manifestUrls) {
                        dao.deleteSourceById(existing.id)
                    }
                }

                val existingByUrl = existingRemote.associateBy { it.url }
                validRemoteItems.forEach { item ->
                    val normalizedUrl = item.url.trim()
                    val displayName = item.name.trim().ifEmpty { normalizedUrl }
                    val existing = existingByUrl[normalizedUrl]
                    if (existing == null) {
                        // A locally added source owns its URL and must never be changed by remote sync.
                        if (dao.getSourceByUrl(normalizedUrl) != null) return@forEach
                        dao.insertSource(
                            SubscriptionSourceEntity(
                                name = displayName,
                                url = normalizedUrl,
                                origin = SourceOrigin.REMOTE.name,
                                enabled = item.enabled,
                            ),
                        )
                    } else {
                        val updated = existing.copy(
                            name = displayName,
                            enabled = item.enabled,
                        )
                        dao.updateSource(updated)
                        if (!item.enabled) {
                            // Disabled remote source: drop its cached configs cleanly
                            dao.deleteServersForSource(existing.id)
                            dao.updateSourceSyncMeta(existing.id, 0, now, null)
                        }
                    }
                }
            }
        }

        // Refresh all currently enabled sources (both REMOTE and LOCAL).
        // Disabled sources have their servers excluded via SQL query (and cleared for remote).
        val allSources = dao.getAllSources()
        val remoteCount = allSources.count { it.origin == SourceOrigin.REMOTE.name }
        val enabledSources = allSources.filter { it.enabled && allowed(it, managedReady.value) }
        var totalLoaded = 0

        enabledSources.forEach { source ->
            if (source.isDirectConfig || source.origin == SourceOrigin.MANAGED.name) {
                totalLoaded += source.serverCount
                return@forEach
            }
            val fetch = fetcher.fetchHttpsText(source.url)
            when (fetch) {
                is FetchResult.Failure -> {
                    failedCount++
                    dao.updateSourceSyncMeta(
                        sourceId = source.id,
                        count = source.serverCount,
                        timestamp = source.lastUpdatedMillis,
                        error = fetch.errorCode.name,
                    )
                }

                is FetchResult.Success -> {
                    val parsed = SubscriptionParser.parseSubscription(fetch.data)
                    if (parsed.isEmpty()) {
                        failedCount++
                        dao.updateSourceSyncMeta(source.id, source.serverCount, source.lastUpdatedMillis, "INVALID_SUBSCRIPTION")
                        return@forEach
                    }
                    val entities = SubscriptionParser.toEntities(source.id, parsed).map { entity ->
                        val prev = previousLatencies[entity.fingerprint]
                        if (prev != null) {
                            entity.copy(
                                latencyMs = prev.latencyMs,
                                lastPingMillis = prev.lastPingMillis,
                            )
                        } else {
                            entity
                        }
                    }
                    val insertedCount = dao.replaceServersForSource(source.id, entities)
                    totalLoaded += insertedCount
                    dao.updateSourceSyncMeta(
                        sourceId = source.id,
                        count = insertedCount,
                        timestamp = now,
                        error = null,
                    )
                }
            }
        }

        val combinedError = when {
            manifestError != null -> manifestError
            failedCount > 0 -> "PARTIAL_FETCH_ERROR:$failedCount"
            else -> null
        }

        val savedTimestamp = if (manifestSuccess || (enabledSources.isNotEmpty() && failedCount < enabledSources.size)) {
            now
        } else {
            null
        }
        preferences.updateSyncResult(savedTimestamp, combinedError)

        SyncSummary(
            manifestSuccess = manifestSuccess,
            remoteSourcesCount = remoteCount,
            totalServersLoaded = totalLoaded,
            failedSourcesCount = failedCount,
            errorSummary = combinedError,
            timestampMillis = now,
        )
    }

    suspend fun refreshSingleSource(sourceId: Long): Boolean {
        val source = dao.getAllSources().firstOrNull { it.id == sourceId } ?: return false
        if (!source.enabled || !allowed(source, managedReady.value) || source.origin == SourceOrigin.MANAGED.name) return false
        if (source.isDirectConfig) return true
        val previousLatencies = dao.getAllLatencies().associateBy { it.fingerprint }
        val fetch = fetcher.fetchHttpsText(source.url)
        val now = System.currentTimeMillis()
        return when (fetch) {
            is FetchResult.Failure -> {
                dao.updateSourceSyncMeta(
                    sourceId = source.id,
                    count = source.serverCount,
                    timestamp = source.lastUpdatedMillis,
                    error = fetch.errorCode.name,
                )
                false
            }

            is FetchResult.Success -> {
                val parsed = SubscriptionParser.parseSubscription(fetch.data)
                if (parsed.isEmpty()) {
                    dao.updateSourceSyncMeta(source.id, source.serverCount, source.lastUpdatedMillis, "INVALID_SUBSCRIPTION")
                    return false
                }
                val entities = SubscriptionParser.toEntities(source.id, parsed).map { entity ->
                    val prev = previousLatencies[entity.fingerprint]
                    if (prev != null) {
                        entity.copy(
                            latencyMs = prev.latencyMs,
                            lastPingMillis = prev.lastPingMillis,
                        )
                    } else {
                        entity
                    }
                }
                val insertedCount = dao.replaceServersForSource(source.id, entities)
                dao.updateSourceSyncMeta(source.id, insertedCount, now, null)
                preferences.updateSyncResult(now, null)
                true
            }
        }
    }

    suspend fun addLocalSource(name: String, rawUrl: String): AddSourceResult {
        val trimmedUrl = rawUrl.trim()
        if (!UrlValidator.isValidHttpsUrl(trimmedUrl)) {
            return AddSourceResult.InvalidUrl
        }
        val existing = dao.getSourceByUrl(trimmedUrl)
        if (existing != null) {
            return AddSourceResult.DuplicateUrl
        }
        val cleanName = name.trim().ifEmpty { "Local Source" }
        val id = dao.insertSource(
            SubscriptionSourceEntity(
                name = cleanName,
                url = trimmedUrl,
                origin = SourceOrigin.LOCAL.name,
                enabled = true,
            ),
        )
        return if (id == -1L) AddSourceResult.DuplicateUrl else AddSourceResult.Added(id)
    }

    suspend fun importQr(payload: String): AddSourceResult {
        val value = payload.trim()
        if (value.length > 16384) return AddSourceResult.InvalidUrl
        if (UrlValidator.isValidHttpsUrl(value)) return addLocalSource("QR Subscription", value)
        if (VpnProtocol.fromScheme(value) == null || value.contains('\n') || value.contains('\r')) {
            return AddSourceResult.InvalidUrl
        }
        val parsed = SubscriptionParser.parseSingleLine(value) ?: return AddSourceResult.InvalidUrl
        val entity = SubscriptionParser.toEntities(0, listOf(parsed)).single()
        val source = SubscriptionSourceEntity(
            name = "QR · ${entity.protocol}",
            url = "local-config:${entity.fingerprint}",
            origin = SourceOrigin.LOCAL.name,
            serverCount = 1,
            lastUpdatedMillis = System.currentTimeMillis(),
        )
        val id = dao.insertDirectConfig(source, entity)
        return if (id == -1L) AddSourceResult.DuplicateUrl else AddSourceResult.Added(id)
    }

    suspend fun setDns(dns: DnsSettings) = preferences.setDns(dns)
    suspend fun setRouting(routing: AppRouting) = preferences.setRouting(routing)

    suspend fun toggleSourceEnabled(sourceId: Long, enabled: Boolean) {
        val source = dao.getSourceById(sourceId) ?: return
        if (source.origin == SourceOrigin.MANAGED.name || !allowed(source, managedReady.value)) return
        dao.setSourceEnabled(sourceId, enabled)
    }

    suspend fun deleteLocalSource(sourceId: Long) {
        val source = dao.getAllSources().firstOrNull { it.id == sourceId } ?: return
        if (source.origin == SourceOrigin.LOCAL.name) {
            dao.deleteSourceById(sourceId)
        }
    }

    suspend fun selectServer(serverId: Long?) {
        preferences.setSelectedServerId(serverId)
    }

    suspend fun setLanguage(language: AppLanguage) {
        preferences.setLanguage(language)
    }

    suspend fun setCore(core: com.example.vpn.CoreType) { preferences.setCore(core) }

    suspend fun setAutoUpdateOnLaunch(enabled: Boolean) {
        preferences.setAutoUpdateOnLaunch(enabled)
    }

    suspend fun testAllServers(
        servers: List<ServerConfigEntity>,
        onProgress: suspend (completed: Int, total: Int) -> Unit,
    ): List<PingResult> {
        val targets = servers.map { PingTarget(it.id, it.host, it.port) }
        return pingTester.measureAll(targets) { result, done, total ->
            dao.updateServerLatency(result.serverId, result.latencyMs, result.timestampMillis)
            onProgress(done, total)
        }
    }

    suspend fun testSingleServer(server: ServerConfigEntity): PingResult {
        val result = pingTester.measureSingle(PingTarget(server.id, server.host, server.port))
        dao.updateServerLatency(result.serverId, result.latencyMs, result.timestampMillis)
        return result
    }
}
