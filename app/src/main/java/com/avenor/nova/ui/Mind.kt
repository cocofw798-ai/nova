package com.avenor.nova.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.Memory
import com.avenor.nova.Mood
import com.avenor.nova.Procedures
import com.avenor.nova.Routines
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** The kinds of things Nova remembers, each with its own colour. */
enum class Kind(val color: Color, val title: String) {
    People(Color(0xFFFF8CC6), "People"),
    Apps(Color(0xFFC7A4FF), "Apps"),
    Routines(Color(0xFFFFC27A), "Routines"),
    Places(Color(0xFF7FE0D0), "Places"),
    You(Color(0xFFE6DAF2), "You"),
}

/** One memory floating around her. */
data class MindNode(val label: String, val kind: Kind, val full: String = "", val hot: Boolean = false, val detail: String = "")

/** Colours that slowly flow through her: pink, purple, blue, cyan, peach. */
object Pal {
    private val stops = listOf(
        Color(0xFFFF6EB9), Color(0xFFC86EFF), Color(0xFF6982FF), Color(0xFF50DCF0), Color(0xFFFFA078), Color(0xFFFF6EB9),
    )
    val Pink = stops[0]; val Purple = stops[1]; val Blue = stops[2]; val Cyan = stops[3]; val Peach = stops[4]
    val Accent = Brush.linearGradient(listOf(Pink, Purple, Cyan))
    val Orb = Brush.radialGradient(listOf(Color(0xFFFFE6F3), Color(0xFFFF7AC0), Color(0xFF8B6BFF), Color(0xFF4FD8E8)))

    // Her mood tints everything a little (set from her diary).
    private var moodColor = Color.White
    private var moodAmt = 0f
    fun setMood(c: Color, amount: Float) { moodColor = c; moodAmt = amount }

    fun at(t: Float): Color {
        val x = ((t % 1f) + 1f) % 1f * 5f
        val i = floor(x).toInt().coerceIn(0, 4)
        val f = x - i
        val a = stops[i]; val b = stops[i + 1]
        val r = a.red + (b.red - a.red) * f; val g = a.green + (b.green - a.green) * f; val bl = a.blue + (b.blue - a.blue) * f
        val m = moodAmt
        return Color(r + (moodColor.red - r) * m, g + (moodColor.green - g) * m, bl + (moodColor.blue - bl) * m)
    }
}

/** True when the phone is set to remove animations. */
private fun motionOff(c: Context) =
    runCatching { Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)

/** A clock read only while drawing, so the screen redraws without recomposing. */
@Composable
fun rememberTime(speed: Float = 1f): State<Float> {
    val ctx = LocalContext.current
    val t = remember { mutableFloatStateOf(3f) }
    val s by rememberUpdatedState(speed)
    LaunchedEffect(Unit) {
        if (motionOff(ctx)) return@LaunchedEffect
        var last = 0L
        while (true) withFrameNanos { now ->
            if (last != 0L) t.floatValue += (now - last) / 1_000_000_000f * s
            last = now
        }
    }
    return t
}

/** Points spread evenly on a sphere. */
private fun sphere(n: Int, r: Float, seed: Int): Array<FloatArray> {
    val rnd = Random(seed)
    return Array(n) { i ->
        val y = 1f - i / (n - 1f) * 2f
        val q = sqrt(1f - y * y)
        val th = i * 2.39996f
        floatArrayOf(cos(th) * q * r, y * r, sin(th) * q * r, rnd.nextFloat())
    }
}

private fun energyOf(mood: Mood, level: Float) = when (mood) {
    Mood.Idle -> 0.25f
    Mood.Listening -> 0.5f + level * 0.6f
    Mood.Thinking -> 0.9f
    Mood.Acting -> 0.75f
    Mood.Speaking -> 0.45f + level * 0.6f
}

/**
 * Nova's particle mind: a body of light with an inner core, an outer shell and a
 * ring round her waist, with her memories orbiting in 3D. Memories she is using
 * right now get brackets and streams of sparks flowing to them.
 */
