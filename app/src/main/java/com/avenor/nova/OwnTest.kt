package com.avenor.nova

import com.avenor.nova.ui.ink
import com.avenor.nova.ui.hs
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * A dozen small jobs on YOUR phone, because a practice phone isn't a Samsung. The phone itself says whether each one
 * worked, and everything she changes is put back. She sends, buys, types and deletes nothing of yours. You read the
 * report before anyone else does.
 */
object OwnTest {
    /** [check]: did it work, and what the phone says (null: this phone won't tell). [back]: true when it's as it was again. */
    internal class Try(val say: String, val undo: Boolean, val opposite: () -> String = { "" }, val cleanup: () -> Unit = {}, val same: () -> Boolean = { true }, /** Said before it, and not marked: what the job follows on from. */ val first: String = "", /** So many seconds is quick enough. */ val par: Int = 10, val check: (String) -> Pair<Boolean?, String>)
    data class Mark(val say: String, val ok: Boolean?, val secs: Int, val saw: String, val steps: List<String>, val putBack: Boolean, val par: Int = 10)

    val open = mutableStateOf(false)
    /** Which test the sheet is about: false = the phone, true = your apps ([AppsTest]). */
    val inApps = mutableStateOf(false)
    /** The harder one ([HardTest]), on the phone itself. */
    val hard = mutableStateOf(false)
    /** What went wrong the last time, to practise. */
    private var missed: List<Try> = emptyList()
    val misses = mutableIntStateOf(0)
    val running = mutableStateOf(false)
    val at = mutableStateOf("")
    val marks = mutableStateListOf<Mark>()
    val report = mutableStateOf("")
    val ASK_HARD = Regex("(?i)^(?:hey )?(?:nova,? )?(?:take|do|start|run) (?:a |the |your )?(?:hard|harder|real|phone|big)(?: phone)? exam(?: (?:on|for) (?:my|this) phone)?[.!? ]*$|^(?:hey )?(?:nova,? )?(?:take|do|start|run) (?:an |the |your )?exam (?:on|for) (?:my|this) phone[.!? ]*$")
    val ASK = Regex("(?i)^(?:hey )?(?:nova,? )?(?:(?:take|do|start|run) (?:a |the |your )?(?:little |small |phone |own )*tests?(?: (?:on|for) (?:my|this) phone)?|test yourself(?: (?:on|for) (?:my|this) phone)?)[.!? ]*$")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private fun prefs(c: Context) = c.getSharedPreferences("nova_owntest", Context.MODE_PRIVATE)
    private fun key() = if (inApps.value) "report_apps" else if (hard.value) "report_hard" else "report"
    fun last(c: Context): String { if (report.value.isEmpty()) report.value = prefs(c).getString(key(), "").orEmpty(); return report.value }
    fun choose(apps: Boolean, harder: Boolean = false) { if (running.value || inApps.value == apps && hard.value == harder) return; inApps.value = apps; hard.value = harder; missed = emptyList(); misses.intValue = 0; report.value = ""; marks.clear(); at.value = "" }

    /** Her last test on this phone: every job right. */
    fun perfect(c: Context) = allRight(prefs(c).getString("report", "").orEmpty())
    internal fun allRight(report: String) = Regex("(?m)^(\\d+) of (\\d+) right").find(report)?.let { it.groupValues[1] == it.groupValues[2] && it.groupValues[1].toInt() >= 10 } == true && "not put back" !in report

    private fun sys(c: Context, key: String): Int? = runCatching { Settings.System.getInt(c.contentResolver, key) }.getOrNull()
    private fun dark(c: Context): Int = if (c.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) 1 else 0
    private fun saver(c: Context) = c.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
    private var saverWas = false
    private fun word(v: Int?) = when (v) { null -> "it won't tell"; 0 -> "off"; else -> "on" }

