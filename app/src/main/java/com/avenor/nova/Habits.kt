package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * She notices what you ask at the same time on several days ("dark mode around 22:30") and offers to do it by herself.
 * Only settings and other jobs she does by hand, never anything that sends, buys or deletes, and only after your yes.
 * The list of what you asked when stays on the phone; no AI is involved.
 */
object Habits {
    data class Ev(val task: String, val time: Long)
    data class Habit(val tasks: List<String>, val minute: Int, val days: String, val seen: Int) {
        val time get() = "%02d:%02d".format(minute / 60, minute % 60)
        val task get() = tasks.joinToString(" and ") { it.trim().trimEnd('.', '!') }.replaceFirstChar { it.uppercase() }
        val key get() = tasks.map { Procedures.taskKey(it).joinToString(" ") }.sorted().joinToString("|")
        fun daysText() = when (days) { "daily" -> "every day"; "weekdays" -> "on weekdays"; "weekends" -> "at the weekend"
            else -> "every " + (DAY_NAMES.firstOrNull { it.startsWith(days, true) } ?: days) }
    }
    private val DAY_NAMES = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    private const val DAY = 86_400_000L

    /** The offer waiting for a yes or no, and the chat message it's under. */
    val offer = mutableStateOf<Habit?>(null)
    val offerMsg = mutableStateOf<Long?>(null)
    // The whole message has to be a yes or a no: "ok open youtube" is a job, not a yes.
    private const val TAIL = "(?:[\\s,.!]+(?:please|do(?: it| that)?|nova|thanks?|thank you|go ahead|sounds good|great|good idea|every day|by yourself|sure|yes|no|need|it's fine))*\\W*$"
    val YES = Regex("(?i)^\\W*(?:yes|yeah|yep|yup|sure|ok(?:ay)?|do it|please|go ahead|sounds good|good idea|ja|y)$TAIL")
    val NO = Regex("(?i)^\\W*(?:no|nope|nah|not now|don'?t|nee|n)$TAIL")
    val ASK = Regex("(?i)^\\s*(?:what (?:are my habits|habits (?:have you noticed|do i have))|what have you noticed(?: about me)?|(?:show|tell) me my habits|my habits)[?.! ]*$")
    val FORGET = Regex("(?i)^\\s*(?:forget|delete|clear) my habits[.! ]*$")