@Composable
fun ParticleMind(
    mood: Mood, level: Float, nodes: List<MindNode>, modifier: Modifier = Modifier,
    hud: Boolean = true, dust: Boolean = true, bodyScale: Float = 1f,
) {
    val energy by animateFloatAsState(energyOf(mood, level), tween(500), label = "energy")
    val speed by animateFloatAsState(
        when (mood) { Mood.Idle -> 0.6f; Mood.Thinking -> 1.8f; Mood.Acting -> 1.4f; else -> 1f }, tween(800), label = "speed",
    )
    val time = rememberTime(speed)
    val shell = remember { sphere(620, 1f, 1) }
    val core = remember { sphere(170, 0.42f, 2) }
    val disc = remember {
        val r = Random(3)
        Array(300) { val a = r.nextFloat() * 6.283f; val d = 1.25f + r.nextFloat() * 0.22f; floatArrayOf(cos(a) * d, (r.nextFloat() - .5f) * .04f, sin(a) * d, r.nextFloat()) }
    }
    val dustPts = remember { val r = Random(4); Array(110) { floatArrayOf(r.nextFloat(), r.nextFloat(), 0.3f + r.nextFloat() * 0.7f) } }
    val streams = remember { val r = Random(5); Array(110) { floatArrayOf(r.nextFloat(), 0.3f + r.nextFloat() * 0.45f, (r.nextFloat() - .5f)) } }
    val measurer = rememberTextMeasurer()
    val labels = remember(nodes) {
        nodes.map { n ->
            val main = measurer.measure(n.label, TextStyle(color = Color.White, fontSize = if (n.hot) 13.sp else 11.sp, fontWeight = if (n.hot) FontWeight.Medium else FontWeight.Normal))
            val det = if (n.hot && n.detail.isNotEmpty())
                measurer.measure(n.detail.uppercase(), TextStyle(color = n.kind.color, fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 0.5.sp))
            else null
            main to det
        }
    }
    // Where each memory sits: angle, height, radius.
    val layout = remember(nodes) {
        nodes.mapIndexed { i, _ ->
            val r = Random(i * 31 + 7)
            floatArrayOf(i * 2.39996f + r.nextFloat() * 0.4f, (r.nextFloat() - 0.5f) * 1.8f, 1.6f + r.nextFloat() * 0.35f)
        }
    }
    val hotIdx = nodes.indices.filter { nodes[it].hot }

    Canvas(modifier) {
        val s = time.value
        val w = size.width; val h = size.height
        val cx = w / 2; val cy = h / 2
        val rb = min(w, h * 0.95f) * 0.18f * bodyScale
        val tilt = 0.34f; val ct = cos(tilt); val st = sin(tilt)
        val px = FloatArray(4)
        fun proj(x: Float, y: Float, z: Float) {
            val y2 = y * ct - z * st; val z2 = y * st + z * ct
            val k = 2.2f / (3.4f - z2)
            px[0] = cx + x * rb * k; px[1] = cy + y2 * rb * k; px[2] = z2; px[3] = k
        }

        if (dust) for (d in dustPts) {
            val y = ((d[1] * h - s * 10f * d[2] * density) % h + h) % h
            drawCircle(Color(0xFFDCC8F0).copy(alpha = 0.22f * d[2]), 0.9f * d[2] * density, Offset(d[0] * w, y))
        }
        val glowR = rb * 2.6f
        drawCircle(
            Brush.radialGradient(
                listOf(Pal.at(s * 0.03f).copy(alpha = 0.18f + 0.12f * energy), Pal.Blue.copy(alpha = 0.08f), Color.Transparent),
                Offset(cx, cy), glowR,
            ), glowR, Offset(cx, cy),
        )

        if (hud) drawHud(cx, cy, rb, s, energy)

        // Tilted orbit rings
        for (rr in floatArrayOf(1.65f, 1.9f)) {
            val path = Path()
            var a = 0f
            while (a <= 6.35f) { proj(cos(a) * rr, 0f, sin(a) * rr); if (a == 0f) path.moveTo(px[0], px[1]) else path.lineTo(px[0], px[1]); a += 0.1f }
            drawPath(path, Color(0xFFEFE8F7).copy(alpha = 0.07f), style = Stroke(0.6f * density))
        }

        // Memories this frame
        val orbit = s * 0.12f
        val mx = FloatArray(nodes.size); val my = FloatArray(nodes.size); val mz = FloatArray(nodes.size); val mk = FloatArray(nodes.size)
        nodes.indices.forEach { i ->
            val l = layout[i]; val a = l[0] + orbit
            proj(cos(a) * l[2], l[1], sin(a) * l[2]); mx[i] = px[0]; my[i] = px[1]; mz[i] = px[2]; mk[i] = px[3]
        }
        // A spark jumping between two memories now and then
        if (nodes.size > 2) {
            val fl = floor(s * 0.8f).toInt(); val fp = s * 0.8f - fl
            val i1 = (fl * 3) % nodes.size; val i2 = (fl * 5 + 2) % nodes.size
            if (i1 != i2) {
                val p = Path().apply { moveTo(mx[i1], my[i1]); quadraticTo(cx, cy - rb * 0.6f, mx[i2], my[i2]) }
                drawPath(p, Color.White.copy(alpha = 0.3f * sin(fp * PI.toFloat())), style = Stroke(0.8f * density))
            }
        }
        nodes.indices.forEach { i ->
            val n = nodes[i]
            drawLine(
                if (n.hot) n.kind.color.copy(alpha = 0.45f) else Color(0xFFEFE8F7).copy(alpha = 0.04f + 0.06f * (mz[i] + 1)),
                Offset(cx, cy), Offset(mx[i], my[i]), (if (n.hot) 1.1f else 0.55f) * density,
            )
        }
        fun drawNode(i: Int) {
            val n = nodes[i]
            val a = (0.35f + 0.65f * (mz[i] + 1.2f) / 2.4f).coerceIn(0f, 1f)
            val rad = (if (n.hot) 3.5f else 2.3f) * mk[i] * density
            val c = Offset(mx[i], my[i])
            if (n.hot) {
                val pulse = 0.5f + 0.5f * sin(s * 4)
                drawCircle(n.kind.color.copy(alpha = 0.2f * pulse), rad * 3.2f, c)
                val b = rad + 4.5f * density; val cl = 3f * density
                for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
                    val corner = Offset(c.x + sx * b, c.y + sy * b)
                    drawLine(n.kind.color.copy(alpha = 0.9f), corner, Offset(corner.x - sx * cl, corner.y), 0.8f * density)
                    drawLine(n.kind.color.copy(alpha = 0.9f), corner, Offset(corner.x, corner.y - sy * cl), 0.8f * density)
                }
            }
            drawCircle(n.kind.color.copy(alpha = a), rad, c)
            if (!n.hot && mz[i] < -0.15f) return
            val (main, det) = labels[i]
            val left = c.x < cx
            val gap = rad + 8f * density
            val tw = max(main.size.width, det?.size?.width ?: 0).toFloat()
            var tx = if (left) c.x - gap - tw else c.x + gap
            tx = tx.coerceIn(4f * density, w - tw - 4f * density)
            val ty = if (det != null) c.y - main.size.height + 2f * density else c.y - main.size.height / 2f
            drawLabel(main, Offset(if (left) tx + tw - main.size.width else tx, ty), if (n.hot) a else a * 0.85f)
            if (det != null) drawLabel(det, Offset(if (left) tx + tw - det.size.width else tx, ty + main.size.height), a * 0.9f)
        }
        nodes.indices.filter { mz[it] < 0 }.forEach { drawNode(it) }

        // Her body: shell + core + waist ring, a scan band sweeping down her
        val scan = ((s * 0.35f) % 1.4f) * 2f - 1.2f
        val rs = s * 0.4f; val cs = cos(rs); val sn = sin(rs)
        val rc = -s * 1.1f; val cc = cos(rc); val sc = sin(rc)
        val rd = s * 0.9f; val cd = cos(rd); val sd = sin(rd)
        val wobA = 0.03f + 0.07f * energy
        val pulseCore = 1f + 0.15f * energy * sin(s * 3)
        val hue = s * 0.05f
        for (pass in 0..1) {
            for (q in disc) {
                val x = q[0] * cd - q[2] * sd; val z = q[0] * sd + q[2] * cd
                proj(x, q[1] + 0.05f * sin(x * 3 + s), z)
                if ((px[2] < 0) != (pass == 0)) continue
                val a = 0.2f + 0.8f * (px[2] + 1) / 2
                drawCircle(Pal.at(0.55f + q[3] * 0.25f + hue).copy(alpha = a.coerceIn(0f, 1f)), (0.9f + 1.6f * (px[2] + 1) / 2) * px[3] * 0.35f * density, Offset(px[0], px[1]))
            }
            for (q in shell) {
                val wob = 1 + wobA * sin(q[1] * 6 + s * 2.6f) + wobA * 0.6f * sin(q[0] * 5 - s * 2)
                val x = q[0] * cs - q[2] * sn; val z = q[0] * sn + q[2] * cs
                proj(x * wob, q[1] * wob, z * wob)
                if ((px[2] < 0) != (pass == 0)) continue
                val a = (0.2f + 0.8f * (px[2] + 1) / 2).coerceIn(0f, 1f)
                val hit = abs(q[1] - scan) < 0.06f
                val col = if (hit || q[3] < 0.08f) Color.White else Pal.at((px[1] - cy) / (rb * 4.6f) + hue + q[3] * 0.12f)
                drawCircle(col.copy(alpha = a), (0.9f + 1.6f * (px[2] + 1) / 2) * px[3] * 0.5f * density * (if (hit) 1.5f else 1f), Offset(px[0], px[1]))
            }
            for (q in core) {
                val x = q[0] * cc - q[2] * sc; val z = q[0] * sc + q[2] * cc
                proj(x * pulseCore, q[1] * pulseCore, z * pulseCore)
                if ((px[2] < 0) != (pass == 0)) continue
                val a = (0.4f + 0.8f * (px[2] + 1) / 2).coerceIn(0f, 1f)
                drawCircle(Color(0xFFFFECF6).copy(alpha = a), (0.9f + 1.6f * (px[2] + 1) / 2) * px[3] * 0.55f * density, Offset(px[0], px[1]))
            }
        }

        // Thoughts streaming to the memories she is using
        if (hotIdx.isNotEmpty()) for ((k, st2) in streams.withIndex()) {
            val m = hotIdx[k % hotIdx.size]
            val t = ((st2[0] + s * st2[1]) % 1f)
            val dx = mx[m] - cx; val dy = my[m] - cy
            val ln = max(1f, sqrt(dx * dx + dy * dy))
            val bend = sin(t * PI.toFloat()) * st2[2] * 17f * density
            drawCircle(
                nodes[m].kind.color.copy(alpha = 0.95f - t * 0.55f), (1.2f + (1 - t) * 0.6f) * density,
                Offset(cx + dx * t - dy / ln * bend, cy + dy * t + dx / ln * bend),
            )
        }
        nodes.indices.filter { mz[it] >= 0 }.forEach { drawNode(it) }
    }
}

