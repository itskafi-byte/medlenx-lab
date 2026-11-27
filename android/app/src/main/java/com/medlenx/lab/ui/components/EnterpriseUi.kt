package com.medlenx.lab.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Hairline = Color(0xFFE2E8F0)

@Composable
fun EnterpriseCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White, contentColor = MaterialTheme.colorScheme.onSurface),
        border = BorderStroke(1.dp, Hairline), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp), content = content)
}

@Composable
fun PrimaryAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                  content: @Composable RowScope.() -> Unit) {
    Button(onClick = onClick, modifier = modifier, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), content = content)
}

@Composable
fun SecondaryAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                    content: @Composable RowScope.() -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled,
        border = BorderStroke(1.dp, Color(0xFF94A3B8)),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = Color(0xFF1E293B)),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), content = content)
}

@Composable
fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.background(Color(0xFFF1F5F9), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color(0xFF1E293B))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
    }
}

@Composable
fun EnterpriseStatusPill(label: String, background: Color, foreground: Color, modifier: Modifier = Modifier) {
    Text(label, modifier = modifier.background(background, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = foreground, maxLines = 1)
}

@Composable
fun EnterpriseSegments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().background(Color(0xFFE2E8F0), RoundedCornerShape(12.dp)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        labels.forEachIndexed { index, label ->
            androidx.compose.foundation.layout.Box(Modifier.weight(1f)
                .background(if (index == selected) Color.White else Color.Transparent, RoundedCornerShape(9.dp))
                .enterpriseTab(index == selected) { onSelect(index) }
                .heightIn(min = 48.dp).padding(horizontal = 2.dp, vertical = 8.dp),
                contentAlignment = androidx.compose.ui.Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelMedium, fontSize = 12.sp, maxLines = 1, softWrap = false,
                    fontWeight = if (index == selected) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

private fun Modifier.enterpriseTab(selected: Boolean, onClick: () -> Unit): Modifier =
    this.selectable(selected = selected, role = androidx.compose.ui.semantics.Role.Tab, onClick = onClick)

@Composable
fun EnterpriseProgress(value: Float) {
    val progress = value.coerceIn(0f, 1f)
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(8.dp).background(Color(0xFFE2E8F0), RoundedCornerShape(50))
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f) }) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(progress).height(8.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)))
    }
}

@Composable
fun EnterpriseEmpty(title: String, message: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    EnterpriseCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.foundation.layout.Box(Modifier.size(40.dp).background(Color(0xFFEFF6FF), RoundedCornerShape(12.dp)),
                contentAlignment = androidx.compose.ui.Alignment.Center) {
                androidx.compose.material3.Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(message, style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
