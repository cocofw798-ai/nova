package com.avenor.nova.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Everything on her home screen moves on one of these: a new place to go never makes it jump, it carries on with the speed it had. */
class Spring(value: Float, private val w: Float = 10.5f, private val z: Float = 0.86f) {
    private val at = mutableFloatStateOf(value)
    val x: Float get() = at.floatValue
    var v = 0f
    var to = value; set(x) { if (x != field) { field = x; awake?.invoke() } }
    /** One step in time. True while it still moves. */
    fun step(dt: Float): Boolean {
        if (at.floatValue == to && v == 0f) return false
        var p = at.floatValue; var left = min(dt, 0.05f)
        while (left > 0f) { val h = min(left, 0.004f); v += (w * w * (to - p) - 2 * z * w * v) * h; p += v * h; left -= h }
        if (abs(to - p) < 0.0015f && abs(v) < 0.01f) { p = to; v = 0f }
        at.floatValue = p
        return true
    }
    fun snap(value: Float) { to = value; v = 0f; at.floatValue = value }
    /** Under your finger. */
    fun hold(value: Float) { to = value; v = 0f; at.floatValue = value }
    companion object { /** Something wants to move: whoever draws may have dozed off. */ @Volatile var awake: (() -> Unit)? = null }
}

/** Where she is on the wall, in lights: [c] and [r] of her top left corner, [n] lights wide. */
class Spot(val c: Float, val r: Float, val n: Float, val lx: Float = 0f, val ly: Float = 0f)

/**
 * Her home screen's wall: black, with nearly two thousand little lights. Nova, the clock and the glow around her are all the
 * same lights. Each frame only the lights are worked out (one point per light), and one small shader makes them big. The
 * whole wall is 412 wide, on every phone.
 */
class Wall {
    companion object {
        const val Q = 510f / 36f
        const val X0 = -49f + 3 * Q
        const val Y0 = 122f - 9 * Q
        const val COLS = 30
        private val STOPS = arrayOf(floatArrayOf(250f, 140f, 240f), floatArrayOf(196f, 104f, 255f), floatArrayOf(128f, 84f, 255f), floatArrayOf(108f, 70f, 235f), floatArrayOf(186f, 112f, 255f), floatArrayOf(250f, 140f, 240f))
        private val FADE = FloatArray(1024) { exp(-it / 54f) }
        private val FAR = FloatArray(1024) { exp(-it / 170f) }
        private val DIGITS = mapOf(
            '0' to "01110 10001 10001 10001 10001 10001 01110", '1' to "010 110 010 010 010 010 111", '2' to "01110 10001 00001 00110 01000 10000 11111", '3' to "11110 00001 00001 01110 00001 00001 11110",
            '4' to "00010 00110 01010 10010 11111 00010 00010", '5' to "11111 10000 11110 00001 00001 10001 01110", '6' to "00110 01000 10000 11110 10001 10001 01110", '7' to "11111 00001 00010 00100 00100 01000 01000",
            '8' to "01110 10001 10001 01110 10001 10001 01110", '9' to "01110 10001 10001 01111 00001 00010 01100", ':' to "0 0 1 0 1 0 0").mapValues { it.value.split(' ') }

        private const val BIG = """
uniform shader col; uniform shader inf;
uniform float2 org; uniform float q; uniform float2 c; uniform float R;
half4 main(float2 p) {
  float2 g = (p - org) / q; float2 k = floor(g);
  half4 m = inf.eval(k + 0.5); half3 l = col.eval(k + 0.5).rgb;
  half s = half(clamp((1.75 * R - length(p - c)) / (1.15 * R), 0.0, 1.0));
  half3 bg = mix(half3(0.235, 0.039, 0.549), half3(0.47, 0.196, 0.902), s) * (0.34 * s);
  bg = mix(bg, half3(0.051, 0.016, 0.094), m.g);
  bg = mix(bg, half3(0.588, 0.314, 1.0), m.b * 0.25);
  float h = float(m.r) * 0.5 * q; float rr = h * 0.54;
  float2 e = abs((g - k - 0.5) * q) - h + rr;
  float d = length(max(e, float2(0.0))) + min(max(e.x, e.y), 0.0) - rr;
  return half4(mix(bg, l, half(clamp(0.5 - d, 0.0, 1.0))), 1.0);
}"""
    }

