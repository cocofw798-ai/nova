package com.avenor.nova.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.avenor.nova.Agent
import com.avenor.nova.Growth
import com.avenor.nova.Mood
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** How Nova looks right now. */
private val BACK = Color(0xFF2A1238)
enum class Face { Rest, Think, Work, Happy, Stuck, Sleep, Sleepy, Grumpy }

/** Her face from what she's doing; after a task she looks happy (done) or worried (stuck) for a few seconds. */
@Composable
fun currentFace(): Face {
    val mood by Agent.mood
    val running by Agent.running
    val outcome by Agent.outcome
    var fresh by remember { mutableStateOf(false) }
    // What the day does to her; excited, she jumps now and then.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val feels by com.avenor.nova.Moods.now
    var jump by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { runCatching { com.avenor.nova.Moods.refresh(ctx) }; delay(60_000) } }
    LaunchedEffect(feels) { jump = false; if (feels == com.avenor.nova.Moods.State.Excited) while (true) { delay(4200); jump = true; delay(1600); jump = false } }
    LaunchedEffect(outcome) {
        val o = outcome ?: return@LaunchedEffect
        val left = 4000 - (System.currentTimeMillis() - o.second)
        if (left <= 0) { fresh = false; return@LaunchedEffect }
        fresh = true; delay(left); fresh = false
    }
    return when {
        com.avenor.nova.Dreams.asleep.value -> Face.Sleep
        running && mood == Mood.Acting -> Face.Work
        running || mood == Mood.Thinking || mood == Mood.Listening -> Face.Think
        mood == Mood.Speaking -> Face.Happy
        fresh && outcome?.first == true -> Face.Happy
        fresh && outcome?.first == false -> Face.Stuck
        else -> feels.let { com.avenor.nova.Moods.face(jump) }
    }
}

/**
 * Nova herself: a drop of liquid made of glowing pixels. A big core and five droplets that drift,
 * merge and split, so she always moves a little. Thinking, the droplets swirl out; working, they reach
 * out to the side; done, she bounces; stuck, she sags and turns blue. She has two little eyes that blink.
 *
 * Everything is a pure function of [face] and time, the same maths as the design mock-up.
 */
