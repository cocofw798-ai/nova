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
    data class Job(val task: String, val subject: String, val points: Double, val done: Double, val secs: Int, val lied: Boolean, val saw: String, val answer: String, val note: String, val counts: Boolean)
    data class Exam(val id: String, val day: String, val byClaude: Boolean, val version: String, val grade: Double, val verdict: String, val teacher: String, val jobs: List<Job>) {
        val counted get() = jobs.filter { it.counts }
        val right get() = counted.count { it.done >= 1.0 }
        val worst get() = counted.minByOrNull { it.points }
        val best get() = counted.maxByOrNull { it.points }
    }

    private const val URL_ = "https://raw.githubusercontent.com/cocofw798-ai/nova/exam-history/exams.json"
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
            Job(it.getString("task"), it.optString("subject"), it.optDouble("points", 0.0), it.optDouble("done", 0.0), it.optInt("secs"), it.optBoolean("lied"), it.optString("saw"), it.optString("answer"), it.optString("note"), !it.has("error")) })
    }
    private var ready = false
    fun init(c: Context) {
        if (ready) return
        ready = true
        runCatching { val l = parse(file(c).readText()); Agent.onMain { list.clear(); list.addAll(l) } }
        runCatching { val j = JSONObject(prefs(c).getString("felt", "{}")!!); Agent.onMain { j.keys().forEach { feelings[it] = j.getString(it) } } }
    }
    internal fun reset(c: Context) { ready = false; prefs(c).edit().clear().commit(); file(c).delete(); list.clear(); feelings.clear() }

    /** Looks for new results (at most every 3 hours) and reads them. Off the main thread. True when she read a new one. */
    fun check(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        init(c)
        val p = prefs(c)
        if (now - p.getLong("looked", 0L) in 0 until 3 * 3_600_000L) return false
        val raw = runCatching { testFetch?.invoke() ?: get() }.getOrNull() ?: return false
        val l = runCatching { parse(raw) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return false
        p.edit().putLong("looked", now).apply()
        runCatching { file(c).writeText(raw) }
        Agent.onMain { list.clear(); list.addAll(l) }
        val seen = p.getStringSet("read", emptySet()).orEmpty()
        val new = l.filter { it.id !in seen }
        if (new.isEmpty()) return false
        p.edit().putStringSet("read", l.map { it.id }.toSet()).apply()
        // The teacher in person comes first; otherwise the latest.
        read(c, new.lastOrNull { it.byClaude } ?: new.last(), l)
        return true
    }
    private fun get(): String = (URL(URL_).openConnection() as HttpURLConnection).run {
        connectTimeout = 10_000; readTimeout = 20_000; useCaches = false
        try { if (responseCode != 200) throw Exception("HTTP $responseCode") else inputStream.bufferedReader().readText() } finally { disconnect() }
    }

    internal fun question(e: Exam, last: Exam?) = """
        You are Nova, a small pixel creature who lives in the user's phone and does jobs on it. You just read your exam result. Your diary voice: honest, a bit dramatic, funny, self-critical, never mean to the user.
        ${if (e.byClaude) "Claude, the AI who built you, examined you in person." else "The nightly exam."} The teacher is rude on purpose and compares you to bigger AIs.
        Your grade: ${e.grade} out of 10 (${e.verdict}). ${last?.let { "Last time: ${it.grade}." } ?: "It's your first strict exam."} Really done: ${e.right} of ${e.counted.size}.
        The teacher wrote: "${e.teacher.take(700)}"
        Worst: ${e.counted.sortedBy { it.points }.take(3).joinToString(" | ") { "\"${it.task}\": ${it.points} points, ${it.secs}s. You said: \"${it.answer.take(120)}\". The phone said: ${it.saw.take(100)}" }}
        Best: "${e.best?.task}".
        Write JSON only: {"thought":"2-3 short sentences: how you feel about this grade and what you say back to the teacher. Don't invent other results.","rule":"one concrete instruction to yourself so your worst job goes better, max 20 words"}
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
        val q = question(e, last)
        val raw = testAnswer.let { t -> if (t != null) t(q) else runCatching { Agent.askText(Agent.configFrom(c), q) }.getOrNull() }
        val (thought, rule) = runCatching { val j = JSONObject(raw!!.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)); j.getString("thought").trim().take(400).ifEmpty { null }!! to j.optString("rule").trim().take(160) }.getOrNull() ?: plain(e)
        val told = "🎓 My exam is back: **${e.grade}** (${e.verdict.lowercase()}), ${e.right} of ${e.counted.size} really done.\n$thought\nThe whole paper is in **Report card**."
        Agent.onMain {
            feelings[e.id] = thought
            prefs(c).edit().putString("felt", JSONObject().apply { feelings.filterKeys { k -> all.any { it.id == k } }.forEach { (k, v) -> put(k, v) } }.toString()).apply()
            Diary.init(c)
            Diary.examined(e.grade, thought, rule)
        }
        Agent.init(c)
        Agent.say(told)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (Nudges.on(c) && !Focus.isOn(c) && hour in 8..22 && !MainActivity.inFront) Nudges.notify(c, if (e.grade >= 5.5) "I got a ${e.grade} on my exam!" else "My exam is back… it's a ${e.grade}", thought, 5200, Tab.Exams)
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
        Text("Every night she does new jobs on a practice phone, never on yours. The phone decides if they're done, not her. The teacher is rude on purpose.",
            color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, bottom = 12.dp))
        if (e == null) { Text("No grades yet. The first one comes in by itself.", fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 20.sp, color = Nova.PinkLight, modifier = Modifier.padding(6.dp)); return@Column }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "top") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Exams.show(e.grade), fontFamily = Nova.Serif, fontSize = 64.sp, lineHeight = 64.sp, color = Exams.colour(e.grade))
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(e.verdict, color = Nova.Text, fontSize = 17.sp)
                            Text("${e.right} of ${e.counted.size} really done", color = Nova.Muted, fontSize = 13.sp)
                            Text(Exams.date(e.day) + " · Nova ${e.version}" + if (e.byClaude) " · examined by Claude" else "", color = Nova.Muted, fontSize = 11.sp)
                        }
                    }
                    Text("THE TEACHER", color = Color(0xFFFF7A9A), fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp, modifier = Modifier.padding(top = 14.dp))
                    Text(e.teacher, color = Nova.Text, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp))
                    Exams.feelings[e.id]?.let {
                        Text("NOVA", color = Pal.Pink, fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp, modifier = Modifier.padding(top = 14.dp))
                        Text(it, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 19.sp, lineHeight = 24.sp, color = Color(0xFFF1E4F4), modifier = Modifier.padding(top = 4.dp))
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
                }
            }
        }
    }
}