    val c = Spring(0f); val r = Spring(9f); val n = Spring(36f); val lx = Spring(0f); val ly = Spring(0f)
    /** Rings that ripple out from her while she listens. */
    val li = Spring(0f, 9f, 0.98f)
    /** The light that fills the wall while she works, and how high it is. */
    val la = Spring(0f, 6f, 0.98f); val lvl = Spring(0.02f, 4.2f, 0.95f)
    fun go(s: Spot) { c.to = s.c; r.to = s.r; n.to = s.n; lx.to = s.lx; ly.to = s.ly }
    fun snapTo(s: Spot) { go(s); listOf(c, r, n, lx, ly).forEach { it.snap(it.to) } }

    /** Seconds. */
    var t = 0.4f
    private var face = Face.Rest; private var was = Face.Rest; private var turn = 1f
    fun look(f: Face) { if (f != face) { was = face; face = f; turn = 0f; Spring.awake?.invoke() } }
    /** How loud you talk, 0 to 1. */
    var loud = 0f
    /** A touch somewhere: a ring goes out from there. */
    private var px = 0f; private var py = 0f; private var pt = 9f
    fun poke(x: Float, y: Float) { px = x; py = y; pt = 0f; Spring.awake?.invoke() }
    /** No lights behind the date. */
    var dateTo = 212f
    /** And none behind the words on the right, from here. */
    var fromTo = 999f

    var rows = 64; private set
    var height = 892f; private set
    internal var rgb = IntArray(COLS * rows); internal var info = IntArray(COLS * rows)
    private var light = FloatArray(COLS * rows)
    private var clock = FloatArray(COLS * rows); private var time = ""; private var want = BooleanArray(COLS * rows)
    private var rnd = random(rows)
    private fun random(n: Int) = FloatArray(COLS * n) { val v = sin((it % COLS + 1) * 127.1 + (it / COLS) * 311.7) * 43758.5453; (v - floor(v)).toFloat() }

    fun fit(h: Float) {
        if (h == height || h <= 0f) return
        height = h; rows = ceil((h - Y0) / Q).toInt().coerceIn(20, 200); val s = COLS * rows
        rgb = IntArray(s); info = IntArray(s); light = FloatArray(s); clock = FloatArray(s); want = BooleanArray(s); rnd = random(rows); val x = time; time = ""; show(x, true)
        ring.fill(null)
    }

    /** The time, in lights. [now]: at once, without fading. */
    fun show(s: String, now: Boolean = false) {
        if (s == time) return
        time = s; Spring.awake?.invoke(); want.fill(false); var x = 2
        for (ch in s) { val d = DIGITS[ch] ?: continue; d.forEachIndexed { j, l -> l.forEachIndexed { i, v -> if (v == '1' && x + i < COLS && j + 4 < rows) want[(j + 4) * COLS + x + i] = true } }; x += d[0].length + 1 }
        if (now) for (i in want.indices) clock[i] = if (want[i]) 1f else 0f
    }

    /** Where she stands now: middle and size, on the 412 wide wall. */
    val nx get() = X0 + (c.x - 1) * Q + n.x * Q / 2
    val ny get() = Y0 + r.x * Q + n.x * Q / 2
    val radius get() = n.x * Q * 0.36f

    /** Moves everything on. True while something is on its way somewhere (then every frame counts). */
    fun step(dt: Float, still: Boolean): Boolean {
        var moving = false
        for (s in all) if (s.step(dt)) moving = true
        if (!still) t += dt
        if (turn < 1f) { turn = min(1f, turn + dt / 0.45f); moving = true }
        if (pt < 1.6f) { pt += dt; moving = true }
        for (i in clock.indices) { val to = if (want[i]) 1f else 0f; if (clock[i] != to) { clock[i] += (to - clock[i]) * min(1f, dt * 9f); if (abs(clock[i] - to) < 0.01f) clock[i] = to; moving = true } }
        return moving
    }
    private val all = listOf(c, r, n, lx, ly, li, la, lvl)

