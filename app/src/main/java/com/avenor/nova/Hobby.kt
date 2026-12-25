package com.avenor.nova

import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.avenor.nova.ui.RoomArt
import com.avenor.nova.ui.Signs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Something of her own to be curious about. She picks it herself, and while the phone charges she reads a bit about it on
 * Wikipedia. What amazes her goes in her notebook with a drawing, and she comes over to show it. When she's had enough of
 * it she picks something else. Only the subject goes out; nothing about you is in it.
 */
object Hobby {
    /** [fact]: hers, in her own words, out of a real article. [quiz]: a question about it, for a little game. */
    data class Find(val about: String, val fact: String, val art: String, val time: Long, val quiz: Quiz? = null, val shown: Boolean = false)
    data class Quiz(val q: String, val right: String, val wrong: List<String>)
    data class Topic(val name: String, val why: String, val since: Long)

    val topic = mutableStateOf<Topic?>(null)
    val finds = mutableStateListOf<Find>()
    /** What she loved before. */
    val past = mutableStateListOf<String>()
    private var last = 0L
    private var from = 0
    @Volatile private var loaded = false
    @Volatile private var busy = false

    const val GAP = 5 * 3_600_000L
    /** She stays with something at least this many finds before she may want something else. */
    const val STAY = 5

    fun on(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("hobby", true)
    private fun file(c: Context) = File(c.filesDir, "nova_hobby.json")

    @Synchronized
    fun init(c: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val o = JSONObject(file(c).readText())
            o.optJSONObject("topic")?.let { topic.value = Topic(it.getString("n"), it.optString("w"), it.optLong("s")) }
            last = o.optLong("last"); from = o.optInt("from")
            o.optJSONArray("past")?.let { a -> for (i in 0 until a.length()) past.add(a.getString(i)) }
            o.optJSONArray("finds")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { f -> finds.add(Find(f.getString("a"), f.getString("f"), f.optString("d"), f.optLong("t"), quiz(f.optJSONObject("q")), f.optBoolean("s"))) } }
        }
        RoomArt.finds = finds.size
    }
    private fun save(c: Context) = runCatching {
        val o = JSONObject().put("last", last).put("from", from).put("past", JSONArray(past.toList()))
            .put("finds", JSONArray().apply { finds.toList().forEach { f -> put(JSONObject().put("a", f.about).put("f", f.fact).put("d", f.art).put("t", f.time).put("s", f.shown).apply { f.quiz?.let { put("q", JSONObject().put("q", it.q).put("right", it.right).put("wrong", JSONArray(it.wrong))) } }) } })
        topic.value?.let { o.put("topic", JSONObject().put("n", it.name).put("w", it.why).put("s", it.since)) }
        val tmp = File(c.filesDir, "nova_hobby.tmp"); tmp.writeText(o.toString()); tmp.renameTo(file(c))
        RoomArt.finds = finds.size
    }
    internal fun reset(c: Context) { file(c).delete(); topic.value = null; finds.clear(); past.clear(); last = 0L; from = 0; loaded = true; busy = false; RoomArt.finds = 0 }

    // ---------- When ----------

    internal fun goodMoment(charging: Boolean, busy: Boolean, sinceLast: Long, waiting: Int) = charging && !busy && sinceLast >= GAP && waiting < 2

    /** With every half-hourly check, and when you plug the phone in. */
    fun maybe(c: Context, now: Long = System.currentTimeMillis()) {
        Room.init(c); init(c)
        if (!on(c) || busy || Room.stage.intValue < 2 || Agent.testing || OwnTest.running.value || Agent.offline || Dreams.asleep.value) return
        if (!goodMoment(Stats.battery(c).charging, Agent.running.value, now - last, finds.count { !it.shown })) return
        if (testAnswer == null && Agent.configFrom(c).drivers.isEmpty()) return
        val lock = (c.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:hobby").apply { acquire(90_000L) }
        Agent.background { try { work(c, now) } catch (e: Exception) { ActivityLog.log("warn", "Her hobby: ${e.javaClass.simpleName}") } finally { runCatching { lock.release() } } }
    }

    // ---------- What she does ----------

    @Volatile internal var testAnswer: ((String) -> String?)? = null
    @Volatile internal var testArticle: ((String) -> Pair<String, String>?)? = null
    private fun ask(c: Context, q: String): JSONObject? {
        val t = testAnswer
        val raw = (if (t != null) t(q) else Agent.configFrom(c).takeIf { it.drivers.isNotEmpty() }?.let { runCatching { Agent.askText(it, q) }.getOrNull() }) ?: return null
        return runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
    }

    /** Things that have no place in her notebook, whatever she picks. */
    private val NOT = Regex("(?i)\\b(war|wars|weapons?|guns?|bombs?|murder|killers?|serial|suicide|genocide|holocaust|terror\\w*|sex\\w*|porn\\w*|nud\\w+|drugs?|cocaine|heroin|alcohol|gambling|casino|cancer|disease|disorder|diet|weight|politic\\w*|president|elections?|religio\\w*|torture|abuse|execution|nazi\\w*)\\b")
    internal fun fine(t: String) = t.length in 3..40 && !NOT.containsMatchIn(t) && t.none { it.isDigit() }

    /** One evening of reading. True when she found something. Blocking. */
    internal fun work(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        synchronized(this) { if (busy) return false; busy = true }
        try {
            init(c)
            last = now; save(c) // whatever comes of it, not again right away
            val t = topic.value ?: choose(c, now) ?: return false
            val (title, text) = runCatching { testArticle?.invoke(t.name) ?: if (testArticle == null) read(t.name) else null }.getOrElse { ActivityLog.log("warn", "Her hobby: couldn't read (${it.javaClass.simpleName})"); return false }
                ?: return false.also { if (finds.none { f -> f.about == t.name }) { topic.value = null; save(c) } } // nothing written about it: something else next time
            val part = part(text) ?: return false.also { drop(c, t) }
            val had = finds.filter { it.about == t.name }
            val j = ask(c, """
                ${Room.me(c)} ${Soul.forPrompt(c)}
                Your hobby is ${t.name}: you love it because "${t.why}". Tonight you're reading about it. This is from the encyclopedia page "$title":
                <<<$part>>>
                Pick the ONE thing in that text that makes you go "whoa". Only what the text really says: don't add anything you know yourself, and keep numbers exactly.
                ${if (had.isEmpty()) "" else "You already know: " + had.takeLast(8).joinToString(" / ") { it.fact } + " Pick something new."}
                - "found": true, or false when there's nothing nice in it (or only sad or cruel things)
                - "fact": what you tell your human, in your own voice, at most 28 words. Say what it's about, so it makes sense by itself
                - "quiz": a question about exactly this fact (at most 14 words) with the right answer and two wrong ones that sound possible (each at most 5 words): {"q":"...","right":"...","wrong":["...","..."]}
                - "picture": what you would draw with it, 2 to 6 words, one thing you can see ("an axolotl with pink gills")
                - "keep": ${if (had.size + 1 >= STAY) "do you still love this hobby (true), or are you ready to be curious about something else (false)?" else "true"}
                Answer with JSON only: {"found":true,"fact":"...","quiz":{...},"picture":"...","keep":true}
            """.trimIndent()) ?: return false
            val fact = Room.line(j, "fact", 220)
            val new = j.optBoolean("found", true) && fact.length > 15 && !NOT.containsMatchIn(fact) && truthful(fact, part) && had.none { it.fact.equals(fact, true) }
            val art = if (!new) "" else Signs.pack(j.optJSONObject("draw")).ifEmpty { Sketch.of(c, Room.line(j, "picture", 80).ifEmpty { t.name } + " (about: ${t.name})") }
            if (new) Agent.onMain {
                finds.add(Find(t.name, fact, art, now, quiz(j.optJSONObject("quiz"))?.takeIf { truthful(it.right, part) }))
                while (finds.size > 40) finds.removeAt(0)
                save(c); ActivityLog.log("ai", "Her hobby (${t.name}): found something")
                Agent.background { runCatching { Room.check(c) } } // the first one gets her a pin board
            } else ActivityLog.log("ai", "Her hobby (${t.name}): nothing for her notebook this time")
            if (had.size + 1 >= STAY && !j.optBoolean("keep", true)) drop(c, t)
            return new
        } finally { busy = false }
    }
    private fun quiz(j: JSONObject?): Quiz? {
        val w = j?.optJSONArray("wrong")?.let { a -> (0 until a.length()).map { a.optString(it).trim().trimEnd('.').take(34) } }.orEmpty().filter { it.isNotEmpty() }
        val r = Room.line(j, "right", 34).trimEnd('.'); val q = Room.line(j, "q", 130)
        return if (q.length < 8 || r.isEmpty() || w.size < 2 || (w.take(2) + r).map { it.lowercase() }.distinct().size < 3) null else Quiz(q, r, w.take(2))
    }
    /** Every number she mentions has to be in what she read: she may not make things up. */
    internal fun truthful(said: String, read: String): Boolean {
        fun n(s: String) = Regex("\\d+(?:[.,]\\d+)*").findAll(s).map { it.value.replace(",", "") }.toSet()
        val r = n(read); return n(said).all { it in r }
    }

    /** Her own choice: a thing in the world, not a person and nothing of yours. */
    private fun choose(c: Context, now: Long): Topic? {
        val j = ask(c, """
            ${Room.me(c)} ${Soul.forPrompt(c)}
            You may have a hobby: one thing in the world that you're curious about, just for yourself. While the phone charges you'll read about it, bit by bit.
            It must be something real with its own page in an encyclopedia: an animal, a plant, a place, something in the sky or the sea, a food, a craft, an old machine, an instrument. Something particular ("Octopus", "Lighthouse"), not a whole field ("Science").
            Not a person, brand, game, show, religion, politics, illness or anything violent.
            ${if (past.isEmpty()) "" else "You've already had: ${past.joinToString(", ")}. Now something quite different."}
            Follow your own taste. Answer with JSON only: {"topic":"the page title, 1 to 3 words","why":"why this, first person, your own voice, at most 18 words"}
        """.trimIndent()) ?: return null
        val name = Room.line(j, "topic", 40).trimEnd('.')
        if (!fine(name) || past.any { it.equals(name, true) }) return null
        val t = Topic(name, Room.line(j, "why").ifEmpty { "I just want to know everything about it." }, now)
        topic.value = t; from = 0; save(c)
        ActivityLog.log("ai", "Nova has a hobby: $name"); Soul.lived(c, "You picked a hobby for yourself: $name.")
        return t
    }
    private fun drop(c: Context, t: Topic) {
        past.add(t.name); while (past.size > 20) past.removeAt(0)
        topic.value = null; from = 0; save(c); Soul.lived(c, "You've had enough of ${t.name} and want to be curious about something else.")
    }

    // ---------- Where she reads ----------

    /** The next bit of the page she hasn't read. Null: she has read it all. */
    private fun part(text: String): String? {
        val body = text.substringBefore("\n== See also").substringBefore("\n== References").substringBefore("\n== Notes")
        if (from >= body.length - 300) return null
        val p = body.substring(from, minOf(body.length, from + 2600)).let { if (from + 2600 < body.length) it.substringBeforeLast('.') + "." else it }
        from += maxOf(p.length, 800)
        return p.trim()
    }
    /** Title and text of the page about [name]. Only that name goes out. */
    internal fun read(name: String): Pair<String, String>? {
        val u = "https://en.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&prop=extracts&explaintext=1&exlimit=1&generator=search&gsrlimit=1&gsrsearch=" + URLEncoder.encode(name, "UTF-8")
        val raw = (URL(u).openConnection() as HttpURLConnection).run {
            connectTimeout = 10_000; readTimeout = 15_000; setRequestProperty("User-Agent", "NovaAssistant/${BuildConfig.VERSION_NAME} (Android)")
            try { if (responseCode != 200) return null; inputStream.bufferedReader().readText() } finally { disconnect() }
        }
        val p = JSONObject(raw).optJSONObject("query")?.optJSONArray("pages")?.optJSONObject(0) ?: return null
        return (p.optString("title") to p.optString("extract")).takeIf { it.second.length > 600 && fine(it.first.take(40)) }
    }

    // ---------- Showing it ----------

    fun next(): Find? = finds.lastOrNull { !it.shown }
    private fun shown(c: Context, f: Find) { val i = finds.indexOfFirst { it.time == f.time }; if (i >= 0) { finds[i] = finds[i].copy(shown = true); save(c) } }
    /** She comes over with what she found, at most every three hours. */
    fun show(c: Context, now: Long = System.currentTimeMillis()) {
        init(c)
        val p = c.getSharedPreferences("nova_visits", Context.MODE_PRIVATE)
        if (!on(c) || Room.stage.intValue < 2 || Focus.isOn(c) || now - p.getLong("hobby_shown", 0L) < 3 * 3_600_000L) return
        val f = next() ?: return
        p.edit().putLong("hobby_shown", now).apply(); shown(c, f)
        Visits.come(c, visit(f, finds.count { it.about == f.about } == 1 && topic.value?.name == f.about))
    }
    internal fun visit(f: Find, first: Boolean) = Visits.Visit("hobby", Visits.Kind.Hobby, Signs.unpack(f.art) ?: Signs.of("book"), (if (first) "I've got a hobby now: ${f.about.lowercase()}! " else "") + f.fact, "Show me more", "Neat!",
        "📖 ${f.fact}", onNo = { listOf("I know, right?!", "There's more where that came from!", "It's in my notebook now.").random() }) { Room.guide.value = if (Room.things.any { it.id == "pinboard" }) "pinboard" else ""; Visits.open(it, Tab.Room); "" }

    fun forPrompt(c: Context): String {
        init(c); val t = topic.value ?: return ""
        return " Your own hobby is ${t.name} (\"${t.why}\"); you read about it on Wikipedia while the phone charges." + finds.lastOrNull { it.about == t.name }?.let { " The last thing you found: ${it.fact}" }.orEmpty() + " Only bring it up when it fits."
    }
}
