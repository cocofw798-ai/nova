package com.avenor.nova

import com.avenor.nova.ui.hs
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Night
import com.avenor.nova.ui.NovaBlob
import com.avenor.nova.ui.Pal
import com.avenor.nova.ui.currentFace
import com.avenor.nova.ui.rememberTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ---------- Where everything floats (plain maths, so it can be tested) ----------

object VaultMap {
    /** From the middle to the heart of each world, in dp: further apart when more rings are needed. */
    private fun gap(most: Int): Float { var k = 0; var left = most; while (left > ring(k)) { left -= ring(k); k++ }; return max(158f, 0.87f * (98f + k * 66f) + 36f) }
    private fun ring(k: Int) = 7 + k * 5
    /** Around you above, around Nova below; the side facing the other world stays free for the links between them. */
    fun place(pages: List<Vault.Page>, edges: List<Vault.Edge>): Map<String, Offset> {
        val out = LinkedHashMap<String, Offset>()
        val gap = gap(max(pages.count { it.type.hers }, pages.count { !it.type.hers }) - 1)
        out[Vault.YOU] = Offset(0f, -gap); out[Vault.NOVA] = Offset(0f, gap)
        val links = HashMap<String, Int>().apply { edges.forEach { merge(it.a, 1, Int::plus); merge(it.b, 1, Int::plus) } }
        for (hers in listOf(false, true)) {
            val l = pages.filter { it.type.hers == hers && it.id !in out }.sortedWith(compareByDescending<Vault.Page> { links[it.id] ?: 0 }.thenBy { it.made })
            var i = 0; var k = 0
            while (i < l.size) {
                val n = min(ring(k), l.size - i)
                val open = 300f / 360f // how much of the circle they may use
                for (j in 0 until n) {
                    // From one side to the other over the outside, best linked ones nearest to the other world.
                    val slot = if (n == 1) 0.5f else (j / 2).toFloat() / (n - 1).coerceAtLeast(1)
                    val f = if (n == 1) 0.22f else if (j % 2 == 0) slot else 1 - slot
                    val a = (-90f - open * 180f + f * open * 360f) * PI.toFloat() / 180f
                    val x = cos(a) * (124f + k * 74f); val y = sin(a) * (98f + k * 66f)
                    out[l[i + j].id] = Offset(x, (if (hers) gap - y else -gap + y))
                }
                i += n; k++
            }
        }
        return out
    }
    /** An app opened up: its screens around it, and what's in each of those further out. [kids]: per screen, what's inside. */
    fun inside(id: String, kids: List<Pair<String, List<String>>>): Map<String, Offset> {
        val out = LinkedHashMap<String, Offset>(); out[id] = Offset.Zero
        var left = 13 // places on the outer ring that names still fit on
        val l = kids.take(9).mapIndexed { i, (k, sub) -> val room = (left - (minOf(9, kids.size) - 1 - i)).coerceAtLeast(1); val s = sub.take(minOf(5, room)); left -= max(1, s.size); k to s }
        val slots = l.sumOf { max(1, it.second.size) }; var at = 0
        fun spot(slot: Float, r: Float): Offset { val a = (-90f + slot / slots * 360f) * PI.toFloat() / 180f; return Offset(cos(a) * r, sin(a) * r) }
        for ((k, sub) in l) {
            val n = max(1, sub.size)
            out[k] = spot(at + (n - 1) / 2f, if (slots <= 7) 92f else if (sub.isEmpty()) 138f else 104f)
            sub.forEachIndexed { j, s -> out[s] = spot(if (n == 1) at.toFloat() else at + j.toFloat(), 172f) }
            at += n
        }
        return out
    }

    /** One page in the middle, what it's linked to around it. */
    fun around(id: String, linked: List<String>): Map<String, Offset> {
        val out = LinkedHashMap<String, Offset>(); out[id] = Offset.Zero
        // Three on each side at most; the list below the map has them all.
        val l = linked.take(6)
        l.forEachIndexed { i, x ->
            val m = (l.size + 1 - i % 2) / 2; val y = (i / 2 - (m - 1) / 2f) * 66f
            out[x] = Offset((if (i % 2 == 0) -1 else 1) * (132f - abs(y) * 0.25f), y - 6f)
        }
        return out
    }
}

// ---------- Pixels ----------