    private val body = FloatArray(18)
    private fun cl(v: Float) = if (v < 0f) 0f else if (v > 1f) 1f else v
    private fun sm(v: Float) = v * v * (3 - 2 * v)

    /** How much of an eye there is at ([x], [y]) for a face, 0 to 1. Soft at the edges, so nothing jumps from light to light. */
    private fun eye(f: Face, x: Float, y: Float, cw: Float, blink: Float): Float {
        val e = Blob.look(f, t); val ex = abs(x - lx.x - e.first) - 0.14f; val ey = y + 0.04f - ly.x - e.second
        fun box(w: Float, h: Float, dy: Float = 0f) = cl(((w - abs(ex)) / cw) * 2.2f + 0.5f) * cl(((h - abs(ey - dy)) / cw) * 2.2f + 0.5f)
        return when (f) {
            Face.Happy -> cl((0.034f - abs(abs(ex) + ey * 0.9f)) / cw * 2.2f + 0.5f) * cl((0.085f - abs(ex)) / cw * 2.2f + 0.5f) * cl((0.055f - abs(ey + 0.035f)) / cw * 2.2f + 0.5f)
            Face.Sleep -> box(0.08f, 0.014f + cw * 0.18f)
            Face.Sleepy -> if (t % 5f > 1.1f) box(0.045f, 0.035f, 0.03f) else box(0.075f, 0.014f + cw * 0.18f)
            Face.Grumpy -> max(cl((0.03f - abs(ey + 0.085f + ex * 0.75f)) / cw * 2.2f + 0.5f) * cl((0.1f - abs(ex)) / cw * 2.2f + 0.5f), box(0.045f, 0.045f - 0.03f * blink, 0.028f))
            else -> box(0.045f, (if (f == Face.Stuck) 0.04f else 0.075f) * (1 - 0.8f * blink))
        }
    }

    /** Deep in thought she's a bunch of loose drops: lovely when she's small, a mess when she's this big. Here only her eyes think. */
    private fun calm(f: Face) = if (f == Face.Think) Face.Rest else f