@Composable
fun NovaBlob(face: Face, modifier: Modifier = Modifier, cells: Int = 26, glow: Boolean = true, look: Growth.Look = Growth.look.value, shadow: Boolean = false, solid: Boolean = false) {
    val time = rememberTime(when (face) { Face.Think -> 1.3f; Face.Sleep -> 0.5f; Face.Sleepy -> 0.65f; else -> 1f })
    Canvas(modifier) {
        val t = time.value
        val s = size.minDimension
        val ox = (size.width - s) / 2; val oy = (size.height - s) / 2
        if (glow) {
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(
                Brush.radialGradient(listOf((if (face == Face.Stuck) Pal.Blue else Forms.at(look.colour, t * 0.04f)).copy(alpha = 0.35f), Color.Transparent), c, s / 2), s / 2, c,
            )
            // The second glow she chose, breathing against her own.
            if (look.glow.isNotEmpty()) drawCircle(Brush.radialGradient(0f to Color.Transparent, 0.55f to Forms.at(look.glow, t * 0.05f).copy(alpha = 0.42f + 0.12f * sin(t * 1.6f)), 1f to Color.Transparent, center = c, radius = s / 2), s / 2, c)
        }
        // Later on she has a body.
        if (look.stage >= 3) {
            val g = Forms.figure(look, face, t)
            val cell = s / Forms.N; val w = cell * 0.9f
            val dy = cell * if (face == Face.Happy) -abs(sin(t * 4)) * 2f else if (look.body == "ghosty" && look.stage == 3) sin(t * 1.8f) * 0.8f else sin(t * 2f) * 0.35f
            // On a busy background she needs something behind her pixels, or it shines through the gaps.
            if (solid) for (y in 0 until Forms.N) for (x in 0 until Forms.N) if (g[y * Forms.N + x] != null) drawRect(BACK, Offset(ox + x * cell - 0.5f, oy + y * cell + dy - 0.5f), Size(cell + 1f, cell + 1f))
            for (y in 0 until Forms.N) for (x in 0 until Forms.N) g[y * Forms.N + x]?.let { drawRoundRect(if (shadow) Color(0xFF2C1B3A) else it, Offset(ox + x * cell, oy + y * cell + dy), Size(w, w), CornerRadius(w * 0.25f)) }
            return@Canvas
        }
        val cell = s / cells
        val B = Blob.blobs(face, t)
        val eyes = Blob.look(face, t)
        val by = B[1]
        val blink = (t % 4.2f) < 0.14f
        for (j in 0 until cells) for (i in 0 until cells) {
            val x = ((i + 0.5f) / cells * 2 - 1) * 0.78f
            val y = ((j + 0.5f) / cells * 2 - 1) * 0.78f
            val f = Blob.field(B, x, y)
            val big = 1.56f / cells
            if (look.stage > 0) {
                val over = Forms.front(look, x, y - by, t, big) ?: if (f < 1f) Forms.behind(look, x, y - by, t) else null
                if (over != null) { val w = cell * 0.88f; drawRoundRect(if (shadow) Color(0xFF2C1B3A) else over, Offset(ox + i * cell, oy + j * cell), Size(w, w), CornerRadius(w * 0.28f)); continue }
            }
            val th = 1 + 0.12f * sin(x * 7 + t * 3) * cos(y * 6 - t * 2.2f)
            if (f < th * 0.55f) continue
            var col = if (face == Face.Stuck) Pal.at(t * 0.04f + x * 0.25f + y * 0.18f + 0.45f) else Forms.at(look.colour, t * 0.04f + x * 0.25f + y * 0.18f)
            if (look.glow.isNotEmpty() && f < th * 1.25f) col = Forms.at(look.glow, t * 0.05f + x * 0.2f)
            var k: Float; var sz: Float; var a = 1f
            if (f < th) { // mist around her
                if ((i * 7 + j * 13 + floor(t * 6).toInt()) % 5 != 0) continue
                a = (f - th * 0.55f) / (th * 0.45f) * 0.35f; sz = 0.35f; k = 1f
            } else {
                val inner = min(1f, (f - th) / 2.5f)
                k = 0.55f + 0.45f * (1 - inner) + if (f < th * 1.25f) 0.35f else 0f // bright rim
                sz = 0.84f
                val gx = x + 0.25f; val gy = y - by + 0.25f
                if (gx * gx + gy * gy < 0.008f) { col = Color(0xFFFFF0FA); k = 1.1f } // shine
                // eyes
                val ex = abs(x - eyes.first) - 0.14f
                val ey = y - (by - 0.04f + eyes.second)
                val eye = if (face == Face.Happy) {
                    abs(abs(ex) - (-ey) * 0.9f) < 0.04f && abs(ex) < 0.08f && ey <= 0.02f && ey > -0.09f
                } else {
                    // Closed eyes are exactly one row of pixels: any thinner and they'd vanish between two rows.
                    val row = floor(((by - 0.04f + eyes.second) / 0.78f + 1) / 2 * cells).toInt()
                    // Grumpy: eyebrows that slant down to the middle. Sleepy: eyelids that hang halfway, and long blinks.
                    if (face == Face.Grumpy) abs(ey + 0.085f + ex * 0.75f) < 0.032f && abs(ex) < 0.1f || !blink && abs(ex) < 0.045f && ey > -0.02f && ey < 0.075f
                    else if (face == Face.Sleepy) j == row && abs(ex) < 0.08f || (t % 5f) > 1.1f && abs(ex) < 0.045f && ey > 0f && ey < 0.075f
                    else if (blink || face == Face.Sleep) j == row && abs(ex) < (if (face == Face.Sleep) 0.08f else 0.045f)
                    else abs(ex) < 0.045f && abs(ey) < (if (face == Face.Stuck) 0.035f else 0.075f)
                }
                if (eye) { col = Color(0xFF160C22); k = 1f; sz = 0.9f }
            }
            val c = Color(min(1f, col.red * k), min(1f, col.green * k), min(1f, col.blue * k), a)
            val w = cell * sz; val o = (cell - w) / 2
            if (solid && f >= th) drawRect(BACK, Offset(ox + i * cell - 0.5f, oy + j * cell - 0.5f), Size(cell + 1f, cell + 1f))
            drawRoundRect(if (shadow) Color(0xFF2C1B3A).copy(alpha = a) else c, Offset(ox + i * cell + o, oy + j * cell + o), Size(w, w), CornerRadius(w * 0.28f))
        }
    }
}

