package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.AppLanguage
import com.example.data.remote.AccountSummary
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.stringsFor
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.AccountScreen
import com.example.ui.viewmodel.AccountViewModel
import com.example.ui.screens.ServersScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SourcesScreen
import com.example.ui.theme.AvatarPingTheme
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.ObsidianSurface
import com.example.ui.viewmodel.AppDestination
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.UiEvent
import com.example.vpn.AvatarPingVpnService
import com.example.vpn.VpnConnectionStatus
import com.example.vpn.VpnFailure
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AvatarPingApp).container
        val appContext = applicationContext
        setContent {
            AvatarPingTheme {
                val mainViewModel: MainViewModel = viewModel(
                    factory = MainViewModel.Factory(
                        repository = container.repository,
                        vpnCoreEngine = container.vpnCoreEngine,
                    ),
                )
                val accountViewModel: AccountViewModel? = if (Config.ACCOUNT_MODE) viewModel(
                    factory = AccountViewModel.Factory(
                        api = container.accountApi,
                        sessions = container.accountSessions,
                        repository = container.repository,
                        stopVpn = {
                            val status = container.vpnCoreEngine.status.value
                            if (status is VpnConnectionStatus.Connected || status is VpnConnectionStatus.Connecting) {
                                runCatching {
                                    appContext.startService(Intent(appContext, AvatarPingVpnService::class.java).apply {
                                        action = AvatarPingVpnService.ACTION_STOP
                                    })
                                }
                            }
                        },
                    ),
                ) else null
                AvatarPingRoot(viewModel = mainViewModel, accountViewModel = accountViewModel)
            }
        }
    }
}

