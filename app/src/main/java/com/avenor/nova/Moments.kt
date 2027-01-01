package com.avenor.nova

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.provider.Settings
import com.avenor.nova.ui.Signs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import kotlin.math.abs

/**
 * Help in the moment. She notices what you change right after opening an app (you always turn the volume down in TikTok),
 * and what you ask her there. Three different days, and the next time she comes over and offers it: one tap, and you're
 * back where you were. Which app, what and when stays on the phone; no AI is involved, and she never does it unasked.
 */
object Moments {
    /** [kind]: rotate, volume, light or ask. [value]: on or off, a percentage, brighter (1) or dimmer (0). [task]: for "ask", your own words. */
    data class Ev(val pkg: String, val kind: String, val value: Int, val task: String, val time: Long)
    data class Offer(val key: String, val sign: String, val line: String, val job: String)
    private class App(val pkg: String, val label: String, val since: Long)

    private const val DAY = 86_400_000L
    private const val SOON = 3 * 60_000L

    fun on(c: Context) = Visits.on(c) && c.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("moments", true)
    private fun prefs(c: Context) = c.getSharedPreferences("nova_moments", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.filesDir, "nova_moments.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var front: App? = null
    private var watch: Job? = null
    private var settle: Job? = null
    @Volatile private var quietUntil = 0L

    @Synchronized internal fun events(c: Context): List<Ev> = runCatching {
        JSONArray(file(c).readText()).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Ev(it.getString("p"), it.getString("k"), it.optInt("v"), it.optString("t"), it.getLong("d")) } } }
    }.getOrDefault(emptyList())
    @Synchronized internal fun note(c: Context, e: Ev) {
        // Only the last word counts: volume down, up a bit, down again is one choice.
        val l = (events(c).filterNot { it.pkg == e.pkg && it.kind == e.kind && e.kind != "ask" && abs(e.time - it.time) < 10 * 60_000L } + e).filter { e.time - it.time < 35 * DAY }.takeLast(300)
        runCatching { file(c).keep(JSONArray().apply { l.forEach { put(JSONObject().put("p", it.pkg).put("k", it.kind).put("v", it.value).put("t", it.task).put("d", it.time)) } }.toString()) }
    }
    fun forgetAll(c: Context) { synchronized(this) { file(c).delete() }; prefs(c).edit().clear().apply() }

    // ---------- Noticing ----------

    internal fun home(c: Context) = c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName

    private suspend fun inFront(svc: AgentService) = kotlinx.coroutines.withContext(Dispatchers.Default) { svc.currentPackage() }
    /** For the tests: which app she thinks you're in. */
    internal fun where() = front?.pkg
    /** You're on her home screen: not in any app. */
    fun left() { front = null; watch?.cancel() }
    /** Another window came up. Opened an app just now? Then she may have something for you there. */
    fun onApp(svc: AgentService, pkg: String) {
        if (!on(svc) || Agent.testing) return
        if (pkg == front?.pkg || pkg == svc.packageName) return
        val label = svc.launchableApps()[pkg]
        if (label == null) {
            // The home screen sometimes speaks up a moment after you left it: look whether it's really in front.
            if (pkg == home(svc)) scope.launch { delay(600); if (inFront(svc) == pkg) { front = null; watch?.cancel() } }
            return // a keyboard, the notification shade: you're still in the app
        }
        if (Explore.off(label, pkg)) { front = null; watch?.cancel(); return }
        val now = System.currentTimeMillis()
        front = App(pkg, label, now)
        watch?.cancel()
        if (Agent.running.value || now < quietUntil) return
        watch = scope.launch {
            delay(2500)
            if (front?.pkg != pkg || Agent.running.value) return@launch
            if (inFront(svc) != pkg) { if (front?.pkg == pkg) front = null; return@launch } // it was only closing: the next time counts
            offer(svc, pkg, label, now)?.let { come(svc, it, pkg) }
        }
    }

    /** You changed something by hand ([kind]). A slider moves in many small steps: she looks once it has settled. */
    fun changed(svc: AgentService, kind: String) {
        if (!on(svc) || Agent.running.value || Agent.testing || System.currentTimeMillis() < quietUntil) return
        val f = front ?: return
        if (System.currentTimeMillis() - f.since > SOON || f.pkg.endsWith(".settings")) return // in the settings themselves it says nothing about an app
        val before = if (kind == "light") light else null
        settle?.cancel()
        settle = scope.launch {
            delay(2500)
            if (Agent.running.value || front?.pkg != f.pkg) return@launch
            val now = System.currentTimeMillis()
            when (kind) {
                "rotate" -> sys(svc, Settings.System.ACCELEROMETER_ROTATION)?.let { note(svc, Ev(f.pkg, kind, it, "", now)) }
                "volume" -> note(svc, Ev(f.pkg, kind, volume(svc), "", now))
                "light" -> { val to = brightness(svc); if (to != null && before != null && abs(to - before) >= 25) note(svc, Ev(f.pkg, kind, if (to > before) 1 else 0, "", now)); light = to }
            }
        }
    }
    @Volatile private var light: Int? = null
    /** Where the brightness was before you touched it. */
    internal fun start(c: Context) { light = brightness(c) }

    /** You asked her for something right after using an app: maybe that belongs to the app. */
    fun asked(c: Context, task: String, now: Long = System.currentTimeMillis()) {
        val f = front ?: return
        if (!on(c) || now - f.since > SOON * 5 || Habits.fits(task) == null || Smarts.handJobs(task)?.all { it is Smarts.Hand.Brief || it is Smarts.Hand.OpenApp } != false) return
        note(c, Ev(f.pkg, "ask", 0, task.trim().take(120), now))
    }

    private fun sys(c: Context, k: String): Int? = runCatching { Settings.System.getInt(c.contentResolver, k) }.getOrNull()
    /** 0 to 255, only when you set it yourself (with automatic brightness the phone moves it all day). */
    private fun brightness(c: Context): Int? = if (sys(c, Settings.System.SCREEN_BRIGHTNESS_MODE) == 1) null else sys(c, Settings.System.SCREEN_BRIGHTNESS)
    private fun volume(c: Context): Int = c.getSystemService(AudioManager::class.java).let { it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / maxOf(1, it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) }

    // ---------- Offering ----------

    /** How the phone stands right now. */
    internal class Now(val rotate: Int?, val volume: Int, val light: Int?, val dark: Boolean, val battery: Int, val charging: Boolean, val saver: Boolean)
    private fun state(c: Context) = Stats.battery(c).let { b -> Now(sys(c, Settings.System.ACCELEROMETER_ROTATION), volume(c), brightness(c), c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
        b.percent, b.charging, c.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode) }

    private fun day(t: Long) = Visits.day(t)
    private fun hour(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.HOUR_OF_DAY) + it.get(Calendar.MINUTE) / 60f }
    private fun near(a: Float, b: Float) = abs(a - b).let { minOf(it, 24 - it) } <= 2.5f

    /** What belongs to this app at this time of day: done on three different days, and not already so. */
    internal fun usual(all: List<Ev>, pkg: String, label: String, s: Now, now: Long): List<Offer> {
        val mine = all.filter { it.pkg == pkg && now - it.time in 0..21 * DAY }
        fun often(l: List<Ev>) = l.map { day(it.time) }.distinct().size >= 3 && l.any { near(hour(it.time), hour(now)) }
        val out = ArrayList<Offer>()
        for ((k, l) in mine.groupBy { if (it.kind == "volume") "volume" else if (it.kind == "ask") "ask " + Procedures.taskKey(it.task).joinToString(" ") else "${it.kind}${it.value}" }) {
            if (!often(l)) continue
            val e = l.last()
            when (e.kind) {
                "rotate" -> if (s.rotate != null && s.rotate != e.value) out.add(Offer("$pkg $k", "rotate", "You always turn auto-rotate ${if (e.value == 1) "on" else "off"} in $label. Shall I?", "turn ${if (e.value == 1) "on" else "off"} auto-rotate"))
                "volume" -> { val m = l.map { it.value }.sorted()[l.size / 2]; if (abs(s.volume - m) >= 15) out.add(Offer("$pkg $k", "sound", "$label at your usual volume? That's $m%.", "set the volume to $m%")) }
                "light" -> if (s.light != null && (if (e.value == 0) s.light > 60 else s.light < 150)) out.add(Offer("$pkg $k", if (e.value == 0) "dim" else "bright", "Shall I make the screen ${if (e.value == 0) "darker" else "brighter"}? You often do that in $label.", if (e.value == 0) "make it dimmer" else "make it brighter"))
                "ask" -> {
                    val sw = Smarts.handJobs(e.task)?.singleOrNull() as? Smarts.Hand.Switch
                    if (sw == null || sw.names.none { it.startsWith("dark") } || s.dark != sw.on) out.add(Offer("$pkg $k", "help", "In $label you often ask me: “${e.task.take(60)}”. Now too?", e.task))
                }
            }
        }
        return out
    }
    /** What anybody would want to hear: a glaring screen late at night, a battery that's nearly empty. */
    internal fun always(s: Now, now: Long): List<Offer> = buildList {
        if (s.battery in 1..20 && !s.charging && !s.saver) add(Offer("battery", "battery", "Only ${s.battery}% left. Shall I turn on power saving?", "turn on battery saver"))
        val h = hour(now)
        if ((h >= 22.5f || h < 5f) && s.light != null && s.light > 110) add(Offer("night", "dim", "Ouch, that's bright for this late. Shall I dim the screen?", "make it dimmer"))
    }

    /** The one thing she'd offer now. Every offer at most once a day (the battery: once until it's been charged), and never again after two noes. */
    private fun offer(c: Context, pkg: String, label: String, now: Long): Offer? {
        val p = prefs(c); val s = state(c)
        val nudges = c.getSharedPreferences("nova_nudges", Context.MODE_PRIVATE)
        if (s.charging || s.battery > 25) nudges.edit().putBoolean("battery_warned", false).apply()
        // Late at night belongs to the evening before.
        val today = day(now - 6 * 3_600_000L)
        return (always(s, now) + usual(events(c), pkg, label, s, now)).firstOrNull { o -> p.getInt("no ${o.key}", 0) < 2 && p.getInt("day ${o.key}", 0) != today && !(o.key == "battery" && nudges.getBoolean("battery_warned", false)) }?.also {
            p.edit().putInt("day ${it.key}", today).apply()
            if (it.key == "battery") nudges.edit().putBoolean("battery_warned", true).apply()
        }
    }

    internal fun come(c: Context, o: Offer, pkg: String) = Visits.come(c, visit(o, pkg))
    internal fun visit(o: Offer, pkg: String) = Visits.Visit("help ${o.key}", Visits.Kind.Help, Signs.of(o.sign), o.line, "Yes", "No thanks", until = System.currentTimeMillis() + 45_000,
        onNo = { x -> prefs(x).let { p -> val n = p.getInt("no ${o.key}", 0) + 1; p.edit().putInt("no ${o.key}", n).apply(); if (n >= 2) "Got it. I won't ask that again." else "Okay!" } },
        onYes = { x -> prefs(x).edit().remove("no ${o.key}").apply(); act(x, o.job, pkg); "" })

    /** Does it, and brings you back to the app you were in. */
    private fun act(c: Context, job: String, pkg: String) {
        Agent.init(c)
        if (Agent.running.value) return
        quietUntil = System.currentTimeMillis() + 90_000
        scope.launch {
            delay(450) // her way out of the screen
            Agent.quietRun = true
            Agent.run(job, Agent.configFrom(c))
            for (t in 0 until 240) { delay(250); if (!Agent.running.value) break }
            delay(200)
            val svc = AgentService.instance
            if (svc != null && !Agent.running.value && svc.currentPackage() != pkg) runCatching { c.packageManager.getLaunchIntentForPackage(pkg)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            front = svc?.launchableApps()?.get(pkg)?.let { App(pkg, it, 0L) } // nothing she did here counts as yours
            light = brightness(c)
            quietUntil = System.currentTimeMillis() + 4_000
        }
    }

    /** What she knows, for the settings. */
    fun describe(c: Context): String {
        val names = AgentService.instance?.launchableApps().orEmpty()
        val s = Now(null, -100, null, false, 100, true, true)
        val now = System.currentTimeMillis()
        val l = events(c).groupBy { it.pkg }.flatMap { (p, l) -> usual(l, p, names[p] ?: p, Now(1 - (l.lastOrNull { it.kind == "rotate" }?.value ?: 0), s.volume, 128, false, 100, true, true), now).map { "• ${names[p] ?: p}: ${it.job}" } }
        return if (l.isEmpty()) "Nothing yet. Change the same thing in an app on three days, and she'll offer it." else l.joinToString("\n")
    }
}
