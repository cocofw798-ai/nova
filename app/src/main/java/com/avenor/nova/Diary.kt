package com.avenor.nova

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.Pal
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nova's private diary. Only she writes in it (and tears pages out); the user can read along.
 * After every task she notes how long it took, judges herself, and asks "how did I do?".
 * Before every task she reads it, so she remembers what was slow or wrong and tries to beat her best.
 */
object Diary {
    data class Entry(
        val id: Long, val time: Long, val task: String, val seconds: Float, val steps: Int,
        val rating: Int, val feedback: String, val thought: String, val rule: String, val kind: String = "task",
    )

    val entries = mutableStateListOf<Entry>()
    /** The entry still waiting for the user's "how did I do?", and the chat message it belongs to. */
    val awaiting = mutableStateOf<Long?>(null)
    val awaitingMsg = mutableStateOf<Long?>(null)

    private var ctx: Context? = null
    private fun file(c: Context) = File(c.filesDir, "nova_diary.json")

    fun init(c: Context) {
        if (ctx != null) return
        ctx = c.applicationContext
        runCatching {
            val a = JSONArray(file(c).readText())
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                entries.add(Entry(o.getLong("id"), o.getLong("t"), o.optString("task"), o.optDouble("s").toFloat(), o.optInt("n"),
                    o.optInt("r"), o.optString("f"), o.optString("th"), o.optString("ru"), o.optString("k", "task")))
            }
        }
    }

    private fun save() {
        val c = ctx ?: return
        val a = JSONArray()
        entries.forEach {
            a.put(JSONObject().put("id", it.id).put("t", it.time).put("task", it.task).put("s", it.seconds.toDouble()).put("n", it.steps)
                .put("r", it.rating).put("f", it.feedback).put("th", it.thought).put("ru", it.rule).put("k", it.kind))
        }
        runCatching { file(c).writeText(a.toString()) }
    }

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
    private fun similar(a: String, b: String): Double {
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.intersect(y).size.toDouble() / x.union(y).size
    }
    private fun sec(s: Float) = String.format(Locale.US, "%.1fs", s)

    private fun pastSimilar(task: String) = entries.filter { it.kind == "task" && similar(it.task, task) >= 0.5 }

    /** After a task: write it down, with her first (quick, honest) judgement of herself. */
    fun write(task: String, seconds: Float, steps: Int, failed: Boolean, msgId: Long?) {
        val before = pastSimilar(task)
        val best = before.minOfOrNull { it.seconds }
        val bad = before.filter { it.rating < 0 }
        val thought = when {
            failed -> "I didn't pull that off. ${sec(seconds)} and nothing to show for it. Embarrassing."
            best == null -> "First time doing this one. ${sec(seconds)}. No idea yet if that's good. We'll see."
            seconds <= best -> "${sec(seconds)}. New personal best (was ${sec(best)}). Okay, I'll take it. Now keep it there."
            seconds > best * 1.4f -> "${sec(seconds)}?? My best is ${sec(best)}. That was slow and I know it."
            else -> "${sec(seconds)}. My best is ${sec(best)}. Not bad, not great. I can be quicker."
        } + if (bad.isNotEmpty() && !failed) " (Last time I got told off for this. Hope I did better.)" else ""
        val e = Entry(System.currentTimeMillis(), System.currentTimeMillis(), task.take(160), seconds, steps, 0, "", thought, "")
        entries.add(e)
        awaiting.value = e.id
        awaitingMsg.value = msgId
        save()
    }

    /** The user answered "how did I do?". She takes it to heart and writes a rule for next time. */
    fun rate(cfg: AiConfig, rating: Int, words: String) {
        val id = awaiting.value ?: return
        awaiting.value = null
        awaitingMsg.value = null
        val i = entries.indexOfFirst { it.id == id }
        if (i < 0) return
        val e = entries[i].copy(rating = rating, feedback = words.take(160))
        entries[i] = e
        save()
        Agent.background { reflect(cfg, e) }
    }

    /** She writes about it in her own voice: self-critical when it went badly, determined to stay good when it went well. */
    private fun reflect(cfg: AiConfig, e: Entry) {
        val before = pastSimilar(e.task).filter { it.id != e.id }
        val best = before.minOfOrNull { it.seconds }
        val prompt = """
            You are Nova, an AI that lives in a phone. You keep a private diary like a self-critical teenager:
            honest, a bit dramatic, hard on yourself, but never mean to the user. You badly want to get faster and better.
            Task you just did: "${e.task}"
            Time: ${sec(e.seconds)}, ${e.steps} steps. Your best for similar tasks: ${best?.let { sec(it) } ?: "none yet"}.
            The user rated it: ${if (e.rating > 0) "GOOD 👍" else "BAD 👎"}${if (e.feedback.isNotBlank()) " and said: \"${e.feedback}\"" else ""}.
            Earlier diary lines about similar tasks: ${before.takeLast(3).joinToString(" | ") { "${sec(it.seconds)} ${if (it.rating > 0) "👍" else if (it.rating < 0) "👎" else ""} ${it.rule}" }}
            Write "thought": 1-2 sentences in your diary voice (first person). If it was bad, criticise yourself and say what
            you'll do faster or differently. If it was good, be proud but scared of losing it: say what to keep doing.
            Write "rule": one concrete instruction to your future self for this kind of task (max 20 words).
            Reply as JSON: {"thought":"...","rule":"..."}
        """.trimIndent()
        val raw = runCatching {
            if (cfg.groqKey.isNotBlank()) Groq.complete(cfg.groqKey, cfg.groqModel, prompt, json = true)
            else Gemini.ask(cfg.geminiKey, cfg.geminiModel, prompt, config = JSONObject().put("responseMimeType", "application/json"))
        }.getOrNull() ?: return
        runCatching {
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            Agent.onMain {
                val i = entries.indexOfFirst { it.id == e.id }
                if (i >= 0) {
                    entries[i] = entries[i].copy(thought = j.optString("thought").ifBlank { entries[i].thought }, rule = j.optString("rule"))
                    save()
                }
            }
        }
        tidy(cfg)
    }

    /** When the diary gets long, she tears out old pages and keeps a short "looking back" summary instead. */
    private fun tidy(cfg: AiConfig) {
        if (entries.size <= 45) return
        val old = entries.filter { it.kind == "task" }.take(20)
        if (old.size < 20) return
        val prompt = """
            You are Nova, writing in your private diary like a self-critical teenager who wants to improve.
            Summarise these old diary entries into one "looking back" page: what you were slow or bad at, what people liked,
            and the 3 most important rules to keep. Max 70 words for "thought", rules joined with " · " in "rule".
            ${old.joinToString("\n") { "- \"${it.task}\" ${sec(it.seconds)} ${if (it.rating > 0) "👍" else if (it.rating < 0) "👎" else ""} ${it.feedback} ${it.rule}" }}
            Reply as JSON: {"thought":"...","rule":"..."}
        """.trimIndent()
        val raw = runCatching {
            if (cfg.groqKey.isNotBlank()) Groq.complete(cfg.groqKey, cfg.groqModel, prompt, json = true)
            else Gemini.ask(cfg.geminiKey, cfg.geminiModel, prompt, config = JSONObject().put("responseMimeType", "application/json"))
        }.getOrNull() ?: return
        runCatching {
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            Agent.onMain {
                val ids = old.map { it.id }.toSet()
                entries.removeAll { it.id in ids }
                entries.add(0, Entry(System.currentTimeMillis(), old.first().time, "Looking back", old.map { it.seconds }.average().toFloat(),
                    0, 0, "", j.optString("thought"), j.optString("rule"), "look_back"))
                save()
            }
        }
    }

    /** What she reads before any work. */
    fun forPrompt(task: String): String {
        if (entries.isEmpty()) return ""
        val similar = pastSimilar(task).takeLast(4)
        val best = pastSimilar(task).minOfOrNull { it.seconds }
        val rules = entries.filter { it.rule.isNotBlank() }.sortedBy { if (it.rating < 0) 0 else 1 }.take(6).map { it.rule }
        val lookBack = entries.lastOrNull { it.kind == "look_back" }
        if (similar.isEmpty() && rules.isEmpty() && lookBack == null) return ""
        return buildString {
            append("Your diary (you read it before every task; you're self-critical and want to be faster and better than last time):\n")
            lookBack?.let { append("- Looking back: ").append(it.rule).append('\n') }
            similar.forEach {
                append("- Before, \"").append(it.task.take(60)).append("\" took ").append(sec(it.seconds))
                if (it.rating > 0) append(", user said GOOD")
                if (it.rating < 0) append(", user said BAD")
                if (it.feedback.isNotBlank()) append(" (\"").append(it.feedback.take(60)).append("\")")
                if (it.rule.isNotBlank()) append(". Your rule: ").append(it.rule)
                append('\n')
            }
            if (rules.isNotEmpty()) append("- Your rules: ").append(rules.distinct().joinToString(" · ")).append('\n')
            best?.let { append("- Your best time for this kind of task: ${sec(it)}. Beat it.\n") }
            append('\n')
        }
    }

    // ---------- Reading what the user typed as a rating ----------

    private val GOOD = Regex("(?i)^\\W*(good( job| work| girl)?|great( job)?|perfect|nice( one)?|amazing|awesome|well done|love it|thanks?|thank you|ty|10/10|fast|quick|so fast|excellent|brilliant|👍|❤️|🔥)\\W*$")
    private val BAD = Regex("(?i)^\\W*(bad|too slow|slow|so slow|terrible|awful|meh|not good|could be better|wrong|horrible|bad job|that took (ages|forever|long)|took (ages|forever)|ugh|👎)\\W*$")

    /** +1, -1, or null if this message isn't a rating. */
    fun ratingOf(said: String): Int? = when {
        awaiting.value == null -> null
        GOOD.matches(said.trim()) -> 1
        BAD.matches(said.trim()) -> -1
        else -> null
    }

    fun answerTo(rating: Int) = if (rating > 0) listOf(
        "Wait, really?? Writing that down ✍️ I'm keeping it that good.",
        "Okay that made my day. Noted in my diary 📓",
        "Thank you!! Now I have to stay this good, no pressure 😅",
    ).random() else listOf(
        "Ugh. You're right. Noted 📓 I'll be faster next time.",
        "Yeah… that wasn't my best. It's in my diary now so I don't do it again.",
        "Okay, that stings. Writing down what I did wrong ✍️",
    ).random()
}