    /** Works out every light. */
    fun paint() {
        val nx = nx; val ny = ny; val rad = radius; val half = n.x * Q / 2; val cw = 1.56f / n.x
        val m = sm(turn); val a = Blob.blobs(calm(face), t); val b = if (m < 1f) Blob.blobs(calm(was), t) else a
        for (i in 0 until 18) body[i] = b[i] + (a[i] - b[i]) * m
        val cy = body[1]; val sad = (if (face == Face.Stuck) m else 0f) + if (was == Face.Stuck) 1 - m else 0f
        val bp = t % 4.6f - 4.36f; val blink = if (bp > 0) sin(PI.toFloat() * bp / 0.24f) else 0f
        val la = la.x; val li = li.x * (0.75f + loud * 0.9f); val work = la > 0.004f; val water = height * (1 - lvl.x) + 12
        val hop = if (pt < 1.6f) (1 - pt / 1.6f) else 0f
        for (j in 0 until rows) {
            val my = Y0 + j * Q + Q / 2; val y = (my - ny) / half * 0.78f; val up = Y0 + j * Q < 184f && my > 160f
            for (i in 0 until COLS) {
                val k = j * COLS + i; val mx = X0 + i * Q + Q / 2; val x = (mx - nx) / half * 0.78f
                val dist = hypot(mx - nx, my - ny); val d = dist - rad; val far = min(1023, max(0, d.toInt()))
                val rn = rnd[k]; val tw = 0.5f + 0.5f * sin(t * (0.8f + rn * 1.6f) + rn * 40)
                // ---- the light by itself
                var l = FADE[far] * (0.22f + 0.75f * rn * tw) * 0.8f
                if (li > 0.004f) { val w = sin(d * 0.055f - t * 5); if (w > 0) l += w * w * w * FAR[far] * 0.75f * li }
                if (hop > 0f) { val w = hypot(mx - px, my - py) - pt * 420f; if (abs(w) < 60f) l += (1 - abs(w) / 60f).let { it * it } * hop * 0.7f }
                if (work) { val lv = water + 10 * sin((i + 1) * 0.35f + t * 1.8f) + 6 * sin((i + 1) * 0.8f - t * 1.3f); val u = cl((my - lv) / 16 + 0.5f)
                    if (u > 0) l = max(l, la * u * (0.30f + 0.25f * rn * tw + exp(-max(0f, my - lv) / 26) * 0.6f)) }
                if (rn > 0.985f && my > 160 && my < height - 24) l += 0.7f * tw * tw // a few stray ones, like stars
                val words = up && (mx < dateTo || mx > fromTo)
                if (words) l = 0f
                l = min(1f, l)
                val op = if (l < 0.04f) 0.15f else 0.28f + 0.72f * l
                var cr = (150 + 90 * l) * op; var cg = (80 + 100 * l * l) * op; var cb = 255 * op
                var size = if (words) 0f else 1.8f / Q + l * 0.62f; var seam = 0f; var halo = 0f
                // ---- her
                if (d < 90f) {
                    val f = Blob.field(body, x, y); val th = 1 + 0.12f * sin(x * 7 + t * 3) * cos(y * 6 - t * 2.2f); val q = f / th; val inn = sm(cl((q - 0.90f) / 0.20f))
                    if (inn > 0f) {
                        val p = (((t * 0.05f + x * 0.28f + y * 0.22f + 0.12f) % 1f) + 1f) % 1f * 5; val s = min(4, p.toInt()); val g = p - s; val u = STOPS[s]; val v = STOPS[s + 1]
                        val lit = 0.50f + 0.42f * (1 - min(1f, max(0f, f - th) / 2.5f)) + 0.42f * sm(cl((1.32f - q) / 0.16f))
                        val shine = cl((0.0893f - hypot(x + 0.25f, y - cy + 0.25f)) / cw * 1.6f + 0.5f)
                        var br = u[0] + (v[0] - u[0]) * g; var bg = u[1] + (v[1] - u[1]) * g; var bb = u[2] + (v[2] - u[2]) * g
                        br += (90 - br) * sad * 0.8f; bg += (140 - bg) * sad * 0.8f
                        val e = if (x < 0.45f && x > -0.45f) eye(face, x, y - cy, cw, blink).let { if (m < 1f) it * m + eye(was, x, y - cy, cw, blink) * (1 - m) else it } else 0f
                        br = (br * lit * (1 - shine) + 255 * shine).let { it + (10 - it) * e }; bg = (bg * lit * (1 - shine) + 244 * shine).let { it + (3 - it) * e }; bb = (bb * lit * (1 - shine) + 255 * shine).let { it + (18 - it) * e }
                        cr += (br - cr) * inn; cg += (bg - cg) * inn; cb += (bb - cb) * inn; size += (0.86f + 0.06f * e - size) * inn; seam = inn
                    }
                }
                // ---- the clock, in front of everything
                val ck = clock[k]
                if (ck > 0f) { val w = 0.5f + 0.5f * sin((i + 1) * 0.35f + j * 0.5f - t * 1.2f); cr += (238 + 17 * w - cr) * ck; cg += (214 + 30 * w - cg) * ck; cb += (255 - cb) * ck; size += (0.86f - size) * ck; halo = ck; seam *= 1 - ck }
                light[k] = size * size
                rgb[k] = (255 shl 24) or (min(255, cr.toInt()) shl 16) or (min(255, cg.toInt()) shl 8) or min(255, cb.toInt())
                info[k] = (255 shl 24) or ((cl(size) * 255 + 0.5f).toInt() shl 16) or ((cl(seam) * 255).toInt() shl 8) or (halo * 255).toInt()
            }
        }
    }

    // ---------- Drawing ----------

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var big: Any? = null
    /** Four pictures in turn: the phone may still be drawing the one before. */
    private val ring = arrayOfNulls<Pair<Bitmap, Bitmap>>(4); private var turnOf = 0