private val BODY = arrayOf("..#####..", ".#######.", "#########", "##o###o##", "##o###o##", "#########", "#########", ".#######.", "..##.##..")
private val CROWNED = arrayOf("*..***..*", "**.***.**", "*********", ".#######.", "#########", "##o###o##", "##o###o##", "#########", ".#######.", "..##.##..")
private val HOUSE = arrayOf("....#....", "...###...", "..#####..", ".#######.", "#########", ".##o#o##.", ".##o#o##.", ".###o###.", ".###o###.")
private val PAGE = arrayOf(".######..", ".#######.", ".##oo###.", ".#######.", ".#ooooo#.", ".#######.", ".#oooo##.", ".#######.", ".#######.")
private val TILE = arrayOf(".#######.", "#########", "#########", "#########", "#########", "#########", "#########", "#########", ".#######.")
private val WINDOW = arrayOf("#########", "#o#o#####", "#########", "#ooooooo#", "#o#####o#", "#o#####o#", "#o#####o#", "#ooooooo#", "#########")
private val BUBBLE = arrayOf(".#######.", "#########", "##o###o##", "##o###o##", "#########", "#########", ".#######.", "..##.....", ".##......")
private val BOLT = arrayOf("....###..", "...###...", "..###....", ".#######.", "....###..", "...###...", "..###....", ".##......", ".#.......")
private val HEART = arrayOf("#.#", "###", ".#.")
private val LOCKED = arrayOf(".##.", "#..#", "####", "####")
private val PARTNER = setOf("girlfriend", "boyfriend", "wife", "husband", "fiancé", "partner")

internal fun colorOf(p: Vault.Page): Color {
    val h = ((p.name.lowercase().hashCode() * -1640531535) ushr 16) / 65535f // spread out, and always the same for a name
    return when (p.type) {
        Vault.Type.You -> Color(0xFFFFC9E4)
        Vault.Type.Person -> if (p.rel in PARTNER) Color(0xFFFF6EB9) else listOf(Color(0xFFFFA078), Color(0xFFFF8FA8), Color(0xFFE58BFF), Color(0xFFFFC46B))[(h * 3.99f).toInt()]
        Vault.Type.Place -> Color(0xFFFFD27A)
        Vault.Type.Note -> Color(0xFFFFEAF5)
        Vault.Type.App -> listOf(Color(0xFF50DCF0), Color(0xFF7FA0FF), Color(0xFF7FE8C8), Color(0xFFA48BFF))[(h * 3.99f).toInt()]
        Vault.Type.Nova -> Pal.Purple
        Vault.Type.Spot -> if (p.chat) Color(0xFFFF9ACB) else if (Ways.acts(p.name)) Color(0xFFFFC46B) else listOf(Color(0xFF7FE8C8), Color(0xFF8FD0FF), Color(0xFFB9A6FF))[(h * 2.99f).toInt()]
    }
}

private fun DrawScope.sprite(rows: Array<String>, c: Offset, px: Float, col: Color, eye: Color = Color(0xFF1B0D26), blink: Boolean = false, alpha: Float = 1f) {
    val w = rows[0].length; val h = rows.size
    for (y in 0 until h) for (x in 0 until w) {
        val ch = rows[y][x]
        if (ch == '.') continue
        // Lit from the top left, like her.
        val k = 1.12f - 0.34f * (x.toFloat() / w * 0.4f + y.toFloat() / h * 0.6f)
        val body = Color(min(1f, col.red * k), min(1f, col.green * k), min(1f, col.blue * k), alpha)
        val paint = when (ch) { 'o' -> if (blink && y > 0 && rows[y - 1][x] == 'o') eye else if (blink && y < h - 1 && rows[y + 1][x] == 'o') body else eye.copy(alpha = alpha); '*' -> Color(0xFFFFD66B).copy(alpha = alpha); else -> body }
        drawRoundRect(paint, Offset(c.x + (x - w / 2f) * px, c.y + (y - h / 2f) * px), Size(px * 0.92f, px * 0.92f), CornerRadius(px * 0.2f))
    }
}

/** The sky: her violet and teal below, your warm pink above, drawn in soft pixels. Not a black hole. */
private fun DrawScope.sky(t: Float, you: Offset, nova: Offset, r: Float, unit: Float) {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF55204D), Color(0xFF3A1B52), Color(0xFF232058), Color(0xFF123A56))))
    drawCircle(Brush.radialGradient(listOf(Color(0x80FF7AB8), Color(0x33FF9A78), Color.Transparent), you, r), r, you)
    drawCircle(Brush.radialGradient(listOf(Color(0x7050DCF0), Color(0x337F6BFF), Color.Transparent), nova, r), r, nova)
    val cell = 15f * unit
    val cols = (size.width / cell).toInt() + 1; val rows = (size.height / cell).toInt() + 1
    for (j in 0 until rows) for (i in 0 until cols) {
        val n = sin(i * 0.55f + t * 0.10f) * cos(j * 0.47f - t * 0.07f) + 0.5f * sin((i + j) * 0.31f + t * 0.05f)
        val h = ((i * 73856093) xor (j * 19349663)) and 1023
        val y = j / rows.toFloat()
        val col = lerp(Color(0xFFFF9AC8), Color(0xFF66D9F2), y)
        if (n > 0.62f) drawRoundRect(col.copy(alpha = min(0.16f, (n - 0.62f) * 0.28f)), Offset(i * cell, j * cell), Size(cell * 0.9f, cell * 0.9f), CornerRadius(cell * 0.2f))
        else if (h < 34) { // stars
            val s = cell * (0.14f + (h % 5) * 0.03f); val a = 0.35f + 0.35f * sin(t * (0.8f + h % 7 * 0.2f) + h)
            drawRect(lerp(col, Color.White, 0.5f).copy(alpha = max(0f, a)), Offset(i * cell + h % 9, j * cell + h % 7), Size(s, s))
        }
    }
}

