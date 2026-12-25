package com.avenor.nova

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Feels two taps on the back of the phone in what the motion sensor says. A tap from behind pushes the phone towards you
 * for a few thousandths of a second; a tap on the screen pushes it away, and walking or putting it down is slower or longer.
 * No Android in here, so it can be tried out on made-up taps. Times in milliseconds, movement in m/s².
 */
class TapSense(/** How hard you have to tap. */ var push: Float = NORMAL, /** This phone's sensor feels a tap from behind the other way round. */ var turned: Boolean = false, /** Every single tap, for learning yours: how hard, and from behind or not. */ private val each: ((Float, Boolean) -> Unit)? = null) {
    companion object { const val NORMAL = 2.4f; const val SOFTEST = 1.3f; const val HARDEST = 6f }

    private var gx = 0f; private var gy = 0f; private var gz = 0f; private var started = 0L
    private var first = 0L
    /** The tap that's going on: when it began, its strongest push and the way it went first. */
    private var from = 0L; private var top = 0f; private var side = 0f; private var way = 0f; private var busy = false
    private var lastLoud = -10_000L
    private var restless = 0f
    private var bothAt = 0L

    fun reset() { started = 0; first = 0; busy = false; bothAt = 0; lastLoud = -10_000; restless = 0f }

    /** One reading. True when that was the second tap, and it has been still for a moment after it. */
    fun feel(t: Long, x: Float, y: Float, z: Float): Boolean {
        if (started == 0L) { started = t; gx = x; gy = y; gz = z; return false }
        val hx = x - gx; val hy = y - gy; val hz = z - gz
        // What stays is gravity; it follows slowly, and not during a tap.
        val k = if (busy) 0.01f else 0.12f
        gx += hx * k; gy += hy * k; gz += hz * k
        if (t - started < 300) return false
        val across = sqrt(hx * hx + hy * hy); val all = sqrt(hx * hx + hy * hy + hz * hz)
        // How much it's moving anyway: in a pocket or on the bus nothing counts as a tap.
        restless += ((if (busy) 0f else minOf(all, 6f)) - restless) * 0.02f
        if (!busy) {
            if (all > push * 0.6f) { busy = true; from = t; top = abs(hz); side = across; way = hz }
        } else {
            if (abs(hz) > top) top = abs(hz)
            side = maxOf(side, across)
            // The first real push decides from where it came.
            if (abs(way) < push * 0.6f && abs(hz) >= push * 0.6f) way = hz
        }
        if (busy && all < push * 0.45f) {
            busy = false
            val short = t - from <= 90
            if (top >= push && short && from - lastLoud >= 70) each?.invoke(top, way > 0)
            if (top >= push) tapped(from, short && (way > 0) != turned && top > side * 1.1f && restless < 0.55f)
            else if (!short) { first = 0; bothAt = 0 }
        } else if (busy && t - from > 160) { busy = false; first = 0; bothAt = 0; lastLoud = t }
        if (bothAt > 0 && t - bothAt >= 260) { bothAt = 0; first = 0; return true }
        return false
    }
    private fun tapped(at: Long, behind: Boolean) {
        val calm = at - lastLoud
        // The phone rings on for a moment after a tap: that's the same one.
        if (calm < 70) { lastLoud = at; return }
        lastLoud = at
        if (!behind) { first = 0; bothAt = 0; return }
        if (bothAt > 0) { bothAt = 0; first = 0; return } // three or more: drumming, not calling
        if (first > 0 && at - first in 90..480) { bothAt = at; return }
        // The first of two comes out of the blue.
        first = if (calm > 550) at else 0
    }
}
