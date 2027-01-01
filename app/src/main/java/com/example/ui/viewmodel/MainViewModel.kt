package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppLanguage
import com.example.data.local.DnsSettings
import com.example.data.local.AppRouting
import com.example.data.remote.UrlValidator
import com.example.data.local.ServerConfigEntity
import com.example.data.local.SubscriptionSourceEntity
import com.example.data.local.UserPreferences
import com.example.data.repository.AddSourceResult
import com.example.data.repository.VpnDataRepository
import com.example.vpn.VpnConnectionStatus
import com.example.vpn.VpnCoreEngine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppDestination {
    HOME,
    SERVERS,
    SOURCES,
    SETTINGS,
    PAYMENTS,
}

data class LocationGroup(
    val code: String,
    val flagEmoji: String,
    val nameEn: String,
    val nameFa: String,
    val servers: List<ServerConfigEntity>,
)

data class PingProgress(
    val isTesting: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
)

data class MainUiState(
    val preferences: UserPreferences = UserPreferences(),
    val sources: List<SubscriptionSourceEntity> = emptyList(),
    val allServers: List<ServerConfigEntity> = emptyList(),
    val groupedServers: List<LocationGroup> = emptyList(),
    val selectedServer: ServerConfigEntity? = null,
    val searchQuery: String = "",
    val sortByLatency: Boolean = false,
    val isSyncing: Boolean = false,
    val pingProgress: PingProgress = PingProgress(),
    val vpnStatus: VpnConnectionStatus = VpnConnectionStatus.Disconnected,
    val addSourceErrorCode: String? = null,
    val testingSingleServerId: Long? = null,
)

sealed interface UiEvent {
    data class SyncDone(val serverCount: Int, val errorCode: String?) : UiEvent
    data object LocalSourceAdded : UiEvent
    data object LocalSourceDeleted : UiEvent
    data class SourceRefreshed(val success: Boolean) : UiEvent
    data class QrImported(val result: String) : UiEvent
    data object NetworkSettingsSaved : UiEvent
}

private data class LocalFilterState(
    val searchQuery: String = "",
    val sortByLatency: Boolean = false,
    val isSyncing: Boolean = false,
    val pingProgress: PingProgress = PingProgress(),
    val addSourceErrorCode: String? = null,
    val testingSingleServerId: Long? = null,
)