/** A link: a string of pixels in the colours of both ends, with light running along it. */
private fun DrawScope.thread(a: Offset, b: Offset, ca: Color, cb: Color, t: Float, unit: Float, hot: Boolean, dim: Boolean, seed: Int) {
    val d = hypot(b.x - a.x, b.y - a.y); if (d < 1f) return
    // A little bow, so links don't lie on top of each other.
    val bow = (if (seed % 2 == 0) 1 else -1) * min(d * 0.12f, 26f * unit)
    val m = Offset((a.x + b.x) / 2 - (b.y - a.y) / d * bow, (a.y + b.y) / 2 + (b.x - a.x) / d * bow)
    val n = (d / (7.5f * unit)).toInt().coerceIn(4, 120)
    val run = (t * (if (hot) 0.55f else 0.16f) + seed * 0.137f) % 1f
    for (i in 1 until n) {
        val f = i / n.toFloat(); val g = 1 - f
        val x = g * g * a.x + 2 * g * f * m.x + f * f * b.x; val y = g * g * a.y + 2 * g * f * m.y + f * f * b.y
        val near = max(0f, 1 - abs(f - run) * (if (hot) 5f else 9f))
        val s = (if (hot) 3.4f else 2.2f) * unit * (1 + near * 0.7f)
        val al = (if (dim) 0.12f else if (hot) 0.85f else 0.38f) + near * (if (dim) 0.1f else 0.5f)
        drawRect(lerp(lerp(ca, cb, f), Color.White, near * 0.6f + if (hot) 0.15f else 0f).copy(alpha = min(1f, al)), Offset(x - s / 2, y - s / 2), Size(s, s))
    }
}

private class Label(val name: TextLayoutResult, val sub: TextLayoutResult?, val letter: TextLayoutResult?)

@Composable
private fun rememberLabels(pages: List<Vault.Page>): Map<String, Label> {
    val measurer = rememberTextMeasurer()
    return remember(pages) {
        pages.associate { p ->
            val sub = when { p.rel.isNotEmpty() && !p.name.equals(p.rel, true) -> p.rel; else -> "" }
            p.id to Label(
                measurer.measure(p.name.let { if (it.length > 15) it.take(14) + "…" else it }, TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)),
                if (sub.isEmpty()) null else measurer.measure(sub, TextStyle(color = colorOf(p), fontSize = 9.sp, fontFamily = Night.Sans)),
                if (p.type == Vault.Type.App) measurer.measure(p.name.take(1).uppercase(), TextStyle(color = Color(0xFF14102A), fontSize = 20.sp, fontWeight = FontWeight.Bold)) else null,
            )
        }
    }
}

/** The real icon of each app on this phone, squeezed into 16 pixels: her version of it. */
@Composable
private fun rememberIcons(pages: List<Vault.Page>): Map<String, ImageBitmap> {
    val ctx = LocalContext.current
    val names = pages.filter { it.type == Vault.Type.App }.map { it.name }
    var icons by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(names) { icons = withContext(Dispatchers.IO) { runCatching { loadIcons(ctx, names) }.getOrDefault(emptyMap()) } }
    return icons
}
private fun loadIcons(c: Context, names: List<String>): Map<String, ImageBitmap> {
    val pm = c.packageManager
    val want = names.map { it.lowercase() }.toSet()
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).mapNotNull { r ->
        val label = r.loadLabel(pm).toString().lowercase()
        if (label !in want) return@mapNotNull null
        val d = r.loadIcon(pm)
        val big = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 96, 96); d.draw(android.graphics.Canvas(big))
        label to Bitmap.createScaledBitmap(big, 16, 16, true).asImageBitmap()
    }.toMap()
}