    fun on(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("habits", true)
    private fun prefs(c: Context) = c.getSharedPreferences("nova_habits", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.filesDir, "nova_habits.json")

    @Synchronized
    internal fun events(c: Context): List<Ev> = runCatching {
        JSONArray(file(c).readText()).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Ev(it.getString("t"), it.getLong("d")) } } }
    }.getOrDefault(emptyList())

    /** A job you asked for yourself, that worked. Kept 5 weeks. */
    @Synchronized
    fun note(c: Context, task: String, now: Long = System.currentTimeMillis()) {
        if (!on(c) || fits(task) == null) return
        val l = (events(c) + Ev(task.trim().take(120), now)).filter { now - it.time < 35 * DAY }.takeLast(300)
        runCatching { file(c).writeText(JSONArray().apply { l.forEach { put(JSONObject().put("t", it.task).put("d", it.time)) } }.toString()) }
    }

    fun forgetAll(c: Context): String { synchronized(this) { file(c).delete() }; offer.value = null; prefs(c).edit().clear().apply(); return "Forgotten. I'll start noticing from scratch." }

    /** What it would be as a routine, or null when it's not something to do unasked. */
    internal fun fits(task: String): String? {
        // The weather here, today: that's in her brief. (Weather somewhere else isn't.)
        if (Regex("(?i)^.{0,25}\\bweather(?: like)?(?: today| now| outside)?\\W*$").matches(task)) return "Give me my brief"
        if (Smarts.RISKY_TAP.containsMatchIn(task)) return null
        val jobs = Smarts.handJobs(task) ?: return null
        if (jobs.all { it is Smarts.Hand.Brief }) return "Give me my brief"
        // A pasta timer or the torch at the same time every day is chance, not a habit to automate.
        if (jobs.any { it is Smarts.Hand.Contact || it is Smarts.Hand.NewNumber || it is Smarts.Hand.TextSize || (it is Smarts.Hand.Skill && it.name in setOf("set_timer", "flashlight")) }) return null
        return task
    }

    private fun minuteOf(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
    private fun dayOf(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
    private fun dow(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.DAY_OF_WEEK)
    /** Minutes from [b] to [a] around the clock: 23:50 and 0:10 are 20 minutes apart. */
    private fun gap(a: Int, b: Int) = ((a - b + 720 + 1440) % 1440) - 720

    /** One job's habit in [l], if it has one: 3 or more days, within about 45 minutes. */
    private fun habitIn(l: List<Ev>, now: Long): Habit? {
        val near = l.map { e -> l.filter { kotlin.math.abs(gap(minuteOf(it.time), minuteOf(e.time))) <= 45 }.distinctBy { dayOf(it.time) } }.maxByOrNull { it.size }!!
        val days = near.map { dayOf(it.time) }.distinct().size
        // On most days she's asked for it, it's at that time.
        if (days < 3 || days < l.map { dayOf(it.time) }.distinct().size * 0.6) return null
        val which = daysOf(near.map { it.time })
        val last = near.maxOf { it.time }
        if (now - last > (if (which == "daily" || which == "weekdays") 4 else 9) * DAY) return null
        val base = minuteOf(near[0].time)
        val mid = near.map { gap(minuteOf(it.time), base) }.sorted().let { it[it.size / 2] }
        return Habit(listOf(near.last().task), (((base + mid + 1440) % 1440) / 5) * 5, which, days)
    }

    /** The habits in [all]: something of the last 2 weeks, or of the same weekday in the last 4 ("every Sunday"). */
    internal fun find(all: List<Ev>, now: Long): List<Habit> {
        val single = all.filter { it.time <= now && now - it.time < 28 * DAY }.mapNotNull { e -> fits(e.task)?.let { Ev(it, e.time) } }
            .groupBy { Procedures.taskKey(it.task) }.values.mapNotNull { l ->
                l.filter { now - it.time < 14 * DAY }.takeIf { it.isNotEmpty() }?.let { habitIn(it, now) }
                    ?: l.groupBy { dow(it.time) }.values.filter { it.size >= 3 }.firstNotNullOfOrNull { habitIn(it, now) }
            }.sortedByDescending { it.seen }
        // Dark mode at 22:30 and the brightness at 22:35 are one habit.
        val out = ArrayList<Habit>()
        for (h in single) {
            val i = out.indexOfFirst { o -> o.days == h.days && kotlin.math.abs(gap(o.minute, h.minute)) <= 10 && Smarts.handJobs(o.task + " and " + h.task) != null }
            if (i >= 0) out[i] = out[i].let { it.copy(tasks = it.tasks + h.tasks, minute = if (gap(h.minute, it.minute) < 0) h.minute else it.minute, seen = minOf(it.seen, h.seen)) } else out.add(h)
        }
        return out
    }

    private fun daysOf(times: List<Long>): String {
        val d = times.map { dow(it) }
        val weekend = setOf(Calendar.SATURDAY, Calendar.SUNDAY)
        if (d.distinct().size == 1) return DAY_NAMES[d[0] - 1].take(3).lowercase()
        if (d.all { it in weekend }) return "weekends"
        if (d.any { it in weekend }) return "daily"
        // Only weekdays so far: a real pattern if a weekend went by without it, otherwise it's just too early to tell.
        var t = times.min()
        while (t < times.max()) { if (dow(t) in weekend) return "weekdays"; t += DAY }
        return "daily"
    }

    /** Already a routine: then there's nothing to offer. */
    private fun covered(c: Context, h: Habit): Boolean {
        fun parts(t: String) = Smarts.handParts(t)?.map { Procedures.taskKey(it.first) }?.toSet().orEmpty()
        val mine = parts(h.task)
        return Routines.all(c).any { r -> mine.isNotEmpty() && parts(r.task).containsAll(mine) }
    }

    /** Right after a job: is it part of a habit she can take over? At most one offer a day; a no is a no. */
    fun maybeOffer(c: Context, justDone: String, now: Long = System.currentTimeMillis()): Habit? {
        val p = prefs(c)
        if (!on(c) || offer.value != null || p.getInt("day", 0) == dayOf(now)) return null
        val key = Procedures.taskKey(fits(justDone) ?: return null)
        val no = p.getStringSet("no", emptySet()).orEmpty()
        val h = find(events(c), now).firstOrNull { h -> h.tasks.any { Procedures.taskKey(it) == key } && h.key !in no && !covered(c, h) &&
            now - p.getLong("at_" + h.key, 0L) > 7 * DAY } ?: return null
        p.edit().putInt("day", dayOf(now)).putLong("at_" + h.key, now).apply()
        return h
    }

    fun question(h: Habit) = "💡 I noticed something: ${h.seen} times now you asked me for this around ${h.time}: \"${h.task}\". Want me to do it by myself ${h.daysText()} at ${h.time}?"

    fun accept(c: Context): String {
        val h = offer.value ?: return "Okay!"
        offer.value = null; offerMsg.value = null
        val name = if (Smarts.handJobs(h.task) == listOf(Smarts.Hand.Brief)) "Morning brief" else h.task.take(28)
        val r = Routines.add(c, name, h.task, "", h.time, h.days)
        return if (r.startsWith("Saved")) "Deal 🤝 I'll do it ${h.daysText()} at ${h.time}. You can change or stop it in Routines." else r
    }

    fun decline(c: Context): String {
        offer.value?.let { h -> prefs(c).let { p -> p.edit().putStringSet("no", p.getStringSet("no", emptySet()).orEmpty() + h.key).apply() } }
        offer.value = null; offerMsg.value = null
        return "No problem, I won't ask about that one again."
    }

    fun describe(c: Context): String {
        val l = find(events(c), System.currentTimeMillis())
        if (l.isEmpty()) return "Nothing yet. When you ask me for the same thing around the same time on 3 or more days, I'll notice. This stays on your phone."
        return "What I noticed (it stays on your phone):\n" + l.joinToString("\n") { "• around ${it.time}, ${it.daysText()}: ${it.task}" + if (covered(c, it)) " ✓ I do this already" else "" }
    }
}
