package com.avenor.nova

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * What her own brain scores. The exam is always the same: questions her teacher wrote, which are never in her lessons. So when the mark
 * goes up she really got better, and when a lesson hurts, you see that too. It all happens on the phone, no AI involved.
 */
object Marks {
    /** [lessons]: how many lessons she'd had by then. */
    data class Point(val lessons: Int, val mark: Float, val understood: Float, val alone: Float, val oops: Int, val at: Long = 0)
    /** Which exam: marks of another one don't belong on the same line. */
    private const val EXAM = 2
    private var sheet: List<Pair<String, String>>? = null
    private fun rows(c: Context, n: String) = runCatching { c.assets.open("brain/$n").bufferedReader().readLines().map { it.split('\t') } }.getOrDefault(emptyList())
    private fun plain(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), "").trim()
    /** The exam. If you happened to teach her one of its sentences, that one doesn't count any more. */
    fun questions(c: Context): List<Pair<String, String>> { val all = sheet ?: rows(c, "exam.tsv").filter { it.size == 2 }.map { it[0] to it[1] }.also { sheet = it }; val had = OwnBrain.lessons(c).map { plain(it.said) }.toSet(); return if (had.isEmpty()) all else all.filter { plain(it.second) !in had } }
    /** How it went at school, before she came to your phone: her mark after so many lessons. */
    private var past: List<Point>? = null
    fun school(c: Context): List<Point> = past ?: rows(c, "school.tsv").filter { it.size == 5 }.mapNotNull { r -> runCatching { Point(r[0].toInt(), r[1].toFloat(), r[2].toFloat(), r[3].toFloat(), r[4].toInt()) }.getOrNull() }.also { past = it }

    private fun file(c: Context) = File(c.filesDir, "own_marks.json")
    /** Her marks since she's with you, oldest first. */
    fun since(c: Context): List<Point> = runCatching { file(c).readLines().map { JSONObject(it) }.filter { it.optInt("e", 1) == EXAM }.map { Point(it.getInt("n"), it.getDouble("m").toFloat(), it.getDouble("u").toFloat(), it.getDouble("a").toFloat(), it.getInt("o"), it.getLong("t")) } }.getOrDefault(emptyList())
    @Synchronized fun keep(c: Context, m: Judge.Mark, lessons: Int) {
        val p = since(c); val now = Point(lessons, m.mark, 100f * m.right / m.asked, 100f * m.alone / maxOf(1, m.jobs), m.oops, System.currentTimeMillis())
        // Sitting it twice with the same brain is the same mark: that's no new point on the line.
        val l = (if (p.lastOrNull()?.lessons == lessons) p.dropLast(1) else p) + now
        file(c).writeText(l.takeLast(200).joinToString("\n") { JSONObject().put("n", it.lessons).put("m", it.mark.toDouble()).put("u", it.understood.toDouble()).put("a", it.alone.toDouble()).put("o", it.oops).put("t", it.at).put("e", EXAM).toString() })
    }

    // ---------- Your way of saying it ----------

    /** Every time she asked how you'd say something: did she get it the first time? Newest last. */
    fun yours(c: Context): String = c.getSharedPreferences("own_brain", Context.MODE_PRIVATE).getString("yours", "").orEmpty()
    fun noteYours(c: Context, ok: Boolean) = c.getSharedPreferences("own_brain", Context.MODE_PRIVATE).edit().putString("yours", (yours(c) + if (ok) "1" else "0").takeLast(200)).apply()
}
