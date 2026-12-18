package com.avenor.nova.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.cos
import kotlin.math.sin

/** Draws in from the left when it first appears. */
@Composable
private fun reveal(key: Any?): Float {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) }
    return a.value
}

/** Smooth line with a soft pink fill underneath. Values are 0..1. */
@Composable
fun AreaChart(values: List<Float>, modifier: Modifier, showGrid: Boolean = true) {
    val progress = reveal(values.size)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (showGrid) for (i in 0..3) {
            val y = h * i / 3f
            drawLine(Color.White.copy(alpha = 0.06f), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }
        if (values.size < 2) return@Canvas
        val pts = values.mapIndexed { i, v -> Offset(w * i / (values.size - 1), h - v.coerceIn(0f, 1f) * h * 0.9f - h * 0.05f) }
        val line = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) {
                val p0 = pts[i - 1]
                val p1 = pts[i]
                val mx = (p0.x + p1.x) / 2
                cubicTo(mx, p0.y, mx, p1.y, p1.x, p1.y)
            }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(pts.last().x, h)
            lineTo(pts.first().x, h)
            close()
        }
        clipRect(right = w * progress) {
            drawPath(fill, Brush.verticalGradient(listOf(Nova.Rose.copy(alpha = 0.45f), Nova.Rose.copy(alpha = 0.02f))))
            drawPath(line, Nova.PinkLight, style = Stroke(2.5f * density, cap = StrokeCap.Round))
        }
        if (progress > 0.98f) {
            drawCircle(Nova.PinkLight, 4.5f * density, pts.last())
            drawCircle(Nova.Rose.copy(alpha = 0.35f), 9f * density, pts.last())
        }
    }
}

/** Speedometer-style gauge with ticks and a needle. value is 0..1. */
@Composable
fun Gauge(value: Float, modifier: Modifier) {
    val progress = reveal(value)
    Canvas(modifier) {
        val stroke = size.width * 0.075f
        val r = size.width / 2 - stroke
        val c = Offset(size.width / 2, size.height * 0.78f)
        val topLeft = Offset(c.x - r, c.y - r)
        val arcSize = Size(r * 2, r * 2)
        drawArc(Color.White.copy(alpha = 0.08f), 180f, 180f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        val sweep = 180f * value.coerceIn(0f, 1f) * progress
        drawArc(
            Brush.sweepGradient(listOf(Nova.Glow, Nova.Rose, Nova.PinkLight, Nova.Glow), c),
            180f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
        )
        // Ticks
        for (i in 0..10) {
            val a = Math.toRadians(180.0 + i * 18.0)
            val outer = r + stroke * 1.3f
            val inner = outer + stroke * 0.55f
            drawLine(
                Color.White.copy(alpha = 0.35f),
                Offset(c.x + cos(a).toFloat() * outer, c.y + sin(a).toFloat() * outer),
                Offset(c.x + cos(a).toFloat() * inner, c.y + sin(a).toFloat() * inner),
                strokeWidth = 1.5f * density,
            )
        }
        // Needle
        val na = Math.toRadians(180.0 + sweep)
        val tip = Offset(c.x + cos(na).toFloat() * r * 0.72f, c.y + sin(na).toFloat() * r * 0.72f)
        drawLine(Color.White, c, tip, strokeWidth = 2.5f * density, cap = StrokeCap.Round)
        drawCircle(Color.White, 5f * density, c)
    }
}

/** Tiny line for stat tiles. */
@Composable
fun Sparkline(values: List<Float>, modifier: Modifier) = AreaChart(values, modifier, showGrid = false)

/** Thin progress bar, or several coloured segments. */
@Composable
fun SegmentBar(parts: List<Pair<Float, Color>>, modifier: Modifier) {
    val progress = reveal(parts.size)
    Canvas(modifier) {
        val h = size.height
        drawRoundRect(Color.White.copy(alpha = 0.08f), cornerRadius = CornerRadius(h / 2))
        var x = 0f
        val gap = if (parts.size > 1) 4f * density else 0f
        parts.forEach { (f, col) ->
            val w = (size.width * f * progress - gap).coerceAtLeast(0f)
            if (w > 0f) drawRoundRect(col, Offset(x, 0f), Size(w, h), CornerRadius(h / 2))
            x += size.width * f * progress
        }
    }
}
