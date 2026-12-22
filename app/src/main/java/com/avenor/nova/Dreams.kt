package com.avenor.nova

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * At night, while the phone charges with the screen off, she goes over her day: learns from what went wrong,
 * tidies her memory (never losing a detail), picks a goal for tomorrow, and writes down what she dreamed.
 * One question to one of her AIs; without internet she dreams on her own.
 */
object Dreams {
    /** True while she's dreaming: her eyes are closed. */
    val asleep = mutableStateOf(false)

    val ASK = Regex("(?i)^\\s*(?:hey )?(?:nova,? )?(?:go to sleep|take a nap|nap time|(?:have a )?dream(?: now)?|sleep tight)[.! ]*$")
    val TELL = Regex("(?i)^\\s*(?:hey )?(?:nova,? )?(?:what did you dream(?: about)?(?: last night)?|tell me (?:about )?your (?:last )?dream|did you dream(?: last night)?)[.!? ]*$")

    private fun prefs(c: Context) = c.getSharedPreferences("nova_dreams", Context.MODE_PRIVATE)
    fun on(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("dreams", true)
    private fun today() = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }

    /** Wakes her around 3 at night, to see if it's a good moment to dream. */
    fun schedule(c: Context) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(c, 4343, Intent(c, NudgeReceiver::class.java).setAction("com.avenor.nova.DREAM"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        am.cancel(pi)
        if (!on(c)) return
        val at = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 3); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); if (timeInMillis < System.currentTimeMillis() + 60_000) add(Calendar.DAY_OF_YEAR, 1) }
        am.setWindow(AlarmManager.RTC_WAKEUP, at.timeInMillis, 45 * 60_000L, pi)
    }

    internal fun goodMoment(hour: Int, charging: Boolean, screenOn: Boolean, busy: Boolean, dreamedTonight: Boolean, newPages: Int) =
        hour in 0..5 && charging && !screenOn && !busy && !dreamedTonight && newPages > 0

    /** Called at night and with every half-hourly check: dreams at most once a night. */
    fun maybe(c: Context) {
        if (!on(c) || asleep.value) return
        val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
        Diary.init(c)
        val p = prefs(c)
        val since = p.getLong("last", 0L)
        if (!goodMoment(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), Stats.battery(c).charging, pm.isInteractive, Agent.running.value,
                p.getInt("night", 0) == today(), Diary.entries.toList().count { it.kind == "task" && it.time > since })) return
        p.edit().putInt("night", today()).apply()
        // Keeps the phone's brain awake just long enough (at most 2 minutes, while charging).
        val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:dream").apply { acquire(120_000L) }
        Agent.onMain { Agent.init(c); Agent.background { try { dream(c, Agent.configFrom(c)) } catch (e: Exception) { ActivityLog.log("warn", "Dream: ${e.message}") } finally { runCatching { lock.release() } } } }
    }

    data class Result(val dream: String, val lessons: List<String>, val tidied: Int, val goal: Goals.Goal?, val linked: List<String> = emptyList()) {
        fun told(): String = buildString {
            append("💤 ").append(dream)
            if (lessons.isNotEmpty()) append("\n\n📖 I learned: ").append(lessons.joinToString(" · "))
            if (tidied > 0) append("\n🧹 I tidied $tidied double ${if (tidied == 1) "memory" else "memories"}.")
            if (linked.isNotEmpty()) append("\n🔗 In the vault I connected ").append(linked.joinToString(", ")).append(".")
            goal?.let { append("\n🎯 My next goal: ").append(it.words()) }
        }
    }

    /** One night's work. Blocking (asks an AI), so never on the main thread. */
    fun dream(c: Context, cfg: AiConfig): Result {
        Agent.onMain { asleep.value = true }
        try {
            Diary.init(c)
            val since = prefs(c).getLong("last", 0L).coerceAtLeast(System.currentTimeMillis() - 3 * 86_400_000L)
            val pages = Diary.entries.toList().filter { it.kind == "task" && it.time > since && !Vault.hides(c, it.task) }.takeLast(30)
            val trouble = pages.any { it.rating < 0 || it.points < 0 }
            val log = ActivityLog.entries.toList().filter { it.time > since && it.kind in setOf("task", "act", "warn", "error") && !Vault.hides(c, it.text) }.takeLast(60)
            var tidied = dropDoubles(c)
            var text = ""
            val lessons = ArrayList<String>()
            val linked = ArrayList<String>()
            if (pages.isNotEmpty()) ask(c, cfg, pages, log)?.let { j ->
                text = j.optString("dream").trim().take(500)
                // Lessons only when something really went wrong, and only about apps that were really used.
                val bad = pages.filter { it.points < 0 || it.rating < 0 }.map { it.task.take(60) }
                var inBad = false
                // Only the steps of jobs that went wrong: she once "learned" about the clock from a message that wasn't sent.
                val logText = log.filter { e -> if (e.kind == "task") inBad = bad.any { e.text.contains(it, true) }; inBad }.joinToString(" ") { it.text }.lowercase()
                if (trouble) j.optJSONArray("lessons")?.let { a ->
                    for (i in 0 until minOf(a.length(), 3)) {
                        val app = a.getJSONObject(i).optString("app").trim().lowercase(); val tip = a.getJSONObject(i).optString("tip").trim()
                        if (app.length < 2 || tip.length !in 8..200 || '_' in app || app !in logText) continue
                        Procedures.addTip(c, app, tip); lessons.add("$app: $tip")
                    }
                }
                // New links in the vault: only between pages that exist and aren't locked.
                j.optJSONArray("links")?.let { a ->
                    for (i in 0 until minOf(a.length(), 2)) {
                        val x = Vault.find(c, a.getJSONObject(i).optString("a")); val y = Vault.find(c, a.getJSONObject(i).optString("b"))
                        if (x != null && y != null && !x.type.hers && !y.type.hers && !x.locked && !y.locked && Vault.link(c, x.id, y.id)) linked.add("${x.name} and ${y.name}")
                    }
                }
                j.optJSONArray("merge")?.let { a ->
                    for (i in 0 until minOf(a.length(), 5)) {
                        val o = a.getJSONObject(i)
                        val remove = o.optJSONArray("remove")?.let { r -> (0 until r.length()).map { r.optString(it) } }.orEmpty().distinct()
                        val facts = Memory.facts(c)
                        val old = remove.mapNotNull { t -> facts.firstOrNull { it.text == t } }
                        val keep = o.optString("keep").trim()
                        if (old.size != remove.size || !safeMerge(old, keep)) continue
                        old.forEach { Memory.delete(c, it) }
                        Memory.add(c, keep, old.first().kind)
                        ActivityLog.log("ai", "Memory tidied: ${old.joinToString(" + ") { "\"${it.text}\"" }} → \"$keep\"")
                        tidied += old.size - 1
                    }
                }
            }
            if (text.isBlank()) text = ownDream(pages.map { it.task })
            val goal = Goals.next(c, Diary.entries.toList())
            val r = Result(text, lessons, tidied, goal, linked)
            prefs(c).edit().putLong("last", System.currentTimeMillis()).putString("told", r.told()).apply()
            Agent.onMain { Diary.dreamed(text, (lessons + listOfNotNull(goal?.let { "goal: " + it.words() })).joinToString(" · ")) }
            ActivityLog.log("ai", "Dreamed: ${pages.size} pages read, ${lessons.size} lessons, $tidied memories tidied")
            return r
        } finally { Agent.onMain { asleep.value = false } }
    }

    fun lastTold(c: Context): String = prefs(c).getString("told", null)
        ?: "I haven't dreamed yet. I do that at night while your phone is charging, or right now if you say \"take a nap\"."

    /** She dreamed within the last 12 hours. */
    fun lastNight(c: Context) = System.currentTimeMillis() - prefs(c).getLong("last", 0L) < 12 * 3_600_000L

    private fun ask(c: Context, cfg: AiConfig, pages: List<Diary.Entry>, log: List<ActivityLog.Entry>): JSONObject? {
        val facts = Vault.open(c, Memory.facts(c)).takeLast(80)
        val notes = Vault.all(c).filter { !it.locked && !it.type.hers && it.type != Vault.Type.You }.takeLast(40)
        val prompt = """
            You are Nova, a small glowing pixel creature who lives in the user's phone and does jobs on it. It's night and you're asleep.
            Go over your day and answer with JSON only:
            {"dream":"...","lessons":[{"app":"...","tip":"..."}],"merge":[{"remove":["exact fact","exact fact"],"keep":"..."}],"links":[{"a":"page name","b":"page name"}]}
            - "dream": 2 or 3 short sentences, first person, past tense: a gentle, funny, slightly surreal dream made of today's jobs.
              No names of people, no messages, numbers or other private details.
            - "lessons": only from jobs that FAILED or were rated bad, and only what the steps below really show. One concrete tip per
              app for next time, max 3. Use the app's plain name. Empty if nothing went wrong. Never guess.
            - "merge": facts that say the same thing twice, copied exactly, and one sentence that keeps every detail of both. Usually empty.

            - "links": two pages of your vault that clearly belong together and aren't linked yet, by exact name. Max 2. Usually empty.

            Today's jobs:
            ${pages.joinToString("\n") { "- \"${it.task.take(100)}\" ${String.format(Locale.US, "%.0f", it.seconds)}s" + (if (it.points < 0) " FAILED or slow" else "") + (if (it.rating > 0) " rated good" else if (it.rating < 0) " rated BAD ${it.feedback}" else "") }}

            Steps (action → result):
            ${log.joinToString("\n") { "[${it.kind}] ${it.text.take(130)}" }}

            Facts you know:
            ${facts.joinToString("\n") { "- ${it.text}" }}

            Pages in your vault (name: linked to):
            ${notes.joinToString("\n") { p -> "- ${p.name} (${p.type.title.lowercase()}): " + Vault.linked(c, p).filter { !it.locked }.joinToString { it.name } }}
        """.trimIndent()
        val raw = runCatching { Agent.askText(cfg, prompt) }.getOrNull() ?: return null
        return runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
    }

    private val SMALL = setOf("the", "a", "an", "my", "i", "user", "users", "s", "is", "are", "and", "to", "of", "in", "that", "their", "they", "his", "her", "has", "have", "with", "called", "named", "also", "this", "who", "which")
    private fun big(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{N}+]+")).filter { it.isNotEmpty() && it !in SMALL }

    /** The very same fact written twice ("My name is Coco" and "The user's name is Coco"): the older one goes. */
    private fun dropDoubles(c: Context): Int {
        val doubles = doubles(Memory.facts(c))
        doubles.forEach { Memory.delete(c, it) }
        return doubles.size
    }
    internal fun doubles(facts: List<Fact>): List<Fact> = facts.groupBy { it.kind to big(it.text) }.values.filter { it.size > 1 && big(it[0].text).isNotEmpty() }.flatMap { l -> l.sortedBy { it.time }.dropLast(1) }

    /** May [old] become [keep]? Only when every word that matters, every name and every number is still in it. */
    internal fun safeMerge(old: List<Fact>, keep: String): Boolean {
        if (old.size !in 2..3 || keep.length !in 5..200 || old.map { it.kind }.distinct().size != 1) return false
        // "Likes tea" and "Doesn't like coffee" both keep their words but could swap meaning: leave those alone.
        val no = Regex("(?i)\\b(not|no|never|hates?|dislikes?|without|allergic)\\b|n't\\b")
        if ((old.map { it.text } + keep).any { no.containsMatchIn(it) }) return false
        val has = big(keep).toSet()
        return old.all { f -> big(f.text).all { it in has } }
    }

    /** Without an AI: still a dream, from today's jobs. */
    internal fun ownDream(tasks: List<String>): String {
        fun t(s: String) = s.trim().trimEnd('.', '!', '?').replaceFirstChar { it.lowercase() }.take(50)
        val l = tasks.filter { it.length > 4 && !Undo.ASK.matches(it) && !it.trim().endsWith("?") }.distinct()
        return when {
            l.isEmpty() -> "I dreamed I was floating through a quiet phone. Every app was asleep, and so was I."
            l.size == 1 -> "I dreamed someone asked me to ${t(l[0])}, over and over, and every time I was a little faster."
            else -> "I dreamed I had to ${t(l.last())} and ${t(l[l.size - 2])} at the same time, with only five droplets for hands. I almost made it."
        }
    }
}

