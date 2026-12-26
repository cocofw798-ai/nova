package com.avenor.nova

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * How your call feels, and how everything else feels: a finger on the screen, putting the phone down, a grip that shifts.
 * Every pair of knocks is nine numbers; she compares a new one with the ones she remembers and comes when it's most like a call.
 * No Android in here, so it can be tried out on made-up taps.
 */
class TapSchool(calls: List<FloatArray> = emptyList(), others: List<FloatArray> = emptyList()) {
    companion object {
        /** What two knocks are described by, and how big a difference in each one counts as "one step away". */
        val NAMES = listOf("how hard", "the second against the first", "the time between", "straight through the phone", "how long it rings", "from which side", "how restless your hand was", "since the screen was touched", "the phone turning")
        private val STEP = floatArrayOf(0.6f, 0.6f, 90f, 0.2f, 14f, 0.8f, 0.8f, 0.5f, 1.2f)
        val SIZE = STEP.size
        const val CALLS = 24; const val OTHERS = 60
        /** From this many calls on she knows yours well enough to be choosy. */
        const val ENOUGH = 4
        fun log2(x: Float) = (ln(maxOf(x, 0.01f).toDouble()) / ln(2.0)).toFloat()
        fun far(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in 0 until SIZE) { val d = (a[i] - b[i]) / STEP[i]; s += minOf(d * d, 9f) }; return sqrt(s) }

        fun write(l: List<FloatArray>) = l.joinToString(";") { f -> f.joinToString(",") { "%.2f".format(java.util.Locale.US, it) } }
        fun read(s: String): List<FloatArray> = s.split(';').mapNotNull { p -> p.split(',').mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite) }.takeIf { it.size == SIZE }?.toFloatArray() }
    }

    val calls = ArrayList(calls.takeLast(CALLS)); val others = ArrayList(others.takeLast(OTHERS))
    val knows get() = calls.size >= ENOUGH

    /** How far your own calls lie apart: nobody taps the same way twice. */
    private fun spread(): Float { val l = calls.indices.map { i -> near(calls[i], calls.filterIndexed { k, _ -> k != i }, 2) }.sorted(); return l.getOrElse((l.size * 0.8f).toInt()) { 0f } }
    /** The distance to the [n] most like it. */
    private fun near(f: FloatArray, l: List<FloatArray>, n: Int): Float { val d = l.map { far(f, it) }.sorted().take(n); return if (d.isEmpty()) Float.MAX_VALUE else d.average().toFloat() }

    /** Is this you calling? */
    fun isCall(f: FloatArray): Boolean {
        val wrong = near(f, others, 2)
        // She doesn't know your tap yet: only what's nearly the same as something that wasn't a call is left alone.
        if (!knows) return others.size < 2 || wrong > 1.1f
        val right = near(f, calls, 2)
        return right <= maxOf(2.2f, spread() * 1.5f) && right <= wrong * 1.1f
    }

    /** Your tap, learned again from the start. What went wrong before stays, unless it's too much like the new one. */
    @Synchronized fun learn(l: List<FloatArray>) { calls.clear(); calls.addAll(l); others.removeAll { near(it, l, 2) < 1.5f } }

    @Synchronized fun call(f: FloatArray) { calls.add(f); while (calls.size > CALLS) calls.removeAt(0) }
    /** Not quite your call, but more like that than like anything else: when it comes twice, somebody is really trying. */
    fun nearly(f: FloatArray) = knows && near(f, calls, 2).let { it < 4.5f && it <= near(f, others, 2) * 1.1f }

    /** [sure]: you said so. If not, and it feels just like your own tap, it probably was one. */
    @Synchronized fun other(f: FloatArray, sure: Boolean = true) {
        if (!sure && knows && near(f, calls, 2) < 1.2f) return
        // The same thing over and over (typing) would push everything else out.
        if (others.count { far(it, f) < 0.4f } >= 3) return
        others.add(f); while (others.size > OTHERS) others.removeAt(0)
    }
}
