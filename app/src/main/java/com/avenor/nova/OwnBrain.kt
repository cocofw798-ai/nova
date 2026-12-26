package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONObject
import java.io.File

/**
 * Nova's own brain, on the phone. The AIs she borrows forget every lesson and have a limit; this one is hers and grows.
 * It says what somebody means ("my eyes hurt" → darker screen), and when it's sure she does it at once, without asking an AI.
 * When it isn't, an AI does the job and she watches: what that turned out to mean is her next lesson. Everything it learns
 * stays on the phone, and it only ever starts things that can be undone: it never sends, buys, deletes or types.
 */
object OwnBrain {
    /** [canon]: the same thing in the words her hands know. */
    data class Meaning(val name: String, val canon: String, val what: String)
    data class Reading(val name: String, val canon: String, val what: String, val sure: Float)
    /** [from]: "ai" she saw what an AI made of it, "you" you told her, "no" it was not that. */
    data class Lesson(val said: String, val name: String, val from: String, val at: Long)

    const val OTHER = "other"
    /** How sure she has to be. Cutting herself off from the internet by mistake is worse than asking. */
    internal const val SURE = 0.86f
    private val COSTLY = setOf("wifi_off", "data_off", "plane_on", "data_on")
    private const val VERY_SURE = 0.95f
    private const val MOST = 400

    val version = mutableIntStateOf(0)
    private class Mind(val net: Cortex, val means: Map<String, Meaning>, val keep: List<Pair<String, String>>)
    @Volatile private var mind: Mind? = null
    @Volatile var last: Pair<String, String>? = null; private set // what she did herself just now: the sentence, and what she took it for
    private val lock = Any()

    private fun lessonsFile(c: Context) = File(c.filesDir, "own_lessons.json")
    private fun prefs(c: Context) = c.getSharedPreferences("own_brain", Context.MODE_PRIVATE)
    fun lessons(c: Context): List<Lesson> = runCatching { lessonsFile(c).readLines().mapNotNull { l -> runCatching { JSONObject(l).let { Lesson(it.getString("s"), it.getString("n"), it.getString("f"), it.getLong("t")) } }.getOrNull() } }.getOrDefault(emptyList())
    /** Jobs she did with her own brain, and how often you said it was wrong. */
    fun did(c: Context) = prefs(c).getInt("did", 0)
    fun wrongs(c: Context) = prefs(c).getInt("wrong", 0)
    val awake get() = mind != null
    val knows get() = mind?.means?.size ?: 0
    fun means(c: Context): Collection<Meaning> = wake(c)?.means?.values.orEmpty()
    fun what(name: String) = mind?.means?.get(name)?.what

    /** Wakes it: the brain she was born with, plus every lesson since. Off the main thread. */
    fun wake(c: Context): Any? = load(c)
    private fun load(c: Context): Mind? = mind ?: synchronized(lock) { mind ?: runCatching {
        val a = c.assets; fun open(n: String) = a.open("brain/$n")
        val net = Cortex.read(open("own.bin"), WordSense.read(open("words.txt"), open("sense.bin")))
        val means = open("meanings.txt").bufferedReader().readLines().map { it.split('|') }.filter { it.size == 3 }.associate { it[0] to Meaning(it[0], it[1], it[2]) }
        val keep = open("keep.tsv").bufferedReader().readLines().map { it.split('\t') }.filter { it.size == 2 }.map { it[0] to it[1] }
        study(net, lessons(c), keep)
        Mind(net, means, keep)
    }.onFailure { ActivityLog.log("warn", "Her own brain didn't wake up: ${it.message}") }.getOrNull()?.also { mind = it; Agent.onMain { version.intValue++ } } }

    /** What it means, when she's sure of it. Null: that's for her AIs. */
    fun reads(c: Context, said: String): Reading? {
        val m = load(c) ?: return null; if (!fits(said)) return null
        val (n, p) = m.net.guess(said)[0]; val w = m.means[n] ?: return null
        if (p < if (n in COSTLY) VERY_SURE else SURE) return null
        return Reading(n, fill(w.canon, said) ?: return null, w.what, p)
    }