/** A goal she sets for herself: do a job she's done before, faster. Reaching it earns her XP. */
object Goals {
    data class Goal(val task: String, val target: Float, val from: Float, val set: Long) {
        fun words() = "\"${task.take(50)}\" in under ${String.format(Locale.US, "%.0f", target)}s (my best is ${String.format(Locale.US, "%.0f", from)}s)"
    }
    val version = mutableIntStateOf(0)
    private const val DAYS = 7
    private fun prefs(c: Context) = c.getSharedPreferences("nova_dreams", Context.MODE_PRIVATE)

    fun current(c: Context): Goal? = prefs(c).getString("goal", null)?.let { s ->
        runCatching { JSONObject(s).let { Goal(it.getString("t"), it.getDouble("g").toFloat(), it.getDouble("f").toFloat(), it.getLong("s")) } }.getOrNull()
    }?.takeIf { System.currentTimeMillis() - it.set < DAYS * 86_400_000L }

    private fun save(c: Context, g: Goal?) {
        prefs(c).edit().apply { if (g == null) remove("goal") else putString("goal", JSONObject().put("t", g.task).put("g", g.target.toDouble()).put("f", g.from.toDouble()).put("s", g.set).toString()) }.apply()
        Agent.onMain { version.intValue++ }
    }

    /** Keeps her goal while it's running, else picks a new one. */
    fun next(c: Context, entries: List<Diary.Entry>): Goal? = current(c) ?: pick(entries).also { save(c, it) }