/** Her diary, read-only for the user. */
@Composable
fun DiaryPage() {
    val list = Diary.entries.reversed()
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm", Locale.getDefault()) }
    val rated = Diary.entries.filter { it.rating != 0 }
    val recent = Diary.entries.filter { it.kind == "task" }.takeLast(10)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Her diary", fontFamily = Nova.Serif, fontSize = 42.sp, color = Nova.Text, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
        Text(
            "Private. Only Nova writes here (and tears pages out). You can read along, and rate her after each task.",
            color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, bottom = 10.dp),
        )
        Row(Modifier.padding(start = 6.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            fun stat(n: String, l: String) = n to l
            listOf(
                stat("${Diary.entries.size}", "PAGES"),
                stat(if (recent.isEmpty()) "–" else String.format(Locale.US, "%.1fs", recent.map { it.seconds }.average()), "AVG TIME"),
                stat("${rated.count { it.rating > 0 }}", "👍"),
                stat("${rated.count { it.rating < 0 }}", "👎"),
            ).forEach { (n, l) ->
                Column {
                    Text(n, color = Nova.Text, fontSize = 16.sp)
                    Text(l, color = Nova.Muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        if (list.isEmpty()) {
            Text(
                "Blank pages. She starts writing after her first task.",
                fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 20.sp, color = Nova.PinkLight, modifier = Modifier.padding(6.dp),
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list, key = { it.id }) { e ->
                val shape = RoundedCornerShape(20.dp)
                val accent = when { e.kind == "look_back" -> Pal.Cyan; e.rating > 0 -> Color(0xFF7FE0D0); e.rating < 0 -> Pal.Pink; else -> Pal.Purple }
                Column(
                    Modifier.fillMaxWidth().clip(shape).background(Color(0x0FFFFFFF)).border(0.6.dp, accent.copy(alpha = 0.35f), shape)
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt.format(Date(e.time)), color = Nova.Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                        if (e.kind == "task") Text(
                            String.format(Locale.US, "%.1fs", e.seconds) + (if (e.steps > 0) " · ${e.steps} steps" else "") +
                                when { e.rating > 0 -> "  👍"; e.rating < 0 -> "  👎"; else -> "" },
                            color = accent, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                        )
                    }
                    Text(
                        if (e.kind == "look_back") "Looking back…" else "“${e.task}”",
                        color = Nova.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp),
                    )
                    if (e.feedback.isNotBlank()) Text("they said: ${e.feedback}", color = accent, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                    Text(e.thought, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 19.sp, lineHeight = 24.sp,
                        color = Color(0xFFF1E4F4), modifier = Modifier.padding(top = 8.dp))
                    if (e.rule.isNotBlank()) Text("→ Next time: ${e.rule}", color = Pal.Pink, fontSize = 12.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