private fun DrawScope.creature(p: Vault.Page, c: Offset, u: Float, t: Float, label: Label?, icon: ImageBitmap?, hot: Boolean, dim: Boolean, seed: Int, big: Boolean, named: Boolean = true, inside: Int = 0) {
    val col = colorOf(p); val a = if (dim) 0.3f else 1f
    val px = (if (big) 5.2f else 3.7f) * u
    val glow = (if (big) 58f else 38f) * u * (1 + 0.05f * sin(t * 1.4f + seed))
    drawCircle(Brush.radialGradient(listOf(col.copy(alpha = (if (hot) 0.65f else 0.32f) * a), Color.Transparent), c, glow), glow, c)
    val blink = (t + seed * 1.7f) % 5f < 0.16f
    when (p.type) {
        Vault.Type.You -> sprite(CROWNED, c, px, col, blink = blink, alpha = a)
        Vault.Type.Place -> sprite(HOUSE, c, px, col, eye = Color(0xFF7A3B1E), alpha = a)
        Vault.Type.Note -> sprite(PAGE, c, px, col, eye = Color(0xFFC75A97), alpha = a)
        Vault.Type.App -> if (icon != null) { val s = px * 9.4f; drawImage(icon, dstOffset = IntOffset((c.x - s / 2).toInt(), (c.y - s / 2).toInt()), dstSize = IntSize(s.toInt(), s.toInt()), alpha = a, filterQuality = FilterQuality.None) }
        else { sprite(TILE, c, px, col, alpha = a); label?.letter?.let { drawText(it, topLeft = Offset(c.x - it.size.width / 2f, c.y - it.size.height / 2f), alpha = a) } }
        // Fainter: a place she has seen but not walked herself yet.
        Vault.Type.Spot -> sprite(if (p.chat) BUBBLE else if (Ways.acts(p.name)) BOLT else WINDOW, c, px * 0.92f, col, eye = if (p.chat) Color(0xFF1B0D26) else Color(0xFF1D3A5C), blink = p.chat && blink, alpha = if (p.way || p.chat) a else a * 0.6f)
        else -> sprite(BODY, c, px, col, blink = blink, alpha = a)
    }
    if (p.rel in PARTNER) sprite(HEART, Offset(c.x + px * 5.2f, c.y - px * 5f + sin(t * 2.4f) * 2 * u), px * 0.8f, Color(0xFFFF9AD0), alpha = a)
    // Little lights around an app: one for every place inside it that she knows.
    for (i in 0 until min(inside, 10)) {
        val r = px * 7.4f; val w = t * 0.5f + i * 2 * PI.toFloat() / min(inside, 10)
        drawRect(Color(0xFFBFFFF0).copy(alpha = 0.85f * a), Offset(c.x + cos(w) * r - 1.6f * u, c.y + sin(w) * r * 0.86f - 1.6f * u), Size(3.2f * u, 3.2f * u))
    }
    if (p.locked) sprite(LOCKED, Offset(c.x - px * 5.4f, c.y - px * 4f), px * 0.8f, Color(0xFFFFE08A), alpha = a)
    if (named) label?.let { l ->
        val y = c.y + (if (big) 31f else 21f) * u
        // A soft plate, so a link running behind a name doesn't cross it out.
        val w = max(l.name.size.width, l.sub?.size?.width ?: 0) + 10 * density; val h = l.name.size.height + (l.sub?.size?.height ?: 0) * 0.92f
        drawRoundRect(Color(0xFF2A1740).copy(alpha = 0.5f * a), Offset(c.x - w / 2, y), Size(w, h), CornerRadius(h / 2.6f))
        drawText(l.name, topLeft = Offset(c.x - l.name.size.width / 2f, y), alpha = a)
        l.sub?.let { drawText(it, topLeft = Offset(c.x - it.size.width / 2f, y + l.name.size.height * 0.92f), alpha = a) }
    }
}