    class Thinking(val name: String, val best: List<Pair<String, Float>>, val lights: FloatArray, val acts: Boolean, val other: Boolean)
    /** For her page: what goes on in there with this sentence. */
    fun think(said: String): Thinking? { val m = mind ?: return null; if (said.isBlank()) return null
        val g = m.net.guess(said); val w = m.means[g[0].first]
        return Thinking(g[0].first, g.map { (n, p) -> (m.means[n]?.what ?: "something for my AIs") to p }, m.net.lights(said), w != null && fits(said) && g[0].second >= (if (g[0].first in COSTLY) VERY_SURE else SURE) && fill(w.canon, said) != null, w == null) }
    fun all(): List<Meaning> = mind?.means?.values?.toList().orEmpty()

    /** Short, one thing, nobody's words in quotes. */
    internal fun fits(said: String): Boolean = said.length in 2..110 && '\n' !in said && '"' !in said && '“' !in said && Cortex.words(said).size in 1..16 &&
        !Regex("(?i)\\b(and then|remind me|text|message|tell (?!me)|send|call|when i|if|every|tomorrow|tonight at|until|except|for (?:instagram|tiktok|youtube|whatsapp))\\b").containsMatchIn(said)

    private val UNIT = Regex("(?i)\\b(\\d{1,3}) ?(s|secs?|seconds?|m|mins?|minutes?|h|hrs?|hours?)\\b")
    /** Puts the number from the sentence in its place. A number that has no place: she didn't get all of it, so null. */
    internal fun fill(canon: String, said: String): String? {
        val nr = Regex("\\d+").findAll(said).toList()
        if ('#' !in canon) return canon.takeIf { nr.isEmpty() }
        if (nr.size != 1) return null
        if ("timer" in canon) return UNIT.find(said.replace(Regex("(\\d) more (?=min|sec|hour)"), "$1 "))?.let { canon.replace("#", "${it.groupValues[1]} ${when (it.groupValues[2][0].lowercaseChar()) { 's' -> "seconds"; 'h' -> "hours"; else -> "minutes" }}") }
        return nr[0].value.toIntOrNull()?.takeIf { it in 0..100 }?.let { canon.replace("#", "$it") }
    }

    fun didIt(c: Context, said: String, r: Reading) { last = said to r.name; prefs(c).edit().putInt("did", did(c) + 1).apply(); Agent.onMain { version.intValue++ } }

    // ---------- Learning ----------

    /** Tools that only look or talk: they say nothing about what a sentence meant. */
    val QUIET = setOf("finish", "note", "calc", "wait", "look_at_screen", "ask_gemini", "confirm", "phone_info")
    /** After a job by one of her AIs: exactly one plain thing done, and it worked? Then that's what the sentence meant. */
    fun saw(c: Context, said: String, acts: List<Triple<String, JSONObject, String>>) {
        if (acts.isEmpty() || !fits(said)) return
        val name = if (acts.size == 1) acts[0].let { (t, a, r) -> named(t, a, r) } else null
        if (name != null) { teach(c, said, name, "ai"); return }
        // It was something else than she would have guessed: worth remembering too, but only when she was leaning towards it.
        val m = load(c) ?: return; val (n, p) = m.net.guess(said)[0]
        if (n != OTHER && p > 0.6f) teach(c, said, OTHER, "ai")
    }

    /** What an AI did, as one of her own meanings: that is what the sentence meant. */
    fun named(tool: String, a: JSONObject, r: String): String? {
        if (Regex("(?i)^(couldn'?t|not |skipped|unknown|failed|no |i (?:can|need))").containsMatchIn(r)) return null
        fun onOff(x: String) = x + if (a.optBoolean("on")) "_on" else "_off"
        return when (tool) {
            "flashlight" -> onOff("torch")
            "volume" -> if (a.optString("which").let { it.isNotEmpty() && it != "media" }) null else if (a.has("by")) (if (a.optInt("by") > 0) "vol_up" else "vol_down") else if (a.optInt("percent", -1) == 0) "mute" else null
            "ringer_mode" -> mapOf("silent" to "silent", "vibrate" to "vibrate", "normal" to "sound_on")[a.optString("mode")]
            "change_setting" -> if (!a.has("on")) null else when (a.optString("name").lowercase()) {
                "dark theme", "dark mode" -> onOff("dark"); "wi-fi", "wifi" -> onOff("wifi"); "bluetooth" -> onOff("bt"); "airplane mode", "flight mode" -> onOff("plane"); "do not disturb" -> onOff("dnd")
                "battery saver", "power saving" -> onOff("saver"); "auto-rotate", "auto rotate", "auto-rotate screen" -> onOff("rotate"); "mobile data" -> onOff("data"); "location" -> onOff("gps"); else -> null }
            "media" -> mapOf("pause" to "pause", "play" to "play", "next" to "next", "previous" to "prev", "now_playing" to "song")[a.optString("action")]
            "press" -> mapOf("home" to "home", "back" to "back", "recents" to "recents", "notifications" to "notifs")[a.optString("key")]
            "start_focus" -> "focus_on"; "stop_focus" -> "focus_off"; "list_reminders" -> "reminders"; "set_timer" -> "timer"
            else -> null
        }
    }

