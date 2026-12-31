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
    val size get() = at.size; val dim = vec.size / words.size
    fun knows(w: String) = w in at
    /** Adds the word's numbers to [sum] and keeps the highest in [top]; false when she doesn't know it. */
    fun into(w: String, weight: Float, sum: FloatArray, top: FloatArray): Boolean {
        val i = (at[w] ?: return false) * dim
        for (k in 0 until dim) { val v = vec[i + k] / 127f; sum[k] += v * weight; if (v > top[k]) top[k] = v }
        return true
    }
    companion object {
        fun read(words: InputStream, vec: InputStream) = WordSense(words.bufferedReader().readLines(), vec.readBytes())
    }
}

/** One sentence, the way the network sees it. [first]: what her [Reader] made of it, when there is one. */
class Seen(val dense: FloatArray, val sparse: IntArray, val first: FloatArray? = null)

/**
 * Nova's own brain: a small neural network that is hers. It runs on the phone, needs no internet and no key, has no daily
 * limit, and it learns: every lesson moves its numbers a little. No Android in here, so it can be trained and examined anywhere.
 *
 * One layer that looks (word sense, plus the words and bits of words themselves), one that thinks, one that decides. Beside it sits her
 * [Reader], which sees the sentence as a whole. They each have half a say: where the one is wrong the other often isn't. Her lessons on the phone go in here.
 */
class Cortex private constructor(val names: List<String>, internal val sense: WordSense, val hidden: Int, private val buckets: Int) {
    private val dense = sense.dim * 2 + 2
    private val e = Array(buckets) { FloatArray(hidden) } // bits of words
    private val a = Array(hidden) { FloatArray(dense) }   // word sense
    private val b = FloatArray(hidden)
    /** What meanings share: "vol_up" is about the volume and about up, so what she learns about up counts for the screen as well. */
    private val parts = names.flatMap { n -> n.split('_') }.distinct()
    private val made = names.map { n -> intArrayOf(names.indexOf(n)) + n.split('_').filter { it != n }.map { names.size + parts.indexOf(it) } }
    private val outs = names.size + parts.size
    private val o = Array(outs) { FloatArray(hidden) }
    private val c = FloatArray(outs)
    // How much each number moved so far: what moved a lot moves less (Adagrad). Not kept in the file: a new lesson may count.
    private var ge = arrayOfNulls<FloatArray>(buckets); private var ga = Array(hidden) { FloatArray(dense) }; private var gb = FloatArray(hidden)
    private var go = Array(outs) { FloatArray(hidden) }; private var gc = FloatArray(outs); private var begin = 0f

    var reader: Reader? = null; private set
    /** From now on they think together. */
    fun with(r: Reader): Cortex { require(r.names == names) { "the reader knows other things" }; reader = r; views = java.util.concurrent.ConcurrentHashMap(); return this }
    /** Sentences she has looked at before. Looking doesn't change when she learns, so her copies share it: a lesson took a phone half a minute without. */
    private var views = java.util.concurrent.ConcurrentHashMap<String, Seen>()

    fun see(said: String): Seen = views[said] ?: look(said).also { if (views.size < 4000) views[said] = it }
    private fun look(said: String): Seen {
        val w = words(said); val sum = FloatArray(sense.dim); val top = FloatArray(sense.dim) { -1f }; var n = 0f
        for (x in w) { val k = if (x in FILLER) 0.35f else 1f; if (sense.into(x, k, sum, top)) n += k }
        val d = FloatArray(dense); if (n > 0) for (k in 0 until sense.dim) { d[k] = sum[k] / n * 2; d[sense.dim + k] = top[k] }
        d[dense - 2] = minOf(w.size, 20) / 10f; d[dense - 1] = if (w.any { it == "#" }) 1f else 0f
        val s = LinkedHashSet<Int>(); fun add(x: String) { s.add((x.hashCode() * -1640531527 ushr 7) % buckets) }
        val f = listOf("^") + w + "$"
        for (i in w.indices) { add("w" + w[i]); if (w[i].length > 3) { val p = "<${w[i]}>"; for (j in 0..p.length - 4) add("c" + p.substring(j, j + 4)) } }
        for (i in 0 until f.size - 1) add("b" + f[i] + " " + f[i + 1])
        for (x in w) if (x.length > 2) { val p = "<$x>"; for (j in 0..p.length - 3) add("t" + p.substring(j, j + 3)) }
        // Words that belong together without standing together: "turn the bluetooth on my phone off".
        for (i in w.indices) for (j in i + 2..minOf(i + 6, w.size - 1)) if (w[i] !in FILLER && w[j] !in FILLER) add("s" + w[i] + " " + w[j])
        return Seen(d, s.map { if (it < 0) it + buckets else it }.toIntArray(), reader?.odds(said))
    }

