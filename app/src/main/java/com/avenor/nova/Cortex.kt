package com.avenor.nova

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** What words are like each other ("gloomy" is close to "dark"): the 50 numbers per word of GloVe (public domain), made small. */
class WordSense(words: List<String>, private val vec: ByteArray) {
    private val at = HashMap<String, Int>(words.size * 2).apply { words.forEachIndexed { i, w -> put(w, i) } }
    val size get() = at.size
    fun knows(w: String) = w in at
    /** Adds the word's numbers to [sum] and keeps the highest in [top]; false when she doesn't know it. */
    fun into(w: String, weight: Float, sum: FloatArray, top: FloatArray): Boolean {
        val i = (at[w] ?: return false) * DIM
        for (k in 0 until DIM) { val v = vec[i + k] / 127f; sum[k] += v * weight; if (v > top[k]) top[k] = v }
        return true
    }
    companion object {
        const val DIM = 50
        fun read(words: InputStream, vec: InputStream) = WordSense(words.bufferedReader().readLines(), vec.readBytes())
    }
}

/** One sentence, the way the network sees it. */
class Seen(val dense: FloatArray, val sparse: IntArray)

/**
 * Nova's own brain: a small neural network that is hers. It runs on the phone, needs no internet and no key, has no daily
 * limit, and it learns: every lesson moves its numbers a little. No Android in here, so it can be trained and examined anywhere.
 *
 * One layer that looks (word sense, plus the words and bits of words themselves), one that thinks, one that decides.
 */
class Cortex private constructor(val names: List<String>, private val sense: WordSense, private val hidden: Int) {
    private val e = Array(BUCKETS) { FloatArray(hidden) } // bits of words
    private val a = Array(hidden) { FloatArray(DENSE) }   // word sense
    private val b = FloatArray(hidden)
    /** What meanings share: "vol_up" is about the volume and about up, so what she learns about up counts for the screen as well. */
    private val parts = names.flatMap { n -> n.split('_') }.distinct()
    private val made = names.map { n -> intArrayOf(names.indexOf(n)) + n.split('_').filter { it != n }.map { names.size + parts.indexOf(it) } }
    private val outs = names.size + parts.size
    private val o = Array(outs) { FloatArray(hidden) }
    private val c = FloatArray(outs)
    // How much each number moved so far: what moved a lot moves less (Adagrad). Not kept in the file: a new lesson may count.
    private var ge = arrayOfNulls<FloatArray>(BUCKETS); private var ga = Array(hidden) { FloatArray(DENSE) }; private var gb = FloatArray(hidden)
    private var go = Array(outs) { FloatArray(hidden) }; private var gc = FloatArray(outs)

    fun see(said: String): Seen {
        val w = words(said); val sum = FloatArray(WordSense.DIM); val top = FloatArray(WordSense.DIM) { -1f }; var n = 0f
        for (x in w) { val k = if (x in FILLER) 0.35f else 1f; if (sense.into(x, k, sum, top)) n += k }
        val d = FloatArray(DENSE); if (n > 0) for (k in 0 until WordSense.DIM) { d[k] = sum[k] / n * 2; d[WordSense.DIM + k] = top[k] }
        d[DENSE - 2] = minOf(w.size, 20) / 10f; d[DENSE - 1] = if (w.any { it == "#" }) 1f else 0f
        val s = LinkedHashSet<Int>(); fun add(x: String) { s.add((x.hashCode() * -1640531527 ushr 7) % BUCKETS) }
        val f = listOf("^") + w + "$"
        for (i in w.indices) { add("w" + w[i]); if (w[i].length > 3) { val p = "<${w[i]}>"; for (j in 0..p.length - 4) add("c" + p.substring(j, j + 4)) } }
        for (i in 0 until f.size - 1) add("b" + f[i] + " " + f[i + 1])
        return Seen(d, s.map { if (it < 0) it + BUCKETS else it }.toIntArray())
    }

