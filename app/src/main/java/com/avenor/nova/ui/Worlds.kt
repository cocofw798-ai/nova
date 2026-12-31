package com.avenor.nova.ui

import android.content.Context
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.avenor.nova.Room
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin

/** The three places Nova's app can look like. She is the same Nova in all of them. */
enum class World(val title: String, val words: String) {
    Sky("Sky", "The sky outside, at this hour"),
    Home("At home", "You're in her room with her"),
    Liquid("Liquid", "Thick glass and moving colour"),
}

/** Every colour of one world at one hour. [light]: dark words on a light world. */
class Look(
    val light: Boolean,
    val text: Color, val muted: Color, val faint: Color,
    val accent: Color, val soft: Color,
    val button: List<Color>, val onButton: Color,
    /** What the glass is tinted with, from top to bottom. */
    val glass: Pair<Color, Color>,
    /** Over the blurred world, behind the pages with a lot to read. */
    val veil: Color,
    /** Sheets and her little windows over other apps, where there's no world behind to look through. */
    val sheet: Pair<Color, Color>,
    val danger: Color, val ok: Color, val warn: Color,
)

object Worlds {
    /** What the user picked: a [World]'s name, or "daily" for another one each day. */
    val choice = mutableStateOf(World.Home.name)
    /** Minutes since midnight. Moves along while something of hers is on the screen. */
    private val minute = mutableIntStateOf(clock())
    /** For the pictures. */
    internal var test: World? = null

    private fun clock() = Room.testHour?.let { it * 60 + 10 } ?: Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
    fun tick() { minute.intValue = clock() }
    val hour get() = minute.intValue / 60

    fun init(c: Context) { choice.value = c.getSharedPreferences("nova", Context.MODE_PRIVATE).getString("world", World.Home.name) ?: World.Home.name; tick() }
    fun pick(c: Context, name: String) { c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putString("world", name).apply(); choice.value = name; tick() }

    val now: World by derivedStateOf { minute.intValue; of(choice.value, Calendar.getInstance().get(Calendar.DAY_OF_YEAR)) }
    internal fun of(choice: String, day: Int) = if (choice == "daily") World.entries[day % 3] else World.entries.firstOrNull { it.name == choice } ?: World.Home

    val look: Look by derivedStateOf { look(now, minute.intValue / 60) }

    fun look(w: World, hour: Int): Look = when (w) {
        World.Sky -> if (RoomArt.sky(hour) == RoomArt.Sky.Day || RoomArt.sky(hour) == RoomArt.Sky.Dawn) SKY_LIGHT else SKY_DARK
        World.Home -> HOME
        World.Liquid -> LIQUID
    }

    private val SKY_LIGHT = Look(
        light = true, text = Color(0xFF0C2136), muted = Color(0xFF27435C), faint = Color(0xFF3B5870), accent = Color(0xFF9C1F4C), soft = Color(0xFF16344F),
        button = listOf(Color(0xFF17405F), Color(0xFF0C2136)), onButton = Color.White,
        glass = Color(0x8CFFFFFF) to Color(0x80FFFFFF), veil = Color(0xB8F3F9FE), sheet = Color(0xFFF5FAFE) to Color(0xFFE2EFF8),
        danger = Color(0xFFA81D3B), ok = Color(0xFF0E6B45), warn = Color(0xFF7F4A00),
    )
    private val SKY_DARK = Look(
        light = false, text = Color(0xFFFFFFFF), muted = Color(0xFFD6DFF4), faint = Color(0xFFB3C0E0), accent = Color(0xFFFFC2AD), soft = Color(0xFFFFE6DA),
        button = listOf(Color(0xFFFFFFFF), Color(0xFFDDE7FF)), onButton = Color(0xFF13264D),
        glass = Color(0x9C16244F) to Color(0xA0101C40), veil = Color(0xB80B1636), sheet = Color(0xFF1C2D5E) to Color(0xFF101B3E),
        danger = Color(0xFFFFB0BC), ok = Color(0xFF9BEBC0), warn = Color(0xFFFFD596),
    )
    private val HOME = Look(
        light = false, text = Color(0xFFFFFFFF), muted = Color(0xFFEBD8E8), faint = Color(0xFFD0B5CC), accent = Color(0xFFFFB9DC), soft = Color(0xFFFFDDEE),
        button = listOf(Color(0xFFFFE9F5), Color(0xFFFF9FCF)), onButton = Color(0xFF43204F),
        glass = Color(0x803A1B4A) to Color(0x942A1239), veil = Color(0xC01F0E2B), sheet = Color(0xFF3B2049) to Color(0xFF24122F),
        danger = Color(0xFFFFAFBF), ok = Color(0xFF9BEBC0), warn = Color(0xFFFFD596),
    )
    private val LIQUID = Look(
        light = false, text = Color(0xFFFFFFFF), muted = Color(0xFFD9DEF4), faint = Color(0xFFB4BCE0), accent = Color(0xFFFFB79A), soft = Color(0xFFFFE0D2),
        button = listOf(Color(0xFFFFB98A), Color(0xFFFF7A62)), onButton = Color(0xFF34071A),
        glass = Color(0x720E1440) to Color(0x7A090F30), veil = Color(0xC0080E2A), sheet = Color(0xFF1A2560) to Color(0xFF0C1338),
        danger = Color(0xFFFFB4B4), ok = Color(0xFF8DEFC6), warn = Color(0xFFFFD596),
    )
}

