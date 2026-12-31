package com.avenor.nova

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import java.util.Calendar

/** Numbers for the dashboard, all read from the phone itself. */
object Stats {
    val version = mutableIntStateOf(0)
    private const val BATTERY_EVERY = 15 * 60_000L

    private fun p(ctx: Context) = ctx.getSharedPreferences("nova_stats", Context.MODE_PRIVATE)

    // ---- Battery ----

    data class Battery(val percent: Int, val charging: Boolean)

    fun battery(ctx: Context): Battery {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val sticky = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        // The same number as in the status bar, so the two never disagree.
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return Battery(pct, status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }

    /** Called now and then (Nova's service sees lots of events); keeps one reading every 15 minutes. */
    fun sampleBattery(ctx: Context, force: Boolean = false) {
        val prefs = p(ctx)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("bat_last", 0) < BATTERY_EVERY) return
        val arr = runCatching { JSONArray(prefs.getString("bat", "[]")) }.getOrDefault(JSONArray())
        val out = JSONArray()
        val dayAgo = now - 24 * 3600_000L
        for (i in 0 until arr.length()) {
            val o = arr.getJSONArray(i)
            if (o.getLong(0) > dayAgo) out.put(o)
        }
        out.put(JSONArray().put(now).put(battery(ctx).percent))
        prefs.edit().putString("bat", out.toString()).putLong("bat_last", now).apply()
        version.intValue++
    }

    /** Battery readings of the last 24 hours, oldest first (time, percent). */
    fun batteryHistory(ctx: Context): List<Pair<Long, Int>> {
        val arr = runCatching { JSONArray(p(ctx).getString("bat", "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).map { arr.getJSONArray(it).let { o -> o.getLong(0) to o.getInt(1) } }
    }

    // ---- Tasks Nova did ----

    fun taskDone(ctx: Context) {
        val key = "tasks_" + dayKey(0)
        p(ctx).edit().putInt(key, p(ctx).getInt(key, 0) + 1).apply()
        // No AI answered since this job began: she did it herself.
        if (Agent.taskStarted.longValue > 0 && Router.lastCall < Agent.taskStarted.longValue) "alone_".plus(dayKey(0)).let { p(ctx).edit().putInt(it, p(ctx).getInt(it, 0) + 1).apply() }
        version.intValue++
    }

    fun today(ctx: Context): Pair<Int, Int> = p(ctx).getInt("tasks_" + dayKey(0), 0) to p(ctx).getInt("alone_" + dayKey(0), 0)

    /** Tasks per day for the last 7 days, oldest first. */
    fun tasksWeek(ctx: Context): List<Int> = (6 downTo 0).map { p(ctx).getInt("tasks_" + dayKey(it), 0) }

    private fun dayKey(daysAgo: Int): String {
        val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysAgo) }
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    // ---- Storage ----

    data class Storage(val usedGb: Float, val totalGb: Float)

    fun storage(): Storage {
        val s = StatFs(Environment.getDataDirectory().path)
        val total = s.totalBytes / 1e9f
        val free = s.availableBytes / 1e9f
        return Storage(total - free, total)
    }

    // ---- Alarm ----

    fun nextAlarm(ctx: Context): Long? =
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock?.triggerTime
}