class MainViewModel(
    private val repository: VpnDataRepository,
    private val vpnCoreEngine: VpnCoreEngine,
) : ViewModel() {

    // Keep the one-second telemetry stream separate from server filtering and sorting.
    val traffic = vpnCoreEngine.traffic
    private val localFilter = MutableStateFlow(LocalFilterState())
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val uiState: StateFlow<MainUiState> = combine(
        repository.preferencesFlow,
        repository.sourcesFlow,
        repository.enabledServersFlow,
        vpnCoreEngine.status,
        localFilter,
    ) { prefs, sources, servers, vpnStatus, filter ->
        val selected = servers.firstOrNull { it.id == prefs.selectedServerId }
            ?: servers.firstOrNull()
        val filtered = filterServers(servers, filter.searchQuery)
        val grouped = groupServers(filtered, filter.sortByLatency, prefs.language)
        MainUiState(
            preferences = prefs,
            sources = sources,
            allServers = servers,
            groupedServers = grouped,
            selectedServer = selected,
            searchQuery = filter.searchQuery,
            sortByLatency = filter.sortByLatency,
            isSyncing = filter.isSyncing,
            pingProgress = filter.pingProgress,
            vpnStatus = vpnStatus,
            addSourceErrorCode = filter.addSourceErrorCode,
            testingSingleServerId = filter.testingSingleServerId,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(vpnStatus = vpnCoreEngine.status.value),
    )

    init {
        viewModelScope.launch {
            val initialPrefs = repository.preferencesFlow.first()
            if (initialPrefs.autoUpdateOnLaunch) {
                syncAll()
            }
        }
    }

    fun syncAll() {
        if (localFilter.value.isSyncing) return
        viewModelScope.launch {
            localFilter.value = localFilter.value.copy(isSyncing = true)
            val summary = repository.syncAll()
            localFilter.value = localFilter.value.copy(isSyncing = false)
            _events.emit(
                UiEvent.SyncDone(
                    serverCount = summary.totalServersLoaded,
                    errorCode = summary.errorSummary,
                ),
            )
        }
    }

    fun refreshSource(sourceId: Long) {
        viewModelScope.launch {
            val ok = repository.refreshSingleSource(sourceId)
            _events.emit(UiEvent.SourceRefreshed(ok))
        }
    }

    fun setSearchQuery(query: String) {
        localFilter.value = localFilter.value.copy(searchQuery = query)
    }

    fun toggleSortByLatency() {
        localFilter.value = localFilter.value.copy(sortByLatency = !localFilter.value.sortByLatency)
    }

    fun selectServer(serverId: Long) {
        viewModelScope.launch {
            repository.selectServer(serverId)
        }
    }

    fun testAllServers() {
        val currentServers = uiState.value.allServers
        if (currentServers.isEmpty() || localFilter.value.pingProgress.isTesting) return
        viewModelScope.launch {
            localFilter.value = localFilter.value.copy(
                pingProgress = PingProgress(isTesting = true, completed = 0, total = currentServers.size),
            )
            repository.testAllServers(currentServers) { done, total ->
                localFilter.value = localFilter.value.copy(
                    pingProgress = PingProgress(isTesting = true, completed = done, total = total),
                )
            }
            localFilter.value = localFilter.value.copy(
                pingProgress = PingProgress(isTesting = false, completed = 0, total = 0),
            )
        }
    }

    fun testSingleServer(server: ServerConfigEntity) {
        if (localFilter.value.testingSingleServerId != null) return
        viewModelScope.launch {
            localFilter.value = localFilter.value.copy(testingSingleServerId = server.id)
            repository.testSingleServer(server)
            localFilter.value = localFilter.value.copy(testingSingleServerId = null)
        }
    }

    fun clearAddSourceError() {
        localFilter.value = localFilter.value.copy(addSourceErrorCode = null)
    }

    fun addLocalSource(name: String, url: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            when (val result = repository.addLocalSource(name, url)) {
                is AddSourceResult.InvalidUrl -> {
                    localFilter.value = localFilter.value.copy(addSourceErrorCode = "INVALID_URL")
                }

                is AddSourceResult.DuplicateUrl -> {
                    localFilter.value = localFilter.value.copy(addSourceErrorCode = "DUPLICATE_URL")
                }

                is AddSourceResult.Added -> {
                    localFilter.value = localFilter.value.copy(addSourceErrorCode = null)
                    _events.emit(UiEvent.LocalSourceAdded)
                    onSuccess()
                    // Automatically attempt to fetch the newly added local subscription
                    val ok = repository.refreshSingleSource(result.sourceId)
                    _events.emit(UiEvent.SourceRefreshed(ok))
                }
            }
        }
    }

    fun importQr(payload: String) {
        viewModelScope.launch {
            when (val result = repository.importQr(payload)) {
                AddSourceResult.InvalidUrl -> _events.emit(UiEvent.QrImported("INVALID"))
                AddSourceResult.DuplicateUrl -> _events.emit(UiEvent.QrImported("DUPLICATE"))
                is AddSourceResult.Added -> {
                    _events.emit(UiEvent.QrImported("ADDED"))
                    if (UrlValidator.isValidHttpsUrl(payload.trim())) {
                        _events.emit(UiEvent.SourceRefreshed(repository.refreshSingleSource(result.sourceId)))
                    }
                }
            }
        }
    }

    fun setDns(dns: DnsSettings) {
        if (dns.valid()) viewModelScope.launch {
            repository.setDns(dns)
            _events.emit(UiEvent.NetworkSettingsSaved)
        }
    }

    fun setRouting(routing: AppRouting) {
        if (routing.valid()) viewModelScope.launch {
            repository.setRouting(routing)
            _events.emit(UiEvent.NetworkSettingsSaved)
        }
    }

    fun toggleSourceEnabled(sourceId: Long, enabled: Boolean) {
        viewModelScope.launch {
            repository.toggleSourceEnabled(sourceId, enabled)
        }
    }

    fun deleteLocalSource(sourceId: Long) {
        viewModelScope.launch {
            repository.deleteLocalSource(sourceId)
            _events.emit(UiEvent.LocalSourceDeleted)
        }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            repository.setLanguage(language)
        }
    }

    fun setCore(core: com.example.vpn.CoreType) {
        viewModelScope.launch { repository.setCore(core) }
    }

    fun setAutoUpdateOnLaunch(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoUpdateOnLaunch(enabled)
        }
    }

    private fun filterServers(
        servers: List<ServerConfigEntity>,
        query: String,
    ): List<ServerConfigEntity> {
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return servers
        return servers.filter { server ->
            server.remark.lowercase().contains(trimmed) ||
                server.host.lowercase().contains(trimmed) ||
                server.locationNameEn.lowercase().contains(trimmed) ||
                server.locationNameFa.lowercase().contains(trimmed) ||
                server.protocol.lowercase().contains(trimmed)
        }
    }

    private fun groupServers(
        servers: List<ServerConfigEntity>,
        sortByLatency: Boolean,
        language: AppLanguage,
    ): List<LocationGroup> {
        if (servers.isEmpty()) return emptyList()

        val latencyKey: (ServerConfigEntity) -> Int = { s ->
            when {
                s.latencyMs == null -> Int.MAX_VALUE - 1
                s.latencyMs < 0 -> Int.MAX_VALUE
                else -> s.latencyMs
            }
        }

        return servers
            .groupBy { it.locationCode }
            .entries
            .map { (code, items) ->
                val sample = items.first()
                val sortedItems = if (sortByLatency) {
                    items.sortedWith(compareBy(latencyKey, { it.remark.lowercase() }))
                } else {
                    items.sortedBy { it.remark.lowercase() }
                }
                LocationGroup(
                    code = code,
                    flagEmoji = sample.flagEmoji,
                    nameEn = sample.locationNameEn,
                    nameFa = sample.locationNameFa,
                    servers = sortedItems,
                )
            }
            .sortedWith(
                if (sortByLatency) {
                    compareBy<LocationGroup>(
                        { group -> group.servers.minOfOrNull(latencyKey) ?: Int.MAX_VALUE },
                        { it.code == "UNKNOWN" },
                        { if (language == AppLanguage.PERSIAN) it.nameFa else it.nameEn },
                    )
                } else {
                    compareBy<LocationGroup>(
                        { it.code == "UNKNOWN" },
                        { if (language == AppLanguage.PERSIAN) it.nameFa else it.nameEn },
                    )
                },
            )
    }

    class Factory(
        private val repository: VpnDataRepository,
        private val vpnCoreEngine: VpnCoreEngine,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(repository, vpnCoreEngine) as T
        }
    }
}
