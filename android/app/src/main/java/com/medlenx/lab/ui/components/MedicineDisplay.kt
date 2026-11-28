package com.medlenx.lab.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Decode display text only; never change stored values, lookups, or matching keys. */
fun displayMedicineText(value: String?): String = value.orEmpty().replace(
    Regex("&(amp|quot|apos|lt|gt|nbsp|#39|#160|#x27|#xA0);", RegexOption.IGNORE_CASE)
) { match ->
    when (match.groupValues[1].lowercase()) {
        "amp" -> "&"; "quot" -> "\""; "apos", "#39", "#x27" -> "'"
        "lt" -> "<"; "gt" -> ">"; "nbsp", "#160", "#xa0" -> " "
        else -> match.value
    }
}

@Composable
fun MedicineChip(label: String, isOwn: Boolean = false, onClick: (() -> Unit)? = null, more: Boolean = false) {
    val background = if (more) Color(0xFFE2E8F0) else if (isOwn) Color(0xFFECFDF5) else Color(0xFFF1F5F9)
    val foreground = if (more) Color(0xFF475569) else if (isOwn) Color(0xFF047857) else Color(0xFF334155)
    Surface(shape = RoundedCornerShape(50), color = background,
        border = if (isOwn && !more) BorderStroke(1.dp, Color(0xFFA7F3D0)) else null,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier) {
        Text(displayMedicineText(label), modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            fontSize = 12.sp, fontWeight = FontWeight.Medium, color = foreground, maxLines = 1)
    }
}
