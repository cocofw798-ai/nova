package com.avenor.nova

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Her notebook during a big job: the plan, how far she is, and what she found. It's on the phone's own storage after every
 * step, so a call, a locked screen or even Android restarting her doesn't make her lose the thread. Thrown away when the job is done.
 */
object Notebook {
    data class Page(val task: String, val steps: List<String>, val at: Int, val doneWhen: String, val notes: List<String>, val did: List<String>, val time: Long, val busy: Boolean, val seen: String = "")
    private const val KEEP = 12 * 3_600_000L
    private fun file(c: Context) = File(c.filesDir, "notebook.json")

    internal fun pack(p: Page): String = JSONObject().put("task", p.task).put("steps", JSONArray(p.steps)).put("at", p.at).put("done", p.doneWhen).put("notes", JSONArray(p.notes)).put("did", JSONArray(p.did.takeLast(20))).put("time", p.time).put("busy", p.busy).put("seen", p.seen).toString()
    internal fun unpack(s: String): Page = JSONObject(s).run { fun l(k: String) = getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } }
        Page(getString("task"), l("steps"), getInt("at"), getString("done"), l("notes"), l("did"), getLong("time"), getBoolean("busy"), optString("seen")) }

    /** In one move, so a page half written never exists. */
    @Synchronized fun write(c: Context, p: Page) { runCatching { val t = File(c.filesDir, "notebook.tmp"); t.writeText(pack(p)); t.renameTo(file(c)) } }
    @Synchronized fun read(c: Context, now: Long = System.currentTimeMillis()): Page? = runCatching { unpack(file(c).readText()) }.getOrNull()?.takeIf { now - it.time in 0..KEEP }
    @Synchronized fun close(c: Context) { file(c).delete() }
    /** She stopped, but it isn't finished: it stays open for "keep going". */
    @Synchronized fun rest(c: Context) { read(c)?.takeIf { it.busy }?.let { write(c, it.copy(busy = false)) } }

    /** Android stopped her in the middle of it. Said once. */
    fun interrupted(c: Context, now: Long = System.currentTimeMillis()): String? {
        val p = read(c, now)?.takeIf { it.busy } ?: return null; rest(c)
        if (now - p.time > 2 * 3_600_000L || p.did.size < 2) return null
        return "I was in the middle of something when Android stopped me: “${p.task.take(120)}”" + (if (p.steps.size > 1) " (step ${minOf(p.at + 1, p.steps.size)} of ${p.steps.size})" else "") + ". I still have my notes. Say “keep going” and I'll finish it."
    }

    // ---------- How long a job may take ----------

    /** Steps she gets, when she already took [step] of them: more as long as she's getting somewhere. */
    const val FIRST = 30; const val MORE = 15; const val MOST = 120; const val MINUTES = 20
    fun goOn(step: Int, minutes: Long, newScreens: Int, newNotes: Int, stepsFurther: Int): Boolean = step < MOST && minutes < MINUTES && (newNotes > 0 || stepsFurther > 0 || newScreens >= 4)
}

/**
 * Proof before "done". What the phone itself says has changed since the job began (lists, reminders), so her checker doesn't
 * have to take her word for it; and what to do when nothing shows that it worked. No AI in here.
 */
object Proof {
    class Before(val lists: Map<String, List<String>>, val reminders: List<String>)
    private fun lists(c: Context) = Lists.all(c).mapValues { (_, v) -> v.filter { !it.done }.map { it.text } }
    private fun reminders(c: Context) = java.text.SimpleDateFormat("EEE d MMM HH:mm", java.util.Locale.ENGLISH).let { f -> Reminders.all(c).map { "${it.text} (${f.format(java.util.Date(it.at))}${if (it.days.isEmpty()) "" else ", " + it.days})" } }
    fun before(c: Context) = runCatching { Before(lists(c), reminders(c)) }.getOrDefault(Before(emptyMap(), emptyList()))

    fun facts(c: Context, b: Before): String = runCatching { tell(b, Before(lists(c), reminders(c))) }.getOrDefault("")
    internal fun tell(b: Before, now: Before): String {
        val out = ArrayList<String>()
        for ((k, v) in now.lists) if (b.lists[k] != v) out += "the list \"$k\" now holds: ${v.joinToString(" | ").take(700).ifEmpty { "nothing" }}"
        for (k in b.lists.keys - now.lists.keys) out += "the list \"$k\" is gone"
        for (r in now.reminders - b.reminders.toSet()) out += "new reminder: $r"
        for (r in b.reminders - now.reminders.toSet()) out += "reminder gone: $r"
        return out.joinToString("\n") { "- $it" }
    }

