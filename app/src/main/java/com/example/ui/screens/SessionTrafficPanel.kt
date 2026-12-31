package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AppLanguage
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.IndigoSecondary
import com.example.vpn.SessionTraffic
import java.util.Locale

@Composable
internal fun SessionTrafficPanel(traffic: SessionTraffic) {
    val fa = LocalAppStrings.current.language == AppLanguage.PERSIAN
    fun bytes(value: Long): String = if (traffic.active && !traffic.available) "—" else formatBytes(value)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            if (fa) "ترافیک نشست" else "Session traffic",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TrafficMetric(
                if (fa) "سرعت دانلود" else "Download",
                bytes(traffic.downloadPerSecond) + if (traffic.active && !traffic.available) "" else "/s",
                bytes(traffic.downloaded),
                Icons.Rounded.ArrowDownward, Modifier.weight(1f), "traffic_download",
            )
            TrafficMetric(
                if (fa) "سرعت آپلود" else "Upload",
                bytes(traffic.uploadPerSecond) + if (traffic.active && !traffic.available) "" else "/s",
                bytes(traffic.uploaded),
                Icons.Rounded.ArrowUpward, Modifier.weight(1f), "traffic_upload",
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TrafficMetric(
                if (fa) "حجم کل نشست" else "Session total",
                bytes((traffic.downloaded + traffic.uploaded).coerceAtLeast(0L)),
                if (fa) "دانلود + آپلود" else "Download + upload",
                Icons.Rounded.DataUsage, Modifier.weight(1f), "traffic_total",
            )
            TrafficMetric(
                if (fa) "مدت اتصال" else "Duration",
                formatDuration(traffic.elapsedMillis),
                if (traffic.active) { if (fa) "نشست فعال" else "Active session" }
                else if (fa) "آخرین نشست" else "Last session",
                Icons.Rounded.Schedule, Modifier.weight(1f), "traffic_duration",
            )
        }
    }
}

@Composable
private fun TrafficMetric(label: String, value: String, detail: String, icon: ImageVector, modifier: Modifier, tag: String) {
    Surface(
        modifier = modifier.testTag(tag),
        shape = RoundedCornerShape(16.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null,
                    tint = if (tag == "traffic_upload") IndigoSecondary else CyanPrimary,
                    modifier = Modifier.size(17.dp))
                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Text(value, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun formatBytes(bytes: Long): String {
    var value = bytes.coerceAtLeast(0L).toDouble()
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    return if (unit == 0) "${value.toLong()} B"
    else String.format(Locale.ROOT, "%.1f %s", value, units[unit])
}

internal fun formatDuration(millis: Long): String {
    val seconds = millis.coerceAtLeast(0L) / 1000
    return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)
}
