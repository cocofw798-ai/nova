package com.avenor.nova

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.Calendar

/**
 * "Make it 8 instead", right after an alarm: the old one off, the new one on, without opening the clock and without an AI.
 * (That took her 74 seconds.) Only when the phone itself says that the old one is really gone; otherwise she does it by
 * looking, as before.
 */
object Alarms {
    data class Last(val h: Int, val m: Int, val label: String, val time: Long)
    /** The one she set last, when it rings once. */
    @Volatile internal var last: Last? = null

    private val TIME = Regex("(?i)(?<![\\d.:])(\\d{1,2})(?:[.:](\\d{2}))?(?: ?(am|pm|a\\.m\\.|p\\.m\\.))?(?![\\d:%])(?! ?(?:min|hour|sec|percent|days?))")
    private val SAY = Regex("(?i)^\\s*(?:(?:no+|nope|wait|sorry|actually|hmm+|oh|and|please|can you),? +)*(?:(?:make|set|put|change|move) (?:it|that|the alarm)(?: to| at| for)? )?(?:at )?\\d{1,2}(?:[.:]\\d{2})?(?: ?[ap]\\.?m\\.?)?(?: (?:instead|rather|then|please|is better|is fine|is enough))*[.!? ]*$")
    /** Only another time for the alarm of the job before, nothing else. */
    internal fun asks(said: String, before: String) = SAY.matches(said) && Regex("(?i)\\b(alarm|wake me)\\b").containsMatchIn(before)

    /** The new time. "8" after an alarm for 19:30 is 20:00: the one nearest to the old time. Null when that's a guess. */
    internal fun time(said: String, h: Int, m: Int): Pair<Int, Int>? {
        val t = TIME.findAll(said).toList().singleOrNull() ?: return null
        val n = t.groupValues[1].toInt(); val min = t.groupValues[2].ifEmpty { "0" }.toInt(); val half = t.groupValues[3].lowercase().take(1)
        if (n > 23 || min > 59 || half.isNotEmpty() && n !in 1..12) return null
        if (half.isNotEmpty()) return (n % 12 + if (half == "p") 12 else 0) to min
        if (n == 0 || n > 12 || t.groupValues[1].startsWith("0")) return n to min
        val was = h * 60 + m
        fun away(x: Int): Int { val d = Math.floorMod(x * 60 + min - was, 1440); return minOf(d, 1440 - d) }
        val (near, far) = listOf(n % 12, n % 12 + 12).sortedBy { away(it) }
        return if (away(near) <= 5 * 60 && away(far) - away(near) >= 120) near to min else null
    }

    private fun rings(h: Int, m: Int) = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
    private fun next(c: Context) = c.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime ?: 0L
    private fun isAt(c: Context, h: Int, m: Int) = kotlin.math.abs(next(c) - rings(h, m)) < 60_000
    private suspend fun until(ms: Long, ok: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (ok()) return true; delay(100) }; return ok() }

    /** What she did, or null: then nothing has changed, or she couldn't see that it did, and an AI takes a look. */
    suspend fun move(c: Context, said: String): String? {
        val o = last?.takeIf { System.currentTimeMillis() - it.time < Talk.FRESH } ?: return null
        val (h, m) = time(said, o.h, o.m) ?: return null
        // Another alarm rings before this one: then the phone can't tell her whether the old one is really gone.
        // And the new one has to be on the same day as the old one.
        if (h == o.h && m == o.m || !isAt(c, o.h, o.m) || AlarmDays.next(h, m) != AlarmDays.next(o.h, o.m)) return null
        val off = Intent(AlarmClock.ACTION_DISMISS_ALARM).putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
            .putExtra(AlarmClock.EXTRA_HOUR, if (o.h % 12 == 0) 12 else o.h % 12).putExtra(AlarmClock.EXTRA_MINUTES, o.m).putExtra(AlarmClock.EXTRA_IS_PM, o.h >= 12).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { c.startActivity(off) }.isFailure || !until(3000) { !isAt(c, o.h, o.m) }) return null
        val r = Skills.run(c, "set_alarm", JSONObject().put("hour", h).put("minute", m).put("label", o.label))
        if (!r.startsWith("Alarm set") || !until(3000) { isAt(c, h, m) } && next(c) !in 1..rings(h, m)) return null
        return r.trimEnd('.') + ". The one for %02d:%02d is off.".format(o.h, o.m)
    }
}
