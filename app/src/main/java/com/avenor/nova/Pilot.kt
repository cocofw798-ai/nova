package com.avenor.nova

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Her own eyes for the next tap. Her AIs look at a screen and say "tap that one"; this does the same without them. It learned it from 13,600
 * jobs that real people did on real phones (AndroidControl, Google Research, open), not from Gemini or NVIDIA. It reads what you want, what's
 * been done so far and everything on the screen, and gives every button a chance, and eight other things too: scroll, type, back, open an app,
 * done. It runs on the phone, in plain Kotlin. What she learns here goes in [own]: small changes to the last step, checked before they stay.
 */
class Pilot private constructor(val dim: Int, private val heads: Int, private val read: Int, private val w: Map<String, Mat>, private val norms: Map<String, FloatArray>, private val deep: Int) {
    class Mat(val rows: Int, val cols: Int, val w: FloatArray, val plus: FloatArray)
    /** One thing on the screen. Sizes from 0 to 1, whatever the phone. [id]: her own number for it. */
    data class Item(val label: String, val type: Int, val flags: Int, val l: Float, val t: Float, val r: Float, val b: Float, val tap: Boolean, val id: Int = -1)
    /** [pick]: 0..7 one of [OTHER], from 8 on the thing at pick - 8. */
    class Move(val pick: Int, val sure: Float, val odds: FloatArray) { val item get() = pick - OTHER.size; val other get() = OTHER.getOrNull(pick) }

    private fun Mat.by(x: FloatArray): FloatArray { val y = plus.copyOf(); for (i in 0 until rows) { val s = x[i]; if (s != 0f) { val a = i * cols; for (j in 0 until cols) y[j] += s * w[a + j] } }; return y }
    private fun even(x: FloatArray, n: FloatArray): FloatArray { val d = x.size; var m = 0f; for (v in x) m += v; m /= d; var s = 0f; for (v in x) s += (v - m) * (v - m); val k = 1f / sqrt(s / d + 1e-5f); return FloatArray(d) { (x[it] - m) * k * n[it] + n[d + it] } }
    private fun m(k: String) = w.getValue(k)

    /** [sense]: her reader ([Reader.twice]) for a text; true with it for the goal, which may be longer. */
    fun look(goal: String, app: String, done: List<String>, screen: List<Item>, sense: (String, Boolean) -> FloatArray): Move {
        val g = sense(goal, true); val a = sense(app, false); val rows = ArrayList<FloatArray>()
        val kinds = m("kd"); fun kind(i: Int, x: FloatArray): FloatArray { for (j in 0 until dim) x[j] += kinds.w[i * dim + j]; return x }
        rows.add(kind(0, m("gl").by(g))); rows.add(kind(1, m("hs").by(a)))
        val h = done.takeLast(PAST); for ((i, s) in h.withIndex()) rows.add(kind(3 + PAST - h.size + i, m("hs").by(sense(s, false))))
        val at = rows.size; val gl = m("gl").by(g)
        for (i in OTHER.indices) rows.add(kind(3 + PAST + i, FloatArray(dim) { gl[it] * 0.5f }))
        val ty = m("ty"); val said = Said(goal, h)
        for (x in screen) {
            val l = sense(x.label, false); val y = m("it").by(l); val both = m("mx").by(FloatArray(read) { l[it] * g[it] * 19.6f })
            val same = said.on(x.label); val f = m("fl").by(FloatArray(14) { if (it > 9) same[it - 10] else if (x.flags shr it and 1 == 1) 1f else 0f }); val b = m("bx").by(floatArrayOf(x.l, x.t, x.r, x.b, (x.l + x.r) / 2, (x.t + x.b) / 2, x.r - x.l, x.b - x.t))
            for (j in 0 until dim) y[j] += both[j] + f[j] + b[j] + ty.w[x.type * dim + j]
            rows.add(y)
        }
        val n = rows.size; val x = Array(n) { even(rows[it], norms.getValue("n0")) }; val d = dim / heads; val by = 1f / sqrt(d.toFloat())
        for (l in 0 until deep) {
            val e = Array(n) { even(x[it], norms.getValue("$l.n1")) }; val q = Array(n) { m("$l.q").by(e[it]) }; val k = Array(n) { m("$l.k").by(e[it]) }; val v = Array(n) { m("$l.v").by(e[it]) }; val s = FloatArray(n)
            for (r in 0 until n) { val y = FloatArray(dim)
                for (c in 0 until heads) { val o = c * d; var top = -1e9f; for (z in 0 until n) { var t = 0f; for (j in o until o + d) t += q[r][j] * k[z][j]; s[z] = t * by; if (s[z] > top) top = s[z] }
                    var sum = 0f; for (z in 0 until n) { s[z] = exp(s[z] - top); sum += s[z] }; for (z in 0 until n) { val p = s[z] / sum; for (j in o until o + d) y[j] += p * v[z][j] } }
                val u = m("$l.o").by(y); for (j in 0 until dim) x[r][j] += u[j] }
            for (r in 0 until n) { val f = m("$l.f").by(even(x[r], norms.getValue("$l.n2"))); for (j in f.indices) if (f[j] < 0) f[j] = 0f; val u = m("$l.g").by(f); for (j in 0 until dim) x[r][j] += u[j] }
        }
        val marks = Array(OTHER.size + screen.size) { val f = m("o2").by(even(x[at + it], norms.getValue("nz"))); for (j in f.indices) if (f[j] < 0) f[j] = 0f; f }
        return choose(marks)
    }