private fun DrawScope.drawLabel(t: TextLayoutResult, at: Offset, alpha: Float) {
    drawText(t, topLeft = at, alpha = alpha.coerceIn(0f, 1f))
}

/** Gauges around her: tick ring, two glowing arcs and a travelling dot. */
private fun DrawScope.drawHud(cx: Float, cy: Float, rb: Float, s: Float, energy: Float) {
    val r1 = rb * 1.68f
    val rot = s * 0.05f
    for (i in 0 until 120) {
        val a = rot + i * 6.283f / 120
        val long = i % 10 == 0
        val r2 = r1 + (if (long) 8f else 4f) * density
        drawLine(
            Color(0xFFEFE8F7).copy(alpha = if (long) 0.28f else 0.1f),
            Offset(cx + cos(a) * r1, cy + sin(a) * r1), Offset(cx + cos(a) * r2, cy + sin(a) * r2),
            (if (long) 1f else 0.6f) * density,
        )
    }
    val ra = r1 + 13f * density
    val sw = Stroke(1.5f * density, cap = StrokeCap.Round)
    val rot2 = -s * 0.15f * (0.6f + energy) * 57.3f
    drawArc(Pal.Pink.copy(alpha = 0.55f), rot2, 40f, false, Offset(cx - ra, cy - ra), Size(ra * 2, ra * 2), style = sw)
    drawArc(Pal.Cyan.copy(alpha = 0.5f), rot2 + 189f, 26f, false, Offset(cx - ra, cy - ra), Size(ra * 2, ra * 2), style = sw)
    val ma = -s * 0.6f; val rm = r1 - 6f * density
    drawCircle(Color.White.copy(alpha = 0.8f), 1.5f * density, Offset(cx + cos(ma) * rm, cy + sin(ma) * rm))
}

