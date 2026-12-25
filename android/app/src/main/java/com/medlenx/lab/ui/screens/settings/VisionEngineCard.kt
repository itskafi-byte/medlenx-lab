package com.medlenx.lab.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.medlenx.lab.data.remote.KeyAvailability
import com.medlenx.lab.data.remote.KeyStatus
import com.medlenx.lab.ui.components.MlxCard
import com.medlenx.lab.ui.theme.Mlx
import com.medlenx.lab.ui.theme.MlxType
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val EngineBlue = Color(0xFF1565C0)
private val EngineDarkBlue = Color(0xFF0D47A1)
private val IceBlue = Color(0xFFF1F7FE)
private val EngineBorder = Color(0xFFDCE8F5)

/** Displays availability only; credentials never enter the UI model. */
@Composable
internal fun VisionEngineCard(
    channels: List<KeyAvailability>,
    selected: Int,
    autoFailover: Boolean,
    refreshing: Boolean,
    onSelect: (Int) -> Unit,
    onAutoFailover: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val healthy = channels.filter { it.status == KeyStatus.AVAILABLE }
    val known = healthy.filter { it.dailyRemaining != null && it.dailyLimit != null }
    val capacity = if (known.isNotEmpty() && known.size == healthy.size) {
        "${known.sumOf { it.dailyRemaining ?: 0.0 }.toInt()} / ${known.sumOf { it.dailyLimit ?: 0.0 }.toInt()} ready"
    } else "— ready"
    val lastChecked = channels.maxOfOrNull { it.lastCheckedEpochMs } ?: 0L
    MlxCard(shape = 18.dp, borderColor = EngineBorder) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EngineIcon(Icons.Rounded.AutoAwesome, EngineBlue, Color(0xFFE4F1FF))
            Column(Modifier.weight(1f)) {
                Text("Vision Engine", style = MlxType.CardTitle, color = EngineDarkBlue, fontWeight = FontWeight.Bold)
                Text("MedLenX VL · Cloud inference capacity", style = MlxType.Meta, color = Mlx.Text500)
            }
            EnginePill(capacity, EngineBlue, IceBlue)
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(if (selected == 0) IceBlue else Color.White)
                .border(BorderStroke(if (selected == 0) 1.5.dp else 1.dp,
                    if (selected == 0) EngineBlue else EngineBorder), RoundedCornerShape(14.dp))
                .selectable(selected = selected == 0, role = Role.RadioButton, onClick = { onSelect(0) })
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Smart Routing", style = MlxType.CardTitle, color = EngineDarkBlue)
                Text("Automatically picks the healthiest channel", style = MlxType.Meta, color = Mlx.Text500)
            }
            if (selected == 0) EnginePill("Active", EngineBlue, Color(0xFFDCEEFF))
            RadioButton(selected = selected == 0, onClick = null, modifier = Modifier.size(36.dp),
                colors = RadioButtonDefaults.colors(selectedColor = EngineBlue))
        }
        Spacer(Modifier.height(10.dp))
        channels.take(3).forEach { channel ->
            EngineChannel(channel, selected == channel.slotIndex, onSelect)
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Automatic Failover", style = MlxType.CardTitle, color = EngineDarkBlue)
                Text("Seamlessly switch if a channel hits limits", style = MlxType.Meta, color = Mlx.Text500)
            }
            Switch(checked = autoFailover, onCheckedChange = onAutoFailover,
                colors = SwitchDefaults.colors(checkedTrackColor = EngineBlue))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton(onClick = onRefresh, enabled = !refreshing, border = BorderStroke(1.dp, EngineBorder),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = IceBlue)) {
                if (refreshing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = EngineBlue)
                else Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp), tint = EngineBlue)
                Spacer(Modifier.width(6.dp))
                Text("Sync Status", color = EngineBlue)
            }
            Text(if (lastChecked == 0L) "Not checked" else "Checked " +
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastChecked)),
                style = MlxType.Meta, color = Mlx.Text500)
        }
    }
}

@Composable
private fun EngineChannel(channel: KeyAvailability, selected: Boolean, onSelect: (Int) -> Unit) {
    val configured = channel.status != KeyStatus.UNCONFIGURED
    val (label, tint, icon) = when (channel.status) {
        KeyStatus.AVAILABLE -> Triple("Healthy", Color(0xFF16834A), Icons.Rounded.CloudDone)
        KeyStatus.RATE_LIMITED -> Triple("Cooldown", Color(0xFFA56300), Icons.Rounded.Schedule)
        KeyStatus.EXPIRED, KeyStatus.INVALID -> Triple("Offline", Color(0xFFB3261E), Icons.Rounded.CloudOff)
        KeyStatus.UNCONFIGURED -> Triple("Not Set", Color(0xFF69788A), Icons.Rounded.CloudQueue)
        KeyStatus.UNKNOWN -> Triple("Unknown", Color(0xFF69788A), Icons.Rounded.CloudQueue)
    }
    val name = when (channel.slotIndex) {
        1 -> "Primary Engine"
        2 -> "Secondary Engine"
        else -> "Reserve Engine"
    }
    val dailyRemaining = channel.dailyRemaining
    val dailyLimit = channel.dailyLimit
    val hasDaily = dailyRemaining != null && dailyLimit != null && dailyLimit > 0
    val progress = if (hasDaily) (dailyRemaining!! / dailyLimit!!).toFloat().coerceIn(0f, 1f) else 0f
    val caption = if (hasDaily) "${dailyRemaining!!.toInt()} / ${dailyLimit!!.toInt()} daily scans left" else "Daily capacity unavailable"
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) IceBlue else Color.White)
            .border(BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) EngineBlue else EngineBorder), RoundedCornerShape(14.dp))
            .selectable(selected = selected, enabled = configured, role = Role.RadioButton, onClick = { onSelect(channel.slotIndex) })
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EngineIcon(icon, tint, tint.copy(alpha = 0.10f))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(name, style = MlxType.BodySmall, color = EngineDarkBlue, fontWeight = FontWeight.SemiBold)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                color = if (hasDaily) tint else EngineBorder, trackColor = Color(0xFFE6EEF7))
            Text(caption, style = MlxType.Meta, color = Mlx.Text500)
            if (channel.limitRemaining != null || channel.limit != null) {
                val remaining = channel.limitRemaining?.let { "\$" + String.format(Locale.US, "%.2f", it) }
                val limit = channel.limit?.let { "\$" + String.format(Locale.US, "%.2f", it) }
                Text("Credit " + listOfNotNull(remaining, limit).joinToString(" / "), style = MlxType.Meta, color = Mlx.Text500)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            EnginePill(label, tint, tint.copy(alpha = 0.10f))
            RadioButton(selected = selected, onClick = null, enabled = configured, modifier = Modifier.size(28.dp),
                colors = RadioButtonDefaults.colors(selectedColor = EngineBlue))
        }
    }
}

@Composable
private fun EngineIcon(icon: ImageVector, tint: Color, background: Color) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(background), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun EnginePill(text: String, color: Color, background: Color) {
    Text(text, style = MlxType.Meta, color = color, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(background).padding(horizontal = 8.dp, vertical = 4.dp))
}
