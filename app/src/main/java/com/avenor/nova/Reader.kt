package com.avenor.nova

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * How she reads: a small transformer that sees the words of a sentence in their order, so "turn the ringer off" and "off the ringer, turn it"
 * aren't a bag of the same words. It started as the first layers of all-MiniLM-L6-v2 (open, Apache 2.0) and went to Nova's own school after
 * that. It runs on the phone in plain Kotlin; what comes out ([dim] numbers for a sentence) goes into her [Cortex].
 */
class Reader private constructor(private val at: Map<String, Int>, val dim: Int, private val heads: Int, private val emb: Array<ByteArray>, private val embBy: FloatArray, private val pos: Array<FloatArray>, private val first: FloatArray, private val firstPlus: FloatArray, private val layers: List<Layer>, val names: List<String>, private val head: Mat) {
    private class Mat(val rows: Int, val cols: Int, val w: FloatArray, val plus: FloatArray)
    private class Layer(val q: Mat, val k: Mat, val v: Mat, val o: Mat, val f: Mat, val g: Mat, val n1: FloatArray, val p1: FloatArray, val n2: FloatArray, val p2: FloatArray)

    /** The sentence in pieces of words she knows: "scrnshot" is sc + rn + shot. */
    fun pieces(said: String, most: Int = MOST): IntArray {
        val out = ArrayList<Int>(); out.add(at.getValue("[CLS]"))
        for (w in WORD.findAll(plain(said)).take(30)) {
            var i = 0; val from = out.size; val x = w.value
            while (i < x.length) { var j = x.length; var hit = -1; while (j > i) { hit = at[if (i > 0) "##" + x.substring(i, j) else x.substring(i, j)] ?: -1; if (hit >= 0) break; j-- }
                if (hit < 0) { while (out.size > from) out.removeAt(out.size - 1); out.add(at.getValue("[UNK]")); break }; out.add(hit); i = j }
        }
        while (out.size > minOf(most, pos.size) - 1) out.removeAt(out.size - 1)
        out.add(at.getValue("[SEP]")); return out.toIntArray()
    }

    private fun four(y: FloatArray, to: Int, n: Int, w: FloatArray, at: Int, a: Float, b: Float, c: Float, d: Float) {
        val at2 = at + n; val at3 = at2 + n; val at4 = at3 + n
        for (j in 0 until n) y[to + j] += a * w[at + j] + b * w[at2 + j] + c * w[at3 + j] + d * w[at4 + j]
    }
    private fun Mat.by(x: FloatArray, n: Int): FloatArray { // n rows of x, each times this
        val y = FloatArray(n * cols); for (r in 0 until n) System.arraycopy(plus, 0, y, r * cols, cols)
        // Four rows at a time, and all the words with those four before it goes on: then what it needs is still close by. Much faster on a phone.
        var i = 0
        while (i + 3 < rows) { for (r in 0 until n) { val f = r * rows + i; four(y, r * cols, cols, w, i * cols, x[f], x[f + 1], x[f + 2], x[f + 3]) }; i += 4 }
        while (i < rows) { for (r in 0 until n) { val s = x[r * rows + i]; val row = i * cols; val to = r * cols; for (j in 0 until cols) y[to + j] += s * w[row + j] }; i++ }
        return y
    }
    private fun even(x: FloatArray, n: Int, by: FloatArray, plus: FloatArray) { // every word's numbers back around zero
        for (r in 0 until n) { val a = r * dim; var m = 0f; for (j in 0 until dim) m += x[a + j]; m /= dim; var s = 0f; for (j in 0 until dim) { val d = x[a + j] - m; s += d * d }
            val k = 1f / sqrt(s / dim + 1e-12f); for (j in 0 until dim) x[a + j] = (x[a + j] - m) * k * by[j] + plus[j] }
    }

    /** Her first impression: how likely each of [names] is, as a logarithm. */
    fun odds(said: String): FloatArray = seen[said] ?: work(said).also { if (seen.size < MANY) seen[said] = it }
    private val seen = java.util.concurrent.ConcurrentHashMap<String, FloatArray>()
    /** Her old lessons come with it already read, a byte for every meaning: reading them all again would keep a phone busy for a minute. */
    fun prime(said: List<String>, odds: ByteArray) { require(odds.size == said.size * names.size) { "that's of another brain" }; said.forEachIndexed { i, s -> seen[s] = FloatArray(names.size) { -(odds[i * names.size + it].toInt() and 255) / STEP } } }
    /** The same byte per meaning, to take along. */
    fun pack(said: List<String>) = ByteArray(said.size * names.size).also { b -> said.forEachIndexed { i, s -> odds(s).forEachIndexed { j, x -> b[i * names.size + j] = Math.round(-x * STEP).coerceIn(0, 255).toByte() } } }
    /** A pile of sentences at once, with a few hands. */
    fun ahead(said: List<String>) { val todo = said.filter { !seen.containsKey(it) }; if (todo.isEmpty()) return
        val next = java.util.concurrent.atomic.AtomicInteger(); List((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)) { Thread { while (true) odds(todo.getOrNull(next.getAndIncrement()) ?: break) }.also(Thread::start) }.forEach(Thread::join) }
    private fun work(said: String): FloatArray {
        val p = head.by(read(said), 1); val top = p.max(); var sum = 0f; for (x in p) sum += exp(x - top); val less = top + kotlin.math.ln(sum); for (i in p.indices) p[i] -= less
        return p
    }