/** See-through white on a dark world; see-through ink on a light one, so bars and lines stay visible. */
fun veil(argb: Long): Color = if (Worlds.look.light) Color(0xFF0C2136).copy(alpha = ((argb ushr 24) and 0xFF) / 255f * 0.75f) else Color(argb)

/** What a card or a button is filled with: a thin white film, thicker on a light world. */
fun film(argb: Long): Color = if (Worlds.look.light) Color.White.copy(alpha = (0.34f + ((argb ushr 24) and 0xFF) / 255f * 1.6f).coerceAtMost(0.8f)) else Color(argb)

/** A colour for words. Made for a dark world; on a light one it gets darker until you can read it. */
fun ink(c: Color): Color {
    if (!Worlds.look.light) return c
    var out = c.copy(alpha = 1f); var i = 0
    while (i++ < 12 && out.luminance() > 0.13f) out = lerp(out, Color(0xFF0C2136), 0.16f)
    return out.copy(alpha = c.alpha)
}
fun ink(argb: Long): Color = ink(Color(argb))

// ---------- The scenery ----------

/** Nothing Android in here: it's drawn big on the screen, and very small for the glass to bend. */
object Scenery {
    private class Sky(val top: Color, val mid: Color, val low: Color, val at: Float, val sun: Color, val cloud: Float, val stars: Float, val h: List<Color>)
    private val DAY = Sky(Color(0xFF4FB0F2), Color(0xFFA9DCF7), Color(0xFFFFE3C2), 0.45f, Color(0xFFFFF6D8), 0.9f, 0f,
        listOf(Color(0xFFFF9D7A), Color(0xFFF0638B), Color(0xFFFFD36B), Color(0xFFFF8F5A), Color(0xFF3FB6A0), Color(0xFF0D6F86)))
    private val DAWN = Sky(Color(0xFF7FB2EE), Color(0xFFFFCDBF), Color(0xFFFFEBCB), 0.42f, Color(0xFFFFF1CF), 0.75f, 0f,
        listOf(Color(0xFFF9A9A6), Color(0xFFD9749C), Color(0xFFFFCB97), Color(0xFFF08F7E), Color(0xFF6FB3B4), Color(0xFF3A7C97)))
    private val DUSK = Sky(Color(0xFF262C78), Color(0xFF9A4F96), Color(0xFFFFAE78), 0.42f, Color(0xFFFFD9A0), 0.28f, 0.35f,
        listOf(Color(0xFFB9527F), Color(0xFF6B2F78), Color(0xFFE0785F), Color(0xFF93406F), Color(0xFF2C6B8C), Color(0xFF15345F)))
    private val NIGHT = Sky(Color(0xFF0C1F4A), Color(0xFF3757A6), Color(0xFFF08B8B), 0.50f, Color(0xFFFFF3D6), 0.10f, 1f,
        listOf(Color(0xFF7C4A97), Color(0xFF4A2A72), Color(0xFFB85A7F), Color(0xFF6D3470), Color(0xFF1F6D84), Color(0xFF0D2F55)))
    private fun of(hour: Int) = when (RoomArt.sky(hour)) { RoomArt.Sky.Day -> DAY; RoomArt.Sky.Dawn -> DAWN; RoomArt.Sky.Dusk -> DUSK; RoomArt.Sky.Night -> NIGHT }

