package com.avenor.nova

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import com.avenor.nova.Apprentice.Job
import com.avenor.nova.Apprentice.Kind
import com.avenor.nova.ui.Signs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * In the evening she asks for her test, when she learned something that day. As many jobs as there were. She does each one alone: her AIs are off,
 * there's no way from in here to reach them. She doesn't send, buy, post or delete: a message is only written, looked at and wiped again. The phone says
 * whether it worked, and everything goes back to how it was. Copying her AI isn't the goal, she tries to be quicker than it.
 */
object Evening {
    val ASK = Regex("(?i)^(?:hey )?(?:nova,? )?(?:(?:take|do|start|run) (?:your |the |an? )?(?:evening|daily|apprentice) test|show me what you(?:'ve| have)? learned(?: today)?|what did you learn today\\? show me)[.!? ]*$")
    /** [ms] against [aiMs]. [short]: she found a shorter way just now. [ok] false: [why]. */
    data class Mark(val task: String, val kind: Kind, val ok: Boolean, val ms: Long, val aiMs: Long, val ai: String, val steps: Int, val aiSteps: Int, val hers: Boolean, val short: Boolean, val back: Boolean, val why: String)
    data class Report(val day: String, val marks: List<Mark>, val stopped: Boolean = false) { val right get() = marks.count { it.ok }; val quicker get() = marks.count { it.ok && it.ms < it.aiMs } }

