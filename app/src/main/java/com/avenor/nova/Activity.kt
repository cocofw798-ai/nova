package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Everything Nova did, step by step: what was asked, which AI answered,
 * each action and its result, errors and the final reply.
 * Shown on the Activity page and copyable for debugging.
 */
object ActivityLog {
    /** kind: task, ai, act, result, warn, error, done */
    data class Entry(val time: Long, val kind: String, val text: String)

    private const val MAX = 400
    private const val CUT = 100
    val entries = mutableStateListOf<Entry>()
    private var ctx: Context? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private fun file(c: Context) = File(c.filesDir, "nova_activity.json")

    fun init(c: Context) {
        if (ctx != null) return
        ctx = c.applicationContext
        runCatching {
            val arr = JSONArray(file(c).readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                entries.add(Entry(o.getLong("t"), o.getString("k"), o.getString("x")))
            }
        }
    }

    fun log(kind: String, text: String) {
        val e = Entry(System.currentTimeMillis(), kind, text.take(600))
        main.post {
            entries.add(e)
            // A good bit at once: the pages that show her steps count the lines, and a full list always counts the same (seen on a real phone).
            if (entries.size > MAX) { entries.removeRange(0, CUT); Agent.taskLogStart.value = maxOf(0, Agent.taskLogStart.value - CUT) }
            if (kind == "done" || kind == "error") save()
        }
    }

    fun save() {
        val c = ctx ?: return
        val arr = JSONArray()
        entries.toList().forEach { arr.put(JSONObject().put("t", it.time).put("k", it.kind).put("x", it.text)) }
        runCatching { file(c).writeText(arr.toString()) }
    }

    fun clear() {
        entries.clear()
        save()
    }

    fun asText(): String {
        val fmt = SimpleDateFormat("dd-MM HH:mm:ss", Locale.US)
        return "Nova activity log (version ${BuildConfig.VERSION_NAME})\n" +
            entries.joinToString("\n") { "${fmt.format(Date(it.time))} [${it.kind}] ${it.text}" }
    }
}

/**
 * "Skills she learned": after Nova finishes a multi-step task, she keeps the steps
 * that worked. Next time a similar task comes up, she gets them as a head start.
 */
object Procedures {
    /** [part]: only the first bit of the way is sure, the rest depends on what she finds. [from]: the one this was made from. [taught]: you showed her. */
    data class Recipe(val task: String, val steps: List<String>, val time: Long, val uses: Int, val part: Boolean = false, val from: Recipe? = null, val taught: Boolean = false)
    /** Your own way, or a longer one that worked: that goes before what she thinks a sentence means. */
    fun ownWay(c: Context, task: String) = replayable(c, task)?.let { it.taught || it.steps.size > 2 } == true

    val version = mutableIntStateOf(0)
    private var list: MutableList<Recipe>? = null

    private fun file(c: Context) = File(c.filesDir, "nova_procedures.json")

    @Synchronized
    private fun load(c: Context): MutableList<Recipe> {
        list?.let { return it }
        val l = ArrayList<Recipe>()
        runCatching {
            val arr = JSONArray(file(c).readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val s = o.getJSONArray("s")
                l.add(Recipe(o.getString("t"), (0 until s.length()).map { s.getString(it) }, o.optLong("d"), o.optInt("u"), taught = o.optBoolean("y")))
            }
        }
        list = l
        return l
    }

    @Synchronized
    private fun save(c: Context) {
        val arr = JSONArray()
        load(c).forEach { arr.put(JSONObject().put("t", it.task).put("s", JSONArray(it.steps)).put("d", it.time).put("u", it.uses).put("y", it.taught)) }
        runCatching { file(c).writeText(arr.toString()) }
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }

    fun all(c: Context): List<Recipe> = synchronized(this) { load(c).toList() }

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()

    private fun similarity(a: String, b: String): Double {
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.intersect(y).size.toDouble() / minOf(x.size, y.size)
    }

    private fun jaccard(a: String, b: String): Double {
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.intersect(y).size.toDouble() / x.union(y).size
    }

    /** A learned recipe for (almost) exactly this task, safe to replay without the AI. */
    fun replayable(c: Context, task: String): Recipe? = if (Undo.ASK.matches(task)) null else taskKey(task).let { k -> if (k.isEmpty()) null else all(c).lastOrNull { taskKey(it.task) == k } ?: all(c).asReversed().firstNotNullOfOrNull { other(it, task) } }

