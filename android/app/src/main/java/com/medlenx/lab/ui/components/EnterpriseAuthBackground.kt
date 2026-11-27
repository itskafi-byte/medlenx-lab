package com.medlenx.lab.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Decorative, entirely local canvas; no bitmap, blur, or API-31 render effect. */
@Composable
fun EnterpriseAuthBackground(modifier: Modifier = Modifier) {
    val animation = rememberInfiniteTransition(label = "clinical aurora")
    val fullTurn = (2.0 * PI).toFloat()
    val blue by animation.animateFloat(0f, fullTurn, infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart), label = "blue")
    val teal by animation.animateFloat(0f, fullTurn, infiniteRepeatable(tween(18000, easing = LinearEasing), RepeatMode.Restart), label = "teal")
    val indigo by animation.animateFloat(0f, fullTurn, infiniteRepeatable(tween(22000, easing = LinearEasing), RepeatMode.Restart), label = "indigo")
    val rings by animation.animateFloat(0f, fullTurn, infiniteRepeatable(tween(10000, easing = LinearEasing), RepeatMode.Restart), label = "rings")
    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val maxDim = max(w, h)
        drawRect(Brush.linearGradient(listOf(Color(0xFFF3F6FC), Color(0xFFEDF2FA), Color(0xFFE7EEF9)),
            start = Offset.Zero, end = Offset(w, h)))

        fun orb(color: Color, alpha: Float, center: Offset, radius: Float) {
            drawCircle(brush = Brush.radialGradient(listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)),
                center = center, radius = radius), radius = radius, center = center)
        }
        orb(Color(0xFF2563EB), 0.16f, Offset(w * (0.78f + 0.08f * sin(blue)), h * (0.18f + 0.05f * cos(blue))), maxDim * 0.68f)
        orb(Color(0xFF0891B2), 0.14f, Offset(w * (0.20f + 0.07f * sin(teal + 1.2f)), h * (0.30f + 0.06f * cos(teal + 1.2f))), maxDim * 0.62f)
        orb(Color(0xFF4F46E5), 0.11f, Offset(w * (0.80f + 0.06f * sin(indigo + 2.1f)), h * (0.78f + 0.05f * cos(indigo + 2.1f))), maxDim * 0.65f)

        // Fade the grid in an elliptical region behind the form, without a mask layer.
        val spacing = 24.dp.toPx()
        val dotRadius = 1.2.dp.toPx()
        var x = spacing / 2f
        while (x < w) {
            var y = spacing / 2f
            while (y < h) {
                val dx = (x - w * 0.5f) / (w * 0.46f)
                val dy = (y - h * 0.52f) / (h * 0.34f)
                val fade = ((sqrt(dx * dx + dy * dy) - 0.35f) / 0.65f).coerceIn(0f, 1f)
                if (fade > 0f) drawCircle(Color(0xFF1E3A8A).copy(alpha = 0.055f * fade), dotRadius, Offset(x, y))
                y += spacing
            }
            x += spacing
        }
        val breathe = 1f + 0.03f * sin(rings)
        val center = Offset(w * 0.22f, h * 0.22f)
        listOf(48.dp, 76.dp, 104.dp).forEachIndexed { index, radius ->
            drawCircle(Color(0xFF2563EB).copy(alpha = 0.08f - index * 0.01f),
                radius = radius.toPx() * breathe, center = center, style = Stroke(width = 1.dp.toPx()))
        }
    }
}