/** A small version of her for the top bar, the chat and the "Nova is…" window. */
@Composable
fun MiniMind(mood: Mood, modifier: Modifier = Modifier) {
    val speed by animateFloatAsState(when (mood) { Mood.Idle -> 0.5f; Mood.Thinking, Mood.Acting -> 1.8f; else -> 1f }, tween(600), label = "ms")
    val time = rememberTime(speed)
    val pts = remember { sphere(220, 1f, 9) }
    val ring = remember { val r = Random(10); Array(80) { floatArrayOf(r.nextFloat() * 6.283f, 1.35f + r.nextFloat() * 0.15f) } }
    Canvas(modifier) {
        val s = time.value
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension * 0.3f
        drawCircle(Brush.radialGradient(listOf(Pal.at(s * 0.05f).copy(alpha = 0.4f), Color.Transparent), c, size.minDimension / 2), size.minDimension / 2, c)
        val rot = s * 1.6f; val cr = cos(rot); val sr = sin(rot)
        for (q in pts) {
            val wob = 1 + 0.1f * sin(q[1] * 6 + s * 5)
            val x = q[0] * cr - q[2] * sr; val z = q[0] * sr + q[2] * cr
            val a = 0.25f + 0.75f * (z + 1) / 2
            drawCircle(Pal.at(q[1] * 0.3f + s * 0.15f + q[3] * 0.12f).copy(alpha = a), (0.35f + 0.5f * (z + 1) / 2) * density * size.minDimension / (56f * density),
                Offset(c.x + x * r * wob, c.y + q[1] * r * wob))
        }
        for (q in ring) {
            val a = q[0] - s * 2.4f
            val x = cos(a) * q[1]; val z = sin(a) * q[1]
            drawCircle(Color(0xFFFFDCF0).copy(alpha = 0.3f + 0.5f * (z / q[1] + 1) / 2), 0.4f * density * size.minDimension / (40f * density),
                Offset(c.x + x * r, c.y + z * r * 0.39f))
        }
    }
}

