package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.AppLanguage
import com.example.data.local.VpnProtocol
import com.example.ui.i18n.AppStrings
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.theme.ObsidianOutlineSubtle
import com.example.ui.theme.PingBad
import com.example.ui.theme.PingBadBg
import com.example.ui.theme.PingGood
import com.example.ui.theme.PingGoodBg
import com.example.ui.theme.PingMedium
import com.example.ui.theme.PingMediumBg
import com.example.ui.theme.ProtoSs
import com.example.ui.theme.ProtoTrojan
import com.example.ui.theme.ProtoVless
import com.example.ui.theme.ProtoVmess
import com.example.ui.theme.TextMuted
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberBg

@Composable
fun ProtocolBadge(
    protocolName: String,
    modifier: Modifier = Modifier,
) {
    val protocol = VpnProtocol.entries.firstOrNull { it.name == protocolName }
    val label = protocol?.displayLabel ?: protocolName.uppercase()
    val accent = when (protocol) {
        VpnProtocol.VLESS -> ProtoVless
        VpnProtocol.VMESS -> ProtoVmess
        VpnProtocol.TROJAN -> ProtoTrojan
        VpnProtocol.SHADOWSOCKS -> ProtoSs
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun TcpPingPill(
    latencyMs: Int?,
    strings: AppStrings,
    modifier: Modifier = Modifier,
    showLabel: Boolean = false,
) {
    val (bg, fg, dotColor, text) = when {
        latencyMs == null -> Quad(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            TextMuted,
            TextMuted,
            strings.pingUntested,
        )

        latencyMs < 0 -> Quad(
            PingBadBg,
            PingBad,
            PingBad,
            strings.pingTimeout,
        )

        latencyMs < 200 -> Quad(
            PingGoodBg,
            PingGood,
            PingGood,
            "$latencyMs ms",
        )

        latencyMs < 500 -> Quad(
            PingMediumBg,
            PingMedium,
            PingMedium,
            "$latencyMs ms",
        )

        else -> Quad(
            PingBadBg,
            PingBad,
            PingBad,
            "$latencyMs ms",
        )
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = if (showLabel) "${strings.tcpPingLabel}: $text" else text,
                style = if (latencyMs != null && latencyMs >= 0) MonoMetricStyle else MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun LocationFlagBadge(
    flagEmoji: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianOutlineSubtle),
        contentAlignment = Alignment.Center,
    ) {
        if (flagEmoji.isNotEmpty()) {
            Text(
                text = flagEmoji,
                fontSize = 18.sp,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Public,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun SyncErrorBanner(
    errorCode: String,
    strings: AppStrings,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = WarningAmberBg,
        border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = strings.remoteSourceErrorTag,
                tint = WarningAmber,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = strings.cacheRetainedPrefix + strings.errorCodeMessage(errorCode),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

fun formatRelativeTimestamp(timestampMillis: Long, strings: AppStrings): String {
    if (timestampMillis <= 0L) return strings.neverUpdated
    val diffMs = (System.currentTimeMillis() - timestampMillis).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    return when {
        minutes < 1L -> strings.timeJustNow
        minutes < 60L -> strings.timeMinutesAgo(minutes)
        minutes < 24L * 60L -> strings.timeHoursAgo(minutes / 60L)
        else -> {
            val pattern = if (strings.language == AppLanguage.PERSIAN) "yyyy/MM/dd HH:mm" else "MMM d, HH:mm"
            java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(java.util.Date(timestampMillis))
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