private data class NavItemSpec(
    val destination: AppDestination,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

@Composable
private fun AvatarPingRoot(viewModel: MainViewModel, accountViewModel: AccountViewModel?) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val accountState = accountViewModel?.state?.collectAsStateWithLifecycle()?.value
    var currentDestination by rememberSaveable { mutableStateOf(
        if (accountViewModel != null) AppDestination.ACCOUNT else AppDestination.HOME
    ) }
    LaunchedEffect(currentDestination) {
        if (currentDestination == AppDestination.ACCOUNT) accountViewModel?.refresh()
    }
    var pendingServerIdToStart by rememberSaveable { mutableStateOf<Long?>(null) }

    val strings = stringsFor(uiState.preferences.language)
    val layoutDirection = if (uiState.preferences.language == AppLanguage.PERSIAN) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }

    val startVpnService: (Long) -> Unit = remember(context) {
        { serverId ->
            val serviceIntent = Intent(context, AvatarPingVpnService::class.java).apply {
                action = AvatarPingVpnService.ACTION_START
                putExtra(AvatarPingVpnService.EXTRA_SERVER_ID, serverId)
            }
            try {
                ContextCompat.startForegroundService(context, serviceIntent)
            } catch (_: Exception) {
                (context.applicationContext as AvatarPingApp).container.vpnCoreEngine.reportFailure(VpnFailure.SERVICE)
            }
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val serverId = pendingServerIdToStart
        pendingServerIdToStart = null
        if (result.resultCode == Activity.RESULT_OK && serverId != null) {
            startVpnService(serverId)
        } else {
            coroutineScope.launch {
                snackbarHostState.showSnackbar(strings.vpnPermissionDenied)
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        val serverId = pendingServerIdToStart ?: return@rememberLauncherForActivityResult
        val prepareIntent = VpnService.prepare(context)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            pendingServerIdToStart = null
            startVpnService(serverId)
        }
    }

    val triggerVpnCheckAndStart: () -> Unit = {
        val selected = uiState.selectedServer
        if (uiState.vpnStatus is VpnConnectionStatus.Connected ||
            uiState.vpnStatus is VpnConnectionStatus.Connecting) {
            context.startService(Intent(context, AvatarPingVpnService::class.java).apply {
                action = AvatarPingVpnService.ACTION_STOP
            })
        } else if (selected == null) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar(strings.selectServerFirstToast)
            }
        } else {
            pendingServerIdToStart = selected.id
            val needsNotificationPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED

            if (needsNotificationPermission) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val prepareIntent = VpnService.prepare(context)
                if (prepareIntent != null) {
                    vpnPermissionLauncher.launch(prepareIntent)
                } else {
                    pendingServerIdToStart = null
                    startVpnService(selected.id)
                }
            }
        }
    }

    LaunchedEffect(viewModel, strings) {
        viewModel.events.collect { event ->
            val msg = when (event) {
                is UiEvent.SyncDone -> {
                    if (event.errorCode == null) {
                        strings.syncSuccessMessage(event.serverCount)
                    } else {
                        strings.cacheRetainedPrefix + strings.errorCodeMessage(event.errorCode)
                    }
                }
                is UiEvent.LocalSourceAdded -> strings.sourceAddedSuccess
                is UiEvent.LocalSourceDeleted -> strings.sourceDeleted
                is UiEvent.SourceRefreshed -> {
                    if (event.success) strings.refreshSourceSuccess else strings.refreshSourceFailed
                }
                is UiEvent.QrImported -> when (event.result) {
                    "ADDED" -> if (strings.language == AppLanguage.PERSIAN) "QR با موفقیت افزوده شد" else "QR imported"
                    "DUPLICATE" -> strings.duplicateSourceUrlError
                    else -> if (strings.language == AppLanguage.PERSIAN) "QR حاوی کانفیگ معتبر یا لینک HTTPS نیست" else "QR does not contain a supported config or HTTPS link"
                }
                UiEvent.NetworkSettingsSaved -> if (strings.language == AppLanguage.PERSIAN)
                    "ذخیره شد؛ برای اعمال، دوباره متصل شوید" else "Saved; reconnect to apply"
            }
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Back handler on secondary tabs returns to Home first
    BackHandler(enabled = currentDestination != AppDestination.HOME) {
        currentDestination = AppDestination.HOME
    }

    val navItems = remember(strings, accountViewModel) {
        listOf(
            NavItemSpec(AppDestination.HOME, strings.navHome, Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
            NavItemSpec(AppDestination.SERVERS, strings.navServers, Icons.Rounded.Dns, Icons.Outlined.Dns, "nav_servers"),
            NavItemSpec(AppDestination.SOURCES, strings.navSources, Icons.Rounded.CloudSync, Icons.Outlined.CloudSync, "nav_sources"),
        ) + (if (accountViewModel != null) listOf(
            NavItemSpec(AppDestination.ACCOUNT, if (strings.language == AppLanguage.PERSIAN) "حساب" else "Account",
                Icons.Rounded.Person, Icons.Outlined.Person, "nav_account")
        ) else emptyList()) + listOf(
            NavItemSpec(AppDestination.SETTINGS, strings.navSettings, Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings"),
        )
    }

    CompositionLocalProvider(
        LocalAppStrings provides strings,
        LocalLayoutDirection provides layoutDirection,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 600.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!useNavRail) {
                        NavigationBar(
                            containerColor = ObsidianSurface,
                            windowInsets = WindowInsets.navigationBars,
                        ) {
                            navItems.forEach { item ->
                                val selected = currentDestination == item.destination
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentDestination = item.destination },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label,
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = item.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = CyanPrimary,
                                        selectedTextColor = CyanPrimary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    modifier = Modifier.testTag(item.testTag),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (useNavRail) {
                        NavigationRail(containerColor = ObsidianSurface) {
                            navItems.forEach { item ->
                                val selected = currentDestination == item.destination
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentDestination = item.destination },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label,
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = item.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                        )
                                    },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = CyanPrimary,
                                        selectedTextColor = CyanPrimary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    modifier = Modifier.testTag(item.testTag),
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        when (currentDestination) {
                            AppDestination.HOME -> {
                                val traffic by viewModel.traffic.collectAsStateWithLifecycle()
                                HomeScreen(
                                uiState = uiState,
                                traffic = traffic,
                                onConnectClick = triggerVpnCheckAndStart,
                                onUpdateClick = { viewModel.syncAll(); accountViewModel?.refresh() },
                                onOpenServers = { currentDestination = AppDestination.SERVERS },
                                onTestSelectedServer = viewModel::testSingleServer,
                                )
                            }

                            AppDestination.SERVERS -> ServersScreen(
                                uiState = uiState,
                                onSearchChange = viewModel::setSearchQuery,
                                onToggleSortByLatency = viewModel::toggleSortByLatency,
                                onTestAll = viewModel::testAllServers,
                                onSelectServer = { server ->
                                    viewModel.selectServer(server.id)
                                    currentDestination = AppDestination.HOME
                                },
                                onOpenSources = { currentDestination = AppDestination.SOURCES },
                            )

                            AppDestination.SOURCES -> SourcesScreen(
                                uiState = uiState,
                                onRefreshAll = { viewModel.syncAll(); accountViewModel?.refresh() },
                                onRefreshSingle = viewModel::refreshSource,
                                onToggleSource = viewModel::toggleSourceEnabled,
                                onAddLocalSource = viewModel::addLocalSource,
                                onClearAddError = viewModel::clearAddSourceError,
                                onDeleteLocalSource = viewModel::deleteLocalSource,
                                onImportQr = viewModel::importQr,
                                onOpenAccount = if (accountViewModel != null) ({ currentDestination = AppDestination.ACCOUNT }) else null,
                                accountSummary = accountState?.summary,
                            )

                            AppDestination.ACCOUNT -> {
                                if (accountViewModel != null && accountState != null) {
                                    AccountScreen(
                                        state = accountState,
                                        onRequestCode = accountViewModel::requestCode,
                                        onEnterReceivedCode = accountViewModel::enterReceivedCode,
                                        onVerify = accountViewModel::verify,
                                        onChangeEmail = accountViewModel::changeEmail,
                                        onRefresh = accountViewModel::refresh,
                                        onLogout = accountViewModel::logout,
                                        onOpenServers = { currentDestination = AppDestination.SERVERS },
                                        onCreateInvoice = accountViewModel::createInvoice,
                                        onRefreshInvoice = accountViewModel::refreshInvoice,
                                    )
                                }
                            }

                            AppDestination.SETTINGS -> SettingsScreen(
                                uiState = uiState,
                                onLanguageChange = viewModel::setLanguage,
                                onAutoUpdateChange = viewModel::setAutoUpdateOnLaunch,
                                onCoreChange = viewModel::setCore,
                                onDnsChange = viewModel::setDns,
                                onRoutingChange = viewModel::setRouting,
                            )
                        }
                    }
                }
            }
        }
    }
}