/** The screen behind everything: night with slow colour clouds. */
@Composable
fun AuroraBackground(mood: Mood, modifier: Modifier = Modifier) {
    val time = rememberTime(if (mood == Mood.Idle) 0.3f else 0.8f)
    Box(modifier.fillMaxSize().drawBehind {
        val s = time.value
        drawRect(Brush.verticalGradient(listOf(Color(0xFF14091A), Color(0xFF0B0710), Color(0xFF050307))))
        fun cloud(x: Float, y: Float, r: Float, col: Color, a: Float) {
            val c = Offset(size.width * x, size.height * y)
            drawCircle(Brush.radialGradient(listOf(col.copy(alpha = a), Color.Transparent), c, size.width * r), size.width * r, c)
        }
        cloud(0.95f + 0.04f * sin(s * 0.2f), 0.06f, 0.75f, Color(0xFF645AFF), 0.24f)
        cloud(0.05f, 0.9f + 0.03f * sin(s * 0.17f), 0.8f, Color(0xFF3CC8DC), 0.16f)
        cloud(1.0f, 0.68f + 0.04f * cos(s * 0.13f), 0.55f, Color(0xFFFF8C64), 0.08f)
        cloud(0.5f + 0.06f * sin(s * 0.11f), 0.34f, 0.7f, Color(0xFFC2418F), 0.16f)
    })
}

/** Turns what she has learned into floating memories. */
object MindData {
    private val skip = setOf("User", "The", "I", "My", "He", "She", "They", "Their", "His", "Her", "It", "This", "Nova", "Likes", "Has", "Is", "Prefers", "Lives", "Works", "Goes")

    /** A short name for a memory ("Aliza"), or null if it has none worth showing. */
    fun label(text: String): String? {
        val words = text.split(Regex("[^\\p{L}\\p{N}'’-]+")).filter { it.isNotBlank() }
        val name = words.drop(1).firstOrNull { it.first().isUpperCase() && it !in skip && it.length > 1 }
            ?: words.firstOrNull { it.first().isUpperCase() && it !in skip && it.length > 1 }
        return name?.trim('\'', '’', '-')?.removeSuffix("'s")?.removeSuffix("’s")?.take(12)?.takeIf { it.length > 1 }
    }

    fun nodes(c: Context, context: String = "", limit: Int = 14): List<MindNode> {
        val lc = context.lowercase()
        val out = mutableListOf<MindNode>()
        fun hot(l: String) = l.length > 2 && lc.contains(l.lowercase())
        val facts = runCatching { Memory.facts(c) }.getOrDefault(emptyList()).reversed()
        facts.forEach { f ->
            val k = when (f.kind) { "people" -> Kind.People; "places" -> Kind.Places; "habits" -> Kind.Routines; else -> Kind.You }
            val l = label(f.text) ?: return@forEach
            if (out.none { it.label.equals(l, true) }) out += MindNode(l, k, f.text, hot(l))
        }
        runCatching { Procedures.allTips(c).keys }.getOrDefault(emptySet()).forEach { app ->
            val l = app.replaceFirstChar { it.uppercase() }.take(14)
            if (out.none { it.label.equals(l, true) }) out += MindNode(l, Kind.Apps, "Tips for $app", hot(l))
        }
        runCatching { Routines.all(c) }.getOrDefault(emptyList()).forEach { r ->
            out += MindNode(r.name.take(14), Kind.Routines, r.task, hot(r.name))
        }
        val hotOnes = out.filter { it.hot }.map { it.copy(detail = "in use") }
        return (hotOnes + out.filter { !it.hot }).take(limit)
    }
}