    /** What she'll do: worked out now, from how the phone stands at this moment. */
    internal fun tries(c: Context, apps: Collection<String>): List<Try> {
        fun flip(name: String, now: () -> Int?): Try {
            val was = now(); val on = was != 1
            return Try("turn ${if (on) "on" else "off"} $name", true, { "turn ${if (on) "off" else "on"} $name" }, same = { now() == was }) { val v = now(); (if (v == null || was == null) null else (v == 1) == on) to "$name is ${word(v)}" }
        }
        val out = ArrayList<Try>()
        // Power saving can hold dark mode on, and in here she may not turn that off.
        val saving = saver(c)
        out.add(flip("dark mode") { dark(c) }.let { t -> if (!saving || dark(c) != 1) t else Try(t.say, true, t.opposite, same = t.same) { a -> t.check(a).let { r -> if (r.first == true) r else null to "Power saving is on and keeps dark mode on, so this one doesn't count" } } })
        out.add(flip("auto-rotate") { sys(c, Settings.System.ACCELEROMETER_ROTATION) })
        out.add(flip("touch sounds") { sys(c, Settings.System.SOUND_EFFECTS_ENABLED) })
        out.add(flip("dial pad tones") { sys(c, Settings.System.DTMF_TONE_WHEN_DIALING) })
        val timeout = sys(c, Settings.System.SCREEN_OFF_TIMEOUT)
        Undo.timeout(c)?.let { words -> val (say, ms) = if (timeout == 120_000) "5 minutes" to 300_000 else "2 minutes" to 120_000
            out.add(Try("set the screen timeout to $say", true, { "set the screen timeout to $words" }, same = { sys(c, Settings.System.SCREEN_OFF_TIMEOUT) == timeout }) { val v = sys(c, Settings.System.SCREEN_OFF_TIMEOUT); (v == ms) to "the screen goes dark after ${(v ?: 0) / 1000}s" }) }
        val bright = sys(c, Settings.System.SCREEN_BRIGHTNESS)
        // With adaptive brightness on, the phone keeps the old number whatever she does (seen on a real Samsung), so the slider itself is asked.
        var slid: Int? = null
        fun slider() = AgentService.instance?.sliderAt("brightness")
        out.add(Try("set the brightness to 40%", true, { slid?.let { "set the brightness to $it%" }.orEmpty() }, same = { val n = slider(); val w = slid
            if (w != null) n != null && abs(n - w) <= 3 else sys(c, Settings.System.SCREEN_BRIGHTNESS_MODE) != 1 && abs((sys(c, Settings.System.SCREEN_BRIGHTNESS) ?: 0) - (bright ?: 0)) <= 6 }) {
            val n = slider(); slid = AgentService.instance?.sliderWas; val now = sys(c, Settings.System.SCREEN_BRIGHTNESS)
            if (n != null) (abs(n - 40) <= 5) to "the slider went from ${slid ?: "?"}% to $n%" else (if (now == bright) null else true) to "brightness went from $bright to $now (of 255), and I can't see the slider (it was at ${slid ?: "?"}%)" })
        val am = c.getSystemService(AudioManager::class.java); val music = AudioManager.STREAM_MUSIC; val loud = am.getStreamVolume(music); val max = am.getStreamMaxVolume(music)
        out.add(Try("volume 30%", true, cleanup = { runCatching { am.setStreamVolume(music, loud, 0) } }, same = { am.getStreamVolume(music) == loud }) { val v = am.getStreamVolume(music); (abs(v * 100f / max - 30) <= 100f / max) to "the media volume is $v of $max" })
        // Her own lists and reminders: kept as they were, and put back exactly so.
        val lists = Lists.all(c); val reminders = Reminders.all(c).map { it.id }.toSet()
        out.add(Try("start a list called moon picnic with bread, jam and stars", false, cleanup = { Lists.restore(c, lists) }, same = { Lists.all(c) == lists }) { val l = Lists.all(c).filterKeys { "picnic" in it }.values.flatten().map { it.text.lowercase() }
            (listOf("bread", "jam", "stars").all { it in l }) to if (l.isEmpty()) "no such list" else "the list has ${l.size} things on it" })
        out.add(Try("remind me in 3 hours to water the moon plant", false, cleanup = { Reminders.all(c).filter { it.id !in reminders }.forEach { Reminders.delete(c, it.id) } }, same = { Reminders.all(c).map { it.id }.toSet() == reminders }) {
            val r = Reminders.all(c).firstOrNull { it.id !in reminders }; (r != null && abs(r.at - System.currentTimeMillis() - 3 * 3_600_000L) < 5 * 60_000L) to if (r == null) "no reminder" else "one that rings in ${(r.at - System.currentTimeMillis()) / 60_000} minutes" })
        out.add(Try("how full is my battery?", false) { a -> val p = Stats.battery(c).percent; (listOf(p - 1, p, p + 1).any { Regex("(?<!\\d)$it(?!\\d)").containsMatchIn(a) }) to "it's at $p%" })
        apps.firstOrNull { Regex("(?i)^(calculator|rekenmachine)$").matches(it) }?.let { app -> out.add(Try("open the $app", false) { val p = runCatching { AgentService.instance?.rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty(); (p.contains("calc", true)) to if (p.contains("calc", true)) "the calculator is open" else "something else is open" }) }
        out.add(Try("look in the settings which Android version this phone has", false) { a -> (Regex("(?<!\\d)${Regex.escape(Build.VERSION.RELEASE)}(?!\\d)").containsMatchIn(a)) to "it's Android ${Build.VERSION.RELEASE}" })
        return out
    }

    fun start(c: Context) {
        val svc = AgentService.instance
        if (running.value || Agent.running.value || Teach.active.value) return
        if (svc == null) { at.value = "Turn on my phone control in ⚙ first."; return }
        running.value = true; marks.clear(); report.value = ""; saverWas = saver(c)
        job = scope.launch {
            Agent.testing = true
            val prefs = c.getSharedPreferences("nova", Context.MODE_PRIVATE); val help = prefs.getBoolean("ask_help", true)
            try {
                prefs.edit().putBoolean("ask_help", false).apply() // she's being tested: no asking for the answers
                val all = if (inApps.value) AppsTest.tries(svc) else if (hard.value) HardTest.tries(svc, svc.launchableApps()) else tries(svc, svc.launchableApps().values)
                val wrong = ArrayList<Try>()
                if (all.isEmpty()) at.value = "I can't find Instagram, TikTok or YouTube on this phone."
                for ((i, t) in all.withIndex()) {
                    at.value = "${i + 1} of ${all.size}: ${t.say}"
                    val stop = one(svc, t)
                    if (marks.lastOrNull()?.ok == false) wrong.add(t)
                    if (stop) { at.value = "Stopped"; break }
                }
                missed = if (inApps.value || at.value == "Stopped") emptyList() else wrong; misses.intValue = missed.size
                if (hard.value && marks.size >= 6 && at.value != "Stopped") HardTest.add(svc, HardTest.grade(marks))
            } catch (e: Exception) { at.value = "It broke off: ${e.message?.take(80)}"; ActivityLog.log("error", "Own test: $e") }
            finally {
                prefs.edit().putBoolean("ask_help", help).apply()
                Agent.testing = false; AppsTest.lookOnly = false; running.value = false
                if (marks.isNotEmpty()) { report.value = text(svc); prefs(svc).edit().putString(key(), report.value).apply(); if (at.value.contains(" of ")) at.value = "" }
                Soul.lived(svc, "Your human let you do a test ${if (inApps.value) "in the real apps on" else if (hard.value) "(the hard one) on" else "on"} their own phone: ${marks.count { it.ok == true }} of ${marks.size} worked${if (hard.value && !inApps.value) ", a ${HardTest.grade(marks)}" else ""}.")
                open.value = true
                runCatching { c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
    }

    /** What went wrong, again, at most twice each. This time she does learn from it: the way that worked, when the phone says it did. */
    fun practise(c: Context) {
        val svc = AgentService.instance ?: return; val l = missed.take(4)
        if (l.isEmpty() || running.value || Agent.running.value || Teach.active.value) return
        running.value = true; val before = report.value; val lines = ArrayList<String>()
        job = scope.launch {
            Agent.testing = true; val old = marks.toList(); val still = ArrayList<Try>()
            try {
                loop@ for ((i, t) in l.withIndex()) for (n in 1..2) {
                    at.value = "practising ${i + 1} of ${l.size}: ${t.say}" + if (n == 2) " (once more)" else ""
                    Agent.triedWay = null; marks.clear()
                    val stop = one(svc, t); val m = marks.lastOrNull()
                    if (stop) { still.add(t); break@loop }
                    if (m?.ok == true) {
                        Agent.triedWay?.takeIf { it.first == t.say && t.first.isEmpty() }?.let { (say, steps) -> Procedures.add(svc, say, steps) }
                        lines.add("✓ ${t.say} · ${m.secs}s, works now (${if (n == 1) "first" else "second"} try)"); break
                    }
                    if (n == 2) { still.add(t); lines.add("✗ ${t.say} · ${m?.secs ?: 0}s, still not: ${m?.saw}" + m?.steps.orEmpty().joinToString("") { "\n   $it" }) }
                }
            } catch (e: Exception) { ActivityLog.log("error", "Practising: $e") }
            finally {
                Agent.testing = false; running.value = false; at.value = ""; marks.clear(); marks.addAll(old)
                missed = still; misses.intValue = still.size
                if (lines.isNotEmpty()) { report.value = "$before\n\nPractised afterwards\n" + lines.joinToString("\n"); prefs(svc).edit().putString(key(), report.value).apply() }
                open.value = true; runCatching { c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
    }

    /** She's asked, she does it, she's done: what she answered, how long it took, and if you stopped her. */
    private suspend fun ask(svc: AgentService, say: String, max: Int = 100, keepChat: Boolean = false): Triple<String, Int, Boolean> {
        val from = Agent.messages.size; val t0 = System.currentTimeMillis()
        Agent.run(say, Agent.configFrom(svc))
        var late = false
        while (Agent.running.value || Agent.messages.size <= from + 1) {
            delay(150)
            if (Agent.pending.value != null) Agent.run("no", Agent.configFrom(svc)) // nothing in here needs a yes
            if (System.currentTimeMillis() - t0 > max * 1000L) { late = true; Agent.stop(); break }
        }
        val secs = ((System.currentTimeMillis() - t0 + 500) / 1000).toInt()
        val said = Agent.messages.drop(from).lastOrNull { !it.fromUser }?.text.orEmpty()
        if (!keepChat) Agent.dropFrom(from) // your chat stays yours
        return Triple(if (late) "(took too long)" else said, secs, !late && said == "Stopped.")
    }

    /** In here the jobs are the test's own, so their words may stay, and what Android and Samsung call things in their settings. (The first report said "turn off […]", and that helps nobody.) */
    private val PHONE = ("hand auto rotate rotation portrait landscape touch dial dialing dialling power saving saver picked checked unchecked pad keypad tone tones interaction interactions system control vibration sounds pictures mode modes theme dark light adaptive brightness slider timeout seconds minutes " +
        "comfort shield schedule scheduled sunset sunrise motion smoothness easy style wallpaper navigation bar status quick panel tile tiles connections device care routines advanced features general management software information " +
        "calculator charging ringtone earpiece lock wifi confirm confirmed option options choice radio offline safe already turned").split(' ').toSet()
    internal fun words(say: String): Set<String> = PHONE + say.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** From here on it's worth knowing what took so long, also when it worked. */
    private const val SLOW = 10

    private suspend fun one(svc: AgentService, t: Try): Boolean {
        val t0 = System.currentTimeMillis()
        if (inApps.value) { kotlinx.coroutines.withContext(Dispatchers.Default) { AppsTest.before(svc, t.say) }; AppsTest.lookOnly = true }
        Helped.inTest = ""
        // What it follows on from stays in the chat until she's done: that's what "that" is about.
        val chat = Agent.messages.size
        if (t.first.isNotEmpty() && ask(svc, t.first, keepChat = true).third) { Agent.dropFrom(chat); if (!t.same()) t.cleanup(); marks.add(Mark(t.say, null, 0, "you stopped her", emptyList(), t.same(), t.par)); return true }
        val (said, secs, stopped) = try { ask(svc, t.say) } finally { AppsTest.lookOnly = false; if (t.first.isNotEmpty()) Agent.dropFrom(chat) }
        delay(700)
        // A big app needs a few seconds to open (on a real phone TikTok and YouTube were counted wrong for that).
        if (inApps.value && !stopped && t.say.startsWith("open ")) for (i in 0 until 12) { if (kotlinx.coroutines.withContext(Dispatchers.Default) { runCatching { t.check(said).first }.getOrNull() } == true) break; delay(600) }
        val (ok, saw) = if (stopped) false to "you stopped her" else runCatching { if (inApps.value) kotlinx.coroutines.withContext(Dispatchers.Default) { t.check(said) } else t.check(said) }.getOrDefault(null to "it won't tell")
        val help = Helped.inTest // a hand from you: the report says so, or her mark would be yours
        val steps = ActivityLog.entries.filter { it.time >= t0 }
        var back = t.same()
        if (t.undo && !back) {
            // A slow phone shows the change a moment later.
            suspend fun settled(): Boolean { for (i in 0 until 8) { delay(700); if (t.same()) return true }; return false }
            ask(svc, "undo that", 60); back = settled()
            val other = t.opposite()
            if (!back && other.isNotEmpty()) { ask(svc, other, 60); back = settled() }
        }
        if (!back) { t.cleanup(); delay(300); back = t.same() }
        val apps = svc.launchableApps().values; val names = Vault.people(svc).map { it.name }
        marks.add(Mark((if (t.first.isEmpty()) "" else "(${t.first}) ") + t.say, ok, secs, saw + (if (help.isEmpty()) "" else " ($help)"), if (ok == true && secs < SLOW) emptyList() else steps.takeLast(25).map { "+${(it.time - (steps.first().time)) / 1000}s [${it.kind}] ${Report.line(it, inApps.value, apps, names, words(t.say + " " + t.first) + if (inApps.value) AppsTest.WORDS else emptySet())}" } + (if (inApps.value) listOf("buttons here: " + svc.buttonIds()) else emptyList()), back, t.par))
        return stopped
    }

    internal fun text(c: Context): String {
        val counted = marks.filter { it.ok != null }
        val oneUi = runCatching { Build.VERSION::class.java.getField("SEM_PLATFORM_INT").getInt(null) - 90_000 }.getOrNull()?.takeIf { it > 0 }?.let { " · One UI ${it / 10_000}.${it % 10_000 / 100}" }.orEmpty()
        val hers = hard.value && !inApps.value
        return "Nova's ${if (hers) "hard exam" else "test"} ${if (inApps.value) "in my apps" else "on my phone"}\nNova ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}$oneUi · ${SimpleDateFormat("d MMM HH:mm", Locale.US).format(Date())}\n" +
            (if (hers) "Mark: ${HardTest.grade(marks)}" + HardTest.marks(c).dropLast(1).takeLast(5).let { if (it.isEmpty()) "" else " (before: ${it.joinToString(", ")})" } + "\n" else "") +
            "${counted.count { it.ok == true }} of ${counted.size} right, ${marks.sumOf { it.secs }}s together\n" + (if (saver(c) == saverWas) "" else "⚠ Power saving was ${if (saverWas) "on" else "off"} before and is ${if (saverWas) "off" else "on"} now\n") + "\n" +
            marks.joinToString("\n") { m -> (if (m.ok == true) "✓" else if (m.ok == null) "?" else "✗") + " ${m.say} · ${m.secs}s\n   the phone: ${m.saw}" + (if (m.putBack) "" else "\n   ⚠ not put back") + m.steps.joinToString("") { "\n   $it" } }
    }
}

@Composable
fun OwnTestSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val running by OwnTest.running; val at by OwnTest.at
    val report = remember(running, OwnTest.report.value) { OwnTest.last(ctx) }
    var copied by remember(report) { mutableStateOf(false) }
    Over(onClose) {
        Text(if (OwnTest.inApps.value) "A test in your apps" else "A test on this phone", color = Nova.Text, fontFamily = Nova.Serif, fontSize = 28.hs)
        if (!running) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((k, name) in listOf(0 to "The basics", 1 to "The hard exam", 2 to "Your apps")) if ((if (OwnTest.inApps.value) 2 else if (OwnTest.hard.value) 1 else 0) == k) PinkPill(name) {} else QuietPill(name) { OwnTest.choose(k == 2, k == 1) }
        }
        val left = OwnTest.marks.filter { !it.putBack }
        when {
            running -> Text("She's busy: $at. Leave the phone alone for a moment, or tap Stop at the top.", color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
            report.isEmpty() && OwnTest.inApps.value -> Text("Three small things in each app you have: open it, search for “red panda”, and play or scroll one video. About three to five minutes.\n\nShe only looks. Like, follow, comment, share, post, send and your chats are blocked for her while the test runs, and she can type nothing but “red panda”. That search and one video can show up in your history there. Your music may stop. Don't touch the phone while she's busy; tap Stop at the top to end it.",
                color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
            report.isEmpty() && OwnTest.hard.value -> Text("About twelve jobs, four to seven minutes, and other ones every time: two things in one sentence, changing your mind halfway, something that follows on from the last one, “if this, then that”, two apps at once, and settings she has to find.\n\nShe gets a mark out of 10, and the phone decides, not her. Everything is put back; nothing is sent, bought or typed to anyone. What goes wrong you can let her practise afterwards. Keep the phone unlocked and leave it alone until she's done." + HardTest.marks(ctx).takeLast(6).let { if (it.isEmpty()) "" else "\n\nHer marks so far: ${it.joinToString(", ")}" },
                color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
            report.isEmpty() -> Text("Twelve small jobs, about three minutes: dark mode, auto-rotate, sounds, screen timeout, brightness, volume, a list, a reminder, three questions and opening the calculator.\n\nThe phone itself says if each one worked, and she puts everything back. She sends, buys and deletes nothing. Don't touch the phone while she's busy.",
                color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
            else -> {
                Text("This is everything that's in it. Names, messages and keys are left out. Nothing is sent until you do it yourself.", color = ink(0xFFD9BFD8), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 8.dp))
                if (left.isNotEmpty()) Text("⚠ She couldn't put this back, please check it: ${left.joinToString(", ") { it.say }}.", color = ink(0xFFFFC27A), fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
                Column(Modifier.padding(top = 10.dp).fillMaxWidth().weight(1f, fill = false).heightIn(max = 380.dp).clip(RoundedCornerShape(14.dp)).background(Nova.Glass).verticalScroll(rememberScrollState()).padding(10.dp)) {
                    Text(report, color = ink(0xFFE4D8EE), fontSize = 11.sp, lineHeight = 15.sp, fontFamily = Nova.Sans)
                }
            }
        }
        if (!running && at.isNotEmpty()) Text(at, color = ink(0xFFFFC27A), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!running && report.isEmpty()) PinkPill("Start the test") { OwnTest.start(ctx.applicationContext) }
            if (!running && report.isNotEmpty()) {
                PinkPill(if (copied) "Copied ✓" else "Copy for Claude") { copy(ctx, report); copied = true }
                QuietPill("Share") { send(ctx, "Nova's test", report) }
            }
            if (running || report.isEmpty()) QuietPill("Close", onClose)
        }
        val n by OwnTest.misses
        if (!running && report.isNotEmpty() && n > 0) Row(Modifier.padding(top = 8.dp)) { QuietPill("Practise what went wrong ($n)") { OwnTest.practise(ctx.applicationContext) } }
        if (!running && report.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietPill("Test again") { OwnTest.start(ctx.applicationContext) }
            QuietPill("Close", onClose)
        }
    }
}