    private class Thought(val h: FloatArray, val p: FloatArray)
    private fun think(s: Seen, drop: java.util.Random? = null): Thought {
        val h = b.copyOf(); val k = 1f / sqrt(max(1, s.sparse.size).toFloat())
        for (i in s.sparse) { val r = e[i]; for (j in h.indices) h[j] += r[j] * k }
        for (j in h.indices) { val r = a[j]; var x = h[j]; for (d in r.indices) x += r[d] * s.dense[d]; h[j] = if (x > 0 && (drop == null || drop.nextFloat() > 0.25f)) (if (drop == null) x else x / 0.75f) else 0f }
        val p = FloatArray(names.size); var top = -1e9f
        for (n in p.indices) { var x = 0f; for (m in made[n]) { val r = o[m]; x += c[m]; for (j in h.indices) x += r[j] * h[j] }; p[n] = x; if (x > top) top = x }
        var sum = 0f; for (n in p.indices) { p[n] = exp(p[n] - top); sum += p[n] }; for (n in p.indices) p[n] /= sum
        return Thought(h, p)
    }

    /** What she makes of it, surest first. */
    fun guess(said: String): List<Pair<String, Float>> = think(see(said)).p.let { p -> p.indices.sortedByDescending { p[it] }.take(3).map { names[it] to p[it] } }
    /** New lessons, mixed with what she already knew so that doesn't fade. It stops as soon as the new ones have landed: every extra round only costs old ones. */
    fun practise(new: List<Pair<String, String>>, keep: List<Pair<String, String>>, rate: Float = 0.02f, start: Float = 0.3f, most: Int = 12, mix: Int = 6) {
        fun known(l: List<Pair<String, String>>) = l.mapNotNull { (n, s) -> names.indexOf(n).takeIf { it >= 0 }?.let { it to see(s) } }
        val add = known(new); val old = known(keep); if (add.isEmpty() || old.isEmpty()) return
        val r = java.util.Random(5); fresh(start)
        for (round in 0 until most) {
            val todo = add.filter { (n, s) -> think(s).p[n] < 0.93f }; if (todo.isEmpty()) break
            for ((n, s) in todo.shuffled(r)) { learn(s, n, rate); repeat(mix) { val (k, x) = old[r.nextInt(old.size)]; learn(x, k, rate) } }
        }
    }
    /** Which cells light up. */
    fun lights(said: String): FloatArray = think(see(said)).h.copyOf()
    fun sure(said: String, name: String): Float = names.indexOf(name).let { if (it < 0) 0f else think(see(said)).p[it] }

    /** One lesson: this sentence means [name]. Gives back how surprised she was. */
    fun learn(s: Seen, name: Int, rate: Float, drop: java.util.Random? = null): Float {
        val t = think(s, drop); val dh = FloatArray(hidden)
        val err = FloatArray(outs)
        for (n in names.indices) { val g = t.p[n] - if (n == name) 0.98f + 0.02f / names.size else 0.02f / names.size; for (m in made[n]) err[m] += g }
        for (n in 0 until outs) {
            val g = err[n]; val r = o[n]; val gr = go[n]
            for (j in 0 until hidden) { if (t.h[j] != 0f) { dh[j] += g * r[j]; val x = g * t.h[j]; gr[j] += x * x; r[j] -= rate * x / sqrt(gr[j] + SMALL) } }
            gc[n] += g * g; c[n] -= rate * g / sqrt(gc[n] + SMALL)
        }
        val k = 1f / sqrt(max(1, s.sparse.size).toFloat())
        for (j in 0 until hidden) if (t.h[j] == 0f) dh[j] = 0f
        for (i in s.sparse) { val r = e[i]; val gr = ge[i] ?: FloatArray(hidden).also { ge[i] = it }; for (j in 0 until hidden) if (dh[j] != 0f) { val x = dh[j] * k; gr[j] += x * x; r[j] -= rate * x / sqrt(gr[j] + SMALL) } }
        for (j in 0 until hidden) { if (dh[j] == 0f) continue; val r = a[j]; val gr = ga[j]; for (d in 0 until DENSE) { val x = dh[j] * s.dense[d]; gr[d] += x * x; r[d] -= rate * x / sqrt(gr[d] + SMALL) }; gb[j] += dh[j] * dh[j]; b[j] -= rate * dh[j] / sqrt(gb[j] + SMALL) }
        return 1 - t.p[name]
    }
    /** The memory of how much moved: gone, so new lessons count as much as the first ones ([start] keeps them from shouting). */
    fun fresh(start: Float = 0f) { ge = arrayOfNulls(BUCKETS); ga = Array(hidden) { FloatArray(DENSE) { start } }; gb = FloatArray(hidden) { start }; go = Array(outs) { FloatArray(hidden) { start } }; gc = FloatArray(outs) { start }; if (start > 0) for (i in 0 until BUCKETS) ge[i] = FloatArray(hidden) { start } }