/** The living map: [spots] in dp around the middle. Drag, pinch, tap. */
@Composable
private fun Constellation(pages: List<Vault.Page>, edges: List<Vault.Edge>, spots: Map<String, Offset>, trail: List<String>, center: String?, found: Set<String>?, modifier: Modifier, free: Boolean, top: Float = 0f, bottom: Float = 0f, onTap: (String) -> Unit) {
    val time = rememberTime(1f)
    val labels = rememberLabels(pages)
    val icons = rememberIcons(pages)
    val density = LocalDensity.current.density
    val byId = remember(pages) { pages.associateBy { it.id } }
    val kids = remember(pages) { val up = pages.associate { it.id to it.parent }; HashMap<String, Int>().apply { pages.filter { it.type == Vault.Type.Spot }.forEach { p -> var x = p.id; var n = 0; while (!up[x].isNullOrEmpty() && n++ < 10) x = up[x]!!; merge(x, 1, Int::plus) } } }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableFloatStateOf(0f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val face = currentFace()
    // Small enough to show everything, never so small that it can't be read.
    val fit = remember(box, spots, top, bottom) {
        if (box == IntSize.Zero) 1f else {
            // The names keep their size, so they need room of their own.
            val w = max(1f, spots.values.maxOfOrNull { abs(it.x) } ?: 1f); val h = max(1f, spots.values.maxOfOrNull { abs(it.y) } ?: 1f)
            min(1.15f, min((box.width / density / 2 - 52f) / w, ((box.height / density - top - bottom) / 2 - 42f) / h)).coerceAtLeast(0.5f)
        }
    }
    val currentTop by rememberUpdatedState(top); val currentBottom by rememberUpdatedState(bottom)
    val z = if (zoom == 0f) fit else zoom
    val currentZ by rememberUpdatedState(z); val currentSpots by rememberUpdatedState(spots); val tap by rememberUpdatedState(onTap)
    fun at(p: Offset, u: Float) = Offset(box.width / 2f + pan.x + p.x * u, box.height / 2f + (currentTop - currentBottom) / 2 * density + pan.y + p.y * u)
    val hotPairs = remember(trail) { trail.zipWithNext().flatMap { (a, b) -> listOf(a to b, b to a) }.toSet() }
    Box(modifier.onSizeChanged { box = it }.pointerInput(Unit) {
        detectTapGestures { p ->
            val u = currentZ * density
            currentSpots.entries.minByOrNull { (_, s) -> (at(s, u) - p).getDistance() }?.takeIf { (at(it.value, u) - p).getDistance() < 40f * density }?.let { tap(it.key) }
        }
    }.then(if (!free) Modifier else Modifier.pointerInput(Unit) {
        detectTransformGestures { _, move, scale, _ ->
            zoom = (currentZ * scale).coerceIn(0.45f, 2.2f)
            pan = Offset((pan.x + move.x).coerceIn(-box.width.toFloat(), box.width.toFloat()), (pan.y + move.y).coerceIn(-box.height.toFloat(), box.height.toFloat()))
        }
    })) {
        Canvas(Modifier.fillMaxSize()) {
            val t = time.value; val u = z * density
            fun drift(id: String): Offset { val s = id.hashCode() and 63; return if (id == Vault.NOVA) Offset.Zero else Offset(sin(t * 0.6f + s) * 3f, cos(t * 0.5f + s * 1.3f) * 3f) }
            fun pos(id: String) = at((spots[id] ?: Offset.Zero) + drift(id), u)
            if (free) sky(t, at(spots[Vault.YOU] ?: Offset.Zero, u), at(spots[Vault.NOVA] ?: Offset.Zero, u), 230f * u, density)
            edges.forEachIndexed { i, e ->
                if (e.a !in spots || e.b !in spots) return@forEachIndexed
                val ca = byId[e.a]?.let { colorOf(it) } ?: Pal.Purple; val cb = byId[e.b]?.let { colorOf(it) } ?: Pal.Purple
                thread(pos(e.a), pos(e.b), ca, cb, t, u, (e.a to e.b) in hotPairs, found != null && (e.a !in found || e.b !in found), i)
            }
            spots.keys.forEachIndexed { i, id ->
                val p = byId[id] ?: return@forEachIndexed
                if (p.type == Vault.Type.Nova) { labels[id]?.let { l -> val c = pos(id); drawText(l.name, topLeft = Offset(c.x - l.name.size.width / 2f, c.y + 40f * u)) }; return@forEachIndexed }
                creature(p, pos(id), u, t, labels[id], icons[p.name.lowercase()], id in trail, found != null && id !in found, i, if (free) p.type == Vault.Type.You else id == center, inside = if (free) kids[id] ?: 0 else 0)
            }
        }
        // Nova herself lives in the middle of her world.
        spots[Vault.NOVA]?.let { s ->
            val d = 104f * z
            val c = at(s, z * density)
            if (box != IntSize.Zero) NovaBlob(face, Modifier.offset { IntOffset((c.x - d * density / 2).toInt(), (c.y - d * density / 2).toInt()) }.size(d.dp))
        }
    }
}

// ---------- The page ----------

private val MonoF get() = Night.Sans

@Composable
fun VaultPage(onMemories: () -> Unit) {
    val ctx = LocalContext.current
    val v by Vault.version; val mv by Memory.version; val pv by Procedures.version
    val pages = remember(v, mv, pv) { Vault.all(ctx) + Vault.get(ctx, Vault.NOVA)!! }
    val edges = remember(v, mv, pv) { Vault.edges(ctx) }
    val trail by Vault.trail
    var open by Vault.open
    var query by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(false) }
    val page = open?.let { id -> pages.firstOrNull { it.id == id } }
    BackHandler(enabled = page != null || query.isNotEmpty() || list) { if (page != null) open = null else if (query.isNotEmpty()) query = "" else list = false }
    if (page != null) { PageView(page, pages, edges, onMemories) { open = it }; return }

    val hits = remember(query, pages) { if (query.isBlank()) null else Vault.search(ctx, query) }
    val spots = remember(pages, edges) { VaultMap.place(pages.filter { it.type != Vault.Type.Spot }, edges) }
    Box(Modifier.fillMaxSize().padding(horizontal = 10.dp).padding(bottom = 10.dp).clip(RoundedCornerShape(28.dp)).border(1.dp, Color(0x40FFB4DC), RoundedCornerShape(28.dp)).background(Night.Sky)) {
        Constellation(pages, edges, spots, trail, null, hits?.map { it.id }?.toSet(), Modifier.fillMaxSize(), true, top = 54f, bottom = if (trail.size > 1 || pages.none { it.type == Vault.Type.Person }) 134f else 54f) { open = it }
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InputBox(query, { query = it }, "Search the vault", Modifier.weight(1f))
                Pill(if (list) "✦ Map" else "☰ List", Color(0xFFFFC9E4)) { list = !list }
            }
            if (list || hits != null) {
                Column(Modifier.padding(top = 8.dp).fillMaxWidth().weight(1f, fill = false).clip(RoundedCornerShape(20.dp)).background(Color(0xF02B1638)).verticalScroll(rememberScrollState()).padding(10.dp)) {
                    val shown = (hits ?: pages.filter { it.type != Vault.Type.Spot }).filter { it.type != Vault.Type.Nova }
                    if (shown.isEmpty()) Text("Nothing about that in here yet.", color = Night.PinkLight, fontFamily = Night.Serif, fontStyle = FontStyle.Italic, fontSize = 18.hs, modifier = Modifier.padding(8.dp))
                    shown.groupBy { it.type }.toSortedMap().forEach { (type, l) ->
                        Text(when (type) { Vault.Type.You -> "YOU"; Vault.Type.Person -> "YOUR PEOPLE"; Vault.Type.Place -> "PLACES"; Vault.Type.Note -> "NOTES"; Vault.Type.Spot -> "INSIDE APPS"; else -> "HER APPS" }, color = Color(0xFFD9A9CB), fontSize = 12.sp, fontFamily = MonoF, modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 4.dp))
                        l.sortedBy { it.name.lowercase() }.forEach { p -> PageRow(p) { open = p.id } }
                    }
                }
            }
        }
        if (!list && hits == null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)) {
            val path = trail.mapNotNull { id -> pages.firstOrNull { it.id == id } }
            if (pages.count { it.type == Vault.Type.Person } == 0) Bubble { Text("Tell her who's who: “my girlfriend is called Aliza and her Instagram is aliza.x”. Then just say “text my girlfriend that I'll be late”.", color = Night.Text, fontSize = 13.sp, lineHeight = 18.sp) }
            else if (path.size > 1) Bubble {
                Text("Last walk", color = Color(0xFFD9A9CB), fontSize = 11.sp, fontFamily = MonoF)
                Text(path.joinToString("  →  ") { it.name }, color = Night.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(buildAnnotatedString {
                    pushStyle(SpanStyle(color = Color(0xFFFF9ACB))); append("■ your world  "); pop()
                    pushStyle(SpanStyle(color = Color(0xFF6FE3F5))); append("■ her world"); pop()
                }, fontSize = 11.sp, fontFamily = MonoF, modifier = Modifier.weight(1f))
                Pill("Her memories", Color(0xFF9BE9F6), onMemories)
            }
        }
    }
}

