package com.avenor.nova.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.Mood
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Nova's core inside a "heads-up display": turning rings with tick marks,
 * a ring of sound bars that dance with her voice (and yours), and orbit lines.
 */
@Composable
fun CoreHud(mood: Mood, level: Float, modifier: Modifier = Modifier) {
    val smooth by animateFloatAsState(level, tween(80), label = "lvl")
    val busy = mood == Mood.Thinking || mood == Mood.Acting
    val speed by animateFloatAsState(if (busy) 3f else if (mood == Mood.Idle) 0.6f else 1.4f, tween(700), label = "spd")
    val voice by animateFloatAsState(if (mood == Mood.Listening || mood == Mood.Speaking) 1f else 0f, tween(400), label = "voice")
    val t = rememberClock(speed)
    val accent = when (mood) {
        Mood.Thinking -> Color(0xFFB98AF0)
        Mood.Acting -> Nova.Rose
        Mood.Listening -> Nova.Pink
        Mood.Speaking -> Nova.PinkLight
        Mood.Idle -> Nova.Pink
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val R = size.minDimension / 2

            // Outer tick ring
            rotate(t * 6f, c) {
                for (i in 0 until 120) {
                    val a = i / 120f * 2f * PI.toFloat()
                    val long = i % 10 == 0
                    val r1 = R * 0.97f
                    val r2 = R * (if (long) 0.9f else 0.94f)
                    drawLine(
                        Color.White.copy(alpha = if (long) 0.35f else 0.12f),
                        Offset(c.x + r1 * cos(a), c.y + r1 * sin(a)), Offset(c.x + r2 * cos(a), c.y + r2 * sin(a)),
                        strokeWidth = if (long) 1.6f * density else 1f * density,
                    )
                }
            }
            // Dashed ring, turning the other way
            rotate(-t * 14f, c) {
                drawCircle(
                    accent.copy(alpha = 0.35f), R * 0.86f, c,
                    style = Stroke(1.2f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * density, 9f * density))),
                )
            }
            // Three bright arc segments
            rotate(t * 30f, c) {
                for (k in 0 until 3) {
                    drawArc(
                        Brush.sweepGradient(listOf(Color.Transparent, accent, Color.Transparent), c),
                        k * 120f, 70f, false,
                        topLeft = Offset(c.x - R * 0.8f, c.y - R * 0.8f), size = Size(R * 1.6f, R * 1.6f),
                        style = Stroke(2.2f * density, cap = StrokeCap.Round),
                    )
                }
            }
            // Sound bars
            val bars = 64
            for (i in 0 until bars) {
                val a = i / bars.toFloat() * 2f * PI.toFloat() - PI.toFloat() / 2
                val wave = 0.5f + 0.5f * sin(a * 5 + t * 4f) * cos(a * 3 - t * 2.3f)
                val idle = 0.04f + 0.03f * wave
                val loud = voice * (0.06f + smooth * 0.22f * (0.4f + 0.6f * abs(sin(a * 7 + t * 9f))))
                val busyBars = if (busy) 0.05f * (0.5f + 0.5f * sin(a * 2 - t * 3f)) else 0f
                val len = R * (idle + loud + busyBars)
                val r1 = R * 0.66f
                drawLine(
                    Brush.linearGradient(listOf(accent.copy(alpha = 0.9f), Nova.Violet.copy(alpha = 0.2f)),
                        Offset(c.x + r1 * cos(a), c.y + r1 * sin(a)), Offset(c.x + (r1 + len) * cos(a), c.y + (r1 + len) * sin(a))),
                    Offset(c.x + r1 * cos(a), c.y + r1 * sin(a)), Offset(c.x + (r1 + len) * cos(a), c.y + (r1 + len) * sin(a)),
                    strokeWidth = 2f * density, cap = StrokeCap.Round,
                )
            }
            // Tilted orbit lines
            for (k in 0 until 2) {
                rotate(25f + k * 110f + t * (4f + k * 3), c) {
                    drawOval(
                        Color.White.copy(alpha = 0.10f),
                        topLeft = Offset(c.x - R * 0.78f, c.y - R * 0.28f), size = Size(R * 1.56f, R * 0.56f),
                        style = Stroke(1f * density),
                    )
                    val a = t * (1.2f + k * 0.5f)
                    drawCircle(accent, 2.5f * density, Offset(c.x + R * 0.78f * cos(a), c.y + R * 0.28f * sin(a)))
                }
            }
        }
        NovaCore(mood, level, Modifier.fillMaxSize(0.62f))
    }
}

/** "● ONLINE · THINKING" status line in a techy font. */
@Composable
fun StatusTag(mood: Mood, extra: String = "") {
    val blink = rememberInfiniteTransition(label = "blink")
    val a by blink.animateFloat(0.3f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val word = when (mood) {
        Mood.Idle -> "ONLINE"; Mood.Listening -> "LISTENING"; Mood.Thinking -> "THINKING"; Mood.Acting -> "WORKING"; Mood.Speaking -> "SPEAKING"
    }
    Row(
        Modifier.clip(CircleShape).background(Color(0x22FFFFFF)).padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF8FD6A8).copy(alpha = if (mood == Mood.Idle) a else 1f)))
        Spacer(Modifier.width(8.dp))
        Text(
            "NOVA · $word" + if (extra.isNotEmpty()) " · $extra" else "",
            color = Nova.PinkLight, fontSize = 10.sp, letterSpacing = 2.sp, fontFamily = FontFamily.Monospace,
        )
    }
}

/** A soft band of light that sweeps across a card every few seconds. */
fun Modifier.shimmer(t: Float): Modifier = drawWithContent {
    drawContent()
    val p = (t % 7f) / 7f * 3f - 1f // -1..2, visible part is 0..1
    if (p in -0.3f..1.3f) {
        val x = p * size.width
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, Color.White.copy(alpha = 0.07f), Color.Transparent),
                Offset(x - size.width * 0.3f, 0f), Offset(x + size.width * 0.3f, size.height),
            ),
        )
    }
}
