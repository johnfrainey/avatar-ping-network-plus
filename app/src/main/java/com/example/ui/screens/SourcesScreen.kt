package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.example.data.local.AppLanguage
import com.example.data.local.isDirectConfig
import androidx.compose.material.icons.rounded.QrCodeScanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.SourceOrigin
import com.example.data.local.SubscriptionSourceEntity
import com.example.data.remote.AccountSummary
import com.example.ui.components.SyncErrorBanner
import com.example.ui.components.formatRelativeTimestamp
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.IndigoSecondary
import com.example.ui.theme.MonoCaptionStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.WarningAmber
import com.example.ui.viewmodel.MainUiState

@Composable
fun SourcesScreen(
    uiState: MainUiState,
    onRefreshAll: () -> Unit,
    onRefreshSingle: (Long) -> Unit,
    onToggleSource: (Long, Boolean) -> Unit,
    onAddLocalSource: (name: String, url: String, onSuccess: () -> Unit) -> Unit,
    onClearAddError: () -> Unit,
    onDeleteLocalSource: (Long) -> Unit,
    onImportQr: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenAccount: (() -> Unit)? = null,
    accountSummary: AccountSummary? = null,
) {
    val strings = LocalAppStrings.current
    var showAddDialog by remember { mutableStateOf(false) }
    val persian = strings.language == AppLanguage.PERSIAN
    var pendingQr by remember { mutableStateOf<String?>(null) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        pendingQr = result.contents?.trim()?.takeIf { it.isNotEmpty() }
    }
    var pendingDelete by remember { mutableStateOf<SubscriptionSourceEntity?>(null) }

    val remoteSources = uiState.sources.filter { it.origin == SourceOrigin.REMOTE.name }
    val localSources = uiState.sources.filter { it.origin == SourceOrigin.LOCAL.name }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = strings.sourcesTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        scanner.launch(ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt(if (persian) "کد QR کانفیگ یا سابسکریشن را اسکن کنید" else "Scan a config or subscription QR")
                            .setBeepEnabled(false)
                            .setOrientationLocked(false))
                    },
                    modifier = Modifier.testTag("scan_qr_button"),
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = if (persian) "اسکن QR" else "Scan QR", tint = CyanPrimary)
                }
                IconButton(
                    onClick = onRefreshAll,
                    enabled = !uiState.isSyncing,
                    modifier = Modifier.testTag("sources_refresh_all_button"),
                ) {
                    if (uiState.isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = CyanPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = strings.refreshAll,
                            tint = CyanPrimary,
                        )
                    }
                }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                uiState.preferences.lastSyncError?.let { errorCode ->
                    item(key = "sync_error_banner") {
                        SyncErrorBanner(errorCode = errorCode, strings = strings)
                    }
                }

                // Remote Sources Section
                item(key = "remote_header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudSync,
                            contentDescription = null,
                            tint = IndigoSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (onOpenAccount != null) {
                                if (persian) "کانفیگ‌های اختصاصی" else "Account configurations"
                            } else strings.remoteSourcesSection,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }

                if (onOpenAccount != null) {
                    item(key = "account_source") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = ObsidianSurface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                val count = uiState.sources.filter { it.origin == SourceOrigin.MANAGED.name }.sumOf { it.serverCount }
                                Text(if (persian) "کانفیگ‌های فعال حساب: $count" else "Active account configurations: $count")
                                accountSummary?.let { summary ->
                                    summary.remaining?.let { remaining ->
                                        Text(
                                            (if (persian) "حجم باقی‌مانده: " else "Remaining: ") +
                                                formatQuota(remaining),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    summary.quota?.let { total ->
                                        Text(
                                            (if (persian) "حجم کل: " else "Total: ") + formatQuota(total),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                val managedUpdated = uiState.sources.firstOrNull { it.origin == SourceOrigin.MANAGED.name }?.lastUpdatedMillis
                                if (managedUpdated != null && managedUpdated > 0L) {
                                    Text(
                                        (if (persian) "آخرین بروزرسانی: " else "Last updated: ") +
                                            formatRelativeTimestamp(managedUpdated, strings),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = onOpenAccount) {
                                    Text(if (persian) "مدیریت حساب" else "Manage account")
                                }
                            }
                        }
                    }
                } else if (remoteSources.isEmpty()) {
                    item(key = "remote_empty") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = ObsidianSurface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = strings.noRemoteSourcesTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = strings.noRemoteSourcesBody,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    items(items = remoteSources, key = { "remote_${it.id}" }) { source ->
                        SourceItemCard(
                            source = source,
                            isLocal = false,
                            onToggle = { onToggleSource(source.id, it) },
                            onRefresh = { onRefreshSingle(source.id) },
                            onDelete = null,
                        )
                    }
                }

                // Local Sources Section
                item(key = "local_header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = null,
                            tint = CyanPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = strings.localSourcesSection,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }

                if (localSources.isEmpty()) {
                    item(key = "local_empty") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = ObsidianSurface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text(
                                text = strings.noLocalSourcesHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                } else {
                    items(items = localSources, key = { "local_${it.id}" }) { source ->
                        SourceItemCard(
                            source = source,
                            isLocal = true,
                            onToggle = { onToggleSource(source.id, it) },
                            onRefresh = { onRefreshSingle(source.id) },
                            onDelete = { pendingDelete = source },
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                onClearAddError()
                showAddDialog = true
            },
            containerColor = CyanPrimary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
                .testTag("add_local_source_fab"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = strings.addLocalSource,
            )
        }
    }

    if (showAddDialog) {
        AddLocalSourceDialog(
            errorCode = uiState.addSourceErrorCode,
            onDismiss = {
                onClearAddError()
                showAddDialog = false
            },
            onSave = { name, url ->
                onAddLocalSource(name, url) {
                    showAddDialog = false
                }
            },
        )
    }

    pendingQr?.let { payload ->
        AlertDialog(
            onDismissRequest = { pendingQr = null },
            title = { Text(if (persian) "افزودن از QR" else "Import from QR") },
            text = { Text(if (persian) "کانفیگ یا سابسکریشن اسکن‌شده را به منابع محلی اضافه کنیم؟ آدرس نمایش داده نمی‌شود."
                else "Add the scanned config or subscription to local sources? Its address will remain hidden.") },
            confirmButton = {
                TextButton(onClick = { pendingQr = null; onImportQr(payload) }) {
                    Text(strings.save)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingQr = null }) { Text(strings.cancel) }
            },
        )
    }

    pendingDelete?.let { source ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(strings.deleteSourceTitle) },
            text = { Text(strings.deleteSourceConfirm(if (source.name.contains("://")) "Source" else source.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteLocalSource(source.id)
                        pendingDelete = null
                    },
                    modifier = Modifier.testTag("confirm_delete_source_button"),
                ) {
                    Text(strings.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

@Composable
private fun SourceItemCard(
    source: SubscriptionSourceEntity,
    isLocal: Boolean,
    onToggle: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val strings = LocalAppStrings.current
    val badgeColor = if (isLocal) CyanPrimary else IndigoSecondary
    val badgeText = if (isLocal) strings.localEditableBadge else strings.remoteReadOnlyBadge

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("source_card_${source.id}"),
        shape = RoundedCornerShape(16.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (source.name.contains("://")) "Source" else source.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = badgeColor.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "••••••",
                        style = MonoCaptionStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Switch(
                    checked = source.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("source_switch_${source.id}"),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = strings.sourceServersCount(source.serverCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = formatRelativeTimestamp(source.lastUpdatedMillis, strings),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onRefresh,
                        enabled = source.enabled && !source.isDirectConfig,
                        modifier = Modifier.testTag("source_refresh_${source.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = strings.updateNow,
                            tint = if (source.enabled) CyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (onDelete != null) {
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("source_delete_${source.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = strings.delete,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            source.lastError?.let {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = strings.remoteSourceErrorTag + ": " + strings.errorCodeMessage(it),
                    style = MaterialTheme.typography.bodySmall,
                    color = WarningAmber,
                )
            }
        }
    }
}

@Composable
private fun AddLocalSourceDialog(
    errorCode: String?,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String) -> Unit,
) {
    val strings = LocalAppStrings.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.addSourceDialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(strings.sourceNameLabel) },
                    placeholder = { Text(strings.sourceNamePlaceholder) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("local_source_name_input"),
                )
                OutlinedTextField(
                    value = url,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    onValueChange = { url = it },
                    label = { Text(strings.sourceUrlLabel) },
                    placeholder = { Text(strings.sourceUrlPlaceholder) },
                    singleLine = true,
                    isError = errorCode != null,
                    supportingText = {
                        val msg = when (errorCode) {
                            "INVALID_URL" -> strings.invalidHttpsUrlError
                            "DUPLICATE_URL" -> strings.duplicateSourceUrlError
                            else -> strings.httpsOnlyHint
                        }
                        Text(msg)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("local_source_url_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, url) },
                modifier = Modifier.testTag("save_local_source_button"),
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        },
    )
}


private fun formatQuota(bytes: Long): String =
    String.format(java.util.Locale.ROOT, "%.2f GB", bytes.toDouble() / (1024L * 1024L * 1024L))
