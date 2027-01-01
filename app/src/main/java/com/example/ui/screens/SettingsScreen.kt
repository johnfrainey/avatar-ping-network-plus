package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.AltRoute
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.Config
import com.example.data.local.AppLanguage
import com.example.data.local.AppRouting
import com.example.data.local.DnsSettings
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.MonoCaptionStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.WarningAmber
import com.example.ui.viewmodel.MainUiState

@Composable
fun SettingsScreen(
    uiState: MainUiState,
    onLanguageChange: (AppLanguage) -> Unit,
    onAutoUpdateChange: (Boolean) -> Unit,
    onCoreChange: (com.example.vpn.CoreType) -> Unit,
    onDnsChange: (DnsSettings) -> Unit,
    onRoutingChange: (AppRouting) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = strings.settingsTitle,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )

            // Language section
            SettingsCard(
                icon = Icons.Rounded.Language,
                title = strings.languageSection,
            ) {
                LanguageOptionRow(
                    label = strings.languagePersian,
                    selected = uiState.preferences.language == AppLanguage.PERSIAN,
                    testTag = "language_option_fa",
                    onClick = { onLanguageChange(AppLanguage.PERSIAN) },
                )
                LanguageOptionRow(
                    label = strings.languageEnglish,
                    selected = uiState.preferences.language == AppLanguage.ENGLISH,
                    testTag = "language_option_en",
                    onClick = { onLanguageChange(AppLanguage.ENGLISH) },
                )
            }

            // Sync section
            SettingsCard(
                icon = Icons.Rounded.Sync,
                title = strings.syncSection,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.autoUpdateTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = strings.autoUpdateSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = uiState.preferences.autoUpdateOnLaunch,
                        onCheckedChange = onAutoUpdateChange,
                        modifier = Modifier.testTag("auto_update_switch"),
                    )
                }
            }

            SettingsCard(icon = Icons.Rounded.Code, title = strings.engineSection) {
                com.example.vpn.CoreType.entries.forEach { core ->
                    LanguageOptionRow(
                        label = if (core == com.example.vpn.CoreType.XRAY) "Xray" else "sing-box",
                        selected = uiState.preferences.core == core,
                        testTag = "core_${core.name}",
                        onClick = { onCoreChange(core) },
                    )
                }
            }
            SettingsCard(icon = Icons.Rounded.Dns, title = if (strings.language == AppLanguage.PERSIAN) "تنظیمات DNS" else "DNS settings") {
                DnsSettingsContent(uiState.preferences.dns, onDnsChange)
            }
            SettingsCard(icon = Icons.Rounded.AltRoute, title = if (strings.language == AppLanguage.PERSIAN) "مسیریابی برنامه‌ها" else "App routing") {
                AppRoutingContent(uiState.preferences.routing, onRoutingChange)
            }
            // App update section
            SettingsCard(
                icon = Icons.Rounded.OpenInNew,
                title = if (strings.language == AppLanguage.PERSIAN) "بروزرسانی برنامه" else "App updates",
            ) {
                Text(
                    text = if (strings.language == AppLanguage.PERSIAN)
                        "نسخه فعلی ${Config.APP_VERSION_NAME} است. برای دریافت آخرین نسخه، صفحه انتشارها را باز کنید."
                    else
                        "Current version is ${Config.APP_VERSION_NAME}. Open releases to get the latest version.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            runCatching {
                                uriHandler.openUri("https://github.com/johnfrainey/avatar-ping-network-plus/releases/latest")
                            }
                        }
                        .padding(14.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = if (strings.language == AppLanguage.PERSIAN) "مشاهده آخرین نسخه" else "View latest release",
                        color = CyanPrimary,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }

            // Privacy card
            SettingsCard(
                icon = Icons.Rounded.Security,
                title = strings.privacySection,
            ) {
                Text(
                    text = strings.privacyTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = CyanPrimary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = strings.privacyBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SettingsCard(
                icon = Icons.Rounded.SupportAgent,
                title = if (strings.language == AppLanguage.PERSIAN) "پشتیبانی" else "Support",
            ) {
                SupportContactRows(persian = strings.language == AppLanguage.PERSIAN)
            }

            // About card
            SettingsCard(
                icon = Icons.Rounded.Info,
                title = strings.aboutSection,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = strings.appTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${strings.versionLabel} ${Config.APP_VERSION_NAME}",
                        style = MonoCaptionStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = strings.sourcesEndpointLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (Config.SOURCES_URL.isBlank()) strings.sourcesNotConfigured else strings.sourcesConfigured,
                    style = MonoCaptionStyle,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    icon: ImageVector,
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = CyanPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun LanguageOptionRow(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .testTag(testTag)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Only public support contacts; no payment or panel credentials. */
@Composable
private fun SupportContactRows(persian: Boolean) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current

    val contacts = listOf(
        SupportContact(
            if (persian) "ایمیل پشتیبانی" else "Support email",
            if (persian) "ارسال پیام به پشتیبانی" else "Message support",
            "mailto:avatarpings@gmail.com",
            "support_email",
        ),
        SupportContact(
            if (persian) "پشتیبانی تلگرام" else "Telegram support",
            if (persian) "باز کردن گفت‌وگوی پشتیبانی" else "Open support chat",
            "https://t.me/avatar_ping",
            "support_telegram",
        ),
        SupportContact(
            if (persian) "کانال تلگرام" else "Telegram channel",
            if (persian) "مشاهده کانال" else "View channel",
            "https://t.me/avatarping",
            "support_channel",
        ),
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        contacts.forEach { contact ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .testTag(contact.testTag)
                    .clickable(role = Role.Button) {
                        try {
                            uriHandler.openUri(contact.uri)
                        } catch (_: Exception) {
                            Toast.makeText(
                                context,
                                if (persian) "برنامه‌ای برای باز کردن لینک پیدا نشد" else "No app available to open this link",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = RoundedCornerShape(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = contact.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = contact.display,
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanPrimary,
                    )
                    Icon(
                        imageVector = Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

private data class SupportContact(
    val label: String,
    val display: String,
    val uri: String,
    val testTag: String,
)
