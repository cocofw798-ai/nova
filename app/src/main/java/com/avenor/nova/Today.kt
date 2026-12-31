package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** What her home shows about your day. Everything in here comes from the phone itself, and none of it goes to an AI. */
class Today(
    /** The next thing with a time: an appointment, or a reminder of yours. */
    val next: Plan? = null,
    /** An appointment that's going on right now. */
    val busy: Plan? = null,
    /** May she look in your calendar at all? If not, she doesn't say you're free. */
    val sees: Boolean = false,
    val watch: String = "", val watches: Int = 0,
    val jobs: List<Job> = emptyList(),
    val done: Int = 0, val alone: Int = 0,
) {
    class Plan(val title: String, val at: Long, val end: Long, val place: String = "", val reminder: Boolean = false)
    class Job(val task: String, val sub: String)

    companion object {
        internal var test: Today? = null

        fun load(c: Context, now: Long = System.currentTimeMillis()): Today {
            test?.let { return it }
            val late = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59) }.timeInMillis
            val events = PhoneData.agenda(c, now, late)
            val own = events.orEmpty().filter { !it.allDay }.map { Plan(it.title, it.begin, it.end, it.place) }
            val told = runCatching { Reminders.all(c) }.getOrDefault(emptyList()).filter { it.at in now..late }.map { Plan(it.text, it.at, it.at, reminder = true) }
            val watches = runCatching { Watch.all(c).filter { it.armed } }.getOrDefault(emptyList())
            val runs = Runs.from(ActivityLog.entries.toList())
            val (done, alone) = Stats.today(c)
            // What you often ask around this time first, then what you ask most.
            val usual = runCatching { val cal = Calendar.getInstance().apply { timeInMillis = now }; val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
                Habits.find(Habits.events(c), now).filter { kotlin.math.abs(it.minute - m) <= 45 }.map { Job(it.task, "Your usual time") } }.getOrDefault(emptyList())
            val often = Runs.missions(runs, 5).map { t -> val n = runs.count { it.ok && it.task.trim().trimEnd('.', '!').equals(t, true) }; Job(t, if (n > 1) "$n times lately" else if (n == 1) "Again?" else "Try this") }
            return Today((own + told).filter { it.at > now }.minByOrNull { it.at }, own.filter { it.at <= now && it.end > now }.minByOrNull { it.end }, events != null,
                watches.firstOrNull()?.let { WatchWords.event(it.plan) }.orEmpty(), watches.size, (usual + often).distinctBy { it.task.lowercase() }.take(4), done, alone)
        }

        private fun day(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        fun hm(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

        /** "half past three", or "15:20" when words would get silly. */
        fun spoken(t: Long): String {
            val c = Calendar.getInstance().apply { timeInMillis = t }; val h = c.get(Calendar.HOUR_OF_DAY); val names = listOf("twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven")
            fun n(x: Int) = names[x % 12]
            return when (c.get(Calendar.MINUTE)) { 0 -> if (h == 0) "midnight" else if (h == 12) "noon" else "${n(h)} o'clock"; 15 -> "quarter past ${n(h)}"; 30 -> "half past ${n(h)}"; 45 -> "quarter to ${n(h + 1)}"; else -> hm(t) }
        }

        /** "1 h 10", "25 min", "now". */
        fun left(ms: Long): String { val m = Math.ceil(ms / 60_000.0).toInt(); return if (m <= 0) "now" else if (m < 60) "$m min" else if (m % 60 == 0) "${m / 60} h" else "${m / 60} h %02d".format(m % 60) }

        fun greeting(now: Long, name: String?): String = when (Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)) { in 5..11 -> "Morning"; in 12..17 -> "Afternoon"; in 18..22 -> "Evening"; else -> "Still up" } + if (name != null) ", $name" else ""
    }

    fun soon(now: Long) = next?.takeIf { day(it.at) == day(now) }
    private fun day(t: Long) = Companion.day(t)

    /** The big words at the top: about your day, if she knows something about it. */
    fun title(now: Long, name: String?): String {
        val n = next?.takeIf { !it.reminder && day(it.at) == day(now) }
        return if (busy != null) "Busy until\n${spoken(busy.end)}" else if (n != null) "Free until\n${spoken(n.at)}" else greeting(now, name).replace(", ", ",\n")
    }

    /** One sentence about what comes next. */
    fun line(now: Long): String {
        val n = next ?: return if (busy != null) "${busy.title} until ${hm(busy.end)}." else if (sees) "Nothing planned today or tomorrow." else "Ask me anything, or just come and sit."
        val t = day(n.at) - day(now); val whenIs = if (t == 0) "at ${hm(n.at)}" else "tomorrow at ${hm(n.at)}"
        return if (n.reminder) "I'll remind you $whenIs: ${n.title}" else "${n.title} is $whenIs."
    }
}

/** Your day, looked up again every minute and whenever something changes. */
@Composable
fun rememberToday(): State<Today> {
    val c = LocalContext.current.applicationContext
    val stats by Stats.version
    val running by Agent.running
    return produceState(Today.test ?: Today(), stats, running) { while (true) { value = withContext(Dispatchers.IO) { runCatching { Today.load(c) }.getOrDefault(Today()) }; delay(60_000) } }
}

/** A clock for things that count down. */
@Composable
fun rememberNow(every: Long = 1000): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(every) { while (true) { now = System.currentTimeMillis(); delay(every) } }
    return now
}

/** The job she's busy with, step by step. */
class Live(val title: String, val steps: List<Pair<String, Int>>, val secs: Long, val alone: Boolean, val with: String) {
    /** How far she is, 0 to 1. Without a plan it creeps up, and never says it's done before it is. */
    val part: Float get() { val d = steps.count { it.second == 0 }; val left = steps.count { it.second != 0 }; return if (planned) ((d + 0.45f) / (d + left)).coerceIn(0.1f, 0.96f) else (1f - 1f / (1f + (d + 1) * 0.35f)).coerceIn(0.2f, 0.85f) }
    var planned = false
    fun who() = if (alone) "By herself, no AI" else if (with.isNotEmpty()) "With $with" else "Thinking"
    fun time() = if (secs < 60) "$secs second${if (secs == 1L) "" else "s"}" else "%d:%02d".format(secs / 60, secs % 60)
}

@Composable
fun rememberLive(): Live? {
    val running by Agent.running
    if (!running) return null
    val now = rememberNow()
    val steps by Agent.planSteps; val at by Agent.planAt; val start by Agent.taskStarted; val task by Agent.taskNow; val from by Agent.taskLogStart; val active by com.avenor.nova.Router.active; val status by Agent.status
    val acts = ActivityLog.entries.drop(from).filter { it.kind == "act" }.map { stepText(it.text) }
    val rows = if (steps.isNotEmpty()) steps.mapIndexed { i, s -> s to (if (i < at) 0 else if (i == at) 1 else 2) }
        else acts.map { it to 0 } + (status.ifEmpty { "Thinking" }.replaceFirstChar { it.uppercase() }.trimEnd('…', '.') to 1)
    val alone = Router.lastCall < start
    return Live(task.removePrefix("🎙 ").trim().replaceFirstChar { it.uppercase() }, rows, ((now - start) / 1000).coerceAtLeast(0), alone, if (alone || active.isEmpty()) "" else Agent.label(active)).also { it.planned = steps.isNotEmpty() }
}