    private class Thought(val h: FloatArray, val p: FloatArray)
    private fun think(s: Seen, drop: java.util.Random? = null): Thought {
        val h = b.copyOf(); val k = 1f / sqrt(max(1, s.sparse.size).toFloat())
        for (i in s.sparse) { val r = e[i]; for (j in h.indices) h[j] += r[j] * k }
        for (j in h.indices) { val r = a[j]; var x = h[j]; for (d in r.indices) x += r[d] * s.dense[d]; h[j] = if (x > 0 && (drop == null || drop.nextFloat() > 0.25f)) (if (drop == null) x else x / 0.75f) else 0f }
        val p = FloatArray(names.size); var top = -1e9f
        for (n in p.indices) { var x = 0f; for (m in made[n]) { val r = o[m]; x += c[m]; for (j in h.indices) x += r[j] * h[j] }; p[n] = if (s.first == null) x else SAY * (x + max(s.first[n], FLOOR)); if (p[n] > top) top = p[n] }
        var sum = 0f; for (n in p.indices) { p[n] = exp(p[n] - top); sum += p[n] }; for (n in p.indices) p[n] /= sum
        return Thought(h, p)
    }

    /** What she makes of it, surest first. */
    fun guess(said: String): List<Pair<String, Float>> = think(see(said)).p.let { p -> p.indices.sortedByDescending { p[it] }.take(3).map { names[it] to p[it] } }
    /**
     * New lessons, mixed with old sentences so what she knew doesn't fade. For those the example is [born], the brain she came with: not
     * "what's the right answer" but "stay the way you were". Only what she knows of words and pieces of words moves, how she thinks doesn't.
     * (Measured: 60 lessons the old way cost her 0.4 on her exam, this way they win her 0.1.) It stops as soon as the new ones have landed: every extra round only costs old ones.
     */
    fun practise(new: List<Pair<String, String>>, keep: List<Pair<String, String>>, born: Cortex, rate: Float = 0.08f, start: Float = 0.3f, most: Int = 40, mix: Int = 6) {
        val add = new.mapNotNull { (n, s) -> names.indexOf(n).takeIf { it >= 0 }?.let { it to see(s) } }; if (add.isEmpty() || keep.isEmpty()) return
        val r = java.util.Random(5); fresh(start); val old = arrayOfNulls<Pair<Seen, FloatArray>>(keep.size)
        for (round in 0 until most) {
            val todo = add.filter { (n, s) -> think(s).p[n] < SURE }; if (todo.isEmpty()) break
            for ((n, s) in todo.shuffled(r)) { learn(s, n, rate, words = true); repeat(mix) { val i = r.nextInt(keep.size); val (x, p) = old[i] ?: see(keep[i].second).let { it to born.odds(it) }.also { old[i] = it }; learn(x, 0, rate, soft = p, words = true) } }
        }
    }
    /** All chances, in the order of [names]. */
    fun odds(s: Seen): FloatArray = think(s).p
    /** Half of this one, half of that one…: [k] parts of [n] mixed in. The average of a few late rounds is steadier than the last one. */
    fun blend(n: Cortex, k: Float) { fun m(x: Array<FloatArray>, y: Array<FloatArray>) { for (i in x.indices) for (j in x[i].indices) x[i][j] += (y[i][j] - x[i][j]) * k }; m(e, n.e); m(a, n.a); m(o, n.o); m(arrayOf(b), arrayOf(n.b)); m(arrayOf(c), arrayOf(n.c)) }
    /** Which cells light up. */
    fun lights(said: String): FloatArray = think(see(said)).h.copyOf()
    fun sure(said: String, name: String): Float = names.indexOf(name).let { if (it < 0) 0f else think(see(said)).p[it] }

