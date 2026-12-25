package com.avenor.nova

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Routines: a task Nova runs when you say a phrase ("goodnight") or at a time
 * ("every weekday at 8:00"). The task is plain words, done like any other request.
 */
object Routines {
    data class Routine(
        val id: Long, val name: String, val task: String,
        val phrase: String, val time: String, val days: String, val enabled: Boolean,
    ) {
        fun triggerText(): String = buildList {
            if (phrase.isNotBlank()) add("Say \"$phrase\"")
            if (time.isNotBlank()) add(daysText() + " at " + time)
        }.joinToString(" · ").ifEmpty { "Run it by name" }

        private fun daysText() = when (days) { "weekdays" -> "Weekdays"; "weekends" -> "Weekends"; "daily", "" -> "Every day"; else -> days }
    }

    /** Ready-made ones: every part is done by hand, so they run fast and use no AI. */
    val IDEAS = listOf(
        "When I say goodnight, turn on do not disturb, set the brightness to 10% and set an alarm for 7:00",
        "Every weekday at 7:30, turn off do not disturb and give me my brief",
        "When I say movie time, turn on do not disturb, set the brightness to 40% and the volume to 60%",
        "When I say I'm driving, set the volume to 80% and open Maps",
    )

    val version = mutableIntStateOf(0)
    private var list: MutableList<Routine>? = null
    private fun file(c: Context) = File(c.filesDir, "nova_routines.json")

    @Synchronized
    private fun load(c: Context): MutableList<Routine> {
        list?.let { return it }
        val l = ArrayList<Routine>()
        runCatching {
            val arr = JSONArray(file(c).readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                l.add(Routine(o.getLong("id"), o.getString("name"), o.getString("task"), o.optString("phrase"),
                    o.optString("time"), o.optString("days", "daily"), o.optBoolean("on", true)))
            }
        }
        list = l
        return l
    }