    /** What the sentence is about, in [dim] numbers. */
    fun read(said: String, most: Int = MOST): FloatArray = run(said, most, null)
    /** The same, and after it how the words themselves looked to her after two layers, before she thought about what you mean. Both of length one. */
    fun twice(said: String, most: Int = MOST): FloatArray { val early = FloatArray(dim); val end = run(said, most, early); val out = end + early
        for (h in 0..1) { var n = 0f; for (j in h * dim until (h + 1) * dim) n += out[j] * out[j]; n = 1f / sqrt(n + 1e-9f); for (j in h * dim until (h + 1) * dim) out[j] *= n }; return out }
    private fun run(said: String, most: Int, early: FloatArray?): FloatArray {
        val ids = pieces(said, most); val n = ids.size; val x = FloatArray(n * dim)
        for (r in 0 until n) { val e = emb[ids[r]]; val k = embBy[ids[r]]; val p = pos[r]; for (j in 0 until dim) x[r * dim + j] = e[j] * k + p[j] }
        even(x, n, first, firstPlus); val d = dim / heads; val by = 1f / sqrt(d.toFloat())
        for ((deep, l) in layers.withIndex()) {
            val q = l.q.by(x, n); val k = l.k.by(x, n); val v = l.v.by(x, n); val y = FloatArray(n * dim); val s = FloatArray(n)
            for (h in 0 until heads) { val off = h * d
                for (a in 0 until n) {
                    var top = -1e9f; for (b in 0 until n) { var t = 0f; val qa = a * dim + off; val kb = b * dim + off; for (j in 0 until d) t += q[qa + j] * k[kb + j]; s[b] = t * by; if (s[b] > top) top = s[b] }
                    var sum = 0f; for (b in 0 until n) { s[b] = exp(s[b] - top); sum += s[b] }
                    val to = a * dim + off; for (b in 0 until n) { val w = s[b] / sum; val vb = b * dim + off; for (j in 0 until d) y[to + j] += w * v[vb + j] }
                } }
            val o = l.o.by(y, n); for (i in x.indices) x[i] += o[i]; even(x, n, l.n1, l.p1)
            val f = l.f.by(x, n); for (i in f.indices) f[i] = gelu(f[i]); val g = l.g.by(f, n); for (i in x.indices) x[i] += g[i]; even(x, n, l.n2, l.p2)
            if (deep == 1 && early != null) for (r in 0 until n) for (j in 0 until dim) early[j] += x[r * dim + j] / n
        }
        val out = FloatArray(dim); for (r in 0 until n) for (j in 0 until dim) out[j] += x[r * dim + j] / n
        return out
    }

    companion object {
        const val MOST = 20; /** For a whole task instead of a short sentence. */ const val LONG = 32; private const val MANY = 6000; private const val STEP = 20f
        private val WORD = Regex("[a-z0-9]+|[^\\sa-z0-9]"); private val MARKS = Regex("\\p{Mn}+")
        internal fun plain(s: String) = java.text.Normalizer.normalize(s.lowercase().replace('’', '\''), java.text.Normalizer.Form.NFD).replace(MARKS, "")
        /** x · how sure it's above zero, close enough (Abramowitz & Stegun 7.1.26). */
        private fun gelu(x: Float): Float { if (x > 5f) return x; if (x < -5f) return 0f
            val z = abs(x) * 0.70710678f; val t = 1f / (1f + 0.3275911f * z); val e = 1f - (((((1.061405429f * t - 1.453152027f) * t) + 1.421413741f) * t - 0.284496736f) * t + 0.254829592f) * t * exp(-z * z)
            return x * 0.5f * (1f + if (x < 0) -e else e) }
        /** One byte a number, every row with its own scale. */
        fun read(inn: InputStream): Reader = DataInputStream(inn.buffered(1 shl 16)).run {
            require(readInt() == 0x4e4f5641) { "not a reader" }; val dim = readInt(); val heads = readInt(); val deep = readInt(); val words = readInt(); val far = readInt()
            val at = HashMap<String, Int>(words * 2); repeat(words) { at[readUTF()] = it }
            fun floats(n: Int) = FloatArray(n) { readFloat() }
            fun row(n: Int): Pair<Float, ByteArray> { val k = readFloat(); val b = ByteArray(n); readFully(b); return k to b }
            fun mat(r: Int, c: Int): Mat { val w = FloatArray(r * c); for (i in 0 until r) { val (k, b) = row(c); for (j in 0 until c) w[i * c + j] = b[j] * k }; return Mat(r, c, w, floats(c)) }
            val by = FloatArray(words); val emb = Array(words) { i -> val (k, b) = row(dim); by[i] = k; b }; val pos = Array(far) { floats(dim) }; val f = floats(dim); val fp = floats(dim); val wide = readInt()
            val l = List(deep) { Layer(mat(dim, dim), mat(dim, dim), mat(dim, dim), mat(dim, dim), mat(dim, wide), mat(wide, dim), floats(dim), floats(dim), floats(dim), floats(dim)) }
            val names = List(readInt()) { readUTF() }
            Reader(at, dim, heads, emb, by, pos, f, fp, l, names, mat(dim, names.size))
        }
    }
}