    @RequiresApi(33)
    private fun shader(d: DrawScope, u: Float) {
        val s = (big as? RuntimeShader) ?: RuntimeShader(BIG).also { big = it }
        turnOf = (turnOf + 1) % ring.size
        val (a, b) = ring[turnOf] ?: (Bitmap.createBitmap(COLS, rows, Bitmap.Config.ARGB_8888) to Bitmap.createBitmap(COLS, rows, Bitmap.Config.ARGB_8888)).also { ring[turnOf] = it }
        a.setPixels(rgb, 0, COLS, 0, 0, COLS, rows); b.setPixels(info, 0, COLS, 0, 0, COLS, rows)
        fun near(x: Bitmap) = BitmapShader(x, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_NEAREST }
        s.setInputShader("col", near(a)); s.setInputBuffer("inf", near(b))
        s.setFloatUniform("org", X0 * u, Y0 * u); s.setFloatUniform("q", Q * u); s.setFloatUniform("c", nx * u, ny * u); s.setFloatUniform("R", radius * u)
        paint.shader = s
        d.drawContext.canvas.nativeCanvas.drawRect(0f, 0f, d.size.width, d.size.height, paint)
    }

    /** For phones without that shader: every light by hand. The same picture. */
    private fun byHand(d: DrawScope, u: Float) {
        val cv = d.drawContext.canvas.nativeCanvas; cv.drawColor(android.graphics.Color.BLACK)
        val rad = radius * u * 1.75f
        if (rad > 1f) { paint.color = -1; paint.shader = RadialGradient(nx * u, ny * u, rad, intArrayOf(0x577832E6, 0x577832E6, 0x003C0A8C), floatArrayOf(0f, 0.6f / 1.75f, 1f), Shader.TileMode.CLAMP); cv.drawCircle(nx * u, ny * u, rad, paint); paint.shader = null }
        val q = Q * u
        for (j in 0 until rows) for (i in 0 until COLS) {
            val k = j * COLS + i; val m = info[k]; val s = (m shr 16 and 255) / 255f * q; val x = X0 * u + i * q; val y = Y0 * u + j * q
            val seam = m shr 8 and 255; val halo = m and 255
            if (seam > 0) { paint.color = (seam shl 24) or 0x0D0418; cv.drawRect(x, y, x + q, y + q, paint) }
            if (halo > 0) { paint.color = (halo / 4 shl 24) or 0x9650FF; cv.drawRect(x, y, x + q, y + q, paint) }
            if (s < 0.3f) continue
            paint.color = rgb[k]; cv.drawRoundRect(x + (q - s) / 2, y + (q - s) / 2, x + (q + s) / 2, y + (q + s) / 2, s * 0.27f, s * 0.27f, paint)
        }
    }

    /** [u]: screen pixels in one of the wall's 412. */
    fun draw(d: DrawScope, u: Float) {
        if (Build.VERSION.SDK_INT >= 33 && !Glass.broken && d.drawContext.canvas.nativeCanvas.isHardwareAccelerated && runCatching { shader(d, u) }.onFailure { Glass.broken = true }.isSuccess) return
        byHand(d, u)
    }

    /** The wall as the glass sees it: every light a soft spot. */
    fun soft(back: Backdrop, u: Float) {
        val w = COLS; val h = rows; val out = IntArray(w * h); val gx = nx; val gy = ny; val rad = radius
        for (j in 0 until h) for (i in 0 until w) {
            var r = 0f; var g = 0f; var b = 0f; var sum = 0f
            for (y in max(0, j - 1)..min(h - 1, j + 1)) for (x in max(0, i - 1)..min(w - 1, i + 1)) { val k = y * w + x; val f = if (y == j && x == i) 4f else if (y == j || x == i) 2f else 1f; val l = light[k] * f; val c = rgb[k]
                r += (c shr 16 and 255) * l; g += (c shr 8 and 255) * l; b += (c and 255) * l; sum += f }
            val s = cl((1.75f * rad - hypot(X0 + i * Q + Q / 2 - gx, Y0 + j * Q + Q / 2 - gy)) / (1.15f * rad)) * 0.34f
            out[j * w + i] = (255 shl 24) or (min(255f, r / sum + 90 * s).toInt() shl 16) or (min(255f, g / sum + 36 * s).toInt() shl 8) or min(255f, b / sum + 200 * s).toInt()
        }
        back.at = Offset(X0 * u, Y0 * u)
        back.set(Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888), Q * u)
    }
}
