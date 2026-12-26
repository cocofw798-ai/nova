package com.avenor.nova

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Rings at the minute it should, also when the phone has been lying still for hours. */
object Exact {
    fun set(c: Context, at: Long, pi: PendingIntent) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }.onSuccess { return }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }
}

/**
 * "Remind me tonight at 9 to charge my phone": her own reminders, no AI and no other app needed.
 * (Found on the test phone: she used to open the calendar for this, didn't save the event, and said it was set.)
 */
object Reminders {
    /** [days]: "" once, or like a routine: daily, weekdays, weekends, "mon". */
    data class Reminder(val id: Long, val text: String, val at: Long, val days: String = "")

    val version = mutableIntStateOf(0)
    private var list: MutableList<Reminder>? = null
    private fun file(c: Context) = File(c.filesDir, "nova_reminders.json")

    @Synchronized
    private fun load(c: Context): MutableList<Reminder> = list ?: ArrayList<Reminder>().also { l ->
        runCatching { val a = JSONArray(file(c).readText()); for (i in 0 until a.length()) a.getJSONObject(i).let { l.add(Reminder(it.getLong("id"), it.getString("t"), it.getLong("at"), it.optString("d"))) } }
        list = l
    }
    private fun save(c: Context) {
        runCatching {
            val tmp = File(c.filesDir, "nova_reminders.tmp")
            tmp.writeText(JSONArray().apply { load(c).forEach { put(JSONObject().put("id", it.id).put("t", it.text).put("at", it.at).put("d", it.days)) } }.toString()); tmp.renameTo(file(c))
        }
        Agent.onMain { version.intValue++ }
    }
    @Synchronized fun all(c: Context): List<Reminder> = load(c).sortedBy { it.at }
    @Synchronized internal fun reset(c: Context) { load(c).toList().forEach { cancel(c, it.id) }; list = ArrayList(); file(c).delete() }

    // ---------- Understanding it ----------

