package com.avenor.nova

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import com.avenor.nova.OwnTest.Try
import kotlin.math.abs
import kotlin.random.Random

/**
 * The harder exam, on YOUR phone: jobs with two halves, a change of mind, a follow-up, a condition, two apps at once and settings she
 * has to find. Other numbers every time. The phone gives the marks, everything is put back, and nothing of yours is read out or sent.
 */
object HardTest {
    private fun prefs(c: Context) = c.getSharedPreferences("nova_owntest", Context.MODE_PRIVATE)
    private fun sys(c: Context, key: String): Int? = runCatching { Settings.System.getInt(c.contentResolver, key) }.getOrNull()
    private fun has(answer: String, vararg n: Int) = n.any { Regex("(?<![\\d.,])$it(?![\\d]|[.,]\\d)").containsMatchIn(answer) }

    internal fun tries(c: Context, apps: Map<String, String>, r: Random = Random(System.nanoTime())): List<Try> {
        val out = ArrayList<Try>()
        val am = c.getSystemService(AudioManager::class.java); val music = AudioManager.STREAM_MUSIC; val loud = am.getStreamVolume(music); val max = am.getStreamMaxVolume(music)
        fun vol() = am.getStreamVolume(music)
        fun near(p: Int) = abs(vol() * 100f / max - p) <= 100f / max
        fun quiet() { runCatching { am.setStreamVolume(music, loud, 0) } }
        fun dark() = c.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val (v1, v2, v3) = listOf(20, 30, 40, 50, 60).shuffled(r)

        val saving = c.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true; val was = dark()
        if (!saving) out.add(Try("turn ${if (was) "off" else "on"} dark mode and set the volume to $v1%", true, { "turn ${if (was) "on" else "off"} dark mode" }, ::quiet, { dark() == was && vol() == loud }, par = 15) { (dark() != was && near(v1)) to "dark mode is ${if (dark()) "on" else "off"}, the volume is ${vol() * 100 / max}%" })
        out.add(Try("set the volume to $v2%, no wait, make it $v3%", true, cleanup = ::quiet, same = { vol() == loud }, par = 8) { near(v3) to "the volume is ${vol() * 100 / max}%" })

        val lists = Lists.all(c); fun undoLists() { Lists.restore(c, lists) }
        fun same() = Lists.all(c) == lists
        fun on(word: String) = Lists.all(c).filterKeys { word in it.lowercase() && it !in lists.keys }.values.flatten().filter { !it.done }.map { it.text.lowercase() }
        fun saw(l: List<String>) = if (l.isEmpty()) "no such list" else "on the list: ${l.joinToString()}"
        val food = listOf("bread", "jam", "stars", "honey", "rice", "tea").shuffled(r)
        out.add(Try("take ${food[1]} off again and add ${food[3]}", false, cleanup = ::undoLists, same = ::same, first = "start a list called moon picnic with ${food[0]}, ${food[1]} and ${food[2]}", par = 15) { val l = on("picnic"); (l.toSet() == setOf(food[0], food[2], food[3])) to saw(l) })
        val pct = Stats.battery(c).percent; val line = if (pct in 35..65) 80 else 50
        out.add(Try("if my battery is above $line%, start a list called moon trip with rope, and otherwise one with candles", false, cleanup = ::undoLists, same = ::same, par = 15) { val l = on("trip"); (l == listOf(if (pct > line) "rope" else "candles")) to "the battery is at $pct%; ${saw(l)}" })
        val n = listOf(120, 150, 240, 260, 350, 420).random(r); val p = listOf(15, 18, 35, 45).random(r); val sum = n * p / 100.0
        out.add(Try("what's $p% of $n? Put just the answer on a list called moon sums", false, cleanup = ::undoLists, same = ::same, par = 15) { val l = on("sums"); l.any { x -> Regex("\\d+(?:[.,]\\d+)?").find(x)?.value?.replace(',', '.')?.toDoubleOrNull()?.let { abs(it - sum) < 0.01 } == true } to "it's ${if (sum % 1 == 0.0) sum.toInt() else sum}; ${saw(l)}" })

        val ids = Reminders.all(c).map { it.id }.toSet(); fun mine() = Reminders.all(c).filter { it.id !in ids }
        val h = 2 + r.nextInt(4)
        out.add(Try("actually, make that an hour later", false, cleanup = { mine().forEach { Reminders.delete(c, it.id) } }, same = { mine().isEmpty() }, first = "remind me in $h hours to call the moon", par = 10) {
            val m = mine(); val left = m.singleOrNull()?.let { (it.at - System.currentTimeMillis()) / 60_000 }; (left != null && abs(left - (h + 1) * 60) <= 6) to if (m.isEmpty()) "no reminder" else if (m.size > 1) "${m.size} reminders instead of one" else "it rings in $left minutes, asked: ${(h + 1) * 60}" })
        val eyes = Watch.all(c).map { it.id }.toSet(); val low = maxOf(5, minOf(pct - 8, listOf(12, 17, 22).random(r)))
        if (pct > 14) out.add(Try("tell me when my battery drops below $low%", false, cleanup = { Watch.all(c).filter { it.id !in eyes }.forEach { Watch.delete(c, it.id) } }, same = { Watch.all(c).all { it.id in eyes } }, par = 8) {
            val w = Watch.all(c).filter { it.id !in eyes }.map { it.plan }; w.any { it.on == WatchWords.On.Low && it.percent == low } to if (w.isEmpty()) "she isn't keeping an eye on anything new" else "she's keeping an eye on: ${w.joinToString { WatchWords.event(it) }}" })

        // Two apps that have nothing of yours on the screen.
        fun app(x: String) = apps.entries.firstOrNull { Regex("(?i)^(?:$x)$").matches(it.value) }
        val clock = app("clock|klok"); val calc = app("calculator|rekenmachine")
        if (clock != null && calc != null) { val (a, b) = if (r.nextBoolean()) clock to calc else calc to clock
            fun two() = AgentService.instance?.let { s -> runCatching { Split.halves(s).let { l -> Split.known(l, a.key, b.key) ?: l } }.getOrNull() }.orEmpty()
            out.add(Try("put the ${a.value.lowercase()} on top and the ${b.value.lowercase()} below", false, cleanup = { runCatching { c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, same = { true }, par = 15) {
                val l = two(); (l.map { it.pkg } == listOf(a.key, b.key)) to if (l.size < 2) "there aren't two halves on the screen" else if (l[0].pkg == a.key) "both there, the ${a.value.lowercase()} on top" else "both there, but the wrong way round" }) }

        // Settings she has to find. Only the ones this phone tells her the state of.
        fun flip(name: String, now: () -> Int?): Try? { val w = now() ?: return null; val on = w != 1
            return Try("turn ${if (on) "on" else "off"} $name", true, { "turn ${if (on) "off" else "on"} $name" }, same = { now() == w }, par = 25) { val v = now(); ((v == 1) == on) to "$name is ${if (v == 1) "on" else "off"}" } }
        out += listOfNotNull(flip("mono audio") { sys(c, "master_mono") }, flip("the sound when I lock the screen") { sys(c, "lockscreen_sounds_enabled") },
            if (sys(c, Settings.System.TIME_12_24) == null) null else flip("the 24-hour clock") { if (android.text.format.DateFormat.is24HourFormat(c)) 1 else 0 },
            // Newer Androids still remember it, but only a Samsung still has the switch.
            if (!Samsung.isSamsung) null else flip("vibrate when ringing") { sys(c, Settings.System.VIBRATE_WHEN_RINGING) }).shuffled(r).take(3)

        val s = runCatching { android.os.StatFs(android.os.Environment.getDataDirectory().path) }.getOrNull(); val gb = (s?.availableBytes ?: 0L) / 1e9
        val model = listOf(Build.MODEL, Regex("(?i)[a-z]\\d+").find(runCatching { Settings.Global.getString(c.contentResolver, "device_name") }.getOrNull().orEmpty())?.value.orEmpty()).filter { it.length > 1 }
        out += listOf(
            Try("how much space is left on my phone, and how full is the battery?", false, par = 25) { a -> val now = Stats.battery(c).percent; val room = Regex("(\\d+(?:[.,]\\d+)?) ?(?:GB|GiB|gigabytes)", RegexOption.IGNORE_CASE).findAll(a).any { m -> m.groupValues[1].replace(',', '.').toDouble().let { it in gb * 0.85 - 1..gb * 1.12 + 1 } }
                (room && has(a, now - 1, now, now + 1)) to "about ${gb.toInt()} GB is free, the battery is at $now%" },
            Try("which phone is this, which Android does it have, and is dark mode on?", false, par = 25) { a -> val d = dark(); (model.any { a.contains(it, true) } && has(a, Build.VERSION.RELEASE.substringBefore('.').toIntOrNull() ?: 0) && (if (d) Regex("(?i)dark (?:mode|theme)[^.]{0,20}\\b(?:on|enabled|active)\\b|\\byes\\b") else Regex("(?i)dark (?:mode|theme)[^.]{0,20}\\b(?:off|disabled|not)\\b|\\bno\\b|light (?:mode|theme)")).containsMatchIn(a)) to "${Build.MODEL}, Android ${Build.VERSION.RELEASE}, dark mode ${if (d) "on" else "off"}" },
        ).shuffled(r).take(1)
        return out.shuffled(r)
    }

    /** Seven points for doing it, three for doing it in time, like in her exam at night. */
    internal fun points(m: OwnTest.Mark): Double = if (m.ok != true) 0.0 else 7 + (if (m.secs <= m.par) 3.0 else (3.0 - 3.0 * (m.secs - m.par) / (2.0 * m.par)).coerceAtLeast(0.0))
    internal fun grade(l: List<OwnTest.Mark>): Double { val x = l.filter { it.ok != null }; return if (x.isEmpty()) 0.0 else Math.round(x.sumOf { points(it) } / x.size * 10) / 10.0 }

    /** Her marks on this phone so far, the newest last. */
    fun marks(c: Context): List<Double> = prefs(c).getString("hard_marks", "").orEmpty().split(' ').mapNotNull { it.toDoubleOrNull() }
    internal fun add(c: Context, g: Double) = prefs(c).edit().putString("hard_marks", (marks(c) + g).takeLast(12).joinToString(" ")).apply()
}
