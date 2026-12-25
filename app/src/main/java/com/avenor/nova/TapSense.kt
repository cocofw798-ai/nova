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
class TapSense(/** How sharp a knock has to be. */ @Volatile var level: Float = NORMAL, /** Which way this phone feels a tap from behind: 1 or -1, or 0 when that isn't known. */ var way: Int = 0, /** Every single knock, for learning yours: when, how sharp, which way. */ private val each: ((Long, Float, Int) -> Unit)? = null) {
    companion object { const val NORMAL = 0.5f; const val SOFTEST = 0.3f; const val HARDEST = 1.6f }
    private class Knock(val at: Long, var top: Float, var z: Float, val way: Int)

    private var last = 0L; private var started = 0L
    private var ax = 0f; private var ay = 0f; private var az = 0f; private var bx = 0f; private var by = 0f; private var bz = 0f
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
        if (last == 0L || dt > 250) { reset(); last = t; started = t; ax = x; ay = y; az = z; bx = 0f; by = 0f; bz = 0f; return false }
        if (dt <= 0) return false
        last = t
        // Twice the same filter: what moves slower than a knock (gravity, a hand, a step) goes away.
        val k = 1 - exp(-dt / 12f)
        ax += (x - ax) * k; ay += (y - ay) * k; az += (z - az) * k
        val ox = x - ax; val oy = y - ay; val oz = z - az
        bx += (ox - bx) * k; by += (oy - by) * k; bz += (oz - bz) * k
        val hx = ox - bx; val hy = oy - by; val hz = oz - bz
        val v = sqrt(hx * hx + hy * hy + hz * hz); now = v
        if (t - started < 300) return false
        val at = limit; val on = knock
        if (on == null) {
            if (t - ended > 100) floor += (minOf(v, 1.5f) - floor) * minOf(1f, dt / 500f)
            if (v >= at && t >= deafTill) { knock = Knock(t, v, abs(hz), if (oz > 0) 1 else -1); loud = t }
        } else {
            if (v > on.top) { on.top = v }
            on.z = maxOf(on.z, abs(hz))
            if (v >= maxOf(at * 0.6f, on.top * 0.4f)) loud = t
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
    private fun judge(): Boolean {
        val g = group()
        said = when {
            g.size == 1 -> if (byTouch(g[0].at)) "a touch on the screen" else "one tap"
            g.size > 3 -> "${g.size} taps, that's drumming"
            byTouch(g.first().at, g.last().at) -> "taps on the screen"
            g.sumOf { it.z.toDouble() } < g.sumOf { it.top.toDouble() } * 0.35 -> "taps on the side"
            way != 0 && g.none { it.way == way } -> "taps from the front"
            else -> { "two taps!".also { said = it }; return true }
        }
        return false
    }
}