    /** When she starts asking. */
    const val FROM = 21; private const val LONGEST = 10 * 60_000L
    val last = mutableStateOf<Report?>(null); val at = mutableStateOf("")
    private fun prefs(c: Context) = c.getSharedPreferences("nova_evening", Context.MODE_PRIVATE)
    fun on(c: Context) = prefs(c).getBoolean("on", true)
    fun set(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()

    /** What there is to show: everything she's still learning and hasn't shown today. What she learned today first. */
    fun todo(c: Context, today: String = Apprentice.day()): List<Job> = Apprentice.all(c).filter { !it.hers && it.kind != Kind.Watch && it.tested != today }.sortedByDescending { it.at }
    fun today(c: Context, today: String = Apprentice.day()) = Apprentice.all(c).filter { Apprentice.day(it.at) == today }

    /** Is it time to ask? Once an evening, and only when she learned something today or something still needs its second time. */
    fun due(c: Context, now: Long = System.currentTimeMillis()): Boolean { val d = Apprentice.day(now); val h = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        return on(c) && (h >= FROM || h < 2) && prefs(c).getString("asked", "") != d && prefs(c).getString("done", "") != d && AgentService.instance != null && !Agent.running.value && todo(c, d).isNotEmpty() }
    internal fun line(n: Int, again: Int): String = if (n == 0) (if (again == 1) "There's one thing I want to show you again. Then it's mine!" else "I've got $again things to show you once more. Then they're mine!")
        else if (n == 1) "I learned something new today! Can I show you? All by myself, no AIs." else "I learned $n things today! Can I show you? All by myself, no AIs."
    fun check(c: Context, now: Long = System.currentTimeMillis()) { if (!due(c, now)) return; val d = Apprentice.day(now); prefs(c).edit().putString("asked", d).apply(); val l = todo(c, d); val new = l.count { Apprentice.day(it.at) == d }
        Visits.come(c, visit(c, line(new, l.size - new), d)) }
    internal fun visit(c: Context, line: String, d: String) = Visits.Visit("evening", Visits.Kind.Show, Signs.of("star"), line, "Show me!", "Not tonight", "🌙 $line Say “take your evening test” and I'll start.", until = System.currentTimeMillis() + 4 * 3_600_000L, onNo = { "Okay! Tomorrow, then." }) { x -> Agent.onMain { Agent.run("take your evening test", Agent.configFrom(x)) }; "Watch me!" }

    // ---------- The test ----------

    /** Runs in [Agent]'s own job, so Stop stops it. */
    suspend fun run(svc: AgentService, jobs: List<Job> = todo(svc)): Report {
        val day = Apprentice.day(); val out = ArrayList<Mark>(); val t0 = System.currentTimeMillis(); var stopped = false
        // One she already has may have a quicker way nobody tried yet.
        val more = Apprentice.hers(svc).filter { it.kind == Kind.Page && it.tested != day && Apprentice.shorter(it).isNotEmpty() }.shuffled().take(if (jobs.isEmpty()) 0 else 1)
        try {
            for ((i, j) in (jobs + more).withIndex()) {
                if (System.currentTimeMillis() - t0 > LONGEST) break
                at.value = "${i + 1} of ${jobs.size + more.size}: ${j.task}"; ActivityLog.log("ai", "Evening test ${at.value}")
                out.add(one(svc, j, day)); keep(svc, Report(day, out.toList()))
            }
        } catch (e: CancellationException) { stopped = true; throw e }
        finally { at.value = ""; Messenger.draftOnly = false; val r = Report(day, out.toList(), stopped); if (out.isNotEmpty()) keep(svc, r); if (!stopped) prefs(svc).edit().putString("done", day).apply() }
        return Report(day, out)
    }

    /** A switch she's in the middle of: when you stop her now, you should know. */
    @Volatile internal var halfway = ""
    fun stopped() = "Stopped." + if (halfway.isEmpty()) "" else " I was halfway “$halfway”, so take a look whether it's how you want it.".also { halfway = "" }
    /** One job, alone. */
    internal suspend fun one(svc: AgentService, j0: Job, day: String): Mark {
        var j = j0; var back = true; var short = false
        fun mark(ok: Boolean, ms: Long, why: String): Mark {
            // The second time only counts on another evening: knowing it tomorrow is what makes it hers.
            val n = if (!ok) j.copy(passes = 0, fails = j.fails + 1, tested = day) else if (j.on == day || j.hers) j.copy(tested = day) else j.copy(passes = j.passes + 1, on = day, tested = day, fails = 0)
            Apprentice.put(svc, n); if (n.hers && !j0.hers) ActivityLog.log("ai", "Apprentice: this job is mine now: ${n.task.take(80)}") else if (!ok) ActivityLog.log("ai", "Apprentice: not yet (${n.task.take(60)}): $why")
            return Mark(j.task, j.kind, ok, ms, j.aiMs, j.ai, n.mine.size, j.way.size, n.hers, short, back, why)
        }
        if (j.kind == Kind.Text) return text(svc, j).let { (ms, why) -> mark(why.isEmpty(), ms, why) }
        svc.goHome(); svc.settledScreen(maxMs = 1500)
        val s0 = Apprentice.state(svc)
        var taps: Apprentice.Walked? = null
        suspend fun attempt(way: List<String>): Pair<Long, String> { val t = System.currentTimeMillis(); val w = Apprentice.walk(svc, j.task, way, true); taps = w
            val why = w.missed.ifEmpty { Apprentice.proof(svc, j, if (j.kind != Kind.Switch) null else { delay(400); Apprentice.state(svc) }).orEmpty() }; return (System.currentTimeMillis() - t) to why }
        var was = j.mine // the switches as you had them
        // A switch may be how you want it already: first the other way round, so there's something to do.
        val other = Apprentice.flip(j.mine)
        if (j.kind == Kind.Switch) { halfway = other.lastOrNull { it.contains('"') }.orEmpty().substringAfter('"').substringBeforeLast('"'); val w = Apprentice.walk(svc, j.task, other, true); taps = w
            was = j.mine.mapIndexed { i, s -> if (i in w.already) other[i] else s }
            if (w.missed.isNotEmpty()) { // Some of it may be the other way round by now.
                if (w.did.indices.any { other[it] != was[it] }) { home(svc, taps); back = Apprentice.walk(svc, j.task, was.take(w.did.size), true).missed.isEmpty() }
                if (back) halfway = ""; home(svc, taps); return mark(false, w.ms, w.missed) }; delay(500)
            // Which of the settings that changed that day really belong to this switch.
            val real = Apprentice.changed(s0, Apprentice.state(svc)).keys; val flipped = j.state.filterKeys { it in real }; j = j.copy(state = if (real.isEmpty()) j.state.filterKeys { false } else flipped); home(svc, taps) }
        var (ms, why) = attempt(j.mine); val ok = why.isEmpty()
        // It works. Can it be done better? Two other ways at most, and only the phone's own proof counts.
        if (ok && j.kind != Kind.Switch) for (way in Apprentice.shorter(j).take(2)) { home(svc, taps); val (m, no) = attempt(way)
            if (no.isEmpty() && (m < ms || way.size < j.mine.size && m < ms * 1.1)) { ActivityLog.log("ai", "Apprentice: found a shorter way: ${j.mine.size} → ${way.size} steps, ${ms / 100 / 10.0}s → ${m / 100 / 10.0}s"); j = j.copy(mine = way); ms = m; short = true } else j = j.copy(no = (j.no + way.joinToString("|")).takeLast(12)) }
        if (ok) j = j.copy(ms = if (j.ms == 0L) ms else minOf(ms, j.ms))
        if (j.kind == Kind.Switch) { delay(300); var now = Apprentice.state(svc); fun off() = j.state.keys.any { now[it] != s0[it] }
            // Back to how you had it.
            if (j.state.isNotEmpty()) { for (way in listOf(was, other, j.mine).distinct()) if (off()) { home(svc, taps); taps = Apprentice.walk(svc, j.task, way, true); delay(500); now = Apprentice.state(svc) }
                back = !off() }
            // This phone doesn't say how the switch stands: then by what she saw when she came.
            else if (!ok || was != j.mine) { home(svc, taps); taps = Apprentice.walk(svc, j.task, was, true); back = taps!!.missed.isEmpty() }
            if (back) halfway = "" }
        else Apprentice.matters(Apprentice.changed(s0, Apprentice.state(svc))).let { if (it.isNotEmpty()) { ActivityLog.log("warn", "Apprentice: something is different after “${j.task.take(60)}”: ${it.keys.joinToString()}. I won't practise this one again")
            back = false; j = j.copy(kind = Kind.Watch, why = "it changes something I can't put back by myself") } }
        home(svc, taps)
        return mark(ok && back, ms, if (ok && !back) "it changed something" else why)
    }
    /** Home, but first out of the pages she tapped herself into, so the app stands where it stood. (Settings starts at the front anyway.) */
    private suspend fun home(svc: AgentService, w: Apprentice.Walked?) { val app = svc.currentPackage()
        if (w != null && app != "com.android.settings") for (k in 0 until w.did.count { it.startsWith("tap \"") }.coerceAtMost(6)) { if (svc.currentPackage() != app) break; svc.press("back"); svc.settledScreen(maxMs = 900) }
        home(svc) }
    private suspend fun home(svc: AgentService) { svc.goHome(); svc.settledScreen(maxMs = 1200) }

    /** The right chat, the words in the box, and then she wipes them. Never sent. */
    private suspend fun text(svc: AgentService, j: Job): Pair<Long, String> { val t = System.currentTimeMillis(); Messenger.draftOnly = true
        val r = try { Messenger.send(svc, Messenger.Msg(j.to[0], j.to[1].ifEmpty { null }, j.to[2]), j.task) } finally { Messenger.draftOnly = false }
        val ms = Messenger.writtenAt.let { if (it > t) it else System.currentTimeMillis() } - t; home(svc)
        return ms to if (r is Messenger.Out.Say && r.said == Messenger.WRITTEN) "" else if (r is Messenger.Out.Say) r.said.take(90) else if (r is Messenger.Out.Stuck) r.why.take(90) else "that went wrong" }

    // ---------- What came of it ----------

    private fun file(c: Context) = File(c.filesDir, "nova_evening.json")
    private fun keep(c: Context, r: Report) { val all = (reports(c).filter { it.day != r.day } + merged(c, r)).takeLast(30); runCatching { file(c).writeText(JSONArray().also { a -> all.forEach { x -> a.put(JSONObject().put("d", x.day).put("m", JSONArray().also { m -> x.marks.forEach { k ->
        m.put(JSONObject().put("t", k.task).put("k", k.kind.name).put("o", k.ok).put("ms", k.ms).put("am", k.aiMs).put("ai", k.ai).put("s", k.steps).put("as", k.aiSteps).put("h", k.hers).put("sh", k.short).put("b", k.back).put("w", k.why)) } })) } }.toString()) }; Agent.onMain { last.value = all.last() } }
    private fun merged(c: Context, r: Report): Report { val old = reports(c).firstOrNull { it.day == r.day } ?: return r; return r.copy(marks = old.marks.filter { o -> r.marks.none { it.task == o.task } } + r.marks) }
    fun reports(c: Context): List<Report> = runCatching { val a = JSONArray(file(c).readText()); (0 until a.length()).map { a.getJSONObject(it).let { o -> val m = o.getJSONArray("m"); Report(o.getString("d"), (0 until m.length()).map { i -> m.getJSONObject(i).let { k -> Mark(k.getString("t"), Kind.valueOf(k.getString("k")), k.getBoolean("o"), k.getLong("ms"), k.getLong("am"), k.optString("ai"), k.optInt("s"), k.optInt("as"), k.optBoolean("h"), k.optBoolean("sh"), k.optBoolean("b", true), k.optString("w")) } }) } } }.getOrDefault(emptyList())

    internal fun sec(ms: Long) = if (ms < 10_000) String.format(java.util.Locale.US, "%.1fs", ms / 1000.0) else "${(ms + 500) / 1000}s"
    /** In her own words. Only what happened. */
    fun told(r: Report): String {
        if (r.marks.isEmpty()) return "I've got nothing to show yet. When one of my AIs does something new for you, I watch how it's done, and in the evening I'll show you I can do it myself."
        val n = r.marks.size; val mine = r.marks.filter { it.hers }
        val top = if (r.right == n) (if (n == 1) "I did it! All by myself 💜" else "All $n right, all by myself! 💜") else if (r.right == 0) "That didn't go so well. ${if (n == 1) "I'll watch my AI" else "I'll watch my AIs"} once more and try again." else "${r.right} of $n by myself. The ${if (n - r.right == 1) "other one" else "others"} I'll watch again."
        val quick = if (r.quicker == 0) "" else if (r.quicker == n && n > 1) " And quicker than my AIs, every time!" else " ${r.quicker} of them quicker than my AIs.".let { if (n == 1) " And quicker than my AI!" else it }
        val l = r.marks.joinToString("\n") { m -> (if (m.ok) "✓ " else "✗ ") + (if (m.kind == Kind.Text) "a message (written, not sent)" else m.task.take(70)) + (if (m.ok) ": ${sec(m.ms)}, ${m.ai.ifEmpty { "my AI" }} took ${sec(m.aiMs)}" + (if (m.short) ", and I found a shorter way" else "") else ": ${m.why}") + if (m.back) "" else " ⚠ I couldn't put it back" }
        val got = if (mine.isEmpty()) "" else if (mine.size == 1) "\n\n“${mine[0].task.take(60)}” is mine now. I don't need an AI for that anymore." else "\n\n${mine.size} of them are mine now. I don't need an AI for those anymore."
        return "$top$quick\n\n$l$got"
    }
    internal fun show(c: Context) { MainActivity.openTab.value = Tab.Brain; if (!MainActivity.inFront) runCatching { c.startActivity(Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, Tab.Brain.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    internal fun reset(c: Context) { prefs(c).edit().clear().commit(); file(c).delete(); last.value = null }
}