    /** Draws [w] over the whole surface, as it is after [t] seconds. Her room is a picture of its own ([RoomArt]). */
    fun draw(d: DrawScope, w: World, hour: Int, t: Float) { if (w == World.Liquid) liquid(d, t) else sky(d, of(hour), hour, t) }

    private fun DrawScope.hill(y: Float, a: Color, b: Color, f: Path.(Float, Float) -> Unit) {
        val p = Path().apply { f(size.width / 412f, size.height / 892f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(p, Brush.verticalGradient(listOf(a, b), size.height * y / 892f, size.height))
    }

    private fun sky(d: DrawScope, s: Sky, hour: Int, t: Float) = with(d) {
        val w = size.width; val h = size.height; val u = w / 412f
        drawRect(Brush.verticalGradient(0f to s.top, s.at to s.mid, 0.68f to s.low))
        if (s.stars > 0f) for (i in 0 until 46) {
            val y = (i * 61.7f) % 430f; val a = (0.4f + (i % 4) * 0.15f) * s.stars * (0.75f + 0.25f * sin(t * (0.5f + i % 5 * 0.13f) + i))
            drawCircle(Color.White.copy(alpha = a.coerceIn(0f, 1f)), (0.7f + (i % 3) * 0.5f) * u, Offset((i * 97.3f) % 412f * u, y * h / 892f))
        }
        val c = when (RoomArt.sky(hour)) { RoomArt.Sky.Night -> Offset(92f * u, h * 0.285f); RoomArt.Sky.Dusk -> Offset(318f * u, h * 0.50f); RoomArt.Sky.Dawn -> Offset(84f * u, h * 0.47f); else -> Offset(338f * u, h * 0.265f) }
        drawCircle(Brush.radialGradient(listOf(s.sun.copy(alpha = 0.55f), s.sun.copy(alpha = 0f)), c, 110f * u), 110f * u, c)
        drawCircle(s.sun, 36f * u, c)
        // Clouds: soft heaps, drifting to the right and coming back on the left.
        if (s.cloud > 0f) for ((i, k) in CLOUDS.withIndex()) {
            val x = ((k[0] + t * k[3]) % 620f) - 130f; val y = k[1] * h / 892f; val z = k[2] * u; val col = Color.White.copy(alpha = s.cloud * if (i == 1) 0.75f else 1f)
            val p = Path().apply {
                fun ball(cx: Float, cy: Float, r: Float) = addOval(androidx.compose.ui.geometry.Rect(x * u + (cx - r) * z, y + (cy - r) * z, x * u + (cx + r) * z, y + (cy + r) * z))
                ball(26f, 0f, 24f); ball(60f, -16f, 34f); ball(100f, -6f, 28f)
                addRoundRect(androidx.compose.ui.geometry.RoundRect(x * u, y - 4 * z, x * u + 130 * z, y + 24 * z, CornerRadius(14 * z)))
            }
            drawPath(p, col)
        }
        hill(500f, s.h[0], s.h[1]) { x, y -> moveTo(0f, 560 * y); cubicTo(90 * x, 470 * y, 170 * x, 500 * y, 250 * x, 545 * y); cubicTo(330 * x, 590 * y, 370 * x, 560 * y, 412 * x, 500 * y) }
        hill(610f, s.h[2], s.h[3]) { x, y -> moveTo(0f, 660 * y); cubicTo(80 * x, 600 * y, 190 * x, 590 * y, 280 * x, 650 * y); cubicTo(330 * x, 684 * y, 390 * x, 650 * y, 412 * x, 630 * y) }
        hill(710f, s.h[4], s.h[5]) { x, y -> moveTo(0f, 760 * y); cubicTo(120 * x, 690 * y, 210 * x, 770 * y, 300 * x, 745 * y); cubicTo(350 * x, 731 * y, 390 * x, 710 * y, 412 * x, 716 * y) }
    }
    private val CLOUDS = listOf(floatArrayOf(110f, 330f, 1f, 1.6f), floatArrayOf(400f, 262f, 0.62f, 1.0f), floatArrayOf(560f, 140f, 0.5f, 0.7f))

    private val BLUE = listOf(Color(0xFF5AD1FF), Color(0xFF2766FF), Color(0xFF1A1F9C))
    private val CORAL = listOf(Color(0xFFFFB36B), Color(0xFFFF5A4D), Color(0xFFD81E6C))
    private fun liquid(d: DrawScope, t: Float) = with(d) {
        val x = size.width / 412f; val y = size.height / 892f
        fun sway(i: Int, a: Float = 13f) = a * sin(t * (0.21f + i % 4 * 0.05f) + i * 1.9f)
        drawRect(Brush.verticalGradient(listOf(Color(0xFF0E1540), Color(0xFF0A1030), Color(0xFF070B22))))
        fun ribbon(p: Path, width: Float, cols: List<Color>, shine: Color) {
            val to = Offset(size.width, size.height)
            // Dark at the edges, lighter in the middle: that's what makes it round.
            drawPath(p, Brush.linearGradient(cols.map { lerp(it, Color(0xFF050822), 0.38f) }, Offset.Zero, to), style = Stroke(width * x, cap = StrokeCap.Round))
            drawPath(p, Brush.linearGradient(cols, Offset.Zero, to), style = Stroke(width * 0.86f * x, cap = StrokeCap.Round))
            for (k in 1..3) drawPath(p, shine.copy(alpha = 0.075f), style = Stroke(width * (0.68f - k * 0.16f) * x, cap = StrokeCap.Round))
        }
        ribbon(Path().apply {
            moveTo(-60 * x, (150 + sway(0)) * y); cubicTo((120 + sway(1)) * x, 40 * y, 300 * x, (160 + sway(2)) * y, (250 + sway(3)) * x, 330 * y)
            cubicTo((200 + 2 * sway(3) - sway(5)) * x, 500 * y, (40 + sway(5)) * x, 470 * y, (120 + sway(6)) * x, (640 + sway(7)) * y); cubicTo(200 * x, 810 * y, 420 * x, 700 * y, 470 * x, 600 * y)
        }, 150f, BLUE, Color.White)
        ribbon(Path().apply {
            moveTo(470 * x, 60 * y); cubicTo((330 + sway(8)) * x, 120 * y, (380 + sway(9)) * x, 280 * y, (250 + sway(10)) * x, (400 + sway(11)) * y)
            cubicTo(120 * x, 520 * y, (-40 + sway(12)) * x, 520 * y, (20 + sway(13)) * x, (720 + sway(14)) * y); cubicTo((80 - sway(13)) * x, 920 * y, 280 * x, 900 * y, 460 * x, 840 * y)
        }, 104f, CORAL, Color(0xFFFFF0D8))
    }

    /** A wave line at [level] (0 at the bottom, 1 at the top), for the glass that fills up. */
    fun liquidIn(d: DrawScope, level: Float, t: Float) = with(d) {
        val w = size.width; val top = size.height * (1 - level.coerceIn(0f, 1f)); val a = size.width * 0.026f
        fun wave(x: Float, ph: Float) = top + a * sin(x / w * 6.6f + t * 1.5f + ph) + a * 0.5f * cos(x / w * 11f - t * 1.1f + ph)
        fun body(ph: Float) = Path().apply { moveTo(0f, wave(0f, ph)); for (i in 1..28) lineTo(w * i / 28, wave(w * i / 28, ph)); lineTo(w, size.height); lineTo(0f, size.height); close() }
        drawPath(body(1.7f), Color(0x88FFB08A))
        drawPath(body(0f), Brush.verticalGradient(listOf(Color(0xFFF2785A), Color(0xFFD8404F), Color(0xFFA81A5C)), top, size.height))
        val line = Path().apply { moveTo(0f, wave(0f, 0f)); for (i in 1..28) lineTo(w * i / 28, wave(w * i / 28, 0f)) }
        drawPath(line, Color(0xCCFFE6D2), style = Stroke(size.width * 0.007f))
    }
}