    /** The words themselves, counted: do they stand in the goal, and did she press this just now? */
    internal class Said(goal: String, done: List<String>) {
        private val g = words(goal); private val set = g.toSet(); private val line = " " + g.joinToString(" ") + " "; private val all = set.sumOf(::weight).coerceAtLeast(1); private val before = done.map { words(it).drop(1).joinToString(" ") }.toSet()
        fun on(label: String): FloatArray { val w = words(label); val s = w.toSet(); val t = s.sumOf(::weight); val m = s.filter { it in set }.sumOf(::weight); val j = w.joinToString(" "); val cut = words(label.take(50)).joinToString(" ")
            return floatArrayOf(if (t > 0) m / t.toFloat() else 0f, min(1f, 3f * m / all), if (t > 0 && " $j " in line) 1f else 0f, if (j.isNotEmpty() && cut in before) 1f else 0f) }
        private companion object {
            val WORD = Regex("[a-z0-9]+|[^\\sa-z0-9]"); val STOP = "the a an of to in on for and or is are my me i you your with at by from it this that be app apps open go tap click select button".split(' ').toSet()
            fun words(s: String) = WORD.findAll(Reader.plain(s)).map { it.value }.filter { it[0].isLetterOrDigit() }.toList()
            fun weight(w: String) = if (w in STOP) 0 else min(w.length, 8)
        }
    }

    private fun choose(marks: Array<FloatArray>): Move { val p = odds(marks); val top = p.indices.maxBy { p[it] }; return Move(top, p[top], p) }
    private fun odds(marks: Array<FloatArray>): FloatArray {
        val o = m("o"); val s = FloatArray(marks.size) { i -> var t = 0f; val x = marks[i]; for (j in 0 until dim) t += x[j] * o.w[j]; t }
        val top = s.max(); var sum = 0f; for (i in s.indices) { s[i] = exp(s[i] - top); sum += s[i] }; for (i in s.indices) s[i] /= sum; return s
    }

    companion object {
        val OTHER = listOf("scroll down", "scroll up", "scroll left", "scroll right", "type", "back", "open", "done")
        const val PAST = 5; const val MOST = 64;
        private val TYPES = listOf("Text", "Image", "Button", "Field", "Box", "List", "Toggle", "Slider", "WebView")

        /** A line of what she reads on a screen: `[4] Button "Search" (Search the app) for "x" hint:"y" {tap,hold} @540,300`. */
        class Raw(val id: Int, val type: String, val text: String, val desc: String, val row: String, val hint: String, val name: String, val flags: Int, val l: Int, val t: Int, val r: Int, val b: Int)
        const val TAP = 1; const val LONG = 2; const val INPUT = 4; const val SCROLL = 8; const val SELECTED = 16; const val CHECKED = 32; const val UNCHECKED = 64; const val FOCUSED = 128; const val OFF = 256; const val SECRET = 512

        /** What's on the screen, in the way she learned to look at it: the words in a button belong to that button. (The same as in her school.) */
        fun items(all: List<Raw>, w: Int, h: Int): List<Item> {
            val area = w.toFloat() * h; class Box(val x: Raw) { val l = max(x.l, 0); val t = max(x.t, 0); val r = min(x.r, w); val b = min(x.b, h); val size = (r - l).toFloat() * (b - t); val acts = x.flags and (TAP or LONG or INPUT or CHECKED or UNCHECKED) != 0; val more = ArrayList<String>() }
            val boxes = all.map { Box(it) }; val act = boxes.filter { it.acts }.sortedBy { it.size }; val home = HashSet<Box>()
            for (x in boxes) { if (x.acts || x.x.text.isEmpty() && x.x.desc.isEmpty()) continue
                val cx = (x.l + x.r) / 2f; val cy = (x.t + x.b) / 2f
                act.firstOrNull { cx >= it.l && cx <= it.r && cy >= it.t && cy <= it.b }?.let { a -> if (a.size < .6f * area) { a.more.add(x.x.text.ifEmpty { x.x.desc }); home.add(x) } } }
            val out = ArrayList<Item>()
            for (x in boxes) { val r = x.x; if (x in home || !x.acts && r.text.isEmpty() && r.desc.isEmpty()) continue
                if (x.acts && x.size >= .6f * area && r.text.isEmpty() && r.desc.isEmpty()) continue
                val p = ArrayList<String>(); for (s in listOf(r.text, r.desc, if (x.more.isEmpty()) r.row else "", r.hint) + x.more.take(5)) s.trim().let { q -> if (q.isNotEmpty() && p.none { it.equals(q, true) }) p.add(q) }
                out.add(Item(p.joinToString(", ").take(90).ifEmpty { r.name }, TYPES.indexOf(r.type).let { if (it < 0) 9 else it }, r.flags, x.l / w.toFloat(), x.t / h.toFloat(), x.r / w.toFloat(), x.b / h.toFloat(), x.acts, r.id)) }
            if (out.size <= MOST) return out
            return out.indices.sortedWith(compareBy({ !out[it].tap }, { it })).take(MOST).sorted().map { out[it] }
        }

        fun read(inn: InputStream): Pilot = DataInputStream(inn.buffered(1 shl 16)).run {
            require(readInt() == 0x50494c4f) { "not a pilot" }; val dim = readInt(); val heads = readInt(); val deep = readInt(); val read = readInt(); val w = HashMap<String, Mat>(); val norms = HashMap<String, FloatArray>()
            repeat(readInt()) { val k = readUTF(); val r = readInt(); val c = readInt(); val x = FloatArray(r * c); val b = ByteArray(c); for (i in 0 until r) { val s = readFloat(); readFully(b); for (j in 0 until c) x[i * c + j] = b[j] * s }; w[k] = Mat(r, c, x, FloatArray(c) { readFloat() }) }
            repeat(readInt()) { val k = readUTF(); norms[k] = FloatArray(readInt()) { readFloat() } }
            Pilot(dim, heads, read, w, norms, deep)
        }
    }
}