    /** One lesson: this sentence means [name]. Gives back how surprised she was. */
    fun learn(s: Seen, name: Int, rate: Float, drop: java.util.Random? = null, soft: FloatArray? = null, blur: Float = 0.02f, words: Boolean = false): Float {
        val t = think(s, drop); val dh = FloatArray(hidden)
        val err = FloatArray(outs)
        for (n in names.indices) { val g = t.p[n] - (soft?.get(n) ?: if (n == name) 1 - blur + blur / names.size else blur / names.size); for (m in made[n]) err[m] += g }
        for (n in 0 until outs) {
            val g = err[n]; val r = o[n]; val gr = go[n]
            for (j in 0 until hidden) { if (t.h[j] != 0f) { dh[j] += g * r[j]; if (!words) { val x = g * t.h[j]; gr[j] += x * x; r[j] -= rate * x / sqrt(gr[j] + SMALL) } } }
            if (!words) { gc[n] += g * g; c[n] -= rate * g / sqrt(gc[n] + SMALL) }
        }
        val k = 1f / sqrt(max(1, s.sparse.size).toFloat())
        for (j in 0 until hidden) if (t.h[j] == 0f) dh[j] = 0f
        for (i in s.sparse) { val r = e[i]; val gr = ge[i] ?: FloatArray(hidden) { begin }.also { ge[i] = it }; for (j in 0 until hidden) if (dh[j] != 0f) { val x = dh[j] * k; gr[j] += x * x; r[j] -= rate * x / sqrt(gr[j] + SMALL) } }
        if (!words) for (j in 0 until hidden) { if (dh[j] == 0f) continue; val r = a[j]; val gr = ga[j]; for (d in 0 until dense) { val x = dh[j] * s.dense[d]; gr[d] += x * x; r[d] -= rate * x / sqrt(gr[d] + SMALL) }; gb[j] += dh[j] * dh[j]; b[j] -= rate * dh[j] / sqrt(gb[j] + SMALL) }
        return 1 - t.p[name]
    }
    /** The memory of how much moved: gone, so new lessons count as much as the first ones ([start] keeps them from shouting). */
    fun fresh(start: Float = 0f) { ge = arrayOfNulls(buckets); ga = Array(hidden) { FloatArray(dense) { start } }; gb = FloatArray(hidden) { start }; go = Array(outs) { FloatArray(hidden) { start } }; gc = FloatArray(outs) { start }; begin = start }

    /** Small enough to come along in the app: one byte per number. */
    fun write(out: OutputStream) = DataOutputStream(out.buffered()).run {
        writeInt(VERSION); writeInt(hidden); writeInt(buckets); writeInt(names.size); names.forEach { writeUTF(it) }
        for (m in listOf(e, a, arrayOf(b), o, arrayOf(c))) for (r in m) { val top = r.maxOf { kotlin.math.abs(it) }; writeFloat(top); if (top > 0) for (x in r) writeByte(Math.round(x / top * 127)) }
        flush()
    }
    fun copy(): Cortex = Cortex(names, sense, hidden, buckets).also { n -> n.reader = reader; n.views = views; listOf(e to n.e, a to n.a, o to n.o).forEach { (x, y) -> for (i in x.indices) x[i].copyInto(y[i]) }; b.copyInto(n.b); c.copyInto(n.c) }

    companion object {
        private const val VERSION = 2; private const val SMALL = 1e-6f
        /** How loud each half speaks, and how much the reader can hold against something at most: a lesson of yours has to be able to win from it. */
        var SAY = 0.6f; var FLOOR = -6f; var SURE = 0.97f
        private val FILLER = "the a an my is it to of and please can you could would i me in on off at for this that be do nova hey".split(' ').toSet() - setOf("on", "off")

        private val WIFI = Regex("wi[- ]fi"); private val NUMBER = Regex("\\d+(?:[.,:]\\d+)?"); private val BETWEEN = Regex("[^\\p{L}#']+")
        fun words(said: String): List<String> = said.lowercase().replace('\u2019', '\'').replace(WIFI, "wifi").replace(NUMBER, " # ").replace("%", " percent ").replace("'s ", " is ").replace("n't", " not")
            .split(BETWEEN).map { it.trim('\'') }.filter { it.isNotEmpty() && it != "nova" }.take(30)

        fun new(names: List<String>, sense: WordSense, hidden: Int = 64, seed: Long = 7, buckets: Int = 16384): Cortex = Cortex(names, sense, hidden, buckets).also { n ->
            val r = java.util.Random(seed); fun f(m: Array<FloatArray>, s: Double) { for (x in m) for (j in x.indices) x[j] = (r.nextGaussian() * s).toFloat() }
            f(n.e, 0.05); f(n.a, 0.1); f(n.o, 0.1)
        }
        fun read(inn: InputStream, sense: WordSense): Cortex = DataInputStream(inn.buffered()).run {
            require(readInt() == VERSION) { "another version" }; val h = readInt(); val bu = readInt(); val names = List(readInt()) { readUTF() }; val n = Cortex(names, sense, h, bu)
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
