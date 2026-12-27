package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONObject
import java.io.File

/**
 * Where [Pilot] lives in the app. While one of her AIs does a job she guesses along, silently: what would I press now? Then she sees what the AI
 * pressed. That gives her a score for every app, from real screens on this phone.
 * She only presses something herself in an app where she earned it. No screen, no goal and no word of it leaves the phone.
 */
object OwnEyes {
    @Volatile private var pilot: Pilot? = null
    private val lock = Any()
    val version = mutableIntStateOf(0)
    /** What a text is about, remembered: the same buttons come by all day. */
    private val known = object : LinkedHashMap<String, FloatArray>(2000, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, FloatArray>?) = size > 2500 }
    /** How sure she has to be to press something herself. */
    const val SURE = 0.9f

    private fun load(c: Context): Pilot? = pilot ?: synchronized(lock) { pilot ?: runCatching { c.assets.open("brain/pilot.bin").use { Pilot.read(it) }}
        .onFailure { ActivityLog.log("warn", "Her own eyes didn't open: ${it.message}") }.getOrNull()?.also { pilot = it } }
    private fun sense(c: Context, s: String, long: Boolean = false): FloatArray { val key = if (long) "$s\n" else s; synchronized(known) { known[key] }?.let { return it }
        val x = OwnBrain.reader(c)!!.twice(s, if (long) Reader.LONG else Reader.MOST); synchronized(known) { known[key] = x }; return x }

    /** One look at a screen: what was on it, and what she'd do. */
    class Look(val app: String, val items: List<Pilot.Item>, val move: Pilot.Move, val ms: Long) {
        /** In words, for the log and for you. */
        val says get() = move.other ?: "tap “${items[move.item].label.take(40)}”"
    }
    fun look(c: Context, goal: String, app: String, done: List<String>, raws: List<Pilot.Companion.Raw>, w: Int, h: Int): Look? {
        val t = System.currentTimeMillis(); if (OwnBrain.reader(c) == null) return null; val p = load(c) ?: return null; val items = Pilot.items(raws, w, h).ifEmpty { return null }
        return Look(app, items, p.look(goal.replace(Regex("\\s+"), " ").trim().take(300), app.substringAfterLast('.'), done, items) { s, long -> sense(c, s, long) }, System.currentTimeMillis() - t)
    }

    // ---------- Guessing along ----------

    /** One job by an AI, seen through her own eyes. */
    class Along(private val svc: AgentService, private val goal: String) {
        private val done = ArrayList<String>(); private var now: java.util.concurrent.Future<Look?>? = null
        class Guess(val look: Look, val right: Int); val guesses = ArrayList<Guess>()
        private val on = !Vault.secret(goal) && OwnBrain.awake
        /** The AI starts thinking: so does she. */
        fun start() { if (!on) return; val app = svc.currentPackage() ?: return; if (private(svc, app)) { now = null; return }
            val raws = svc.raws; val (w, h) = svc.realSize(); val d = done.toList(); now = HAND.submit<Look?> { runCatching { look(svc, goal, app, d, raws, w, h) }.getOrNull() } }
        /** What the AI does with it. Before it's done: the numbers on the screen still count. */
        fun saw(calls: List<Call>) { val call = calls.firstOrNull { it.name !in SKIP } ?: return; val f = now; now = null
            val look = f?.let { runCatching { it.get(1500, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull() }
            val id = call.args.optInt("id", -1); val r = if (look == null) null else right(call, look.items, svc.raws)
            if (look != null && r != null) { guesses.add(Guess(look, r)); if (look.move.pick == r) ActivityLog.log("info", "My own eyes would have done the same: ${look.says}") }
            words(call, if (id >= 0) runCatching { svc.label(id) }.getOrDefault("") else call.args.optString("text"))?.let { done.add(it) } }
        /** The AI says it's finished. */
        fun end() { saw(listOf(Call(null, "finish", JSONObject()))) }
        val steps get() = done.toList()
    }
    private val HAND = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "own-eyes").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 } }
    private val SKIP = setOf("note", "wait", "look_at_screen", "ask_gemini", "confirm", "calc", "look_up", "remember")
    private fun private(svc: AgentService, app: String) = app == svc.packageName || runCatching { Visits.private(svc, app) }.getOrDefault(true)

    /** Which of her choices an AI's step is, or null when it's something her eyes can't say (a shortcut, a spot on the screen). */
    internal fun right(call: Call, items: List<Pilot.Item>, raws: List<Pilot.Companion.Raw>): Int? { val a = call.args; val n = Pilot.OTHER.size
        fun of(id: Int): Int? { items.indexOfFirst { it.id == id }.let { if (it >= 0) return it + n }
            val x = raws.firstOrNull { it.id == id } ?: return null; val w = raws.maxOf { it.r }.toFloat(); val b = raws.maxOf { it.b }.toFloat()
            val cx = (x.l + x.r) / 2 / w; val cy = (x.t + x.b) / 2 / b; return items.indices.filter { items[it].tap && cx in items[it].l..items[it].r && cy in items[it].t..items[it].b }.minByOrNull { (items[it].r - items[it].l) * (items[it].b - items[it].t) }?.plus(n) }
        return when (call.name) {
            "click", "long_click" -> of(a.optInt("id", -1))
            "find_and_click" -> a.optString("text").trim().let { t -> if (t.isEmpty()) null else items.indices.filter { items[it].tap }.let { l -> l.firstOrNull { items[it].label.equals(t, true) } ?: l.firstOrNull { items[it].label.contains(t, true) } }?.plus(n) }
            "scroll" -> Pilot.OTHER.indexOf("scroll ${a.optString("direction", "down")}").takeIf { it >= 0 }
            "type_text" -> 4; "press" -> if (a.optString("key") == "back") 5 else null; "open_app" -> 6; "finish" -> 7
            else -> null
        } }
    /** What was done, in the words she learned it in. */
    internal fun words(call: Call, label: String): String? = when (call.name) { "click", "find_and_click" -> "tapped ${label.take(50).ifEmpty { "a button" }}"; "long_click" -> "held ${label.take(50).ifEmpty { "a button" }}"; "scroll" -> "scrolled ${call.args.optString("direction", "down")}"
        "type_text" -> "typed ${call.args.optString("text").take(50)}"; "press" -> if (call.args.optString("key") == "back") "went back" else if (call.args.optString("key") == "home") "went home" else null; "open_app" -> "opened ${call.args.optString("name")}"; "tap" -> "tapped something"; else -> null }

    // ---------- Her score, per app ----------

    /** [seen]: steps she guessed along with, [hit]: the same as the AI, [sure]/[sureHit]: of those she was sure about. */
    data class Score(val seen: Int, val hit: Int, val sure: Int, val sureHit: Int, val last: String = "") { val part get() = if (seen == 0) 0f else hit / seen.toFloat() }
    private fun file(c: Context) = File(c.filesDir, "own_eyes.json")
    private var scores: MutableMap<String, Score>? = null
    private fun all(c: Context): MutableMap<String, Score> = scores ?: synchronized(lock) { scores ?: LinkedHashMap<String, Score>().also { m -> runCatching { val j = JSONObject(file(c).readText()); j.keys().forEach { k -> j.getJSONObject(k).let { o -> m[k] = Score(o.optInt("n"), o.optInt("h"), o.optInt("s"), o.optInt("t"), o.optString("l")) } } }; scores = m } }
    fun scores(c: Context): Map<String, Score> = synchronized(lock) { all(c).toMap() }
    internal fun reset(c: Context, m: Map<String, Score> = emptyMap()) { synchronized(lock) { scores = LinkedHashMap(m) }; file(c).delete() }
    fun total(c: Context): Score = scores(c).values.fold(Score(0, 0, 0, 0)) { a, b -> Score(a.seen + b.seen, a.hit + b.hit, a.sure + b.sure, a.sureHit + b.sureHit) }
    /** The last twenty times she was sure in this app, right or not ("1"/"0"). */
    internal fun note(c: Context, l: List<Along.Guess>) { if (l.isEmpty()) return
        synchronized(lock) { val m = all(c); for (g in l) { val s = m[g.look.app] ?: Score(0, 0, 0, 0); val ok = g.look.move.pick == g.right; val sure = g.look.move.sure >= SURE
            m[g.look.app] = Score(s.seen + 1, s.hit + if (ok) 1 else 0, s.sure + if (sure) 1 else 0, s.sureHit + if (sure && ok) 1 else 0, if (sure) (s.last + if (ok) "1" else "0").takeLast(20) else s.last) }
            runCatching { file(c).writeText(JSONObject().also { j -> m.forEach { (k, s) -> j.put(k, JSONObject().put("n", s.seen).put("h", s.hit).put("s", s.sure).put("t", s.sureHit).put("l", s.last)) } }.toString()) } }
        Agent.onMain { version.intValue++ } }
    /** Earned: the last twelve times (or more) she was sure in this app, at most one was wrong. */
    fun earned(c: Context, app: String): Boolean = scores(c)[app]?.last?.let { it.length >= 12 && it.count { x -> x == '0' } <= if (it.length >= 20) 1 else 0 } == true

    /** What she'd press now, all by herself: only when she's sure, never anything that sends, buys, deletes or posts, never a password, never in a private app. */
    fun next(svc: AgentService, goal: String, done: List<String>): Look? { val app = svc.currentPackage() ?: return null; if (private(svc, app)) return null; val (w, h) = svc.realSize()
        val l = look(svc, goal, app, done, svc.raws, w, h) ?: return null; if (l.move.sure < SURE) return null
        if (l.move.item >= 0) { val i = l.items[l.move.item]; if (!i.tap || i.label.isBlank() || i.flags and (Pilot.SECRET or Pilot.INPUT or Pilot.OFF) != 0 || Ways.acts(i.label)) return null } else if (l.move.other !in setOf("scroll down", "scroll up", "back")) return null
        return l }

    /** In an app where she earned it: opens it and does the first steps herself, as long as she's sure. What she did, or null. Her AI looks at it after that. */
    suspend fun drive(svc: AgentService, goal: String): List<String>? {
        if (Vault.secret(goal) || !OwnBrain.awake) return null
        val app = svc.launchableApps().entries.filter { Vault.says(goal, it.value) && earned(svc, it.key) }.singleOrNull() ?: return null
        if (!svc.openApp(app.value).startsWith("Opened")) return null; svc.settledScreen(svc.lastOpenedPkg); svc.lastOpenedPkg = null
        val did = arrayListOf("open ${app.value}"); val done = arrayListOf("opened ${app.value}")
        for (k in 0 until 4) { val l = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { next(svc, goal, done) }.getOrNull() } ?: break; val item = l.items.getOrNull(l.move.item) ?: break
            if (svc.switchCalled(item.label) != null) break; Agent.setStatus(svc, "my own eyes: ${l.says}"); val before = svc.read()
            if (!svc.click(item.id).startsWith("Done")) break; ActivityLog.log("ai", "By my own eyes: ${l.says} (${Math.round(l.move.sure * 100)}% sure, ${l.ms} ms)")
            did.add("tap \"${item.label.substringBefore(", ").take(40)}\""); done.add("tapped ${item.label.take(50)}"); if (Ways.still(svc.settledScreen(before = before), before)) break }
        return did
    }
}