@Composable
private fun Bubble(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xCC2B1638)).border(1.dp, Color(0x40FFB4DC), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 10.dp), content = content)

@Composable
private fun Pill(text: String, col: Color, onClick: () -> Unit) =
    Text(text, color = col, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC2B1638)).border(1.dp, col.copy(alpha = 0.45f), RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp))

@Composable
private fun InputBox(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier) =
    BasicTextField(value, onValue, modifier, textStyle = TextStyle(color = Night.Text, fontSize = 14.sp), cursorBrush = SolidColor(Pal.Pink), decorationBox = { inner ->
        Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC2B1638)).border(1.dp, Color(0x55FFB4DC), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 11.dp)) {
            if (value.isEmpty()) Text(hint, color = Color(0xFFC9A6C4), fontSize = 14.sp, maxLines = 1)
            inner()
        }
    })

@Composable
private fun Figure(p: Vault.Page, size: Int) {
    val icons = rememberIcons(remember(p) { listOf(p) }); val labels = rememberLabels(remember(p) { listOf(p) })
    val time = rememberTime(1f)
    if (p.type == Vault.Type.Nova) NovaBlob(currentFace(), Modifier.size(size.dp), cells = 20)
    else Canvas(Modifier.size(size.dp)) { creature(p, Offset(this.size.width / 2, this.size.height / 2), this.size.width / 44f, time.value, labels[p.id], icons[p.name.lowercase()], false, false, p.id.hashCode() and 31, false, named = false) }
}