    private const val PART = "morning|afternoon|evening|night"
    private const val WEEK = "monday|tuesday|wednesday|thursday|friday|saturday|sunday"
    private val NUM = mapOf("a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "a couple of" to 2)
    private val LEAD = Regex("(?i)^(?:remind me|(?:set|make|add|create)(?: me)? (?:a |an )?reminder|reminder|don'?t let me forget)\\b[ ,:]*")
    private val TAIL_LEAD = Regex("(?i)^(.{4,40}?),? remind me (to .+|that .+|about .+)$")
    private val POLITE = Regex("(?i)^(?:hey |hi |ok |okay )?(?:nova[,!]? )?(?:(?:can|could|would|will) you )?(?:please )?")
    private val TOKENS = listOf(
        "in" to "in (?:(half an hour|an hour and a half)|(\\d{1,3}|${NUM.keys.sortedByDescending { it.length }.joinToString("|")}) ?(m|min|mins|minutes?|h|hrs?|hours?|days?|weeks?))",
        "every" to "(?:every ?(day|morning|evening|night|weekday|weekend|$WEEK)|(daily))",
        "at" to "(?:at|around) (?:(noon|midnight)|(\\d{1,2})(?:[:.](\\d{2}))? ?(am|pm|a\\.m\\.?|p\\.m\\.?|o'?clock)?)(?: (?:in the |at )($PART))?",
        "day" to "(?:(?:on |this )?(today|tonight|tomorrow|$WEEK)(?: ($PART))?|(?:this|in the) ($PART))",
    ).map { (k, r) -> Triple(k, Regex("(?i)^(?:$r)(?=$|[ ,])"), Regex("(?i)(?:^|[ ,])(?:$r)$")) }
    /** Cut off in the middle of something ("tickets for" tonight), or it depends on a place: her AI reads those. */
    private val HALF = Regex("(?i)\\b(?:for|at|on|in|the|of|about|until|before|by|next|this|every|from|and|after|to)$|\\bwhen i\\b|\\bif\\b|\\bas soon as\\b|" +
        // "20 minutes before everything in my calendar": that time has to be looked up first. (She once made one reminder of it, with those words.)
        "^(?:about |around |exactly )?(?:\\d{1,3}|half an|an?|the|${NUM.keys.joinToString("|")}) ?(?:m|mins?|minutes?|h|hrs?|hours?|days?|weeks?|night|evening|morning) (?:before|after|ahead|earlier|prior)\\b|\\b(?:in|on|from) (?:my|the) (?:calendar|agenda|schedule)\\b")

    /** What, when and how often, when it can be read without any doubt. The [Reminder.id] is still 0. */
    fun parse(said: String, now: Calendar = Calendar.getInstance()): Reminder? {
        val s = said.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ").replace(POLITE, "").replace(Regex("(?i) please$"), "").trim()
        val tail = if (LEAD.containsMatchIn(s)) null else TAIL_LEAD.find(s) ?: return null
        var rest = tail?.let { "${it.groupValues[1]} ${it.groupValues[2]}" } ?: s.replace(LEAD, "")
        val got = HashMap<String, List<String>>()
        while (true) {
            val (k, m) = TOKENS.firstNotNullOfOrNull { (k, a, b) -> if (k in got) null else (a.find(rest) ?: b.find(rest))?.let { k to it } } ?: break
            got[k] = m.groupValues.map { it.lowercase() }; rest = rest.removeRange(m.range).trim(' ', ',')
        }
        val named = Regex("(?i)^(?:to|that|about) ")
        if (got.isEmpty() || tail != null && !named.containsMatchIn(rest)) return null
        val text = rest.replace(named, "").trim(' ', ',', ':', '"')
        if (text.length !in 2..140 || HALF.containsMatchIn(text) || "in" in got && "every" in got) return null
        val (at, days) = whenIs(got, now) ?: return null
        return Reminder(0, text.replaceFirstChar { it.uppercase() }, at, days)
    }

    private fun whenIs(got: Map<String, List<String>>, now: Calendar): Pair<Long, String>? {
        val cal = (now.clone() as Calendar).apply { set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        var dayGiven = false
        got["in"]?.let { g ->
            val n = g[2].toIntOrNull() ?: NUM[g[2]] ?: 1
            val mins = when { g[1].startsWith("half") -> 30; g[1].isNotEmpty() -> 90; g[3].startsWith("m") -> n; g[3].startsWith("h") -> n * 60; else -> 0 }
            if (mins > 0) return if ("at" in got || "day" in got) null else now.timeInMillis + mins * 60_000L to ""
            if (n == 0 || "day" in got) return null
            cal.add(Calendar.DAY_OF_YEAR, if (g[3].startsWith("w")) n * 7 else n); dayGiven = true
            if ("at" !in got) return cal.timeInMillis to ""
        }
        val every = got["every"]?.let { it[1].ifEmpty { "day" } }
        val day = got["day"]?.get(1).orEmpty()
        if (every != null && day.isNotEmpty()) return null
        val part = got["at"]?.get(5).orEmpty().ifEmpty { got["day"]?.let { it[2].ifEmpty { it[3] } }.orEmpty() }.ifEmpty { if (day == "tonight") "night" else every?.takeIf { it in PART.split('|') }.orEmpty() }
        if (day == "tomorrow") { cal.add(Calendar.DAY_OF_YEAR, 1); dayGiven = true }
        val week = WEEK.split('|').indexOf(day).takeIf { it >= 0 }?.let { (it + 1) % 7 + 1 }
        if (week != null) { cal.add(Calendar.DAY_OF_YEAR, (week - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7); dayGiven = dayGiven || cal.get(Calendar.DAY_OF_YEAR) != now.get(Calendar.DAY_OF_YEAR) }

        val g = got["at"]
        val h0: Int; val min: Int
        if (g == null) {
            if (day == "today" && part.isEmpty()) return null // when today? her AI asks
            h0 = when (part) { "morning" -> 9; "afternoon" -> 15; "evening" -> 20; "night" -> if (every != null) 21 else 20; else -> if (every == "weekend") 10 else 9 }; min = 0
            // "Tonight", said after eight: in an hour.
            if (every == null && !dayGiven && week == null && part in setOf("evening", "night") && now.get(Calendar.HOUR_OF_DAY) in 20..22) return now.timeInMillis + 3_600_000L to ""
        } else if (g[1].isNotEmpty()) { h0 = if (g[1] == "noon") 12 else 24; min = 0 } else {
            val h = g[2].toInt(); min = g[3].ifEmpty { "0" }.toInt(); val ap = g[4].take(1).takeIf { it == "a" || it == "p" }
            if (h > 23 || min > 59 || ap != null && h !in 1..12) return null
            h0 = when {
                ap == "a" -> h % 12
                ap == "p" -> h % 12 + 12
                h > 12 || h == 0 || g[2].startsWith("0") -> h
                part == "morning" -> h % 12
                part == "afternoon" || part == "evening" -> h % 12 + 12
                part == "night" -> if (h in 5..11) h + 12 else if (h == 12) 24 else h + 24 // "tonight at 2" is early tomorrow
                every != null || dayGiven -> if (h in 7..12) h else h + 12
                // Just "at 5": the next one that isn't in the middle of the night. She says the time back, so a mistake shows.
                else -> listOf(h, h + 12).firstOrNull { it in 7..23 && it * 60 + min > now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE) } ?: if (h in 7..12) h else h + 12
            }
        }
        cal.set(Calendar.HOUR_OF_DAY, h0 % 24); cal.set(Calendar.MINUTE, min); if (h0 >= 24) cal.add(Calendar.DAY_OF_YEAR, 1)
        if (every != null) {
            val days = when (every) { "day", "morning", "evening", "night" -> "daily"; "weekday" -> "weekdays"; "weekend" -> "weekends"; else -> every.take(3) }
            return next(cal.timeInMillis, days, now.timeInMillis) to days
        }
        if (cal.timeInMillis <= now.timeInMillis) when { day == "today" || day == "tonight" || dayGiven -> return null; week != null -> cal.add(Calendar.DAY_OF_YEAR, 7); else -> cal.add(Calendar.DAY_OF_YEAR, 1) }
        return cal.timeInMillis to ""
    }

    /** The first time after [now] on one of its [days], at the clock time of [at]. */
    internal fun next(at: Long, days: String, now: Long): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = at }
        val t = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, cal.get(Calendar.HOUR_OF_DAY)); set(Calendar.MINUTE, cal.get(Calendar.MINUTE)); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        repeat(9) { if (t.timeInMillis > now && Routines.matchesDay(days, t.get(Calendar.DAY_OF_WEEK))) return t.timeInMillis; t.add(Calendar.DAY_OF_YEAR, 1) }
        return t.timeInMillis
    }

    /** "today at 21:00", "tomorrow at 09:00", "Friday at 15:00", "every day at 09:00". */
    fun words(r: Reminder, now: Long = System.currentTimeMillis()): String {
        val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(r.at))
        if (r.days.isNotEmpty()) return when (r.days) { "daily" -> "every day"; "weekdays" -> "every weekday"; "weekends" -> "every weekend"; else -> r.days.split(',').joinToString(" and ") { d -> "every " + (WEEK.split('|').firstOrNull { it.startsWith(d.trim()) }?.replaceFirstChar { it.uppercase() } ?: d) } } + " at $hm"
        val left = r.at - now
        if (left in 0..59 * 60_000L) return ((left + 30_000) / 60_000).coerceAtLeast(1).let { "in $it minute${if (it == 1L) "" else "s"} ($hm)" }
        fun day(t: Long) = Calendar.getInstance().apply { timeInMillis = t; set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0) }.timeInMillis / 86_400_000L
        return when (val d = day(r.at) - day(now)) { 0L -> "today"; 1L -> "tomorrow"; in 2L..6L -> SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(r.at)); else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(r.at)).also { if (d < 0) return "$it at $hm" } } + " at $hm"
    }

    // ---------- Keeping them ----------

    fun args(r: Reminder): JSONObject = JSONObject().put("text", r.text).put("ms", r.at).put("repeat", r.days)

    @Volatile private var lastId = 0L
    @Synchronized internal fun newId(c: Context): Long = maxOf(System.currentTimeMillis(), lastId + 1, (load(c).maxOfOrNull { it.id } ?: 0L) + 1).also { lastId = it }

    /** From her tools: [a] has a text and a time ("at" as yyyy-MM-dd HH:mm, "in_minutes", or "ms"). */
    fun add(c: Context, a: JSONObject): String {
        val text = a.optString("text").trim().take(140).ifEmpty { return "Not set: say what to remind the user of." }
        if (Vault.secret(text)) return Vault.NO_SECRETS
        val now = System.currentTimeMillis()
        val days = a.optString("repeat").trim().lowercase().let { if (it in setOf("none", "once", "no", "never", "null")) "" else if (it.startsWith("every day") || it == "day") "daily" else it }
        if (days.isNotEmpty() && AlarmDays.repeat(days).isEmpty()) return "Not set: repeat must be daily, weekdays, weekends or days like \"monday,friday\"."
        var at = when {
            a.has("ms") -> a.optLong("ms")
            a.optInt("in_minutes") > 0 -> now + a.optInt("in_minutes") * 60_000L
            else -> runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { isLenient = false }.parse(a.optString("at").trim().replace('T', ' '))?.time }.getOrNull() ?: return "Not set: \"at\" must look like 2027-01-31 21:00."
        }
        if (days.isNotEmpty() && at <= now) at = next(at, days, now)
        if (at <= now) return "Not set: that time has already passed. Ask the user which day they mean."
        // The very same one twice is a slip, not a wish.
        synchronized(this) { load(c).firstOrNull { it.text.equals(text, true) && it.at / 60_000 == at / 60_000 && it.days == days } }?.let { return "Reminder set: ${it.text}, ${words(it)}. (It was already there, so there's still one.)" }
        val r = Reminder(a.optLong("id").takeIf { it > 0 } ?: newId(c), text.replaceFirstChar { it.uppercase() }, at, days)
        synchronized(this) { load(c).removeAll { it.id == r.id }; load(c).add(r) }
        save(c); arm(c, r)
        val quiet = !(c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()
        return "Reminder set: ${r.text}, ${words(r)}." + if (quiet) " But Nova's notifications are off, so you'd only see it in our chat. Allow them in your phone's settings." else ""
    }

    @Synchronized private fun take(c: Context, id: Long): Reminder? = load(c).firstOrNull { it.id == id }?.also { load(c).remove(it) }

    fun delete(c: Context, id: Long): Reminder? = take(c, id)?.also { cancel(c, id); save(c) }

    fun delete(c: Context, a: JSONObject): String {
        if (a.has("id")) return delete(c, a.optLong("id"))?.let { "Deleted the reminder: ${it.text}." } ?: "That reminder is already gone."
        val about = a.optString("about").trim().lowercase()
        val l = all(c)
        val hit = when {
            l.isEmpty() -> return "There are no reminders."
            about in setOf("all", "everything") -> l
            about in setOf("last", "") -> listOf(l.maxBy { it.id })
            else -> { val w = about.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it !in setOf("the", "about", "for", "that") }; l.filter { r -> w.isNotEmpty() && w.all { r.text.contains(it, true) } } }
        }
        if (hit.isEmpty()) return "No reminder about \"$about\". There are: ${l.joinToString { it.text }}."
        hit.forEach { delete(c, it.id) }
        return if (hit.size == 1) "Deleted the reminder: ${hit[0].text}." else "Deleted ${hit.size} reminders."
    }

    /** Moves the reminder that [said] ("Reminder set: Book the train, Sunday at 12:00.") was about. Null when it wasn't about one. */
    fun shift(c: Context, said: String, min: Int): String? {
        if (!Regex("(?i)reminder (?:is )?set|^\\W*moved|remind you|\\breminder\\b").containsMatchIn(said)) return null
        val r = all(c).filter { said.contains(it.text, true) }.let { l -> l.singleOrNull() ?: l.maxByOrNull { it.id } } ?: return null
        val at = r.at + min * 60_000L
        if (at <= System.currentTimeMillis()) return "That would be in the past: \"${r.text}\" stays ${words(r)}."
        val new = r.copy(at = at)
        synchronized(this) { load(c).removeAll { it.id == r.id }; load(c).add(new) }
        cancel(c, r.id); save(c); arm(c, new)
        return "Moved: ${new.text}, ${words(new)}."
    }

    fun describe(c: Context): String = all(c).let { l -> if (l.isEmpty()) "No reminders right now." else l.joinToString("\n") { "⏰ ${it.text}: ${words(it)}" } }

    private val LIST = Regex("^(?:what are|what'?s|show(?: me)?|list|read(?: me)?|which are)(?: all)?(?: of)? my reminders?$|^(?:what|which) reminders (?:do i have|are set|are there)$|^do i have (?:any )?reminders?$|^my reminders$")
    private val DROP = Regex("^(?:delete|cancel|remove|forget|drop) (?:(all)(?: of)?(?: my| the)? reminders|(?:the |my |that )?(last )?reminder(?: (?:about|to|for|called|of) (.+))?)$")
    /** [t] in small letters: "show my reminders", "cancel the reminder about the dentist". */
    fun byHand(c: Context, t: String): String? {
        if (LIST.matches(t)) return describe(c)
        DROP.find(t)?.let { m -> return delete(c, JSONObject().put("about", m.groupValues[1].ifEmpty { m.groupValues[3].ifEmpty { "last" } })) }
        return null
    }
    /** Today's, for her brief. */
    fun today(c: Context): List<String> { val end = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59) }.timeInMillis; return all(c).filter { it.at <= end }.map { "${it.text} (${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.at))})" } }

    // ---------- Ringing ----------

    private const val CHANNEL = "nova_reminders"
    private const val AGAIN = 10 * 60_000L
    private fun note(id: Long) = (id % 1_000_000_000L).toInt()
    private fun pi(c: Context, what: String, id: Long, text: String = "", mins: Int = 0, flags: Int = PendingIntent.FLAG_UPDATE_CURRENT) = PendingIntent.getBroadcast(c, note(id) xor (what + mins).hashCode(),
        Intent(c, ReminderReceiver::class.java).setAction("com.avenor.nova.reminder.$what").putExtra("id", id).putExtra("text", text).putExtra("mins", mins), PendingIntent.FLAG_IMMUTABLE or flags)
    private fun arm(c: Context, r: Reminder) = Exact.set(c, r.at, pi(c, "ring", r.id))
    private fun cancel(c: Context, id: Long) = c.getSystemService(AlarmManager::class.java)?.cancel(pi(c, "ring", id))

    /** Sets them all again (after a restart or an update). One that was missed while the phone was off comes right away. */
    fun schedule(c: Context) = all(c).forEach { if (it.at <= System.currentTimeMillis()) ring(c, it.id) else arm(c, it) }

    fun ring(c: Context, id: Long) {
        val now = System.currentTimeMillis()
        val r = take(c, id) ?: return
        if (r.at > now + 60_000) { synchronized(this) { load(c).add(r) }; return } // moved in the meantime
        if (r.days.isNotEmpty()) r.copy(at = next(r.at, r.days, now + 60_000)).let { n -> synchronized(this) { load(c).add(n) }; arm(c, n) }
        save(c)
        val late = now - r.at > 15 * 60_000L
        show(c, r.id, r.text, if (late) "This was for ${SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(r.at))}, but your phone was off" else "")
        // Not seen or swiped away after ten minutes: once more, then she leaves you be.
        Exact.set(c, now + AGAIN, pi(c, "again", r.id, r.text))
        ActivityLog.log("info", "Reminder: ${r.text}")
        Agent.onMain { Agent.init(c); Agent.say("⏰ ${r.text}") }
    }

    private fun show(c: Context, id: Long, text: String, more: String) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        val open = PendingIntent.getActivity(c, note(id), Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun act(label: String, what: String, mins: Int = 0) = Notification.Action.Builder(null, label, pi(c, what, id, text, mins)).build()
        val n = Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_tile).setContentTitle("⏰ $text").setContentText(more.ifEmpty { "You asked me to remind you" })
            .setStyle(Notification.BigTextStyle().bigText(more.ifEmpty { "You asked me to remind you" })).setCategory(Notification.CATEGORY_REMINDER).setContentIntent(open).setAutoCancel(true)
            .addAction(act("Done", "done")).addAction(act("In 10 min", "snooze", 10)).addAction(act("In 1 hour", "snooze", 60)).build()
        runCatching { nm.notify(note(id), n) }
    }

    internal fun got(c: Context, what: String, id: Long, text: String, mins: Int) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        fun quiet() { nm.cancel(note(id)); c.getSystemService(AlarmManager::class.java)?.cancel(pi(c, "again", id)) }
        when (what) {
            "ring" -> ring(c, id)
            "again" -> if (nm.activeNotifications.any { it.id == note(id) }) { nm.cancel(note(id)); show(c, id, text, "I'm asking once more, in case you missed it") }
            "done" -> quiet()
            "snooze" -> { quiet(); add(c, JSONObject().put("text", text).put("in_minutes", mins)) }
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val c = ctx.applicationContext
        val what = i.action.orEmpty().substringAfterLast('.')
        if (what == "BOOT_COMPLETED" || what == "MY_PACKAGE_REPLACED") { Routines.schedule(c); Reminders.schedule(c); return }
        Reminders.got(c, what, i.getLongExtra("id", -1), i.getStringExtra("text").orEmpty(), i.getIntExtra("mins", 10))
    }
}
