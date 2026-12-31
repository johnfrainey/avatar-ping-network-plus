package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.data.local.AppLanguage
import com.example.data.local.AppRouting
import com.example.data.local.DnsSettings
import com.example.data.local.RoutingMode
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DnsSettingsContent(saved: DnsSettings, onSave: (DnsSettings) -> Unit) {
    val fa = LocalAppStrings.current.language == AppLanguage.PERSIAN
    var primary by remember(saved) { mutableStateOf(saved.primary) }
    var secondary by remember(saved) { mutableStateOf(saved.secondary) }
    val dns = DnsSettings(primary, secondary)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = primary,
            onValueChange = { primary = it },
            label = { Text(if (fa) "DNS اصلی" else "Primary DNS") },
            textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            isError = !DnsSettings.isNumericAddress(primary),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("dns_primary"),
        )
        OutlinedTextField(
            value = secondary,
            onValueChange = { secondary = it },
            label = { Text(if (fa) "DNS دوم (اختیاری)" else "Secondary DNS (optional)") },
            textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            isError = secondary.isNotBlank() && !DnsSettings.isNumericAddress(secondary),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("dns_secondary"),
        )
        Text(
            if (fa) "آدرس IP معتبر وارد کنید. تغییرات پس از اتصال مجدد اعمال می‌شود."
            else "Enter valid IP addresses. Reconnect to apply changes.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { onSave(DnsSettings(primary.trim(), secondary.trim())) },
            enabled = dns.valid() && dns != saved,
            modifier = Modifier.align(Alignment.End).testTag("save_dns"),
        ) { Text(if (fa) "ذخیره DNS" else "Save DNS") }
    }
}

private data class InstalledApp(val packageName: String, val label: String)

private fun RoutingMode.label(fa: Boolean): String = when (this) {
    RoutingMode.ALL -> if (fa) "همهٔ برنامه‌ها" else "All apps"
    RoutingMode.BYPASS_SELECTED -> if (fa) "دور زدن برنامه‌های انتخاب‌شده" else "Bypass selected apps"
    RoutingMode.ONLY_SELECTED -> if (fa) "فقط برنامه‌های انتخاب‌شده" else "Only selected apps"
}

@Composable
internal fun AppRoutingContent(saved: AppRouting, onSave: (AppRouting) -> Unit) {
    val strings = LocalAppStrings.current
    val fa = strings.language == AppLanguage.PERSIAN
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Text(saved.mode.label(fa), style = MaterialTheme.typography.titleSmall)
    if (saved.mode != RoutingMode.ALL) {
        Text(
            if (fa) "${saved.packages.size} برنامه انتخاب شده" else "${saved.packages.size} apps selected",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(4.dp))
    Text(
        if (fa) "تغییرات در اتصال بعدی اعمال می‌شوند." else "Changes apply on the next connection.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("configure_app_routing")) {
        Text(if (fa) "تنظیم مسیریابی" else "Configure routing")
    }

    if (open) {
        var mode by remember { mutableStateOf(saved.mode) }
        var selected by remember { mutableStateOf(saved.packages) }
        var installed by remember { mutableStateOf<List<InstalledApp>?>(null) }
        LaunchedEffect(Unit) {
            installed = withContext(Dispatchers.IO) {
                runCatching {
                    val pm = context.packageManager
                    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(launcher, 0)
                        .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                        .distinctBy { it.packageName }
                        .sortedBy { it.label.lowercase() }
                }.getOrDefault(emptyList())
            }
        }
        val visiblePackages = installed?.map { it.packageName }?.toSet().orEmpty()
        val effectiveSelection = selected.intersect(visiblePackages)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(if (fa) "مسیریابی برنامه‌ها" else "App routing") },
            text = {
                Column {
                    RoutingMode.entries.forEach { candidate ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { mode = candidate },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = mode == candidate, onClick = { mode = candidate })
                            Text(candidate.label(fa), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (mode != RoutingMode.ALL) {
                        Text(
                            if (fa) "برنامه‌های مورد نظر را انتخاب کنید" else "Select the apps to apply this rule to",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        val apps = installed
                        if (apps == null) {
                            Text(if (fa) "در حال دریافت برنامه‌ها…" else "Loading apps…")
                        } else if (apps.isEmpty()) {
                            Text(if (fa) "برنامه‌ای یافت نشد." else "No launchable apps found.")
                        } else {
                            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                                items(apps, key = { it.packageName }) { app ->
                                    val checked = app.packageName in selected
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            selected = if (checked) selected - app.packageName else selected + app.packageName
                                        },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(checked = checked, onCheckedChange = {
                                            selected = if (it) selected + app.packageName else selected - app.packageName
                                        })
                                        Text(app.label, modifier = Modifier.weight(1f).padding(end = 4.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = mode == RoutingMode.ALL || effectiveSelection.isNotEmpty(),
                    onClick = {
                        onSave(AppRouting(mode, if (mode == RoutingMode.ALL) emptySet() else effectiveSelection))
                        open = false
                    },
                    modifier = Modifier.testTag("save_app_routing"),
                ) { Text(strings.save) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(strings.cancel) } },
        )
    }
}