@Composable
private fun PageRow(p: Vault.Page, inside: String = "", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Figure(p, 38); Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, color = Night.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = listOf(p.rel, Vault.reach(p), inside, if (p.type == Vault.Type.Spot && !p.chat && !p.way) "seen, not walked yet" else "").filter { it.isNotEmpty() }.joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, color = colorOf(p), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("›", color = Color(0xFFD9A9CB), fontSize = 18.sp)
    }
}

/** One page: who or what it is, everything on it, and what it's linked to. Tap a link to walk on. */
@Composable
private fun PageView(p: Vault.Page, pages: List<Vault.Page>, edges: List<Vault.Edge>, onMemories: () -> Unit, go: (String?) -> Unit) {
    val ctx = LocalContext.current
    val mv by Memory.version; val pv by Procedures.version
    val trail by Vault.trail
    val linked = remember(p, edges) { edges.mapNotNull { if (it.a == p.id) it.b else if (it.b == p.id) it.a else null }.distinct().mapNotNull { id -> pages.firstOrNull { it.id == id } } }
    val lines = remember(p, mv, pv) { Vault.lines(ctx, p) }
    val col = colorOf(p)
    var draft by remember(p.id) { mutableStateOf("") }
    var problem by remember(p.id) { mutableStateOf<String?>(null) }
    var sure by remember(p.id) { mutableStateOf(false) }
    val warm = !p.type.hers
    Column(
        Modifier.fillMaxSize().padding(horizontal = 10.dp).padding(bottom = 10.dp).clip(RoundedCornerShape(28.dp))
            .background(Brush.verticalGradient(if (warm) listOf(Color(0xFF6A2858), Color(0xFF3B1C50), Color(0xFF2A1A45)) else listOf(Color(0xFF1D5570), Color(0xFF26305F), Color(0xFF2A1A45))))
            .border(1.dp, col.copy(alpha = 0.35f), RoundedCornerShape(28.dp)).padding(horizontal = 16.dp),
    ) {
        // Always in reach, however far down the page you are.
        Row(Modifier.padding(top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill("‹ Vault", Color(0xFFFFC9E4)) { go(null) }
            Spacer(Modifier.weight(1f))
            if (warm) Pill(if (p.locked) "🔒 Locked" else "🔓 Lock", if (p.locked) Color(0xFFFFE08A) else Color(0xFFE3C6E8)) { Vault.lock(ctx, p.id, !p.locked) }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(remember(p.id) { ScrollState(0) }).padding(bottom = 16.dp)) {
        // Its own little map.
        val inside = remember(p, pages) { pages.filter { it.type == Vault.Type.Spot && it.parent == p.id }.sortedByDescending { it.last } }
        if (inside.isNotEmpty()) {
            // Opened up: everything she knows inside it. (A screen also shows what it's part of.)
            val up = remember(p, pages) { pages.firstOrNull { it.id == p.parent } }
            val spots = remember(p, pages) { VaultMap.inside(p.id, listOfNotNull(up?.let { it.id to emptyList<String>() }) + inside.map { k -> k.id to pages.filter { it.type == Vault.Type.Spot && it.parent == k.id }.sortedByDescending { it.last }.map { it.id } }) }
            val near = remember(spots) { pages.filter { it.id in spots } }
            Constellation(near, edges, spots, trail, p.id, null, Modifier.fillMaxWidth().height(if (spots.values.any { it.getDistance() > 120f }) 392.dp else 300.dp), false) { if (it != p.id) go(it) }
        } else {
            val near = remember(p, linked) { (listOf(p) + linked).distinctBy { it.id } }
            Constellation(near, edges, remember(near) { VaultMap.around(p.id, linked.map { it.id }) }, emptyList(), p.id, null, Modifier.fillMaxWidth().height(224.dp), false) { if (it != p.id) go(it) }
        }

        Text(if (warm) "Your world, ${p.type.title.lowercase()}" else "Her world, " + (if (p.type != Vault.Type.Spot) p.type.title else if (p.chat) "Chat" else if (Ways.acts(p.name)) "Button" else "Screen").uppercase(), color = col, fontSize = 12.sp, fontFamily = MonoF)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, fontFamily = Night.Serif, fontSize = 38.hs, lineHeight = 42.hs, color = Color.White, modifier = Modifier.weight(1f, fill = false))
            if (p.rel.isNotEmpty() && !p.rel.equals(p.name, true)) { Spacer(Modifier.width(10.dp)); Text("your ${p.rel}", color = Color(0xFF2B0F22), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(50)).background(col).padding(horizontal = 10.dp, vertical = 5.dp)) }
        }
        if (p.locked) Text("Locked: nothing on this page goes to her AIs.", color = Color(0xFFFFE08A), fontSize = 12.sp)
        if (p.type == Vault.Type.Spot) {
            val path = remember(p, pages) { generateSequence(p) { x -> pages.firstOrNull { it.id == x.parent } }.take(8).toList().reversed() }
            Text(path.joinToString("  →  ") { it.name }, color = Night.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            Text(when { p.way && path.drop(1).all { it.way } -> "She knows the way: say “open ${if (p.chat) p.name + "'s chat" else p.name} on ${path.first().name}”."; Ways.acts(p.name) -> "A button that does something, so she never presses it just to look."; else -> "She has been here. Once she has walked it herself, she goes straight there." },
                color = Color(0xFFD9BFD8), fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
        }
        if (p.type == Vault.Type.Nova) Text("This is me. Around me is every app I've used for you, and what I learned in each one.", color = Night.Text, fontFamily = Night.Serif, fontStyle = FontStyle.Italic, fontSize = 19.hs, lineHeight = 24.hs, modifier = Modifier.padding(top = 6.dp))
        if (p.type == Vault.Type.Nova) GrowCard()

        if (p.ways.isNotEmpty()) {
            Head("How to reach " + if (p.type == Vault.Type.You) "YOU" else "THEM")
            p.ways.forEach { (k, value) ->
                val ok = "$k:$value" in p.trusted
                Line(if (k == "phone") value else "@$value", Vault.appName(k) + when { p.type == Vault.Type.You -> ""; p.via == k || (k == "phone" && p.via in setOf("whatsapp", "sms")) -> " · she uses this one"; ok -> " · checked"; else -> " · she asks before the first message" }, col) { Vault.removeWay(ctx, p.id, k) }
            }
        }
        if (inside.isNotEmpty()) { Head("Inside"); inside.forEach { k -> PageRow(k, pages.filter { it.parent == k.id }.joinToString { it.name }) { go(k.id) } } }
        if (lines.isNotEmpty()) {
            Head(when (p.type) { Vault.Type.App -> "WHAT SHE LEARNED HERE"; Vault.Type.Note -> "NOTE"; else -> "WHAT SHE KNOWS" })
            lines.take(40).forEach { (text, kind) ->
                Line(text, when (kind) { "tip" -> "app tip"; "skill" -> "skill she learned"; "memory" -> "from her memory"; else -> "" }, col, if (kind == "skill") null else ({
                    when (kind) { "note" -> Vault.removeNote(ctx, p.id, text); "memory" -> Memory.facts(ctx).firstOrNull { it.text == text }?.let { Memory.delete(ctx, it) }; "tip" -> Procedures.allTips(ctx).entries.firstOrNull { it.key.equals(p.name, true) }?.let { Procedures.deleteTip(ctx, it.key, text) } }
                }))
            }
        }
        if (p.type != Vault.Type.App && p.type != Vault.Type.Nova && p.type != Vault.Type.Spot) {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InputBox(draft, { draft = it; problem = null }, if (p.type == Vault.Type.Person) "Add: “instagram aliza.x” or a line" else "Add a line", Modifier.weight(1f))
                PinkPill("Save") { if (draft.isNotBlank()) { problem = Vault.addTo(ctx, p.id, draft); if (problem == null) draft = "" } }
            }
            problem?.let { Text(it, color = Color(0xFFFFE08A), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        }
        val others = linked.filter { it.parent != p.id }
        if (others.isNotEmpty()) {
            Head("Linked to")
            Column { others.forEach { l -> PageRow(l) { go(l.id) } } }
        }
        if (p.type == Vault.Type.You || p.type == Vault.Type.Nova) Box(Modifier.padding(top = 14.dp)) { Pill("All her memories, skills and tips", Color(0xFF9BE9F6), onMemories) }
        else Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!sure) Text("Delete this page", color = Night.Danger, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { sure = true }.padding(vertical = 10.dp))
            else {
                Text(if (p.type == Vault.Type.Person || p.type == Vault.Type.Place) "Sure? The page goes, and her memories about ${p.name} too." else "Sure?", color = Night.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Pill("Keep", Color(0xFFE3C6E8)) { sure = false }; Spacer(Modifier.width(8.dp)); PinkPill("Delete") { go(null); Vault.delete(ctx, p.id) }
            }
        }
        }
    }
}

@Composable
private fun Head(t: String) = Text(t, color = Color(0xFFE3B6D6), fontSize = 12.sp, fontFamily = MonoF, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))

@Composable
private fun Line(text: String, sub: String, col: Color, onRemove: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(bottom = 7.dp).clip(RoundedCornerShape(16.dp)).background(Color(0x24FFFFFF)).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(col)); Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
            Text(text, color = Color.White, fontSize = 14.sp, lineHeight = 19.sp)
            if (sub.isNotEmpty()) Text(sub, color = Color(0xFFD9BFD8), fontSize = 11.sp)
        }
        if (onRemove != null) Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onRemove), contentAlignment = Alignment.Center) { Text("✕", color = Color(0xFFD9BFD8), fontSize = 14.sp) }
    }
}