    private val SAVES = Regex("(?i)\\b(save|add(?! (?:a |an )?(?:note|photo|filter))|apply|done|confirm|create|put in|in winkelwagen|opslaan)\\b")
    /**
     * Pressed "Save" or "Add to basket" and saying it's done, but nothing on the screen shows it worked, and she hasn't been
     * to see: the button's name, or null. (Shops and note apps now and then just don't do it.)
     */
    fun unseen(steps: List<String>, screen: String): String? {
        val i = steps.indexOfLast { s -> (s.startsWith("click(") || s.startsWith("find_and_click(") || s.startsWith("tap(")) && SAVES.containsMatchIn(s.substringBefore("→")) }
        if (i < 0 || steps.drop(i + 1).any { s -> listOf("click(", "find_and_click(", "open_app(", "scroll(", "press(", "go_to(").any { s.startsWith(it) } }) return null
        if (Regex("(?i)\\b(saved|added|applied|changes are in|it's in your|updated|created|success\\w*|toegevoegd|opgeslagen)\\b").containsMatchIn(screen)) return null
        return Regex("\"([^\"]{2,40})\"").findAll(steps[i].substringBefore("→")).map { it.groupValues[1] }.firstOrNull { SAVES.containsMatchIn(it) } ?: "that button"
    }
    /** She typed something last, and the page's own Save button is still waiting: its name, or null. */
    fun unsaved(task: String, steps: List<String>, screen: String): String? {
        val i = steps.indexOfLast { it.startsWith("type_text(") }
        if (i < 0 || steps.drop(i + 1).any { s -> listOf("click(", "find_and_click(", "tap(", "open_app(", "press(", "go_to(").any { s.startsWith(it) } }) return null
        if (Regex("(?i)\\b(?:don'?t|do not|without|never) (?:save|saving|apply)").containsMatchIn(task.replace('\u2019', '\''))) return null
        return Looked.labels(screen).firstOrNull { Regex("(?i)(save|apply|save changes|save note|opslaan|bewaren)").matches(it) }
    }
    /** "Couldn't save your note. Try again.": the app itself says it went wrong. */
    fun refused(screen: String): String? = Regex("(?i)\"([^\"]{0,60}\\b(?:couldn'?t|could not|can'?t|failed to|unable to|not) (?:save|saved|add|added|apply|update|send|sent|load|be saved|be added)\\b[^\"]{0,60})\"").find(screen.replace('\u2019', '\''))?.groupValues?.get(1)
}

/** Her pocket calculator. An AI adding up twenty prices in its head is wrong surprisingly often. */
object Sums {
    /** "3,50 + 12.95 * 2 - (4 / 8)"; null when it isn't a sum. */
    fun work(text: String): Double? {
        val s = text.replace(Regex("[€$£\\s]"), "").replace(Regex("(?<=\\d)\\.(?=\\d{3},)"), "").replace(',', '.').replace('×', '*').replace('x', '*').replace('÷', '/').replace('−', '-').trimEnd('=')
        if (s.isEmpty() || s.length > 2000 || !Regex("[-+*/().%\\d]+").matches(s)) return null
        var i = 0
        fun sum(): Double {
            fun one(): Double {
                if (i >= s.length) throw NumberFormatException()
                if (s[i] == '-') { i++; return -one() }; if (s[i] == '+') { i++; return one() }
                val v = if (s[i] == '(') { i++; val x = sum(); if (i >= s.length || s[i] != ')') throw NumberFormatException(); i++; x } else { val a = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++; s.substring(a, i).toDouble() }
                return if (i < s.length && s[i] == '%') { i++; v / 100 } else v
            }
            fun product(): Double { var v = one(); while (i < s.length && s[i] in "*/") { val o = s[i++]; val x = one(); v = if (o == '*') v * x else v / x }; return v }
            var v = product(); while (i < s.length && s[i] in "+-") { val o = s[i++]; val x = product(); v = if (o == '+') v + x else v - x }; return v
        }
        return runCatching { sum().takeIf { i == s.length && it.isFinite() } }.getOrNull()
    }
    fun say(text: String): String = work(text)?.let { v -> val r = Math.round(v * 100) / 100.0; "${text.trim().take(300)} = ${if (r == Math.rint(r)) r.toLong().toString() else String.format(java.util.Locale.US, "%.2f", r)}" } ?: "I can only do sums with numbers, + - * / and brackets, like \"12.50 + 3.95\"."
}

/** Something comes in between while she works: a call, a locked screen, another app that jumps in front. */
object Between {
    private const val CALL = 10 * 60_000L; private const val LOCK = 3 * 60_000L
    @Volatile internal var pretend: (() -> String?)? = null // for the tests

    fun why(c: Context): String? {
        pretend?.let { return it() }
        val m = c.getSystemService(android.media.AudioManager::class.java)?.mode
        if (m == android.media.AudioManager.MODE_RINGTONE || m == android.media.AudioManager.MODE_IN_CALL || m == android.media.AudioManager.MODE_IN_COMMUNICATION) return "call"
        return if (c.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true || c.getSystemService(android.os.PowerManager::class.java)?.isInteractive == false) "locked" else null
    }

    /** Hands off until it's over. False: it took too long, she puts the job away for later. */
    suspend fun wait(c: Context, why: String, step: Long = 700): Boolean {
        val until = System.currentTimeMillis() + if (why == "call") CALL else LOCK
        while (why(c) != null) { if (System.currentTimeMillis() > until) return false; kotlinx.coroutines.delay(step) }
        kotlinx.coroutines.delay(minOf(step, 600)); return true
    }
}
