package com.avenor.nova

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Thinking of the right thing at the right moment. With a big memory not everything can go along with every question, and "what should I cook?"
 * has no word in common with "allergic to peanuts". So she reads both with her own reader and picks what belongs together by meaning. On the phone, no AI.
 */
object Recall {
    /** Up to this many facts simply all come along. */
    const val FEW = 45
    private const val TOP = 38; private const val NEWEST = 5; private const val WORDS = 0.2f

    // ---------- Choosing (no phone needed) ----------

    /** Never left out: what can hurt you when it's forgotten, and where you live. */
    internal val MUST = Regex("(?i)\\b(allerg\\w*|intoleran\\w*|vegetarian|vegan|halal|kosher|diabet\\w*|pregnant|asthma\\w*|coeliac|celiac|epilep\\w*|(?:can't|cannot|can not|doesn't|don't|never) (?:eat|drink)s?|medic\\w*|wheelchair|deaf|blind)\\b|^(?:the user|they|i) (?:lives?|is living) in\\b")
    /** "The user's sister…" → "My sister…": the way you ask about it. */
    internal fun mine(s: String) = s.replace("The user's", "My").replace("the user's", "my").replace("The user is", "I am").replace("The user has", "I have").replace(Regex("The user (\\p{L}+?)s\\b"), "I $1").replace("The user", "I")

    private val SMALL = "the user a an my i me is are was and or to of in on at for that this it with what do you does did can could how when where who which should s am have has be by from will much many we our us their his her him they any some there here about up out as if not no so".split(' ').toSet()
    private fun words(s: String) = Cortex.words(s.replace("The user's", "").replace("The user", "")).filter { it !in SMALL }
    private fun one(v: FloatArray): FloatArray { var n = 0f; for (x in v) n += x * x; n = 1f / sqrt(n + 1e-9f); return FloatArray(v.size) { v[it] * n } }
    private fun dot(a: FloatArray, b: FloatArray): Float { var x = 0f; for (i in a.indices) x += a[i] * b[i]; return x }

    /** How well each fact goes with the question. [looks] and [ask]: how her reader sees them. */
    internal fun fit(facts: List<String>, looks: List<FloatArray>, question: String, ask: FloatArray, sense: WordSense): FloatArray {
        // What all facts share says nothing about which one it is.
        val mid = FloatArray(ask.size); for (v in looks) for (i in mid.indices) mid[i] += v[i] / looks.size
        val q = one(FloatArray(ask.size) { ask[it] - mid[it] }); val out = FloatArray(facts.size) { k -> dot(one(FloatArray(q.size) { looks[k][it] - mid[it] }), q) }
        fun vec(w: String): FloatArray? { val s = FloatArray(sense.dim); return if (sense.into(w, 1f, s, FloatArray(sense.dim))) one(s) else null }
        val said = facts.map { f -> words(f).map { it to vec(it) } }; val often = HashMap<String, Int>(); said.forEach { f -> f.map { it.first }.toSet().forEach { often[it] = (often[it] ?: 0) + 1 } }
        val asked = words(question).map { w -> Triple(w, vec(w), max(0f, ln(facts.size / (1f + (often[w] ?: 0))))) }; if (asked.isEmpty()) return out
        val same = FloatArray(facts.size) { k -> var x = 0f; for ((w, v, much) in asked) { var best = 0f; for ((y, u) in said[k]) { val c = if (y == w) 1f else if (u == null || v == null) 0f else dot(u, v); if (c > best) best = c }; x += much * best * best }; x }
        val top = same.max(); if (top > 0) for (k in out.indices) out[k] += WORDS * same[k] / top
        return out
    }
    /** Which ones go along, in the order they were in. */
    internal fun choose(facts: List<String>, fits: FloatArray): Set<Int> =
        (facts.indices.sortedByDescending { fits[it] }.take(TOP) + facts.indices.filter { MUST.containsMatchIn(facts[it]) }.takeLast(20) + facts.indices.toList().takeLast(NEWEST)).toSet()

