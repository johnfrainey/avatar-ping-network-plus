package com.example.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AppLanguage
import com.example.data.local.ServerConfigEntity
import com.example.ui.components.LocationFlagBadge
import com.example.ui.components.ProtocolBadge
import com.example.ui.components.SyncErrorBanner
import com.example.ui.components.TcpPingPill
import com.example.ui.components.formatRelativeTimestamp
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.IndigoSecondary
import com.example.ui.theme.MonoCaptionStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.ObsidianSurfaceHighest
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberBg
import com.example.ui.viewmodel.MainUiState
import com.example.vpn.VpnConnectionStatus
import com.example.vpn.SessionTraffic
import com.example.vpn.NetworkCheck
import com.example.ui.i18n.vpnFailureMessage

@Composable
fun HomeScreen(
    uiState: MainUiState,
    traffic: SessionTraffic = SessionTraffic(),
    onConnectClick: () -> Unit,
    onUpdateClick: () -> Unit,
    onOpenServers: () -> Unit,
    onTestSelectedServer: (ServerConfigEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    val activeSourcesCount = uiState.sources.count { it.enabled }
    val buttonLabel = if (uiState.vpnStatus is VpnConnectionStatus.Connected ||
        uiState.vpnStatus is VpnConnectionStatus.Connecting) strings.disconnectButtonLabel else strings.connectButtonLabel

    val statusText = when (uiState.vpnStatus) {
        is VpnConnectionStatus.NotInstalled -> strings.statusNotInstalled
        is VpnConnectionStatus.Disconnected -> strings.statusDisconnected
        is VpnConnectionStatus.Connecting -> strings.statusConnecting
        is VpnConnectionStatus.Connected -> when (traffic.networkCheck) {
            NetworkCheck.VERIFIED -> strings.statusConnected
            NetworkCheck.CHECKING -> if (strings.language == AppLanguage.PERSIAN) "بررسی اینترنت" else "Checking internet"
            NetworkCheck.NO_RESPONSE -> if (strings.language == AppLanguage.PERSIAN) "اینترنت تأیید نشد" else "Internet not verified"
            NetworkCheck.NOT_TESTED -> if (strings.language == AppLanguage.PERSIAN) "تونل فعال" else "Tunnel active"
        }
        is VpnConnectionStatus.Error -> strings.statusError
    }

    val statusAccent = when (uiState.vpnStatus) {
        is VpnConnectionStatus.NotInstalled -> WarningAmber
        is VpnConnectionStatus.Connected -> when (traffic.networkCheck) {
            NetworkCheck.VERIFIED -> CyanPrimary
            NetworkCheck.NO_RESPONSE -> WarningAmber
            else -> IndigoSecondary
        }
        is VpnConnectionStatus.Connecting -> IndigoSecondary
        is VpnConnectionStatus.Error -> MaterialTheme.colorScheme.error
        is VpnConnectionStatus.Disconnected -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        ObsidianBg,
                        Color(0xFF0A1220),
                        ObsidianBg,
                    ),
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.appTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = strings.appSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Compact sync icon button (48dp touch target)
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    IconButton(
                        onClick = onUpdateClick,
                        enabled = !uiState.isSyncing,
                        modifier = Modifier.testTag("home_update_button"),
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
                                contentDescription = strings.updateNow,
                                tint = CyanPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Honest status pill
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = statusAccent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.45f)),
                modifier = Modifier.testTag("vpn_status_badge"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusAccent),
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelLarge,
                        color = statusAccent,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Compact tactical Connect orb with animated radar rings
            RadarPowerOrb(
                accentColor = statusAccent,
                isSyncing = uiState.isSyncing,
                buttonContentDescription = buttonLabel,
                onClick = onConnectClick,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = buttonLabel,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(modifier = Modifier.height(4.dp))
            if (uiState.vpnStatus is VpnConnectionStatus.NotInstalled) {
                Text(
                    text = strings.coreNotInstalledHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
            (uiState.vpnStatus as? VpnConnectionStatus.Error)?.let { failure ->
                Text(
                    text = strings.vpnFailureMessage(failure.reason) + " (" + failure.reason.name + ")",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp).testTag("vpn_error_detail"),
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Sync error banner (keeps cached data)
            uiState.preferences.lastSyncError?.let { errorCode ->
                SyncErrorBanner(errorCode = errorCode, strings = strings)
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Selected Server Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("selected_server_card"),
                shape = RoundedCornerShape(20.dp),
                color = ObsidianSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = strings.selectedServerLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = onOpenServers,
                            modifier = Modifier.testTag("choose_server_cta"),
                        ) {
                            Text(
                                text = strings.selectServerCta,
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanPrimary,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = null,
                                tint = CyanPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    val selected = uiState.selectedServer
                    if (selected == null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ObsidianSurfaceHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Dns,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = strings.noServerSelected,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LocationFlagBadge(
                                flagEmoji = selected.flagEmoji,
                                contentDescription = if (strings.language == AppLanguage.PERSIAN) {
                                    selected.locationNameFa
                                } else {
                                    selected.locationNameEn
                                },
                                modifier = Modifier.size(44.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = selected.remark,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "••••••",
                                    style = MonoCaptionStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { onTestSelectedServer(selected) },
                                enabled = uiState.testingSingleServerId == null,
                                modifier = Modifier.testTag("home_ping_selected_button"),
                            ) {
                                if (uiState.testingSingleServerId == selected.id) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = CyanPrimary,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Speed,
                                        contentDescription = strings.testSingleServer,
                                        tint = CyanPrimary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProtocolBadge(protocolName = selected.protocol)
                            TcpPingPill(
                                latencyMs = selected.latencyMs,
                                strings = strings,
                                showLabel = true,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Session metrics are sourced exclusively from the selected native core.
            SessionTrafficPanel(traffic)
            if (uiState.vpnStatus is VpnConnectionStatus.Connected && traffic.networkCheck == NetworkCheck.NO_RESPONSE) {
                Text(
                    text = if (strings.language == AppLanguage.PERSIAN)
                        "تونل فعال است، اما پاسخ HTTPS از داخل VPN دریافت نشد. سرور دیگر را امتحان کنید."
                    else "Tunnel is active, but the HTTPS check through VPN did not respond. Try another server.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarningAmber,
                    modifier = Modifier.padding(top = 10.dp).testTag("vpn_network_check_warning"),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            // Telemetry summary row (Last update + cached counts)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    color = ObsidianSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = CyanPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = strings.lastUpdatedLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (uiState.isSyncing) {
                                strings.updating
                            } else {
                                formatRelativeTimestamp(uiState.preferences.lastSyncTimeMillis, strings)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("last_update_text"),
                        )
                    }
                }

                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    color = ObsidianSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = null,
                                tint = IndigoSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = strings.cachedServersCount(uiState.allServers.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = strings.activeSourcesCount(activeSourcesCount),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // A missing native core is shown only when it was actually unavailable.
            if (uiState.vpnStatus is VpnConnectionStatus.NotInstalled) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = WarningAmberBg.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = WarningAmber,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = strings.coreNotInstalledBannerTitle,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = WarningAmber,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = strings.coreNotInstalledBannerBody,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun RadarPowerOrb(
    accentColor: Color,
    isSyncing: Boolean,
    buttonContentDescription: String,
    onClick: () -> Unit,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "radar_pulse")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSyncing) 1200 else 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulse_ring",
    )
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.18f,
        targetValue = 0.38f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glow_alpha",
    )

    Box(
        modifier = Modifier.size(168.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f

            // Soft ambient radial glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = glowAlpha),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = maxRadius,
                ),
                radius = maxRadius,
                center = center,
            )

            // Static precision concentric rings
            drawCircle(
                color = accentColor.copy(alpha = 0.16f),
                radius = maxRadius * 0.92f,
                center = center,
                style = Stroke(width = 1.2.dp.toPx()),
            )
            drawCircle(
                color = accentColor.copy(alpha = 0.24f),
                radius = maxRadius * 0.74f,
                center = center,
                style = Stroke(width = 1.2.dp.toPx()),
            )

            // Expanding sonar ping wave
            val animatedRadius = maxRadius * (0.56f + 0.40f * pulse)
            drawCircle(
                color = accentColor.copy(alpha = (1f - pulse) * 0.52f),
                radius = animatedRadius,
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        Surface(
            modifier = Modifier
                .size(106.dp)
                .clip(CircleShape)
                .testTag("connect_power_button")
                .clickable(onClick = onClick),
            shape = CircleShape,
            color = ObsidianSurfaceHighest,
            border = BorderStroke(2.dp, accentColor.copy(alpha = 0.75f)),
            shadowElevation = 12.dp,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.20f),
                                ObsidianSurface,
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = buttonContentDescription,
                    tint = accentColor,
                    modifier = Modifier.size(48.dp),
                )
            }
        }
    }
}