    /** One more lesson. True when it went in. Off the main thread. */
    fun teach(c: Context, said: String, name: String, from: String): Boolean {
        val s = said.trim(); if (!fits(s) || Vault.secret(s)) return false
        val m = load(c) ?: return false; if (name != OTHER && name !in m.means) return false
        // With a number in it she has to know where it goes, otherwise it teaches her something she can't do.
        if (name != OTHER && fill(m.means[name]!!.canon, s) == null) return false
        synchronized(lock) {
            val old = lessons(c).filterNot { it.said.equals(s, true) }; val l = Lesson(s, name, from, System.currentTimeMillis())
            // She tries it on a copy first: what she knew has to stay as good as it was.
            val net = m.net.copy(); study(net, old.takeLast(30) + l, m.keep); val was = known(m.net, m.keep); val now = known(net, m.keep)
            if (now < was - 0.02f) { ActivityLog.log("info", "Own brain: that lesson would make her forget other things (${pc(was)} → ${pc(now)}), so it didn't go in"); return false }
            lessonsFile(c).writeText((old + l).takeLast(MOST).joinToString("\n") { JSONObject().put("s", it.said).put("n", it.name).put("f", it.from).put("t", it.at).toString() })
            mind = Mind(net, m.means, m.keep)
        }
        ActivityLog.log("ai", "Own brain: learned that this means ${if (name == OTHER) "something for my AIs" else m.means[name]!!.what}")
        Agent.onMain { version.intValue++ }
        return true
    }
    /** "No, not that": what she took it for just now was wrong. */
    fun wrong(c: Context, said: String) {
        // Something she learned from that very sentence goes out again.
        lessons(c).firstOrNull { it.said.equals(said.trim(), true) && it.from == "ai" }?.let { forget(c, it) }
        val l = last?.takeIf { it.first == said } ?: return; last = null; prefs(c).edit().putInt("wrong", wrongs(c) + 1).apply(); ActivityLog.log("ai", "Own brain: “${l.first}” wasn't ${what(l.second)}"); teach(c, said, OTHER, "no")
    }

    fun forget(c: Context, l: Lesson) { synchronized(lock) { lessonsFile(c).writeText(lessons(c).filter { it != l }.joinToString("\n") { JSONObject().put("s", it.said).put("n", it.name).put("f", it.from).put("t", it.at).toString() }); mind = null }; load(c) }

    private fun pc(x: Float) = "${Math.round(x * 100)}%"
    private fun known(net: Cortex, keep: List<Pair<String, String>>) = keep.count { (n, s) -> net.guess(s)[0].first == n } / keep.size.coerceAtLeast(1).toFloat()
    /** New lessons, mixed with what she already knew so that doesn't fade. */
    internal fun study(net: Cortex, new: List<Lesson>, keep: List<Pair<String, String>>) {
        if (new.isEmpty()) return
        val r = java.util.Random(5); net.fresh(0.02f)
        val old = keep.mapNotNull { (n, s) -> net.names.indexOf(n).takeIf { it >= 0 }?.let { it to net.see(s) } }; val add = new.mapNotNull { l -> net.names.indexOf(l.name).takeIf { it >= 0 }?.let { it to net.see(l.said) } }
        repeat(8) { for ((n, s) in add.shuffled(r)) { net.learn(s, n, 0.02f); repeat(3) { val (k, x) = old[r.nextInt(old.size)]; net.learn(x, k, 0.02f) } } }
    }
}