/** The maths of her body, kept apart so it can be tested without drawing. */
object Blob {
    /** x, y, r of the core then the five droplets, flat. */
    fun blobs(face: Face, t: Float): FloatArray {
        val out = FloatArray(18)
        var cy = 0f; var cr = 0.40f + 0.015f * sin(t * 2.1f)
        if (face == Face.Happy) cy = -abs(sin(t * 4)) * 0.12f + 0.05f
        if (face == Face.Stuck) { cy = 0.06f; cr = 0.37f }
        if (face == Face.Sleepy) { cy = 0.03f + 0.03f * abs(sin(t * 0.7f)); cr = 0.39f + 0.02f * sin(t * 1.4f) } // nodding off
        if (face == Face.Grumpy) { cy = 0.05f; cr = 0.395f }
        if (face == Face.Sleep) { cy = 0.05f; cr = 0.38f + 0.035f * sin(t * 2f) } // slow, deep breaths
        out[0] = 0f; out[1] = cy; out[2] = cr
        for (i in 0 until 5) {
            val ph = i * 1.2566f
            var sp = 0.5f; var rad = 0.30f + 0.06f * sin(t * 1.3f + i); var r = 0.13f + 0.03f * sin(t * 1.7f + i * 2)
            when (face) {
                Face.Think -> { sp = 1.6f; rad = 0.5f + 0.12f * sin(t * 2 + i * 1.7f); r *= 0.75f }
                Face.Work -> { sp = 0.9f; rad = 0.32f + 0.32f * max(0f, sin(t * 2.4f - i * 0.9f)) }
                Face.Happy -> { sp = 1f; rad = 0.36f }
                Face.Stuck -> { sp = 0.25f; rad = 0.3f }
                Face.Sleep -> { sp = 0.15f; rad = 0.26f }
                Face.Sleepy -> { sp = 0.25f; rad = 0.28f }
                Face.Grumpy -> { sp = 0.35f; rad = 0.27f }
                Face.Rest -> {}
            }
            var a = ph + t * sp * (if (i % 2 == 1) 1 else -1) * 0.8f + t * sp * 0.4f
            var x = cos(a) * rad; var y = sin(a) * rad * 0.85f
            if (face == Face.Work) { a = -0.5f + (i - 2) * 0.35f; x = cos(a) * rad; y = sin(a) * rad * 0.6f }
            if (face == Face.Stuck) { y = abs(y) + 0.25f + 0.05f * sin(t + i); x *= 1.2f }
            out[3 + i * 3] = x; out[4 + i * 3] = cy + y; out[5 + i * 3] = r
        }
        return out
    }

    fun field(b: FloatArray, x: Float, y: Float): Float {
        var f = 0f
        var k = 0
        while (k < b.size) {
            val dx = x - b[k]; val dy = y - b[k + 1]
            f += b[k + 2] * b[k + 2] / (dx * dx + dy * dy + 1e-4f)
            k += 3
        }
        return f
    }

    /** Where her eyes look. */
    fun look(face: Face, t: Float): Pair<Float, Float> = when (face) {
        Face.Rest -> sin(t * 0.6f) * 0.04f to 0f
        Face.Think -> 0.06f to -0.08f
        Face.Work -> 0.09f to -0.02f
        Face.Happy -> 0f to -0.02f
        Face.Stuck -> -0.02f to 0.06f
        Face.Sleep -> 0f to 0.05f
        Face.Sleepy -> 0f to 0.02f
        Face.Grumpy -> sin(t * 0.4f) * 0.03f to 0.02f
    }

    fun tint(face: Face, t: Float): Color = if (face == Face.Stuck) Pal.Blue else Pal.at(t * 0.04f)
}