    @Synchronized
    private fun save(c: Context) {
        val arr = JSONArray()
        load(c).forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("task", it.task).put("phrase", it.phrase)
                .put("time", it.time).put("days", it.days).put("on", it.enabled))
        }
        runCatching { file(c).writeText(arr.toString()) }
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
        schedule(c)
    }

    fun all(c: Context): List<Routine> = synchronized(this) { load(c).toList() }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").replace(Regex("\\s+"), " ").trim()

    /** The routine this request starts, if any ("goodnight", "run my morning routine"). */
    fun byPhrase(c: Context, said: String): Routine? {
        val s = norm(said).removePrefix("hey ").removePrefix("nova ").removeSuffix(" nova").trim()
        fun String.tight() = replace(" ", "").replace("'", "") // "good night" and "goodnight" are the same thing to say
        return all(c).firstOrNull { r ->
            r.enabled && ((r.phrase.isNotBlank() && s.tight() == norm(r.phrase).tight()) ||
                s == "run ${norm(r.name)}" || s == "start ${norm(r.name)}" || s == "run my ${norm(r.name)}" ||
                s == "${norm(r.name)} routine" || s == "run ${norm(r.name)} routine" || s == "run my ${norm(r.name)} routine")
        }
    }

    fun add(c: Context, name: String, task: String, phrase: String, time: String, days: String): String {
        val t = time.trim()
        if (t.isNotEmpty() && !Regex("^\\d{1,2}:\\d{2}$").matches(t)) return "Time must look like 08:00."
        if (phrase.isBlank() && t.isEmpty()) return "A routine needs a phrase to say or a time."
        val clean = if (t.isEmpty()) "" else t.split(':').let { "%02d:%02d".format(it[0].toInt().coerceIn(0, 23), it[1].toInt().coerceIn(0, 59)) }
        synchronized(this) {
            val l = load(c)
            l.removeAll { norm(it.name) == norm(name) }
            l.add(Routine(System.currentTimeMillis(), name.trim().ifEmpty { "Routine" }, task.trim(), phrase.trim(), clean,
                days.trim().lowercase().ifEmpty { "daily" }, true))
        }
        save(c)
        return "Saved routine \"$name\"."
    }

    private val WHEN = Regex("(?i)^(?:(?:please )?(?:make|create|add|save|set up)(?: me)?(?: a| an)?(?: new)? routine:? ?(?:that |where |so that |and )?)?(?:when(?:ever)?|if) i say [\"“']?(.{2,30}?)[\"”']?(?:,| then) ?(?:then )?(.{4,300})$")
    private val EVERY = Regex("(?i)^(?:(?:please )?(?:make|create|add|save|set up)(?: me)?(?: a| an)?(?: new)? routine:? ?(?:that |where |so that |and )?)?(?:every|each) ?(day|morning|evening|night|weekday|weekend|(?:(?:mon|tues|wednes|thurs|fri|satur|sun)day(?:,? and |, ?)?)+)s? at (\\d{1,2})[:.](\\d{2}),? (.{4,300})$")

    /**
     * "When I say goodnight, turn on do not disturb and set an alarm for 7:00": saved right away, no AI.
     * Without the word "routine" only when every part is a job she does by hand; otherwise her AI decides what was meant.
     */
    internal fun fromWords(said: String): Routine? {
        val t = said.trim().trimEnd('.', '!').replace(Regex("(?i)^(hey |hi |ok )?nova,? "), "")
        fun sure(task: String) = Regex("(?i)^\\W*(please )?(make|create|add|save|set up).{0,12}routine").containsMatchIn(t) || Smarts.handParts(task) != null
        WHEN.find(t)?.let { m ->
            val (phrase, task) = m.destructured
            return if (sure(task)) Routine(0, phrase.trim().replaceFirstChar { it.uppercase() }, tidy(task), phrase.trim(), "", "daily", true) else null
        }
        EVERY.find(t)?.let { m ->
            val (day, h, min, task) = m.destructured
            if (h.toInt() > 23 || min.toInt() > 59 || !sure(task)) return null
            val d = day.lowercase()
            // "every evening at 8:00" is 20:00, "every night at 11:00" is 23:00.
            val hour = if (d in setOf("evening", "night") && h.toInt() in 5..11) h.toInt() + 12 else h.toInt()
            val days = when (d) { "day", "morning", "evening", "night" -> "daily"; "weekday" -> "weekdays"; "weekend" -> "weekends"; else -> Regex("[a-z]+day").findAll(d).joinToString(",") { it.value.take(3) } }
            val name = if (Regex("(?i)brief").containsMatchIn(task)) "Morning brief" else "Every $d at $h:$min"
            return Routine(0, name, tidy(task), "", "%02d:%02d".format(hour, min.toInt()), days, true)
        }
        return null
    }
    private fun tidy(task: String) = task.trim().replaceFirstChar { it.uppercase() }

    /** Saves a routine said in plain words, and says so; null when it isn't one. */
    fun addFromWords(c: Context, said: String): String? {
        val r = fromWords(said) ?: return null
        val saved = add(c, r.name, r.task, r.phrase, r.time, r.days)
        if (!saved.startsWith("Saved")) return saved
        return if (r.phrase.isNotBlank()) "Saved! Say \"${r.phrase}\" and I'll do this: ${r.task}." else "Saved! ${r.triggerText()} I'll do this: ${r.task}."
    }

    fun delete(c: Context, id: Long) {
        synchronized(this) { load(c).removeAll { it.id == id } }
        save(c)
    }

    fun deleteByName(c: Context, name: String): String {
        val n: Int
        synchronized(this) {
            val l = load(c); val before = l.size
            l.removeAll { norm(it.name) == norm(name) || norm(it.name).contains(norm(name)) }
            n = before - l.size
        }
        if (n > 0) save(c)
        return if (n > 0) "Deleted." else "No routine called \"$name\"."
    }

    fun setEnabled(c: Context, id: Long, on: Boolean) {
        synchronized(this) {
            val l = load(c); val i = l.indexOfFirst { it.id == id }
            if (i >= 0) l[i] = l[i].copy(enabled = on)
        }
        save(c)
    }

    fun describeAll(c: Context): String = all(c).let { l ->
        if (l.isEmpty()) "No routines yet."
        else l.joinToString("\n") { "${it.name} (${it.triggerText()}${if (!it.enabled) ", off" else ""}): ${it.task}" }
    }

    /** Runs a routine now (from a tap, a phrase or its alarm). */
    fun run(c: Context, r: Routine, spoken: Boolean = true) {
        Agent.init(c)
        ActivityLog.log("task", "Routine: ${r.name}")
        if (!Agent.running.value) Agent.quietRun = true
        Agent.run(r.task, Agent.configFrom(c), byVoice = spoken)
    }

    // ---------- Timed routines ----------

    private fun locked(c: Context): Boolean {
        val km = c.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        val pm = c.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        return km.isKeyguardLocked || !pm.isInteractive
    }

    /** Can this run with the screen off? A brief or the volume can; opening settings pages can't. */
    internal fun screenless(task: String, silence: Boolean): Boolean = Smarts.handJobs(task)?.all {
        it.screenless || (silence && it is Smarts.Hand.Switch && it.names.contains("do not disturb"))
    } == true

    private const val WAIT_MAX = 2 * 3_600_000L
    private fun prefs(c: Context) = c.getSharedPreferences("nova_routines", Context.MODE_PRIVATE)

    /**
     * Its time has come: run it now, or once the phone is unlocked when it needs the screen (up to 2 hours later).
     * [own]: not one of your routines but something you asked her to do when something happened ([Watch]).
     */
    fun due(c: Context, r: Routine, tries: Int = 0, own: Boolean = false) {
        // She's busy, or waiting for a yes or no: a minute later, not dropped (and never taken for the answer).
        if (Agent.running.value || Agent.pending.value != null) {
            if (tries < 10) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ due(c, r, tries + 1, own) }, if (tries == 0) 15_000 else 60_000)
            else ActivityLog.log("warn", "Routine ${r.name} skipped: I was busy for 10 minutes")
            return
        }
        if (locked(c) && !screenless(r.task, Focus.canSilence(c))) {
            waits(c, waits(c).filter { it.getLong("id") != r.id } + JSONObject().put("id", r.id).put("at", System.currentTimeMillis()).apply { if (own) put("name", r.name).put("task", r.task) })
            ActivityLog.log("info", "Routine ${r.name} waits until the phone is unlocked")
            Nudges.notify(c, r.name, if (own) "I'll do it as soon as you unlock your phone: ${r.task}." else "It's time for \"${r.name}\". Unlock your phone and I'll do it.", WAIT_NOTE)
            return
        }
        Agent.announceAs = r.name
        run(c, r)
    }
    private const val WAIT_NOTE = 7311
    private fun waits(c: Context): List<JSONObject> = runCatching { JSONArray(prefs(c).getString("waits", "[]")).let { a -> (0 until a.length()).map { a.getJSONObject(it) } } }.getOrDefault(emptyList())
    private fun waits(c: Context, l: List<JSONObject>) { waiting = l.isNotEmpty(); prefs(c).edit().putString("waits", JSONArray(l.takeLast(6)).toString()).apply() }

    /** Is a routine waiting for the unlock? (Kept in memory, so it costs nothing to ask on every screen change.) */
    @Volatile private var waiting: Boolean? = null

    /**
     * Do what was waiting for the unlock, if the phone is really unlocked now. Called on Android's "unlocked"
     * signal and on every new screen: found on the test phone, that signal can come before the lock is gone, or not at all.
     */
    fun unlocked(c: Context) {
        if (waiting == null) waiting = waits(c).isNotEmpty()
        if (waiting != true || locked(c)) return
        val l = waits(c); waits(c, emptyList())
        (c.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel(WAIT_NOTE)
        l.filter { System.currentTimeMillis() - it.optLong("at") <= WAIT_MAX }.forEachIndexed { i, o ->
            val id = o.getLong("id")
            val own = o.has("task")
            val r = if (own) Routine(id, o.optString("name"), o.getString("task"), "", "", "daily", true) else all(c).firstOrNull { it.id == id && it.enabled } ?: return@forEachIndexed
            // Two at once: the second one starts when the first is done ([due] waits for that).
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ due(c, r, own = own) }, 1200L + i * 2500L)
        }
    }

    internal fun matchesDay(days: String, dow: Int): Boolean = when (days) {
        "", "daily", "every day" -> true
        "weekdays" -> dow in Calendar.MONDAY..Calendar.FRIDAY
        "weekends" -> dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
        else -> {
            val names = mapOf("sun" to Calendar.SUNDAY, "mon" to Calendar.MONDAY, "tue" to Calendar.TUESDAY, "wed" to Calendar.WEDNESDAY,
                "thu" to Calendar.THURSDAY, "fri" to Calendar.FRIDAY, "sat" to Calendar.SATURDAY)
            days.split(',', ' ').mapNotNull { names[it.trim().take(3)] }.let { it.isEmpty() || dow in it }
        }
    }

    private fun nextTime(r: Routine): Long? {
        if (!r.enabled || r.time.isBlank()) return null
        val (h, m) = r.time.split(':').map { it.toInt() }
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        repeat(8) {
            if (cal.timeInMillis > System.currentTimeMillis() + 30_000 && matchesDay(r.days, cal.get(Calendar.DAY_OF_WEEK))) return cal.timeInMillis
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    private fun intent(c: Context, id: Long) = PendingIntent.getBroadcast(
        c, (id % Int.MAX_VALUE).toInt(), Intent(c, RoutineReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** (Re)sets the alarm for every timed routine. */
    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        all(c).forEach { r ->
            val pi = intent(c, r.id)
            am.cancel(pi)
            nextTime(r)?.let { am.setWindow(AlarmManager.RTC_WAKEUP, it, 3 * 60_000L, pi) }
        }
    }
}

/** Fires timed routines, and sets them up again after the phone restarts. */
class RoutineReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) { Routines.schedule(ctx); return }
        val id = intent.getLongExtra("id", -1)
        val r = Routines.all(ctx).firstOrNull { it.id == id }
        if (r != null && r.enabled) { Agent.init(ctx); Routines.due(ctx.applicationContext, r) }
        Routines.schedule(ctx)
    }
}
