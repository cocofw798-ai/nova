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
        val s = norm(said).removePrefix("hey ").removePrefix("nova ").trim()
        return all(c).firstOrNull { r ->
            r.enabled && ((r.phrase.isNotBlank() && s == norm(r.phrase)) ||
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
        Agent.run(r.task, Agent.configFrom(c), byVoice = spoken)
    }

    // ---------- Timed routines ----------

    private fun matchesDay(days: String, dow: Int): Boolean = when (days) {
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
        if (r != null && r.enabled) {
            if (Agent.running.value) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Routines.run(ctx, r) }, 60_000)
            } else Routines.run(ctx, r)
        }
        Routines.schedule(ctx)
    }
}
