package com.avenor.nova

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Jobs she learns from her AIs until she doesn't need them. When an AI does something new she keeps how: every step, how long it took, and what the
 * phone looked like when it was done. In the evening ([Evening]) she does it alone, and tries shorter ways than the AI's. The phone says whether it
 * worked, not she. Twice right, on two evenings, and the job is hers: from then on she does it herself, also without internet.
 */
object Apprentice {
    /** Page: getting somewhere. Switch: something on or off. Answer: finding something out. Text: writing a message (in a test: never sending it). Watch: she can't practise this one without really doing it. */
    enum class Kind { Page, Switch, Answer, Text, Watch }
    /** How a screen looks, without a word of what's on it: only numbers made from the words, to compare it with later. */
    data class Print(val app: String, val words: Set<Int>, val ids: Set<Int>, val top: Set<Int>)
    /**
     * [way]: her AI's steps, [mine]: the best she found herself. [aiMs]/[ms]: how long each takes. [state]: what it changed on the phone. [row]: beside which words
     * the answer stands, [seen]: the answer that time. [no]: ways she tried that didn't work. [on]: the day of her last pass.
     */
    data class Job(val id: Int, val task: String, val kind: Kind, val app: String, val ai: String, val aiMs: Long, val way: List<String>, val mine: List<String> = way, val ms: Long = 0, val end: Print? = null, val state: Map<String, String> = emptyMap(),
                   val row: String = "", val seen: String = "", val to: List<String> = emptyList(), val at: Long = System.currentTimeMillis(), val passes: Int = 0, val fails: Int = 0, val no: List<String> = emptyList(), val on: String = "", val tested: String = "", val alone: Int = 0, val why: String = "") {
        val hers get() = passes >= PASSES
        /** Quicker than her AI, measured on this phone. */
        val beats get() = ms in 1 until aiMs
    }
    const val PASSES = 2; private const val MOST = 200