    // ---------- On the phone ----------

    /** How a fact looks to her, a byte per number: reading six hundred again every morning would be a waste. */
    private class Look(val by: Float, val b: ByteArray) { fun back() = FloatArray(b.size) { b[it] * by } }
    private val looks = ConcurrentHashMap<Long, Look>(); private var sign = 0; private val lock = Any()
    private fun file(c: Context) = File(c.filesDir, "nova_recall.bin")
    private fun key(s: String) = (s.hashCode().toLong() shl 32) xor (s.reversed().hashCode().toLong() and 0xffffffffL)
    private fun look(rd: Reader, fact: String): Look { val v = rd.twice(mine(fact)); val top = max(1e-9f, v.maxOf { kotlin.math.abs(it) }); return Look(top / 127f, ByteArray(v.size) { Math.round(v[it] / top * 127).toByte() }) }

    /** Reads what's new and forgets how gone facts looked. Off the main thread. */
    fun warm(c: Context) = synchronized(lock) { runCatching {
        val rd = OwnBrain.reader(c) ?: return@runCatching; val now = rd.twice("nova").contentHashCode()
        if (sign != now) { looks.clear(); sign = now
            runCatching { if (file(c).exists()) DataInputStream(file(c).inputStream().buffered()).use { d -> if (d.readInt() == now) repeat(d.readInt()) { val k = d.readLong(); val by = d.readFloat(); looks[k] = Look(by, ByteArray(d.readInt()).also(d::readFully)) } } } }
        val facts = Memory.facts(c); var new = false
        for (f in facts) if (!looks.containsKey(key(f.text))) { looks[key(f.text)] = look(rd, f.text); new = true }
        val here = facts.map { key(it.text) }.toSet(); if (looks.keys.retainAll(here)) new = true
        if (new) { val t = File(c.filesDir, "nova_recall.tmp"); DataOutputStream(t.outputStream().buffered()).use { d -> d.writeInt(now); d.writeInt(looks.size); looks.forEach { (k, l) -> d.writeLong(k); d.writeFloat(l.by); d.writeInt(l.b.size); d.write(l.b) } }; t.renameTo(file(c)) }
    } }
    internal fun asleep() = synchronized(lock) { looks.clear(); sign = 0 }
    fun forget(c: Context) = synchronized(lock) { looks.clear(); file(c).delete() }

    /** The facts that belong to [task]. Null: her brain is still asleep. */
    fun pick(facts: List<Fact>, task: String): List<Fact>? {
        if (facts.size <= FEW || task.isBlank()) return facts
        return runCatching {
            val net = OwnBrain.net ?: return null; val rd = net.reader ?: return null; val late = System.nanoTime() + 250_000_000L
            val had = facts.map { f -> looks[key(f.text)] ?: if (System.nanoTime() < late) look(rd, f.text).also { looks[key(f.text)] = it } else null }
            val seen = facts.indices.filter { had[it] != null }; if (seen.size < facts.size / 2) return null
            val texts = seen.map { facts[it].text }; val go = choose(texts, fit(texts, seen.map { had[it]!!.back() }, task, rd.twice(task, Reader.LONG), net.sense)).map { seen[it] }.toSet()
            // Not read yet: then by the words, like before.
            val rest = Memory.relevant(facts.filterIndexed { i, _ -> had[i] == null }, task).toSet()
            facts.filterIndexed { i, f -> i in go || f in rest }
        }.getOrNull()
    }
}

/** Written next to it first, and only then in its place: a phone that dies halfway never leaves half a memory. */
internal fun File.keep(text: String) {
    val t = File("$path.new"); java.io.FileOutputStream(t).use { it.write(text.toByteArray()); runCatching { it.fd.sync() } }
    if (!t.renameTo(this)) writeText(text)
}