    /** Did she type this in a search box, and did you ask for it? Then the same way works for other words. */
    internal fun lookedUp(text: String, field: String, task: String) = text.trim().length in 2..60 && '\n' !in text && Regex("(?i)search|zoek|look for|find").containsMatchIn(field) && taskKey(text).let { q -> q.isNotEmpty() && at(taskKey(task), q) >= 0 } && !Vault.secret(text)
    private fun at(all: List<String>, part: List<String>) = (0..all.size - part.size).firstOrNull { all.subList(it, it + part.size) == part } ?: -1
    private val LOOKS = setOf("search", "look", "find", "play", "zoek", "watch")
    /**
     * A way she knows, for other words: "search for red pandas in Instagram and open the first one" also teaches her the way for
     * "search for sea otters in Instagram and open the first one". Up to where the results differ; there she looks for herself.
     */
    internal fun other(r: Recipe, task: String): Recipe? {
        val q = r.steps.mapNotNull { s -> Regex("^(?:look up|search [^\"]+ for) \"(.+)\"$").find(s)?.groupValues?.get(1) }.distinct().singleOrNull() ?: return null
        val known = taskKey(r.task); val qk = taskKey(q); val i = at(known, qk).takeIf { it >= 0 && qk.isNotEmpty() } ?: return null
        val pre = known.take(i); val post = known.drop(i + qk.size); val k = taskKey(task)
        if (pre.none { it in LOOKS } || k.size <= pre.size + post.size || k.take(pre.size) != pre || k.takeLast(post.size) != post) return null
        val mid = k.subList(pre.size, k.size - post.size)
        if (mid.size > 8 || mid == qk || mid.any { it in setOf("and", "then", "en", "dan") } != qk.any { it in setOf("and", "then", "en", "dan") }) return null
        // The words as you wrote them, small ones in between too.
        val spots = Regex("[\\p{L}\\p{N}]+").findAll(task).filter { it.value.lowercase() !in FILLER }.toList()
        if (spots.size != k.size) return null
        val new = task.substring(spots[pre.size].range.first, spots[k.size - post.size - 1].range.last + 1)
        val steps = ArrayList<String>(); var searched = false; var part = false
        for (s in r.steps) {
            if (s.startsWith("look up \"") || Regex("^search [^\"]+ for \"").containsMatchIn(s)) { searched = true; steps += s.substringBefore('"') + "\"$new\""; continue }
            // What she tapped in the results belonged to the old words.
            if (searched && s.startsWith("tap \"")) { val l = s.substringAfter('"').substringBeforeLast('"'); if (l.equals(q, true)) { steps += "tap \"$new\""; continue }; if (!TABS.matches(l)) { part = true; break } }
            steps += s
        }
        return if (searched) Recipe(task, steps, r.time, r.uses, part, r) else null
    }
    private val TABS = Regex("(?i)^(top|videos?|users?|accounts?|reels|shorts|photos|images|audio|sounds|tags|places|shop|all|people|posts|playlists|channels|songs|artists|albums)$")
    private val FILLER = setOf("the", "a", "an", "my", "please", "pls", "hey", "hi", "nova", "can", "could", "you", "for", "me", "now", "app")
    /**
     * What a task really says, without the small talk. Every other word counts, numbers and on/off too:
     * "brightness to 30%" and "to 70%" used to look like the same task, so she could repeat the wrong one.
     */
    internal fun taskKey(task: String) = task.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in FILLER }

    // ---------- App tips: small lessons about how apps work ----------

    private var tips: MutableMap<String, MutableList<String>>? = null
    private fun tipsFile(c: Context) = File(c.filesDir, "nova_app_tips.json")

    @Synchronized
    private fun loadTips(c: Context): MutableMap<String, MutableList<String>> {
        tips?.let { return it }
        val m = LinkedHashMap<String, MutableList<String>>()
        runCatching {
            val j = JSONObject(tipsFile(c).readText())
            j.keys().forEach { k -> val a = j.getJSONArray(k); m[k] = (0 until a.length()).map { a.getString(it) }.toMutableList() }
        }
        tips = m
        return m
    }

    fun addTip(c: Context, app: String, tip: String) {
        val a = app.trim().lowercase(); val t = tip.trim()
        if (a.length < 2 || t.length < 8) return
        synchronized(this) {
            val l = loadTips(c).getOrPut(a) { ArrayList() }
            if (l.any { it.equals(t, true) }) return
            l.add(t.take(200))
            // Make room by dropping her own oldest tip; the user's rules ("The user said…") are kept longest.
            while (l.size > 8) l.removeAt(l.indexOfFirst { !it.startsWith("The user said") }.takeIf { it >= 0 } ?: 0)
            val j = JSONObject(); loadTips(c).forEach { (k, v) -> j.put(k, JSONArray(v)) }
            runCatching { tipsFile(c).writeText(j.toString()) }
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }

    fun allTips(c: Context): Map<String, List<String>> = synchronized(this) { loadTips(c).mapValues { it.value.toList() } }

    fun deleteTip(c: Context, app: String, tip: String) {
        synchronized(this) {
            loadTips(c)[app]?.remove(tip)
            if (loadTips(c)[app]?.isEmpty() == true) loadTips(c).remove(app)
            val j = JSONObject(); loadTips(c).forEach { (k, v) -> j.put(k, JSONArray(v)) }
            runCatching { tipsFile(c).writeText(j.toString()) }
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }

    /** Tips for apps mentioned in the text, as text for the AI. */
    fun tipsFor(c: Context, text: String, general: Boolean = true): String {
        val t = text.lowercase()
        // "general" rules (how the user wants things done anywhere) apply at the start of every task.
        val hits = allTips(c).filter { (app, _) -> (general && app == "general") || (app != "general" && t.contains(app)) }
        if (hits.isEmpty()) return ""
        return "Tips you learned about these apps:\n" +
            hits.entries.joinToString("\n") { (app, l) -> l.joinToString("\n") { "- $app: $it" } } + "\n\n"
    }

    /** A skill replayed fine: count it, so she trusts it enough to skip the AI next time. */
    fun used(c: Context, r: Recipe) {
        synchronized(this) {
            val l = load(c)
            val i = l.indexOfFirst { it.task == (r.from ?: r).task && it.time == r.time }
            if (i >= 0) l[i] = l[i].copy(uses = l[i].uses + 1)
        }
        save(c)
    }

    fun add(c: Context, task: String, steps: List<String>) {
        if (steps.isEmpty() || Undo.ASK.matches(task) || Smarts.sideSteps(task, steps)) return // "undo" means something else every time
        synchronized(this) {
            val l = load(c)
            val old = l.firstOrNull { taskKey(it.task) == taskKey(task) }
            if (old != null) l.remove(old)
            l.add(Recipe(task.take(200), steps.take(20), System.currentTimeMillis(), if (old != null && old.steps == steps.take(20)) old.uses + 1 else 0))
            while (l.size > 40) l.removeAt(0)
        }
        save(c)
    }

    /** A skill the user taught by showing: trusted straight away (replays with no AI). */
    fun addTaught(c: Context, task: String, steps: List<String>) {
        if (steps.isEmpty()) return
        Ways.fromSteps(c, steps, shown = true)
        synchronized(this) {
            val l = load(c)
            l.removeAll { taskKey(it.task) == taskKey(task) }
            l.add(Recipe(task.take(200), steps.take(25), System.currentTimeMillis(), 2, taught = true))
            while (l.size > 40) l.removeAt(0)
        }
        save(c)
    }

    /** Stop trusting learned steps for a task (after a 👎 or a correction): next time the AI thinks again. */
    fun forget(c: Context, task: String): Int {
        var n = 0
        synchronized(this) { val l = load(c); val before = l.size; l.removeAll { jaccard(it.task, task) >= 0.6 }; n = before - l.size }
        if (n > 0) save(c)
        return n
    }

    fun delete(c: Context, r: Recipe) {
        synchronized(this) { load(c).removeAll { it.task == r.task && it.time == r.time } }
        save(c)
    }

    /** Up to 3 past ways of doing tasks like this one, as text for the AI. */
    fun matching(c: Context, task: String): String {
        val best = all(c).map { it to similarity(it.task, task) }.filter { it.second >= 0.5 }
            .sortedByDescending { it.second }.take(3).map { it.first }
        if (best.isEmpty()) return ""
        return "How you did similar tasks before (follow these if they fit; the screen may have changed):\n" +
            best.joinToString("\n") { r -> "• \"${r.task}\": " + r.steps.joinToString(" → ") } + "\n\n"
    }
}
