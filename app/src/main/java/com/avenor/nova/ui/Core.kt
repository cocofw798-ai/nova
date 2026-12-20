package com.avenor.nova.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.avenor.nova.Mood
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A clock that runs at [speed] (seconds per second). */
@Composable
fun rememberClock(speed: Float): Float {
    var t by remember { mutableFloatStateOf(0f) }
    val s by rememberUpdatedState(speed)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) t += (now - last) / 1_000_000_000f * s
                last = now
            }
        }
    }
    return t
}

/**
 * Nova's "core": a living, liquid orb. Calm and slow when idle, rippling with your
 * voice when listening, swirling fast when thinking, pulsing with her words when speaking.
 */
@Composable
fun NovaCore(mood: Mood, level: Float, modifier: Modifier = Modifier) {
    val smooth by animateFloatAsState(level, tween(90), label = "lvl")
    val energy by animateFloatAsState(
        when (mood) {
            Mood.Idle -> 0.25f
            Mood.Listening -> 0.45f + smooth * 0.6f
            Mood.Thinking -> 0.75f
            Mood.Acting -> 0.65f
            Mood.Speaking -> 0.4f + smooth * 0.6f
        },
        spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow), label = "energy",
    )
    val speed by animateFloatAsState(
        when (mood) { Mood.Idle -> 0.5f; Mood.Thinking -> 2.6f; Mood.Acting -> 1.8f; else -> 1.1f }, tween(800), label = "speed",
    )
    val thinking = mood == Mood.Thinking || mood == Mood.Acting
    val ringAlpha by animateFloatAsState(if (thinking) 1f else 0f, tween(500), label = "ring")
    val rippleAlpha by animateFloatAsState(if (mood == Mood.Listening) 1f else 0f, tween(400), label = "ripple")
    val t = rememberClock(speed)

    val palettes = listOf(
        listOf(Color(0xFFE86AA6), Color(0xFF9B4BD0)),
        listOf(Color(0xFFF0A6CF), Color(0xFFC2418F)),
        listOf(Color(0xFF7B5CFF), Color(0xFFE86AA6)),
    )

    Canvas(modifier) {
        val c = Offset(size.width / 2, size.height / 2)
        val R = size.minDimension / 2 * 0.58f

        // Halo
        val halo = R * (1.7f + 0.35f * energy + 0.05f * sin(t * 1.3f))
        drawCircle(
            Brush.radialGradient(listOf(Nova.Glow.copy(alpha = 0.35f + 0.3f * energy), Nova.Violet.copy(alpha = 0.12f), Color.Transparent), c, halo),
            halo, c,
        )

        // Listening ripples
        if (rippleAlpha > 0.01f) {
            for (k in 0..2) {
                val f = ((t * 0.55f + k / 3f) % 1f)
                drawCircle(
                    Nova.Pink.copy(alpha = rippleAlpha * (1f - f) * (0.25f + smooth * 0.6f)),
                    R * (1.05f + f * 0.75f), c, style = Stroke(1.5.dp.toPx()),
                )
            }
        }

        // Liquid layers
        palettes.forEachIndexed { i, pal ->
            val path = Path()
            val n = 72
            val wob = (0.05f + 0.12f * energy) * (1f - i * 0.18f)
            for (j in 0..n) {
                val a = (j.toFloat() / n) * 2f * PI.toFloat()
                val r = R * (1f - i * 0.12f) * (1f +
                    wob * sin(3 * a + t * (1.1f + i * 0.4f) + i * 2f) +
                    wob * 0.6f * sin(5 * a - t * (1.7f - i * 0.3f)) +
                    wob * 0.4f * sin(2 * a + t * 0.9f + i))
                val p = Offset(c.x + r * cos(a), c.y + r * sin(a))
                if (j == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            path.close()
            rotate(t * (12f + i * 9f) * (if (i % 2 == 0) 1 else -1), c) {
                drawPath(
                    path,
                    Brush.linearGradient(pal.map { it.copy(alpha = 0.75f - i * 0.12f) }, Offset(c.x - R, c.y - R), Offset(c.x + R, c.y + R)),
                    blendMode = if (i == 0) BlendMode.SrcOver else BlendMode.Screen,
                )
            }
        }

        // Bright heart
        val heart = R * (0.55f + 0.12f * energy + 0.04f * sin(t * 2.1f))
        drawCircle(
            Brush.radialGradient(listOf(Color.White.copy(alpha = 0.95f), Color(0xFFFBD9EA).copy(alpha = 0.6f), Color.Transparent), c, heart),
            heart, c, blendMode = BlendMode.Screen,
        )

        // Orbiting sparks
        for (k in 0 until 9) {
            val a = t * (0.6f + k * 0.07f) + k * 0.7f
            val orbit = R * (1.18f + 0.1f * sin(k * 1.3f + t * 0.5f))
            val p = Offset(c.x + orbit * cos(a), c.y + orbit * 0.42f * sin(a) * (if (k % 2 == 0) 1 else -1) + orbit * 0.3f * sin(a + k))
            drawCircle(Color.White.copy(alpha = 0.25f + 0.5f * energy * (0.5f + 0.5f * sin(t * 3 + k))), (1.2f + 1.4f * energy) * density, p)
        }

        // Thinking ring
        if (ringAlpha > 0.01f) {
            rotate(t * 140f, c) {
                drawArc(
                    Brush.sweepGradient(listOf(Color.Transparent, Nova.PinkLight.copy(alpha = ringAlpha), Color.Transparent), c),
                    0f, 250f, false,
                    topLeft = Offset(c.x - R * 1.32f, c.y - R * 1.32f),
                    size = androidx.compose.ui.geometry.Size(R * 2.64f, R * 2.64f),
                    style = Stroke(2.dp.toPx()),
                )
            }
        }
    }
}

/** A frame whose border glows with a slowly turning gradient when [active]. */
@Composable
fun GlowFrame(
    active: Boolean, shape: Shape, modifier: Modifier = Modifier, inner: Modifier = Modifier, width: Dp = 1.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val a by animateFloatAsState(if (active) 1f else 0f, tween(500), label = "glow")
    val t = rememberClock(1f)
    Box(
        modifier.clip(shape).drawBehind {
            drawRect(Color(0x14FFFFFF))
            if (a > 0.01f) rotate(t * 90f) {
                val d = size.maxDimension
                drawCircle(
                    Brush.sweepGradient(listOf(Pal.Pink, Pal.Purple, Pal.Blue, Pal.Cyan, Pal.Peach, Pal.Pink)),
                    d, center, alpha = a,
                )
            }
        }.padding(width),
    ) {
        Box(Modifier.clip(shape).background(Color(0xF00E0812)).then(inner), contentAlignment = androidx.compose.ui.Alignment.CenterStart, content = content)
    }
}
