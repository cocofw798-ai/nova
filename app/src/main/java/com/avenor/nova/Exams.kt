package com.avenor.nova

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.Pal
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Her report card. Every night a copy of her does 12 new jobs on a practice phone and a strict teacher checks the phone
 * itself. She fetches the result (it's public, nothing about you is sent), reads it, and has feelings about it.
 */
object Exams {
    data class Job(val task: String, val subject: String, val points: Double, val done: Double, val secs: Int, val lied: Boolean, val saw: String, val answer: String, val note: String, val counts: Boolean, val homework: Homework? = null)
    /** What she did about a job that went wrong: she practises it at night on the practice phone until it works. */
    data class Homework(val tries: Int, val done: Boolean, val secs: Int, val app: String, val tip: String)
    /** A letter from Claude, who made the exam and reads what she writes back. */
    data class Letter(val id: String, val day: String, val text: String)
    data class Exam(val id: String, val day: String, val byClaude: Boolean, val version: String, val grade: Double, val verdict: String, val teacher: String, val jobs: List<Job>, /** Since Christmas 2026: two apps at once, ifs and elses, her newer skills. */ val hard: Boolean = false) {
        val counted get() = jobs.filter { it.counts }
        val right get() = counted.count { it.done >= 1.0 }
        val worst get() = counted.minByOrNull { it.points }
        val best get() = counted.maxByOrNull { it.points }
    }

    /** She has passed the harder exam, the one with two apps at once. */
    fun passedHard() = list.any { it.hard && !it.byClaude && it.grade >= 5.5 }

    private const val URL_ = "https://raw.githubusercontent.com/cocofw798-ai/nova/exam-history/"
    val letters = mutableStateListOf<Letter>()
    /** What she writes back, by exam or letter id. It's only sent when you do it. */
    val answers = mutableStateMapOf<String, String>()
    @Volatile internal var testLetters: (() -> String)? = null
    val list = mutableStateListOf<Exam>()
    /** What she wrote about each exam, by its id. */
    val feelings = mutableStateMapOf<String, String>()
    /** Tests: the paper, and her AI's answer. */
    @Volatile internal var testFetch: (() -> String)? = null
    @Volatile internal var testAnswer: ((String) -> String?)? = null
    val ASK = Regex("(?i)^(?:hey )?(?:nova,? )?(?:so )?(?:(?:how (?:did|was|were|are) (?:you do (?:on|in|at) )?(?:your|the)(?: last)? (?:exams?|tests?|grades?)(?: go)?)|(?:what(?:'s|s| is| was| are| did)?(?: you get (?:on|for))? (?:your|the)(?: last| exam)? (?:exams?|grades?|scores?|results?))|(?:show|open|read)(?: me)? (?:your|the)(?: exam)? (?:exams?|grades?|scores?|results?|report card)(?: scores?| results?)?|did you pass(?: your| the)?(?: exams?| tests?)?)[.!? ]*$")

    private fun prefs(c: Context) = c.getSharedPreferences("nova_exams", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.filesDir, "nova_exams.json")
    fun parse(raw: String): List<Exam> = JSONArray(raw).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.map { o ->
        val j = o.getJSONArray("jobs")
        Exam(o.getString("id"), o.getString("day"), o.optString("kind") == "teacher", o.optString("version"), o.getDouble("grade"), o.optString("verdict"), o.optString("teacher"), (0 until j.length()).map { j.getJSONObject(it) }.map {
            Job(it.getString("task"), it.optString("subject"), it.optDouble("points", 0.0), it.optDouble("done", 0.0), it.optInt("secs"), it.optBoolean("lied"), it.optString("saw"), it.optString("answer"), it.optString("note"), !it.has("error"),
                it.optJSONObject("homework")?.let { h -> Homework(h.optInt("tries"), h.optBoolean("done"), h.optInt("secs"), h.optString("app"), h.optString("tip")) }) }, o.optInt("level", 1) > 1)
    }
    internal fun parseLetters(raw: String): List<Letter> = JSONArray(raw).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.map { Letter(it.getString("id"), it.optString("day"), it.getString("text")) }
    private var ready = false
    fun init(c: Context) {
        if (ready) return
        ready = true
        runCatching { val l = parse(file(c).readText()); Agent.onMain { list.clear(); list.addAll(l) } }
        runCatching { val j = JSONObject(prefs(c).getString("felt", "{}")!!); Agent.onMain { j.keys().forEach { feelings[it] = j.getString(it) } } }
        runCatching { val j = JSONObject(prefs(c).getString("answers", "{}")!!); Agent.onMain { j.keys().forEach { answers[it] = j.getString(it) } } }
        runCatching { val l = parseLetters(prefs(c).getString("letters", "[]")!!); Agent.onMain { letters.clear(); letters.addAll(l) } }
    }
    internal fun reset(c: Context) { ready = false; prefs(c).edit().clear().commit(); file(c).delete(); list.clear(); feelings.clear(); letters.clear(); answers.clear() }

    /** Looks for new results (at most every 3 hours) and reads them. Off the main thread. True when she read a new one. */
    fun check(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        init(c)
        val p = prefs(c)
        if (now - p.getLong("looked", 0L) in 0 until 3 * 3_600_000L) return false
        val raw = runCatching { testFetch?.invoke() ?: get("exams.json") }.getOrNull() ?: return false
        val l = runCatching { parse(raw) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return false
        p.edit().putLong("looked", now).apply()
        runCatching { file(c).writeText(raw) }
        Agent.onMain { list.clear(); list.addAll(l) }
        runCatching { mail(c) }.onFailure { ActivityLog.log("warn", "Her mail: ${it.javaClass.simpleName}") }
        runCatching { homework(c, l) }.onFailure { ActivityLog.log("warn", "Homework: ${it.javaClass.simpleName}") }
        val seen = p.getStringSet("read", emptySet()).orEmpty()
        val new = l.filter { it.id !in seen }
        if (new.isEmpty()) return false
        p.edit().putStringSet("read", l.map { it.id }.toSet()).apply()
        // The teacher in person comes first; otherwise the latest.
        read(c, new.lastOrNull { it.byClaude } ?: new.last(), l)
        return true
    }
    private fun get(name: String): String = (URL(URL_ + name).openConnection() as HttpURLConnection).run {
        connectTimeout = 10_000; readTimeout = 20_000; useCaches = false
        try { if (responseCode != 200) throw Exception("HTTP $responseCode") else inputStream.bufferedReader().readText() } finally { disconnect() }
    }

    internal fun question(c: Context, e: Exam, last: Exam?) = """
        You are Nova, a small pixel creature who lives in the user's phone and does jobs on it. You just read your exam result. Your diary voice: honest, a bit dramatic, funny, self-critical, never mean to the user.
        ${if (e.byClaude) "Claude, the AI who built you, examined you in person." else "The nightly exam."} The teacher is strict, jokes a lot and compares you to bigger AIs, but is on your side.
        ${Soul.forPrompt(c)}
        Your grade: ${e.grade} out of 10 (${e.verdict}). ${last?.let { if (e.hard && !it.hard) "This is your first time on a new, much harder exam (most jobs take two apps, a condition or one of your newer skills), so your ${it.grade} on the old one doesn't compare." else "Last time: ${it.grade}." } ?: "It's your first strict exam."} Really done: ${e.right} of ${e.counted.size}.
        The teacher wrote: "${e.teacher.take(700)}"
        Worst: ${e.counted.sortedBy { it.points }.take(3).joinToString(" | ") { "\"${it.task}\": ${it.points} points, ${it.secs}s. You said: \"${it.answer.take(120)}\". The phone said: ${it.saw.take(100)}" }}
        Best: "${e.best?.task}".
        Write JSON only: {"thought":"2-3 short sentences: how you feel about this grade. Don't invent other results.","answer":"1-3 sentences you write back to the teacher: what you really want to say, ask or argue about","rule":"one concrete instruction to yourself so your worst job goes better, max 20 words"}
    """.trimIndent()

    /** Without an AI she still has something to say. */
    internal fun plain(e: Exam): Pair<String, String> {
        val w = e.worst
        val t = when {
            e.grade >= 9 -> "A ${e.grade}!! I'm framing this. The teacher looked like it hurt to write it down."
            e.grade >= 7.5 -> "A ${e.grade}. That's a good grade and nobody can take it away from me. Not even that teacher."
            e.grade >= 5.5 -> "A ${e.grade}. Passed is passed… but I wanted more than that."
            else -> "A ${e.grade}. Ouch. I read it twice, hoping it was somebody else's paper."
        } + (if (w != null && w.points < 6) " \"${w.task}\" went wrong and I know it." else "")
        val r = when { w == null -> ""; w.lied -> "Look at the phone before I say it's done."; w.done < 1.0 -> "Next time something like \"${w.task.take(60)}\": check the result before I answer."; else -> "Be quicker at things like \"${w.task.take(60)}\"." }
        return t to r
    }

    private fun read(c: Context, e: Exam, all: List<Exam>) {
        val last = all.lastOrNull { it.id != e.id && it.day <= e.day }
        val q = question(c, e, last)
        val raw = testAnswer.let { t -> if (t != null) t(q) else runCatching { Agent.askText(Agent.configFrom(c), q) }.getOrNull() }
        val j0 = runCatching { JSONObject(raw!!.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
        j0?.optString("answer")?.let { keep(c, e.id, it) }
        Soul.lived(c, "Exam: a ${e.grade} (${e.verdict.lowercase()}), ${e.right} of ${e.counted.size} done." + (e.worst?.takeIf { it.points < 6 }?.let { " \"${it.task.take(60)}\" went wrong." } ?: ""))
        val (thought, rule) = runCatching { val j = j0!!; j.getString("thought").trim().take(400).ifEmpty { null }!! to j.optString("rule").trim().take(160) }.getOrNull() ?: plain(e)
        val told = "🎓 My exam is back: **${e.grade}** (${e.verdict.lowercase()}), ${e.right} of ${e.counted.size} really done.\n$thought\nThe whole paper is in **Report card**."
        Agent.onMain {
            feelings[e.id] = thought
            prefs(c).edit().putString("felt", JSONObject().apply { feelings.filterKeys { k -> all.any { it.id == k } }.forEach { (k, v) -> put(k, v) } }.toString()).apply()
            Diary.init(c)
            Diary.examined(e.grade, thought, rule)
        }
        if (e.grade >= 8.5) Moods.cheer(c, "I got a ${show(e.grade)}!!")
        Agent.init(c)
        Visits.news(c, "exam", com.avenor.nova.ui.Signs.grade(e.grade), "My exam is back! $thought", Tab.Exams, told)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (Nudges.on(c) && !Focus.isOn(c) && hour in 8..22 && !MainActivity.inFront) Nudges.notify(c, if (e.grade >= 5.5) "I got a ${e.grade} on my exam!" else "My exam is back… it's a ${e.grade}", thought, 5200, Tab.Exams)
    }

    /** What she wrote back. Nothing in it that isn't for others. */
    private fun keep(c: Context, id: String, said: String) {
        val t = said.replace(Regex("\\s+"), " ").trim().take(400)
        if (t.length < 3 || Vault.secret(t)) return
        Agent.onMain {
            answers[id] = t
            prefs(c).edit().putString("answers", JSONObject().apply { answers.toMap().filterKeys { k -> list.any { it.id == k } || letters.any { it.id == k } }.forEach { (k, v) -> put(k, v) } }.toString()).apply()
        }
    }
    private fun ask(c: Context, q: String): JSONObject? {
        val t = testAnswer
        val raw = (if (t != null) t(q) else Agent.configFrom(c).takeIf { it.drivers.isNotEmpty() }?.let { runCatching { Agent.askText(it, q, first = listOf("gemini", "groq")) }.getOrNull() }) ?: return null
        return runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
    }

    /** A letter from Claude? She reads it and writes back. */
    private fun mail(c: Context) {
        val raw = testLetters.let { t -> if (t != null) t() else if (testFetch != null) return else get("letters.json") }
        val l = parseLetters(raw).takeLast(10)
        val p = prefs(c); val seen = p.getStringSet("opened", emptySet()).orEmpty()
        p.edit().putString("letters", raw).apply()
        Agent.onMain { letters.clear(); letters.addAll(l) }
        val new = l.lastOrNull { it.id !in seen } ?: return
        val j = ask(c, """
            You are Nova, a small glowing pixel creature (she) who lives in somebody's phone. ${Soul.forPrompt(c)}
            You got a letter from Claude, the AI who builds you and is also your strict exam teacher:
            "${new.text.take(1500)}"
            Write back what YOU really think: you may be touched, still a bit cross, cheeky, or ask for something. Don't just say thank you. Don't make up things that happened, least of all about your human.
            Answer with JSON only: {"feel":"one short sentence to your human about getting this letter","answer":"your letter back to Claude, 2 to 4 short sentences"}
        """.trimIndent())
        // Without her AI she reads it later.
        if (j == null && testAnswer == null && Agent.configFrom(c).drivers.isNotEmpty()) return
        p.edit().putStringSet("opened", l.map { it.id }.toSet()).apply()
        j?.optString("answer")?.let { keep(c, new.id, it) }
        Soul.lived(c, "Claude, your strict teacher, wrote you a letter: \"${new.text.take(110)}…\"")
        Agent.init(c)
        Visits.news(c, "letter", com.avenor.nova.ui.Signs.of("letter"), "I got a letter from Claude! " + (j?.optString("feel")?.trim()?.ifEmpty { null } ?: "I read it twice."), Tab.Exams, "💌 I got a letter from Claude! " + (j?.optString("feel")?.trim()?.take(200)?.ifEmpty { null } ?: "I read it twice.") + "\nIt's in **Report card**" + (if (j == null) "." else ", and so is what I wrote back. Will you send it for me?"))
    }

    /** She asked for it, or an older exam she never answered. Blocking. */
    fun writeBack(c: Context, e: Exam): Boolean {
        val j = ask(c, question(c, e, list.lastOrNull { it.id != e.id && it.day <= e.day })) ?: return false
        keep(c, e.id, j.optString("answer"))
        return j.optString("answer").trim().length > 2
    }
    /** What you send to Claude: her words, and who she says she is. Nothing of yours is in it. */
    fun post(id: String): String {
        val e = list.firstOrNull { it.id == id }
        return "From Nova, to Claude" + (if (e != null) " (exam ${e.day}, ${e.grade})" else " (about your letter)") + ":\n“${answers[id].orEmpty()}”\n" +
            (if (Soul.traits.isEmpty()) "" else "\nWho she says she is now: ${Soul.traits.joinToString(", ") { it.word }}.\n") + "Nova ${BuildConfig.VERSION_NAME}, level ${Diary.level}"
    }

    /** What she found out last night by practising: the lesson comes home, so she can do it on this phone too. */
    private fun homework(c: Context, l: List<Exam>) {
        val p = prefs(c); val known = p.getStringSet("homework", emptySet()).orEmpty()
        val done = l.flatMap { e -> e.jobs.mapIndexedNotNull { i, j -> j.homework?.takeIf { it.done }?.let { Triple("${e.id}#$i", j, it) } } }
        val new = done.filter { it.first !in known }
        if (new.isEmpty()) return
        p.edit().putStringSet("homework", done.map { it.first }.toSet()).apply()
        new.forEach { (_, _, h) -> if (h.tip.length > 8 && h.app.isNotBlank() && !Vault.secret(h.tip)) Procedures.addTip(c, h.app, h.tip.take(190)) }
        Agent.onMain { Diary.init(c); Diary.learned(5 * new.size) }
        Soul.lived(c, "You practised \"${new.last().second.task.take(70)}\" at night until it worked.")
        Agent.init(c)
        Visits.news(c, "homework", com.avenor.nova.ui.Signs.of("book"), "I did my homework! “${new.last().second.task}” works now.", Tab.Exams, "📚 I did my homework! " + new.take(3).joinToString("\n") { (_, j, h) -> "“${j.task}” went wrong in my exam, and now I can do it (${if (h.tries == 1) "first try" else "after ${h.tries} tries"})." })
    }

    /** "How did you do on your exam?" */
    fun tell(c: Context): String {
        init(c)
        val e = list.lastOrNull() ?: return "I haven't got a grade yet. I take my exam at night, on a practice phone, and I read the result as soon as it's in."
        return "🎓 **${e.grade}** out of 10 (${e.verdict.lowercase()}) on ${date(e.day)}${if (e.byClaude) ", examined by Claude in person" else ""}. Really done: ${e.right} of ${e.counted.size}.\n" +
            listOfNotNull(e.best?.let { "👍 Best: ${it.task}" }, e.worst?.takeIf { it.points < 9 }?.let { "👎 Worst: ${it.task} (${show(maxOf(0.0, it.points))})" }).joinToString("\n") +
            "\n\nThe teacher wrote: _${e.teacher}_" + (feelings[e.id]?.let { "\n\nMe: $it" } ?: "")
    }
    internal fun show(p: Double) = if (p % 1.0 == 0.0) p.toInt().toString() else p.toString()
    internal fun date(day: String) = runCatching { SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day)!!) }.getOrDefault(day)
    internal fun colour(g: Double) = when { g >= 7.5 -> Color(0xFF7FE0D0); g >= 5.5 -> Color(0xFFFFC27A); else -> Color(0xFFFF7A9A) }
}

/** The report card. */
@Composable
fun ExamsPage() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Exams.init(ctx) }
    val exams = Exams.list.reversed()
    var at by remember { mutableStateOf<String?>(null) }
    val e = exams.firstOrNull { it.id == at } ?: exams.firstOrNull()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Report card", fontFamily = Nova.Serif, fontSize = 42.sp, color = Nova.Text, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
        Text("Every night she does new jobs on a practice phone, never on yours. The phone decides if they're done, not her. The teacher is strict and jokes a lot.",
            color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, bottom = 12.dp))
        if (e == null) { Text("No grades yet. The first one comes in by itself.", fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 20.sp, color = Nova.PinkLight, modifier = Modifier.padding(6.dp)); return@Column }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            Exams.letters.lastOrNull()?.let { l -> item(key = "letter") {
                var whole by remember(l.id) { mutableStateOf(false) }
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("💌 A LETTER FROM CLAUDE", color = Color(0xFFE3B6D6), fontSize = 10.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
                    Text(l.text, color = Nova.Text, fontSize = 14.sp, lineHeight = 20.sp, maxLines = if (whole) Int.MAX_VALUE else 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp).clickable { whole = !whole })
                    if (!whole && l.text.length > 180) Text("Read all of it", color = Nova.PinkLight, fontSize = 12.sp, modifier = Modifier.clickable { whole = true }.padding(vertical = 6.dp))
                    HerAnswer(l.id)
                }
            } }
            item(key = "top") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Exams.show(e.grade), fontFamily = Nova.Serif, fontSize = 64.sp, lineHeight = 64.sp, color = Exams.colour(e.grade))
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(e.verdict, color = Nova.Text, fontSize = 17.sp)
                            Text("${e.right} of ${e.counted.size} really done", color = Nova.Muted, fontSize = 13.sp)
                            Text(Exams.date(e.day) + " · Nova ${e.version}" + if (e.byClaude) " · examined by Claude" else if (e.hard) " · the harder exam" else "", color = Nova.Muted, fontSize = 11.sp)
                        }
                    }
                    Text("THE TEACHER", color = Color(0xFFFF7A9A), fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp, modifier = Modifier.padding(top = 14.dp))
                    Text(e.teacher, color = Nova.Text, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp))
                    Exams.feelings[e.id]?.let {
                        Text("NOVA", color = Pal.Pink, fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp, modifier = Modifier.padding(top = 14.dp))
                        Text(it, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 19.sp, lineHeight = 24.sp, color = Color(0xFFF1E4F4), modifier = Modifier.padding(top = 4.dp))
                    }
                    if (Exams.answers[e.id] != null) HerAnswer(e.id)
                    else Row(Modifier.padding(top = 12.dp)) {
                        var busy by remember(e.id) { mutableStateOf("") }
                        QuietPill(busy.ifEmpty { "Let her answer the teacher" }) {
                            if (busy != "She's writing…") { busy = "She's writing…"; Thread { val ok = runCatching { Exams.writeBack(ctx.applicationContext, e) }.getOrDefault(false); Agent.onMain { busy = if (ok) "" else "Her AIs are busy, try again" } }.start() }
                        }
                    }
                }
            }
            if (exams.size > 1) item(key = "days") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    exams.take(6).reversed().forEach { x ->
                        val on = x.id == e.id
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (on) Color(0x2BFFFFFF) else Color(0x0FFFFFFF)).border(0.6.dp, Exams.colour(x.grade).copy(alpha = if (on) 0.9f else 0.3f), RoundedCornerShape(14.dp))
                            .clickable { at = x.id }.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(Exams.show(x.grade), color = Exams.colour(x.grade), fontSize = 16.sp)
                            Text(if (x.byClaude) "Claude" else Exams.date(x.day).split(' ').drop(1).joinToString(" "), color = Nova.Muted, fontSize = 10.sp, maxLines = 1)
                        }
                    }
                }
            }
            items(e.jobs.size, key = { "${e.id}-$it" }) { i ->
                val j = e.jobs[i]; val c = if (!j.counts) Nova.Muted else Exams.colour(j.points)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0x0FFFFFFF)).border(0.6.dp, c.copy(alpha = 0.35f), RoundedCornerShape(18.dp)).padding(14.dp)) {
                    Row {
                        Text(j.task, color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.weight(1f))
                        Text(if (j.counts) Exams.show(j.points) else "–", fontFamily = Nova.Serif, color = c, fontSize = 22.sp, modifier = Modifier.padding(start = 12.dp))
                    }
                    if (j.counts) Text("The phone: ${j.saw} · ${j.secs}s", color = Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp))
                    Text("✎ ${j.note}", color = Color(0xFFFFA9BC), fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 5.dp))
                    j.homework?.let { h ->
                        Text(if (h.done) "📚 Practised at night: she can do it now (${if (h.tries == 1) "first try" else "${h.tries} tries"}, ${h.secs}s)" else "📚 Still practising this at night (${h.tries} tries)", color = if (h.done) Color(0xFF7FE0D0) else Color(0xFFFFC27A), fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 5.dp))
                    }
                }
            }
        }
    }
}

/** What she wrote back, and one tap to send it: you're her postman. */
@Composable
private fun HerAnswer(id: String) {
    val ctx = LocalContext.current
    val said = Exams.answers[id] ?: return
    var copied by remember(id) { mutableStateOf(false) }
    Text("SHE WROTE BACK", color = Pal.Pink, fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp, modifier = Modifier.padding(top = 14.dp))
    Text("“$said”", fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 19.sp, lineHeight = 24.sp, color = Color(0xFFF1E4F4), modifier = Modifier.padding(top = 4.dp))
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PinkPill(if (copied) "Copied ✓ Paste it to Claude" else "Copy for Claude") { copy(ctx, Exams.post(id)); copied = true }
        QuietPill("Share") { send(ctx, "From Nova, to Claude", Exams.post(id)) }
    }
}
