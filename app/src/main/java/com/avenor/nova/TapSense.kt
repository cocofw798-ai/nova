package com.avenor.nova

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Feels two taps on the back of the phone in what the motion sensor says. A tap is a sharp knock of a few thousandths of a second;
 * the hand that holds the phone rocks along with it for much longer, so everything slower than a knock is filtered out first.
 * Whether it was the back or the screen it can't feel for certain, but the screen itself knows when it's touched: [touched].
 * No Android in here, so it can be tried out on made-up taps. Times in milliseconds, movement in m/s².
 */
class TapSense(/** How sharp a knock has to be. */ @Volatile var level: Float = NORMAL, /** Which way this phone feels a tap from behind: 1 or -1, or 0 when that isn't known. */ var way: Int = 0, /** Every single knock, for learning yours: when, how sharp, which way. */ private val each: ((Long, Float, Int) -> Unit)? = null,
    /** What she knows about your call and about everything else. */ @Volatile var school: TapSchool? = null, /** Two or three knocks that belong together: how they felt, and why it isn't a call (empty when it could be one). */ private val pair: ((FloatArray, String) -> Unit)? = null) {
    companion object { const val NORMAL = 0.5f; const val SOFTEST = 0.3f; const val HARDEST = 1.6f }
    private class Knock(val at: Long, var top: Float, var z: Float, val way: Int, val restless: Float, val gx: Float, val gy: Float, val gz: Float, var rings: Long = 0)

    private var last = 0L; private var started = 0L
    private var ax = 0f; private var ay = 0f; private var az = 0f; private var bx = 0f; private var by = 0f; private var bz = 0f
    /** Where down is, slowly: a phone flat on the table, a phone being picked up. */
    private var gx = 0f; private var gy = 0f; private var gz = 0f
    /** How much it trembles anyway, and how sharp a knock must be on top of that. */
    var floor = 0f; private set
    val limit get() = maxOf(level, minOf(floor, 0.8f) * 4.5f)
    /** What's left of this reading without the slow things. */
    var now = 0f; private set
    private var knock: Knock? = null; private var loud = 0L; private var ended = -10_000L; private var deafTill = 0L
    private val list = ArrayList<Knock>(); private val touches = ArrayDeque<Long>()
    /** What she made of the last knocks, in words for the page in the settings. */
    @Volatile var said = ""; private set

    fun reset() { last = 0; started = 0; knock = null; list.clear(); floor = 0f; deafTill = 0 }

    /** The screen was touched, at the same clock as the readings. */
    @Synchronized fun touched(t: Long) { touches.addLast(t); while (touches.size > 12) touches.removeFirst() }
    /** Was the screen touched around this moment? */
    @Synchronized fun byTouch(from: Long, to: Long = from) = touches.any { it in from - 160..to + 160 }

    /** One reading. True when there were two taps, and it has been still for a moment after them. */
    fun feel(t: Long, x: Float, y: Float, z: Float): Boolean {
        val dt = t - last
        if (last == 0L || dt > 250) { reset(); last = t; started = t; ax = x; ay = y; az = z; bx = 0f; by = 0f; bz = 0f; gx = x; gy = y; gz = z; return false }
        if (dt <= 0) return false
        last = t
        // Twice the same filter: what moves slower than a knock (gravity, a hand, a step) goes away.
        val k = 1 - exp(-dt / 12f)
        ax += (x - ax) * k; ay += (y - ay) * k; az += (z - az) * k
        val g = 1 - exp(-dt / 150f); gx += (x - gx) * g; gy += (y - gy) * g; gz += (z - gz) * g
        val ox = x - ax; val oy = y - ay; val oz = z - az
        bx += (ox - bx) * k; by += (oy - by) * k; bz += (oz - bz) * k
        val hx = ox - bx; val hy = oy - by; val hz = oz - bz
        val v = sqrt(hx * hx + hy * hy + hz * hz); now = v
        if (t - started < 300) return false
        val at = limit; val on = knock
        if (on == null) {
            if (t - ended > 100) floor += (minOf(v, 1.5f) - floor) * minOf(1f, dt / 500f)
            if (v >= at && t >= deafTill) { knock = Knock(t, v, abs(hz), if (oz > 0) 1 else -1, floor, gx, gy, gz); loud = t }
        } else {
            if (v > on.top) { on.top = v }
            on.z = maxOf(on.z, abs(hz))
            if (v >= maxOf(at * 0.6f, on.top * 0.4f)) loud = t
            // Measured against the knock itself, not against how sharply she listens: that changes once she knows your tap.
            if (v >= on.top * 0.4f) on.rings = t - on.at
            // Going on and on: that's the phone buzzing or being shaken, and what came before it doesn't count either.
            if (loud - on.at > 110) { knock = null; ended = t; deafTill = t + 350; list.clear(); said = "shaking or buzzing" }
            else if (t - loud >= 25) { knock = null; ended = t; add(on) }
        }
        if (knock == null && list.isNotEmpty()) { val rest = t - list.last().at; if (rest > 480 || rest >= 330 && group().size > 1) return judge().also { list.clear() } }
        return false
    }
    private fun add(k: Knock) {
        // The phone rings on for a moment after a tap: that's the same one.
        list.lastOrNull()?.let { if (k.at - it.at < 85) { it.top = maxOf(it.top, k.top); it.z = maxOf(it.z, k.z); return } }
        list.add(k); if (list.size > 12) list.removeAt(0)
        each?.invoke(k.at, k.top, k.way)
    }
    /** The last taps that belong together. A finger sliding or a grip that shifts is much softer than the taps themselves. */
    private fun group(): List<Knock> {
        val top = list.maxOf { it.top }; val real = list.filter { it.top >= top * 0.33f }
        var from = real.size - 1; while (from > 0 && real[from].at - real[from - 1].at <= 480) from--
        return real.subList(from, real.size)
    }
    /** Was the screen touched just before the first tap? Then the finger is busy there, and this is the rest of it. */
    @Synchronized private fun sinceTouch(t: Long): Long = touches.filter { it <= t + 160 }.maxOrNull()?.let { maxOf(0L, t - it) } ?: 5000L

    private fun feel(g: List<Knock>): FloatArray {
        val a = g.first(); val b = g[1]; val turned = sqrt((gx - a.gx) * (gx - a.gx) + (gy - a.gy) * (gy - a.gy) + (gz - a.gz) * (gz - a.gz))
        return floatArrayOf(TapSchool.log2(a.top), TapSchool.log2(b.top / a.top), (b.at - a.at).toFloat(), (a.z / a.top + b.z / b.top) / 2, (a.rings + b.rings) / 2f, (a.way + b.way) / 2f, TapSchool.log2(a.restless + 0.02f), minOf(sinceTouch(a.at), 1500L) / 1000f, minOf(turned, 6f))
    }

    private fun judge(): Boolean {
        val g = group()
        if (g.size == 1) { said = if (byTouch(g[0].at)) "a touch on the screen" else "one tap"; return false }
        if (g.size > 3) { said = "${g.size} taps, that's drumming"; return false }
        firstAt = g.first().at; lastAt = g.last().at
        val f = feel(g); val s = school; val knows = s?.knows == true; val a = g.first()
        val no = when {
            byTouch(a.at, g.last().at) -> "taps on the screen"
            sinceTouch(a.at) < 400 -> "right after a touch on the screen"
            f[8] > 3f -> "the phone moving"
            // Flat on its back and dead still: nobody can reach the back.
            a.gz > 9.3f && abs(a.gx) < 0.9f && abs(a.gy) < 0.9f && a.restless < 0.03f -> "a bump on the table"
            // When she knows your tap, that says it better than these two.
            !knows && g.sumOf { it.z.toDouble() } < g.sumOf { it.top.toDouble() } * 0.35 -> "taps on the side"
            !knows && way != 0 && g.none { it.way == way } -> "taps from the front"
            else -> ""
        }
        pair?.invoke(f, no)
        if (no.isNotEmpty()) { said = no; return false }
        if (s != null && !s.isCall(f)) {
            // Nobody comes, so you do it again: that's a call after all.
            val again = turned?.let { (was, at) -> a.at - at in 500..6000 && TapSchool.far(was, f) < 1.8f && s.nearly(f) } == true
            turned = f to g.last().at
            if (!again) { said = "not how you call me"; return false }
        }
        turned = null
        said = "two taps!"; lastCall = f
        return true
    }
    /** The last one she didn't come for. */
    private var turned: Pair<FloatArray, Long>? = null
    private var firstAt = 0L; private var lastAt = 0L
    /** A busy phone tells her about a touch late: after a moment she looks again whether it really was the back. */
    fun still() = !byTouch(firstAt, lastAt) && sinceTouch(firstAt) >= 400
    /** How the last call felt. */
    @Volatile var lastCall: FloatArray? = null; private set
}
