package com.avenor.nova.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.avenor.nova.Mood
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private data class Star(val x: Float, val y: Float, val r: Float, val phase: Float, val speed: Float)

/**
 * The living background: a plum night sky with glowing light that breathes
 * when idle, follows your voice when listening, swirls while thinking and
 * pulses with Nova's words when speaking.
 */
@Composable
fun ReactiveBackground(mood: Mood, level: Float, modifier: Modifier = Modifier) {
    val stars = remember {
        val rnd = Random(42)
        List(90) { Star(rnd.nextFloat(), rnd.nextFloat(), 0.6f + rnd.nextFloat() * 1.6f, rnd.nextFloat() * 6.28f, 0.5f + rnd.nextFloat() * 1.5f) }
    }

    val smoothLevel by animateFloatAsState(level, tween(110), label = "level")
    val baseEnergy = when (mood) {
        Mood.Idle -> 0.22f
        Mood.Listening -> 0.42f
        Mood.Thinking -> 0.62f
        Mood.Acting -> 0.7f
        Mood.Speaking -> 0.45f
    }
    val energy by animateFloatAsState(
        baseEnergy + if (mood == Mood.Listening || mood == Mood.Speaking) smoothLevel * 0.55f else 0f,
        spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow), label = "energy",
    )
    val speed by animateFloatAsState(
        when (mood) { Mood.Idle -> 0.35f; Mood.Thinking -> 1.9f; Mood.Acting -> 1.3f; else -> 0.8f },
        tween(900), label = "speed",
    )
    val tint by animateColorAsState(
        when (mood) {
            Mood.Thinking -> Color(0xFF9B4BD0)
            Mood.Acting -> Color(0xFFD9468F)
            Mood.Listening -> Color(0xFFE8549E)
            Mood.Speaking -> Color(0xFFE77AB0)
            Mood.Idle -> Nova.Glow
        }, tween(900), label = "tint",
    )

    // A clock that runs faster when Nova is busy.
    var t by remember { mutableFloatStateOf(0f) }
    val speedNow by rememberUpdatedState(speed)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) t += (now - last) / 1_000_000_000f * speedNow
                last = now
            }
        }
    }

    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Nova.BgTop, Nova.Bg, Color(0xFF07050A))))

        // Top aurora
        glow(Offset(w * (0.3f + 0.16f * sin(t * 0.7f)), h * (0.06f + 0.04f * cos(t * 0.9f))), w * (0.75f + 0.35f * energy), tint, 0.32f + 0.4f * energy)
        glow(Offset(w * (0.85f + 0.12f * cos(t * 0.5f)), h * (0.2f + 0.05f * sin(t * 0.8f))), w * (0.55f + 0.3f * energy), Nova.Violet, 0.22f + 0.3f * energy)
        // Thinking: a third light orbits
        if (energy > 0.5f) {
            val a = t * 1.2f
            glow(Offset(w * (0.5f + 0.35f * cos(a)), h * (0.3f + 0.12f * sin(a))), w * 0.45f, Nova.Rose, (energy - 0.5f) * 0.7f)
        }
        // Bottom glow, close to the mic: reacts most to your voice
        glow(Offset(w * (0.5f + 0.18f * sin(t * 0.6f)), h * (1.04f - 0.1f * energy)), w * (0.5f + 0.55f * energy), tint, 0.12f + 0.5f * energy)

        // Aurora ribbons: slow waves of light drifting across the sky
        for (k in 0 until 3) {
            val path = androidx.compose.ui.graphics.Path()
            val baseY = h * (0.16f + 0.13f * k)
            val amp = h * (0.035f + 0.02f * k) * (1f + energy)
            var x = -w * 0.1f
            while (x <= w * 1.1f) {
                val y = baseY + amp * sin(x / w * 6.28f * (0.8f + 0.3f * k) + t * (0.5f + 0.15f * k) + k * 2f)
                if (x <= -w * 0.1f) path.moveTo(x, y) else path.lineTo(x, y)
                x += w / 40f
            }
            drawPath(
                path,
                Brush.horizontalGradient(listOf(Color.Transparent, (if (k == 1) Nova.Violet else tint).copy(alpha = 0.10f + 0.12f * energy), Color.Transparent)),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = (26f + 22f * k) * density, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
        }

        // Stars, with faint lines between close ones (a living constellation)
        val pos = stars.map { s ->
            val y = ((s.y - t * 0.004f * s.speed) % 1f + 1f) % 1f
            Offset(s.x * w, y * h)
        }
        val reach = w * 0.16f
        for (i in 0 until 45) for (j in i + 1 until 45) {
            val d = (pos[i] - pos[j]).getDistance()
            if (d < reach) drawLine(tint.copy(alpha = (1f - d / reach) * (0.10f + 0.15f * energy)), pos[i], pos[j], strokeWidth = 0.7f * density)
        }
        stars.forEachIndexed { i, s ->
            val twinkle = 0.5f + 0.5f * sin(t * 1.4f * s.speed + s.phase)
            drawCircle(Color.White.copy(alpha = 0.08f + 0.32f * twinkle), s.r * density * 0.6f, pos[i])
        }
    }
}

private fun DrawScope.glow(center: Offset, radius: Float, color: Color, alpha: Float) {
    val a = alpha.coerceIn(0f, 1f)
    drawCircle(
        Brush.radialGradient(listOf(color.copy(alpha = a), color.copy(alpha = a * 0.35f), Color.Transparent), center, radius),
        radius, center,
    )
}