    val version = mutableIntStateOf(0)
    private var list: List<Job>? = null
    private val lock = Any()
    private fun file(c: Context) = File(c.filesDir, "nova_jobs.json")
    fun day(t: Long = System.currentTimeMillis()): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(t - 4 * 3_600_000L)) // her day ends at four in the morning

    private fun ints(a: JSONArray?) = if (a == null) emptySet() else (0 until a.length()).map { a.getInt(it) }.toSet()
    private fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    fun all(c: Context): List<Job> = list ?: synchronized(lock) { list ?: runCatching { val a = JSONArray(file(c).readText()); (0 until a.length()).mapNotNull { i -> runCatching { a.getJSONObject(i).let { o ->
        Job(o.getInt("i"), o.getString("t"), Kind.valueOf(o.getString("k")), o.optString("a"), o.optString("ai"), o.optLong("am"), strings(o.optJSONArray("w")), strings(o.optJSONArray("m")), o.optLong("ms"),
            o.optJSONObject("e")?.let { e -> Print(e.optString("a"), ints(e.optJSONArray("w")), ints(e.optJSONArray("i")), ints(e.optJSONArray("t"))) }, o.optJSONObject("s")?.let { s -> s.keys().asSequence().associateWith { s.getString(it) } }.orEmpty(),
            o.optString("r"), o.optString("v"), strings(o.optJSONArray("to")), o.optLong("d"), o.optInt("p"), o.optInt("f"), strings(o.optJSONArray("n")), o.optString("on"), o.optString("td"), o.optInt("al"), o.optString("y")) } }.getOrNull() } }.getOrDefault(emptyList()).also { list = it } }
    private fun save(c: Context, l: List<Job>) = synchronized(lock) { list = l; runCatching { file(c).writeText(JSONArray().also { a -> l.forEach { j -> a.put(JSONObject().put("i", j.id).put("t", j.task).put("k", j.kind.name).put("a", j.app).put("ai", j.ai).put("am", j.aiMs).put("w", JSONArray(j.way)).put("m", JSONArray(j.mine)).put("ms", j.ms)
        .put("e", j.end?.let { e -> JSONObject().put("a", e.app).put("w", JSONArray(e.words)).put("i", JSONArray(e.ids)).put("t", JSONArray(e.top)) }).put("s", JSONObject(j.state)).put("r", j.row).put("v", j.seen).put("to", JSONArray(j.to)).put("d", j.at)
        .put("p", j.passes).put("f", j.fails).put("n", JSONArray(j.no)).put("on", j.on).put("td", j.tested).put("al", j.alone).put("y", j.why)) } }.toString()) }; Agent.onMain { version.intValue++ } }
    fun put(c: Context, j: Job) = synchronized(lock) { save(c, all(c).map { if (it.id == j.id) j else it }) }
    fun forget(c: Context, j: Job) = synchronized(lock) { save(c, all(c).filter { it.id != j.id }) }
    internal fun reset(c: Context, l: List<Job> = emptyList()) = save(c, l)
    fun hers(c: Context) = all(c).filter { it.hers }

    // ---------- What the phone looks like ----------

    private fun plain(s: String) = s.lowercase().filter { it.isLetter() || it == ' ' }.trim()
    fun print(svc: AgentService): Print { val r = svc.raws; val h = svc.realSize().second
        fun words(l: List<Pilot.Companion.Raw>) = l.flatMap { listOf(it.text, it.desc) }.map(::plain).filter { it.length in 2..60 }.map { it.hashCode() }.toSet()
        return Print(svc.currentPackage().orEmpty(), words(r).take(120).toSet(), r.filter { it.flags and Pilot.TAP != 0 }.map { it.name }.filter { it.isNotEmpty() }.map { it.hashCode() }.toSet(), words(r.filter { it.t < h * 0.16f || it.flags and Pilot.SELECTED != 0 })) }
    private fun part(a: Set<Int>, b: Set<Int>) = if (a.isEmpty() && b.isEmpty()) 1f else a.intersect(b).size / a.union(b).size.toFloat()
    /** The same page? What's in it may differ (other posts, another time), how it's built may not. */
    fun same(a: Print, b: Print): Boolean = a.app == b.app && (part(a.words, b.words) >= 0.6f || a.ids.size >= 3 && part(a.ids, b.ids) >= 0.7f && part(a.top, b.top) >= 0.5f)

    private val NOISE = Regex("(?i)(time|count|last|stamp|token|alarm|battery|boot|usage|sync|heartbeat|recent|history|session|version|_id$|uuid|seen|launch|adaptive|night_display_auto|brightness_float|a11y|accessibility|enabled_input|ringtone|_set$|multi_cb|assist|wallpaper|theme_customization|usap|screenshot|stats|log|:)")
    /** Every setting the phone wants to tell: what a job changed shows here. */
    fun state(c: Context): Map<String, String> { val m = HashMap<String, String>()
        // Now and then the phone gives up halfway a list: then once more.
        for ((k, u) in listOf("s" to Settings.System.CONTENT_URI, "e" to Settings.Secure.CONTENT_URI, "g" to Settings.Global.CONTENT_URI)) for (go in 0..2) if (runCatching { c.contentResolver.query(u, arrayOf("name", "value"), null, null, null)?.use { q -> while (q.moveToNext()) { val n = q.getString(0) ?: continue; val v = q.getString(1) ?: ""; if (v.length <= 24 && !NOISE.containsMatchIn(n)) m["$k.$n"] = v }; true } ?: false }.onFailure { ActivityLog.log("warn", "Settings list $k: $it") }.getOrDefault(false)) break
        val am = c.getSystemService(AudioManager::class.java); m["volume"] = "${am.getStreamVolume(AudioManager.STREAM_MUSIC)}"; m["dark"] = "${c.applicationContext.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK}"
        if (m["s.screen_brightness_mode"] == "1") m.remove("s.screen_brightness")
        return m }
    /** What's different. One or two settings nobody ever touched may be new; a whole lot of new ones only means that the first list wasn't complete. */
    fun changed(a: Map<String, String>, b: Map<String, String>): Map<String, String> { val new = b.keys - a.keys; return b.filter { (k, v) -> if (k in new) new.size <= 3 && v.isNotEmpty() else a[k] != v } }

    private val YOURS = Regex("(?i)(dark|night|display|colou?r|inversion|daltonizer|contrast|zoom|magnif|font|animat|scale|wifi|bluetooth|airplane|mobile_data|low_power|power_sav|saver|zen|lock|navigation|gesture|aod|always_on|doze|touch|haptic|vibrat|sound|volume|caption|mono|location_mode|auto_time|hotspot|tether|nfc|rotation|edge|refresh|bubble|badg|timeout|24)")
    /** Of what's different, what you'd notice. Android writes all kinds of notes to itself in the same lists. */
    fun matters(change: Map<String, String>) = change.filterKeys { it.startsWith("s.") || !it.contains('.') || YOURS.containsMatchIn(it) }

    // ---------- Watching ----------

    private val NAMELESS = Regex("(?i)^(#.*|\\w*(button|image|imageview|imagebutton|layout|view|viewgroup|view)|text|textview|switch|)$")
    private val HANDS_OFF = Regex("(?i)\\b(wi-?fi|bluetooth|mobile data|airplane|flight|location|hotspot|power saving|battery saver|do not disturb|lock|notification|permission)")
    private fun quoted(s: String) = s.substringAfter('"', "").substringBeforeLast('"', "")
    /** Steps that only bring her somewhere. */
    private fun goes(s: String) = s.startsWith("open ") || s.startsWith("scroll ") || s == "press back" || s == "press home" || s.startsWith("look up \"") || s.startsWith("search ") || s.startsWith("tap \"") && quoted(s).let { !Ways.acts(it) && !NAMELESS.matches(it) }
    private fun flips(s: String) = (s.startsWith("switch \"") || s.startsWith("find setting \"")) && quoted(s).let { !Finder.CAREFUL.containsMatchIn(it) && !HANDS_OFF.containsMatchIn(it) && !NAMELESS.matches(it) }
    internal fun kind(task: String, steps: List<String>, change: Map<String, String>, row: String, text: Boolean): Pair<Kind, String> = when {
        text && steps.isEmpty() -> Kind.Text to ""
        text -> Kind.Watch to "there's more to it than the message"
        steps.isEmpty() -> Kind.Watch to "I couldn't see how it was done"
        steps.size > 15 -> Kind.Watch to "it's very long"
        steps.any(::flips) && steps.all { goes(it) || flips(it) } -> Kind.Switch to ""
        !steps.all(::goes) -> Kind.Watch to "I'd have to really do it to practise it"
        matters(change).isNotEmpty() -> Kind.Watch to "it changes something I can't put back by myself"
        row.isNotEmpty() -> Kind.Answer to ""
        Smarts.wantsAnswer(task) -> Kind.Watch to "the answer needs thinking, and that's what my AIs are for"
        else -> Kind.Page to ""
    }

    /** Beside which words does the answer stand? "Android version" → "16". Only something short that's really on the screen and that you didn't say yourself. */
    internal fun found(task: String, answer: String, raws: List<Pilot.Companion.Raw>): Pair<String, String>? {
        fun flat(s: String) = s.lowercase().replace(Regex("[*_“”\"]"), "").replace(Regex("\\s+"), " ").trim()
        val a = " " + flat(answer) + " "; val t = task.lowercase()
        val texts = raws.filter { it.text.isNotBlank() && it.text.length <= 90 }
        for (v in texts.sortedByDescending { x -> x.text.count(Char::isDigit) }) { val w = flat(v.text); if (w.length < 2 && !w.all(Char::isDigit) || w in t || !Regex("(?<![\\p{L}\\d.,])" + Regex.escape(w) + "(?![\\p{L}\\d])").containsMatchIn(a)) continue
            val k = beside(texts, v) ?: continue; if (k.text.any(Char::isDigit) || k.text.length < 3) continue
            // Said about something you asked for: one word of the row's name has to be in the question.
            if (Vault.clean(k.text).lowercase().split(Regex("[^\\p{L}]+")).none { it.length > 3 && it.take(5) in t }) continue
            return k.text.trim() to v.text.trim() }
        return null
    }
    /** The name that belongs to a value: right above it, or left of it on the same line. */
    private fun beside(l: List<Pilot.Companion.Raw>, v: Pilot.Companion.Raw): Pilot.Companion.Raw? { val h = v.b - v.t
        return l.filter { it !== v && it.text != v.text }.filter { k -> k.b <= v.t + h / 3 && v.t - k.b < h * 1.2f && kotlin.math.abs(k.l - v.l) < h * 2 || kotlin.math.abs((k.t + k.b) - (v.t + v.b)) < h && k.r <= v.l + h / 3 }.minByOrNull { k -> maxOf(0, v.t - k.b) + maxOf(0, v.l - k.r) } }
    /** The value beside [row] now. */
    internal fun value(raws: List<Pilot.Companion.Raw>, row: String): String? { val l = raws.filter { it.text.isNotBlank() }; val k = l.firstOrNull { it.text.trim().equals(row, true) } ?: return null
        return l.filter { it !== k && it.text != k.text && it.text.length <= 90 }.filter { v -> beside(l, v) === k }.minByOrNull { it.t - k.b }?.text?.trim() }

    /** What she needs to see before an AI starts. */
    class Watching(val before: Map<String, String>, val t0: Long = System.currentTimeMillis()) { @Volatile var text: List<String> = emptyList(); /** It looked something up or thought about it: other words every time. */ @Volatile var thought = false }
    fun start(c: Context) = Watching(runCatching { state(c) }.getOrDefault(emptyMap()))

    /** An AI did a job and it worked: this is how. */
    fun saw(svc: AgentService, w: Watching, task: String, steps: List<String>, answer: String, ai: String) {
        val ms = System.currentTimeMillis() - w.t0; svc.readScreen(); val raws = svc.raws; val end = print(svc)
        if (Vault.secret(task) || task.length > 200 || steps.any(Vault::secret) || w.text.any(Vault::secret) || Undo.ASK.matches(task)) return
        if (end.app.isNotEmpty() && Explore.off(svc.launchableApps()[end.app].orEmpty(), end.app)) return
        if (w.text.isNotEmpty() && w.thought) return
        // "What does this one cost" is about another thing tomorrow.
        if (if (w.text.isNotEmpty()) Talk.leansOn(task) else Talk.leans(task)) return
        // What her hands can do anyway isn't something to learn.
        if (w.text.isEmpty() && (Smarts.handParts(task) != null || steps.size == 1 && steps[0].startsWith("open ") && !steps[0].startsWith("open settings"))) return
        Agent.background { runCatching { Thread.sleep(600); val change = changed(w.before, state(svc)); val f = if (Smarts.wantsAnswer(task)) found(task, answer, raws) else null; val (k, why) = kind(task, steps, change, f?.first.orEmpty(), w.text.isNotEmpty())
            val app = svc.launchableApps()[end.app] ?: end.app.substringAfterLast('.')
            synchronized(lock) { val key = Procedures.taskKey(task); val old = all(svc).firstOrNull { Procedures.taskKey(it.task) == key }
                if (old?.hers == true && old.kind != Kind.Watch) return@runCatching
                val j = Job(old?.id ?: ((all(svc).maxOfOrNull { it.id } ?: 0) + 1), task, k, app, ai, ms, steps, end = end, state = change, row = f?.first.orEmpty(), seen = f?.second.orEmpty(), to = w.text, fails = old?.fails ?: 0, passes = if (old != null && old.way == steps) old.passes else 0, on = old?.on.orEmpty(), tested = old?.tested.orEmpty(), why = why)
                    .let { j -> if (old != null && old.way == steps) j.copy(mine = old.mine, ms = old.ms, no = old.no, aiMs = minOf(ms, old.aiMs)) else j } // the same way again: what she found out herself stays
                save(svc, (all(svc).filter { it.id != j.id } + j).let { l -> if (l.size <= MOST) l else l - l.filter { !it.hers }.ifEmpty { l }.take(l.size - MOST).toSet() }) }
            ActivityLog.log("ai", "Apprentice: watched ${ai.ifEmpty { "my AI" }} do this in ${steps.size} steps and ${ms / 1000}s" + if (k == Kind.Watch) " (can't practise it: $why)" else "") }.onFailure { ActivityLog.log("warn", "Apprentice: $it") } }
    }

    /** Everything of hers during a job by an AI: her own eyes guessing along, and the notes for later. */
    class Beside(private val svc: AgentService, private val task: String) {
        private val along = OwnEyes.Along(svc, task); private val watching = start(svc)
        fun thinks() = along.start()
        fun acts(calls: List<Call>) { along.saw(calls); if (calls.any { it.name in LOOKS }) watching.thought = true }
        fun worked(answer: String, steps: List<String>, ai: String) { along.end(); watching.text = text; text = emptyList(); OwnEyes.note(svc, along.guesses); saw(svc, watching, task, steps, answer, ai.substringBefore(" (")) }
    }
    private val LOOKS = setOf("look_up", "ask_gemini", "look_at_screen", "look_at_photo", "use_camera", "calc", "note")
    /** Who, where and what: the message an AI worded in this job. */
    @Volatile internal var text: List<String> = emptyList()
    suspend fun beside(svc: AgentService, task: String): Beside? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { text = emptyList(); runCatching { Beside(svc, task) }.getOrNull() }

    // ---------- Doing it herself ----------

    /** [already]: which steps were switches that stood that way before she came. */
    class Walked(val did: List<String>, val ms: Long, val missed: String, val eyes: Int, val already: Set<Int> = emptySet())
    private fun shows(svc: AgentService, label: String): Boolean = label.lowercase().let { w -> svc.raws.any { r -> r.text.contains(w, true) || r.desc.contains(w, true) || r.row.equals(w, true) } }

    /**
     * The steps, one after the other, without an AI. She doesn't wait for a page to be finished, only for the button she needs: that's where she wins time.
     * Is a button gone (an update, another page), then her own eyes look for the next step, a few times at most. [test]: nothing that does something in your name.
     */
    suspend fun walk(svc: AgentService, task: String, steps: List<String>, test: Boolean): Walked {
        val t0 = System.currentTimeMillis(); val did = ArrayList<String>(); val told = ArrayList<String>(); val already = HashSet<Int>(); var eyes = 0; var before = ""
        fun out(why: String) = Walked(did, System.currentTimeMillis() - t0, why, eyes, already)
        for ((i, s) in steps.withIndex()) {
            val l = quoted(s); Agent.setStatus(svc, "by myself: $s")
            if (test && !goes(s) && !flips(s)) return out("“$s” isn't something for a test")
            if (s.startsWith("tap \"")) {
                if (Smarts.RISKY_TAP.containsMatchIn(l)) return out("“$l” is something to be careful with")
                val from = System.currentTimeMillis()
                var there = svc.waitFor(if (i == 0) 1500 else 5000) { now -> shows(svc, l) && (now != before || System.currentTimeMillis() - from > 1200) } != null
                var down = 0
                while (!there && down < 5 && svc.further()) { down++; svc.readScreen(); there = shows(svc, l) }
                while (!there && eyes < 3) { val look = OwnEyes.next(svc, task, told) ?: break; eyes++
                    ActivityLog.log("ai", "“$l” isn't here, so my own eyes say: ${look.says} (${Math.round(look.move.sure * 100)}% sure)"); before = svc.read()
                    if (look.move.item >= 0) svc.click(look.items[look.move.item].id) else if (look.move.other == "back") svc.press("back") else svc.scroll(null, look.move.other!!.removePrefix("scroll "))
                    told.add(if (look.move.item >= 0) "tapped ${look.items[look.move.item].label.take(50)}" else if (look.move.other == "back") "went back" else look.move.other!!.replace("scroll", "scrolled")); svc.settledScreen(before = before); there = shows(svc, l) }
                if (!there) return out("I couldn't find “$l”")
                if (svc.switchCalled(l) != null) return out("“$l” is a switch here")
                before = svc.read(); var r = svc.findAndClick(l, searchList = false)
                // In the list, but just below the edge, or still sliding in: then she looks for it properly.
                if (!r.startsWith("Done")) { svc.settledScreen(maxMs = 1200); r = svc.findAndClick(l) }
                if (!r.startsWith("Done")) { ActivityLog.log("warn", "By myself: “$l”: ${r.take(120)}"); return out("“$l” didn't react") }
                told.add("tapped $l")
            } else {
                before = svc.read()
                // Settings always from its front page, not where somebody left it: the way starts there.
                val r = (if (s.startsWith("open ") && !s.startsWith("open settings page ")) svc.openApp(s.removePrefix("open "), front = true) else Agent.step(svc, s)) ?: return out("“$s” didn't work")
                if (flips(s) && !r.startsWith("Turned") && r.contains(" already ")) already.add(i)
                if (Regex("(?i)^(couldn'?t|can'?t|no |nothing|not )").containsMatchIn(r)) return out(r.take(80))
                told.add(if (s.startsWith("open ")) "opened ${s.removePrefix("open ")}" else if (s.startsWith("scroll")) s.replaceFirst("scroll", "scrolled") else if (s == "press back") "went back" else if (l.isNotEmpty()) "typed $l" else s)
                val opened = svc.lastOpenedPkg ?: Skills.lastShortcutPkg; svc.lastOpenedPkg = null; Skills.lastShortcutPkg = null
                // Is the next thing a button? Then she waits for that button, not for the whole page.
                if (steps.getOrNull(i + 1)?.startsWith("tap \"") != true) svc.settledScreen(opened, before = if (flips(s)) null else before) else if (opened != null) svc.waitFor(4000) { svc.currentPackage() == opened }
            }
            did.add(s)
        }
        return out("")
    }
    /** The same way for the other side of a switch. */
    internal fun flip(steps: List<String>) = steps.map { s -> if (!flips(s)) s else if (s.endsWith(" on")) s.dropLast(3) + " off" else s.dropLast(4) + " on" }

    /** Is it done? The phone says so. Null: yes. Otherwise what's wrong. For an answer, [say] gets it. */
    suspend fun proof(svc: AgentService, j: Job, now: Map<String, String>? = null, say: (String) -> Unit = {}): String? = when (j.kind) {
        Kind.Page -> if (svc.waitFor(5000) { arrived(svc, j) } != null) null else "I ended up on another page"
        Kind.Answer -> if (svc.waitFor(5000) { value(svc.raws, j.row) != null } == null) "I couldn't find “${j.row}”" else value(svc.raws, j.row)!!.let { v -> say(v); if (v.isNotBlank() && shape(v) == shape(j.seen)) null else "“$v” doesn't look like an answer" }
        // The setting itself, if the phone tells; otherwise the switch she saw change (that's in the steps already).
        Kind.Switch -> if (now == null || j.state.isEmpty() || j.state.any { (k, v) -> now[k] == v }) null else "the phone says nothing changed"
        else -> null
    }
    /** "57%" and "8%" look alike, "Android version" and "16" don't. */
    private fun shape(s: String) = s.replace(Regex("\\d+(?:[.,:]\\d+)*"), "#").lowercase().replace(Regex("\\p{L}+"), "a")
    private fun arrived(svc: AgentService, j: Job): Boolean { val e = j.end ?: return false; val now = print(svc); if (same(e, now)) return true
        // Looked something up: other results every time, but in the same app, with your words on the screen.
        val q = j.mine.lastOrNull { it.startsWith("look up \"") || Regex("^search [^\"]+ for \"").containsMatchIn(it) }?.let(::quoted) ?: return false
        return now.app == e.app && shows(svc, q) && part(e.ids, now.ids) >= 0.5f }

    // ---------- Is this one of hers? ----------

    private val ON = Regex("(?i)\\b(on|off|enable|disable)\\b")
    /** A job of hers that's the same as [task], the other way round (on/off), or with other words to look for. */
    fun find(c: Context, task: String): Job? {
        if (Undo.ASK.matches(task)) return null; val k = Procedures.taskKey(task); if (k.isEmpty()) return null; val l = hers(c).filter { it.kind != Kind.Watch && !(if (it.kind == Kind.Text) Talk.leansOn(task) else Talk.leans(task)) }.asReversed()
        l.firstOrNull { Procedures.taskKey(it.task) == k }?.let { return it }
        // She learned "on", so she knows "off".
        val turned = Procedures.taskKey(ON.replace(task) { m -> mapOf("on" to "off", "off" to "on", "enable" to "disable", "disable" to "enable").getValue(m.value.lowercase()) })
        if (turned != k) l.firstOrNull { it.kind == Kind.Switch && Procedures.taskKey(it.task) == turned }?.let { j -> return j.copy(task = task, way = flip(j.way), mine = flip(j.mine), state = emptyMap()) }
        l.firstNotNullOfOrNull { j -> if (j.kind != Kind.Page) null else Procedures.other(Procedures.Recipe(j.task, j.mine, j.at, 2), task)?.takeIf { !it.part }?.let { r -> j.copy(task = task, way = r.steps, mine = r.steps) } }?.let { return it }
        return l.firstOrNull { it.kind != Kind.Text && Kin.same(it.task, task) }
    }

    /** She does it, for real. What she says when it worked; null: an AI has to help after all. */
    suspend fun doIt(svc: AgentService, j: Job): String? {
        ActivityLog.log("ai", "This one is mine: ${j.task.take(80)} (learned from ${j.ai.ifEmpty { "my AI" }}, ${j.mine.size} steps)")
        if (j.kind == Kind.Text) return when (val r = Messenger.send(svc, Messenger.Msg(j.to[0], j.to[1].ifEmpty { null }, j.to[2]), j.task, words = false)) { is Messenger.Out.Sent -> { count(svc, j); Undo.remember(emptyList(), listOf(Undo.MESSAGE)); r.said }; is Messenger.Out.Say -> r.said; else -> null }
        val w = walk(svc, j.task, j.mine, false); var said = ""
        val wrong = w.missed.ifEmpty { proof(svc, j, if (j.kind == Kind.Switch) state(svc) else null) { said = it }.orEmpty() }
        if (wrong.isNotEmpty()) { ActivityLog.log("warn", "By myself it didn't work: $wrong"); all(svc).firstOrNull { it.id == j.id }?.let { o -> if (o.fails >= 1) { put(svc, o.copy(passes = 0, fails = 0)); ActivityLog.log("ai", "Apprentice: I'll watch my AIs do this one again") } else put(svc, o.copy(fails = 1)) }; return null }
        count(svc, j); if (w.did.any { flips(it) }) Undo.clear()
        ActivityLog.log("result", "🧠 no AI needed, ${w.ms / 100 / 10.0}s (${j.ai.ifEmpty { "my AI" }} took ${j.aiMs / 1000}s)")
        return if (j.kind == Kind.Answer) "${j.row}: $said" else if (j.kind == Kind.Switch) "Done ✓" else "Here you go ✓"
    }
    private fun count(c: Context, j: Job) { all(c).firstOrNull { it.id == j.id }?.let { put(c, it.copy(alone = it.alone + 1, fails = 0)) } }

    // ---------- Better than her AI ----------

    /** Ways that could be shorter than the one she knows, the most promising first. Whether they work, the test says. */
    internal fun shorter(j: Job): List<List<String>> {
        val s = j.mine; val out = LinkedHashSet<List<String>>()
        // Started in the wrong app first.
        s.indexOfLast { it.startsWith("open ") && !it.startsWith("open settings page") }.takeIf { it > 0 }?.let { out.add(s.drop(it)) }
        // Leaving out a tap only says something when she starts at the same spot every time, and only Settings does. Another app opens where it was
        // left: then a "shorter" way works because she was there a moment ago, and never again.
        val from = s.indexOfLast { it.startsWith("open ") }; val sure = from >= 0 && (s[from].equals("open Settings", true) || s[from].startsWith("open settings page "))
        // In and straight out again.
        if (sure) for (i in from + 1 until s.size - 1) if (s[i].startsWith("tap \"") && s[i + 1] == "press back") out.add(s.take(i) + s.drop(i + 2))
        // Scrolling she doesn't need: she looks for the button herself.
        if (s.any { it.startsWith("scroll ") }) out.add(s.filter { !it.startsWith("scroll ") })
        // A switch deep in Settings: straight to it.
        s.lastOrNull(::flips)?.takeIf { s.count(::flips) == 1 && s.size > 1 && s.first().equals("open Settings", true) }?.let { f -> out.add(listOf("find setting \"${quoted(f)}\" ${if (f.endsWith(" on")) "on" else "off"}")) }
        // Can one of the steps in between be skipped?
        if (sure) for (i in from + 1 until s.size - 1) if (s[i].startsWith("tap \"")) out.add(s.filterIndexed { k, _ -> k != i })
        return out.filter { it.isNotEmpty() && it != s && it.joinToString("|") !in j.no }
    }
}