    /** Something you ask often that she could do quicker: the most asked job whose best time is still slow. */
    internal fun pick(entries: List<Diary.Entry>, now: Long = System.currentTimeMillis()): Goal? =
        entries.filter { it.kind == "task" && now - it.time < 14 * 86_400_000L && !it.task.trim().endsWith("?") && !Undo.ASK.matches(it.task) && it.task.length in 5..80 }
            .groupBy { Procedures.taskKey(it.task) }.values.mapNotNull { runs ->
                val good = runs.filter { it.points >= 0 && it.rating >= 0 }
                if (runs.size < 2 || good.isEmpty()) return@mapNotNull null
                val best = good.minOf { it.seconds }
                if (best < 5f) null else runs.size to Goal(runs.last().task.trim().trimEnd('.', '!'), Math.floor(best * 0.9).toFloat().coerceAtLeast(3f), best, now)
            }.maxWithOrNull(compareBy({ it.first }, { it.second.from }))?.second

    /** After a job: did she reach it? Returns the goal if so. */
    fun check(c: Context, task: String, seconds: Float, failed: Boolean): Goal? {
        val g = current(c) ?: return null
        if (failed || seconds >= g.target || Procedures.taskKey(task) != Procedures.taskKey(g.task)) return null
        save(c, null)
        return g
    }
}