    /** Small enough to come along in the app: one byte per number. */
    fun write(out: OutputStream) = DataOutputStream(out.buffered()).run {
        writeInt(VERSION); writeInt(hidden); writeInt(names.size); names.forEach { writeUTF(it) }
        for (m in listOf(e, a, arrayOf(b), o, arrayOf(c))) for (r in m) { val top = r.maxOf { kotlin.math.abs(it) }; writeFloat(top); if (top > 0) for (x in r) writeByte(Math.round(x / top * 127)) }
        flush()
    }
    fun copy(): Cortex = Cortex(names, sense, hidden).also { n -> listOf(e to n.e, a to n.a, o to n.o).forEach { (x, y) -> for (i in x.indices) x[i].copyInto(y[i]) }; b.copyInto(n.b); c.copyInto(n.c) }

    companion object {
        private const val VERSION = 1; private const val BUCKETS = 6144; private const val DENSE = WordSense.DIM * 2 + 2; private const val SMALL = 1e-6f
        private val FILLER = "the a an my is it to of and please can you could would i me in on off at for this that be do nova hey".split(' ').toSet() - setOf("on", "off")

        fun words(said: String): List<String> = said.lowercase().replace('\u2019', '\'').replace(Regex("wi[- ]fi"), "wifi").replace(Regex("\\d+(?:[.,:]\\d+)?"), " # ").replace("%", " percent ").replace("'s ", " is ").replace("n't", " not")
            .split(Regex("[^\\p{L}#']+")).map { it.trim('\'') }.filter { it.isNotEmpty() && it != "nova" }.take(30)

        fun new(names: List<String>, sense: WordSense, hidden: Int = 64, seed: Long = 7): Cortex = Cortex(names, sense, hidden).also { n ->
            val r = java.util.Random(seed); fun f(m: Array<FloatArray>, s: Double) { for (x in m) for (j in x.indices) x[j] = (r.nextGaussian() * s).toFloat() }
            f(n.e, 0.05); f(n.a, 0.1); f(n.o, 0.1)
        }
        fun read(inn: InputStream, sense: WordSense): Cortex = DataInputStream(inn.buffered()).run {
            require(readInt() == VERSION) { "another version" }; val h = readInt(); val names = List(readInt()) { readUTF() }; val n = Cortex(names, sense, h)
            for (m in listOf(n.e, n.a, arrayOf(n.b), n.o, arrayOf(n.c))) for (r in m) { val top = readFloat(); if (top > 0) { val raw = ByteArray(r.size); readFully(raw); for (j in r.indices) r[j] = raw[j] / 127f * top } }
            n
        }

        /** A line of brain/lessons.txt as one of the sentences it stands for: (a|b) picks, # becomes a number. */
        fun say(line: String, r: java.util.Random): String {
            var s = line; val m = Regex("\\(([^()]*)\\)")
            while (true) { val x = m.find(s) ?: break; val o = x.groupValues[1].split('|'); s = s.replaceRange(x.range, o[r.nextInt(o.size)]) }
            return s.replace(Regex(" +"), " ").replace(" ,", ",").trim()
        }
    }
}
