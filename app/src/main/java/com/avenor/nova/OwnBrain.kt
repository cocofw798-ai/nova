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

    const val OTHER = Judge.OTHER
    private const val MOST = 400

    val version = mutableIntStateOf(0)
    /** [born]: how she came out of school, before anything she learned here. */
    private class Mind(val net: Cortex, val born: Cortex, val means: Map<String, Meaning>, val keep: List<Pair<String, String>>, had: Float? = null) {
        /** How much of what she keeps she has right. Counted once: it takes a second or two. */
        val known by lazy { had ?: known(net, keep) }
        val canon = means.mapValues { it.value.canon }
    }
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
    fun what(name: String) = mind?.means?.get(name)?.what

    /** Wakes it: the brain she was born with, plus every lesson since. Off the main thread. */
    fun wake(c: Context): Any? = load(c)
    internal fun reader(c: Context): Reader? = load(c)?.net?.reader
    private fun load(c: Context): Mind? = mind ?: synchronized(lock) { mind ?: runCatching {
        val a = c.assets; fun open(n: String) = a.open("brain/$n")
        val net = Cortex.read(open("own.bin"), WordSense.read(open("words.txt"), open("sense.bin"))); val reader = open("reader.bin").use { Reader.read(it) }; net.with(reader)
        val means = open("meanings.txt").bufferedReader().readLines().map { it.split('|') }.filter { it.size == 3 }.associate { it[0] to Meaning(it[0], it[1], it[2]) }
        val keep = open("keep.tsv").bufferedReader().readLines().map { it.split('\t') }.filter { it.size == 2 }.map { it[0] to it[1] }
        reader.prime(keep.map { it.second }, open("keep.bin").use { it.readBytes() })
        val born = net.copy(); net.practise(lessons(c).map { it.name to it.said }, keep, born)
        Mind(net, born, means, keep)
    }.onFailure { ActivityLog.log("warn", "Her own brain didn't wake up: ${it.message}") }.getOrNull()?.also { mind = it; Agent.onMain { version.intValue++ } } }

    /** What it means, when she's sure of it. Null: that's for her AIs. */
    fun reads(c: Context, said: String): Reading? {
        val m = load(c) ?: return null; val (n, p, cmd) = Judge.read(m.net, m.canon, said, apps(), Desk.around(c))
        // "Set time to take action to 1 minute": there is a setting called that. (In her exam she started a timer.)
        if (n == "timer" && !TIMED.containsMatchIn(said) && SETS.containsMatchIn(said.trim())) return null
        return Reading(n, cmd ?: return null, m.means[n]?.what ?: return null, p)
    }

    class Thinking(val name: String, val best: List<Pair<String, Float>>, val lights: FloatArray, val acts: Boolean, val other: Boolean)
    /** For her page: what goes on in there with this sentence. */
    fun think(said: String): Thinking? { val m = mind ?: return null; if (said.isBlank()) return null
        val around = Desk.known ?: Judge.AROUND; val g = DeskWords.mask(said, around).let { x -> m.net.guess(x).takeIf { x == said || Judge.desk(it[0].first) } } ?: m.net.guess(said); val w = m.means[g[0].first]
        return Thinking(g[0].first, g.map { (n, p) -> (m.means[n]?.what ?: "something for my AIs") to p }, m.net.lights(said), w != null && Judge.fits(said, g[0].first) && g[0].second >= Judge.need(g[0].first) && fill(w.canon, said, around) != null, w == null) }
    fun all(): List<Meaning> = mind?.means?.values?.toList().orEmpty()

    /** Short, one thing, nobody's words in quotes. */
    internal fun fits(said: String): Boolean = Judge.fits(said)

    private val SETS = Regex("(?i)^(?:(?:please|can you|could you|nova),? )*(?:set|change|put|make) (?!(?:it|this|that|me|a|an|one|for)\\b)[\\p{L} ]{4,50} to (?:\\d|\\p{L})"); private val TIMED = Regex("(?i)\\b(?:timer|count ?down|stopwatch|clock|alarm)\\b")
    private fun apps(): Collection<String> = AgentService.instance?.launchableApps()?.values ?: Judge.KNOWN
    internal fun fill(canon: String, said: String, around: DeskWords.Around = Judge.AROUND): String? = Judge.fill(canon, said, apps(), around)
    /** Something goes in its place: a number, an app or a time. */
    fun open(canon: String) = canon.any { it in "#@~&^*" } || " %" in canon

    fun didIt(c: Context, said: String, r: Reading) { last = said to r.name; prefs(c).edit().putInt("did", did(c) + 1).apply(); Agent.onMain { version.intValue++ } }

    // ---------- Exams ----------

    /** Reads the exam questions already, so the mark after a lesson doesn't keep you waiting. */
    fun warm(c: Context) { val m = load(c) ?: return; m.net.reader?.ahead(Marks.questions(c).map { it.second }) }

    /** She sits her exam, here and now. [each]: which question, and whether she had it right. Off the main thread. */
    fun exam(c: Context, each: (Int, Boolean) -> Unit = { _, _ -> }): Judge.Mark? {
        val m = load(c) ?: return null; val q = Marks.questions(c); if (q.isEmpty()) return null; m.net.reader?.ahead(q.map { it.second })
        return Judge.exam(m.net, m.means.mapValues { it.value.canon }, q, each).also { Marks.keep(c, it, lessons(c).size); Agent.onMain { version.intValue++ } }
    }
    /** What to ask you about in a lesson: what she's worst at, and what you haven't told her about yet. */
    fun ask(c: Context, n: Int = 5): List<Meaning> {
        val m = load(c) ?: return emptyList(); val by = Judge.exam(m.net, m.means.mapValues { it.value.canon }, Marks.questions(c)).by; val had = lessons(c).filter { it.from == "you" }.groupingBy { it.name }.eachCount()
        return m.means.values.filter { !open(it.canon) }.shuffled().sortedBy { (had[it.name] ?: 0) * 0.5f + (by[it.name]?.let { x -> x[1] / x[0].toFloat() } ?: 1f) }.take(n * 3).shuffled().take(n)
    }
    /** Your words for [want]. What she'd have made of it, before she learns it: "yes" (she'd have done it), "nearly" (right, not sure), or what she took it for. */
    fun answered(c: Context, want: Meaning, said: String): String {
        val m = load(c) ?: return ""; val (n, p) = m.net.guess(said)[0]; val ok = n == want.name
        Marks.noteYours(c, ok); return if (ok && p >= Judge.need(n)) "yes" else if (ok) "nearly" else m.means[n]?.what ?: "something for my AIs"
    }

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
        if (Judge.desk(m.net.guess(DeskWords.mask(said, Desk.around(c)))[0].first)) return // a look in your calendar or contacts says nothing about what was asked
        if (acts.size == 1 && (n == "open_app" && acts[0].first == "open_app" || n == "alarm" && acts[0].first == "set_alarm")) return // she had it right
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
                "battery saver", "power saving" -> onOff("saver"); "auto-rotate", "auto rotate", "auto-rotate screen" -> onOff("rotate"); "mobile data" -> onOff("data"); "location" -> onOff("gps"); "hotspot", "mobile hotspot", "wi-fi hotspot" -> onOff("hot"); else -> null }
            "media" -> mapOf("pause" to "pause", "play" to "play", "next" to "next", "previous" to "prev", "now_playing" to "song")[a.optString("action")]
            "press" -> mapOf("home" to "home", "back" to "back", "recents" to "recents", "notifications" to "notifs")[a.optString("key")]
            "start_focus" -> "focus_on"; "stop_focus" -> "focus_off"; "list_reminders" -> "reminders"; "set_timer" -> "timer"
            else -> null
        }
    }

    /** One more lesson. True when it went in. Off the main thread. */
    fun teach(c: Context, said: String, name: String, from: String): Boolean {
        val s0 = said.trim(); if (!Judge.fits(s0, name) || Vault.secret(s0)) return false
        val m = load(c) ?: return false; if (name != OTHER && name !in m.means) return false
        // With a number in it she has to know where it goes, otherwise it teaches her something she can't do.
        val around = Desk.around(c); if (name != OTHER && fill(m.means[name]!!.canon, s0, around) == null) return false
        // About somebody or an appointment: she learns it as "Sam" and "dentist", so it counts for everybody. (And no names end up in her lessons.)
        val s = DeskWords.mask(s0, around).let { x -> if (x != s0 && (Judge.desk(name) || Judge.desk(m.net.guess(x)[0].first))) x else s0 }
        synchronized(lock) {
            val old = lessons(c).filterNot { it.said.equals(s, true) }; val l = Lesson(s, name, from, System.currentTimeMillis())
            // She tries it on a copy first: what she knew has to stay as good as it was.
            val net = m.net.copy(); net.practise((old.takeLast(30) + l).map { it.name to it.said }, m.keep, m.born); val was = m.known; val now = known(net, m.keep)
            if (now < was - 0.03f) { ActivityLog.log("info", "Own brain: that lesson would make her forget other things (${pc(was)} → ${pc(now)}), so it didn't go in"); return false }
            lessonsFile(c).writeText((old + l).takeLast(MOST).joinToString("\n") { JSONObject().put("s", it.said).put("n", it.name).put("f", it.from).put("t", it.at).toString() })
            mind = Mind(net, m.born, m.means, m.keep, now)
        }
        exam(c) // every lesson gets its mark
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

    fun forget(c: Context, l: Lesson) { synchronized(lock) { lessonsFile(c).writeText(lessons(c).filter { it != l }.joinToString("\n") { JSONObject().put("s", it.said).put("n", it.name).put("f", it.from).put("t", it.at).toString() }); mind = null }; load(c); exam(c) }

    private fun pc(x: Float) = "${Math.round(x * 100)}%"
    private fun known(net: Cortex, keep: List<Pair<String, String>>) = keep.count { (n, s) -> net.guess(s)[0].first == n } / keep.size.coerceAtLeast(1).toFloat()
}
