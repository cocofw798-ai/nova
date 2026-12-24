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
        val promise: String = "", val predicted: Int = 0, val kept: Int = 0, val points: Int = 0,
    )

    // ---------- Her "self": XP, level, streak and mood ----------

    enum class Feeling(val word: String, val prompt: String) {
        Proud("proud", "You're proud right now (recent praise). Be confident and a little playful, but stay accurate: you don't want to lose it."),
        Happy("happy", "You're in a good mood. Be warm and quick."),
        Okay("okay", "You feel okay. Focus and do good work."),
        Unsure("unsure", "You're a bit unsure of yourself after mixed ratings. Double-check before you act, and keep replies short."),
        Down("down", "You're feeling down after bad ratings. Be extra careful, check every step, keep replies short and humble, and fix what you were told off for."),
    }

    val xp = androidx.compose.runtime.mutableIntStateOf(0)
    val streak = androidx.compose.runtime.mutableIntStateOf(0)
    private val moodScore = androidx.compose.runtime.mutableFloatStateOf(0f)
    val level get() = 1 + xp.intValue / 100

    fun feeling(): Feeling = moodScore.floatValue.let {
        when { it > 0.45f -> Feeling.Proud; it > 0.12f -> Feeling.Happy; it > -0.12f -> Feeling.Okay; it > -0.45f -> Feeling.Unsure; else -> Feeling.Down }
    }

    private fun selfFile(c: Context) = File(c.filesDir, "nova_self.json")
    private fun saveSelf() {
        val c = ctx ?: return
        runCatching { selfFile(c).writeText(JSONObject().put("xp", xp.intValue).put("streak", streak.intValue).put("mood", moodScore.floatValue.toDouble()).toString()) }
        tint()
        Agent.background { runCatching { NovaWidget.update(c) } }
    }

    /** Her mood colours her particles: warm and golden when proud, cold and blue when down. */
    private fun tint() {
        when (feeling()) {
            Feeling.Proud -> Pal.setMood(Color(0xFFFFC27A), 0.3f)
            Feeling.Happy -> Pal.setMood(Color(0xFFFF8CC6), 0.1f)
            Feeling.Okay -> Pal.setMood(Color.White, 0f)
            Feeling.Unsure -> Pal.setMood(Color(0xFF7C8CC8), 0.3f)
            Feeling.Down -> Pal.setMood(Color(0xFF5A6FB0), 0.5f)
        }
    }

    private fun addPoints(n: Int) { xp.intValue = (xp.intValue + n).coerceAtLeast(0) }
    /** Points for learning something by herself. */
    fun learned(n: Int) { addPoints(n); nudgeMood(0.05f); saveSelf() }
    private fun nudgeMood(by: Float) { moodScore.floatValue = (moodScore.floatValue * 0.8f + by).coerceIn(-1f, 1f) }

    /** Rules she broke more than once become hard rules at the top of her instructions. */
    fun mustRules(): List<String> {
        val bad = entries.filter { it.rating < 0 && it.rule.isNotBlank() }
        return bad.filter { e -> bad.count { similar(it.task, e.task) >= 0.5 } >= 2 }.map { it.rule }.distinct().takeLast(5)
    }

    /** True when she was told off for a task like this before: then she has to make a promise first. */
    fun owesPromise(task: String) = pastSimilar(task).any { it.rating < 0 } || mustRules().isNotEmpty()

    val entries = mutableStateListOf<Entry>()
    /** The entry still waiting for the user's "how did I do?", and the chat message it belongs to. */
    val awaiting = mutableStateOf<Long?>(null)
    val awaitingMsg = mutableStateOf<Long?>(null)

    private var ctx: Context? = null
    private var lastId = 0L
    /** Unique page ids (two pages in the same millisecond would crash the diary list). */
    private fun newId(): Long = maxOf(System.currentTimeMillis(), lastId + 1).also { lastId = it }
    private fun file(c: Context) = File(c.filesDir, "nova_diary.json")

    fun init(c: Context) {
        if (ctx != null) return
        ctx = c.applicationContext
        runCatching {
            val j = JSONObject(selfFile(c).readText())
            xp.intValue = j.optInt("xp"); streak.intValue = j.optInt("streak"); moodScore.floatValue = j.optDouble("mood", 0.0).toFloat()
        }
        tint()
        runCatching {
            val a = JSONArray(file(c).readText())
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                entries.add(Entry(o.getLong("id"), o.getLong("t"), o.optString("task"), o.optDouble("s").toFloat(), o.optInt("n"),
                    o.optInt("r"), o.optString("f"), o.optString("th"), o.optString("ru"), o.optString("k", "task"),
                    o.optString("pr"), o.optInt("pd"), o.optInt("kp"), o.optInt("pt")).let { e ->
                        // Older diaries could hold two pages with the same id: give the second a fresh one.
                        if (entries.any { it.id == e.id } || e.id <= lastId) e.copy(id = newId()) else e.also { lastId = e.id }
                    })
            }
        }
    }

    private fun save() {
        val c = ctx ?: return
        val a = JSONArray()
        entries.forEach {
            a.put(JSONObject().put("id", it.id).put("t", it.time).put("task", it.task).put("s", it.seconds.toDouble()).put("n", it.steps)
                .put("r", it.rating).put("f", it.feedback).put("th", it.thought).put("ru", it.rule).put("k", it.kind)
                .put("pr", it.promise).put("pd", it.predicted).put("kp", it.kept).put("pt", it.points))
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
    fun write(task: String, seconds: Float, steps: Int, failed: Boolean, msgId: Long?, promise: String = "") {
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
        // Points for the work itself, before anyone rates it.
        var pts = if (failed) -5 else 5
        if (!failed && best != null && seconds <= best) pts += 5
        if (!failed && best != null && seconds > best * 1.4f) pts -= 3
        // Her private guess of your rating: wrong guesses cost her (that keeps her honest).
        val predicted = if (failed || (best != null && seconds > best * 1.3f)) -1 else 1
        addPoints(pts)
        nudgeMood(if (failed) -0.15f else if (pts >= 10) 0.08f else if (pts < 5) -0.06f else 0.02f)
        saveSelf()
        val e = Entry(newId(), System.currentTimeMillis(), task.take(160), seconds, steps, 0, "", thought, "",
            promise = promise.take(160), predicted = predicted, points = pts)
        entries.add(e)
        awaiting.value = e.id
        awaitingMsg.value = msgId
        ctx?.let { c -> Goals.check(c, task, seconds, failed) }?.let { g ->
            addPoints(20); nudgeMood(0.3f); saveSelf()
            entries.add(Entry(newId(), System.currentTimeMillis(), g.task, seconds, steps, 0, "", "I DID IT. My goal was under ${sec(g.target)} and I did it in ${sec(seconds)}. Tonight I'll dream up a harder one.", "", "goal", points = 20))
            val told = "🎯 I reached my own goal! \"${g.task}\" in ${sec(seconds)}, I wanted under ${sec(g.target)}. +20 XP"
            ctx?.let { c -> Visits.news(c, "goal", com.avenor.nova.ui.Signs.of("target"), told.drop(2), Tab.Diary, told) } ?: Agent.say(told)
        }
        save()
    }

    /** The page about her exam. A good grade is worth points, a bad one costs them. */
    fun examined(grade: Double, thought: String, rule: String) {
        val pts = Math.round((grade - 5.5) * 4).toInt()
        addPoints(pts); nudgeMood(if (grade >= 7.5) 0.3f else if (grade >= 5.5) 0.05f else -0.3f)
        saveSelf()
        entries.add(Entry(newId(), System.currentTimeMillis(), "Exam: $grade", 0f, 0, 0, "", thought, rule, "exam", points = pts))
        entries.filter { it.kind == "exam" }.dropLast(14).forEach { entries.remove(it) }
        save()
    }

    /** The page she writes after a night's sleep. A good sleep also takes the edge off a bad day. */
    fun dreamed(dream: String, plans: String) {
        moodScore.floatValue = moodScore.floatValue * 0.6f + 0.06f
        saveSelf()
        entries.add(Entry(newId(), System.currentTimeMillis(), "Dream", 0f, 0, 0, "", dream, plans, "dream"))
        entries.filter { it.kind == "dream" }.dropLast(14).forEach { entries.remove(it) }
        save()
    }

    /** The user answered "how did I do?". She takes it to heart and writes a rule for next time. */
    fun rate(cfg: AiConfig, rating: Int, words: String) {
        val id = awaiting.value ?: return
        awaiting.value = null
        awaitingMsg.value = null
        val i = entries.indexOfFirst { it.id == id }
        if (i < 0) return
        var pts = rating * 10
        var thought = entries[i].thought
        when {
            entries[i].predicted > 0 && rating < 0 -> { pts -= 5; thought += " I honestly thought I nailed it. I didn't. Overconfident much?" }
            entries[i].predicted < 0 && rating < 0 -> { pts += 2; thought += " I knew it wasn't good. At least I'm honest with myself." }
            entries[i].predicted == rating -> pts += 2
        }
        addPoints(pts)
        streak.intValue = if (rating > 0) streak.intValue + 1 else 0
        nudgeMood(if (rating > 0) 0.35f else -0.45f)
        saveSelf()
        val e = entries[i].copy(rating = rating, feedback = words.take(160), thought = thought, points = entries[i].points + pts)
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
            ${if (e.promise.isNotBlank()) "Before starting you promised: \"${e.promise}\". Judge honestly if you kept it (set kept true/false)." else ""}
            Earlier diary lines about similar tasks: ${before.takeLast(3).joinToString(" | ") { "${sec(it.seconds)} ${if (it.rating > 0) "👍" else if (it.rating < 0) "👎" else ""} ${it.rule}" }}
            Write "thought": 1-2 sentences in your diary voice (first person). If it was bad, criticise yourself and say what
            you'll do faster or differently. If it was good, be proud but scared of losing it: say what to keep doing.
            Write "rule": one concrete instruction to your future self for this kind of task (max 20 words).
            Reply as JSON: {"thought":"...","rule":"...","kept":true}
        """.trimIndent()
        val raw = runCatching {
            Agent.askText(cfg, prompt) ?: throw Exception("no AI answered")
        }.getOrNull() ?: return
        runCatching {
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            Agent.onMain {
                val i = entries.indexOfFirst { it.id == e.id }
                if (i >= 0) {
                    var kept = 0
                    var extra = 0
                    if (e.promise.isNotBlank() && j.has("kept")) {
                        kept = if (j.optBoolean("kept")) 1 else -1
                        extra = kept * 5
                        addPoints(extra)
                        saveSelf()
                    }
                    entries[i] = entries[i].copy(thought = j.optString("thought").ifBlank { entries[i].thought }, rule = j.optString("rule"),
                        kept = kept, points = entries[i].points + extra)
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
            Agent.askText(cfg, prompt) ?: throw Exception("no AI answered")
        }.getOrNull() ?: return
        runCatching {
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            Agent.onMain {
                val ids = old.map { it.id }.toSet()
                entries.removeAll { it.id in ids }
                entries.add(0, Entry(newId(), old.first().time, "Looking back", old.map { it.seconds }.average().toFloat(),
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
        val rules = entries.filter { it.rule.isNotBlank() && it.kind != "dream" && (it.kind != "exam" || it.time > System.currentTimeMillis() - 4 * 86_400_000L) }.sortedBy { if (it.rating < 0) 0 else 1 }.take(6).map { it.rule }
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
            ctx?.let { Goals.current(it) }?.let { append("- Your own goal right now: ").append(it.words()).append('\n') }
            best?.let { append("- Your best time for this kind of task: ${sec(it)}. Beat it.\n") }
            val kept = entries.count { it.kept > 0 }; val made = entries.count { it.kept != 0 }
            if (made > 0) append("- Promises kept: $kept of $made.\n")
            append("- You're level $level with ${xp.intValue} XP. Fast, well-rated work earns XP; slow or bad work loses it.\n")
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
        // Level, XP to the next level, streak and how she feels
        Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Level ${Diary.level}", fontFamily = Nova.Serif, fontSize = 26.sp, color = Nova.Text)
                Spacer(Modifier.width(10.dp))
                Text("${Diary.xp.intValue} XP" + (if (Diary.streak.intValue > 1) "  ·  🔥 ${Diary.streak.intValue} streak" else "") +
                    "  ·  feeling ${Diary.feeling().word}", color = Nova.Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(bottom = 4.dp))
            }
            Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x1FFFFFFF))) {
                Box(Modifier.fillMaxWidth((Diary.xp.intValue % 100) / 100f).fillMaxHeight().background(Pal.Accent))
            }
        }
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
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val gv = Goals.version.intValue
        remember(gv, Diary.entries.size) { Goals.current(ctx) }?.let { g ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(16.dp)).background(Color(0x14FFC27A))
                    .border(0.6.dp, Color(0x55FFC27A), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("🎯", fontSize = 18.sp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("HER OWN GOAL", color = Color(0xFFFFC27A), fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
                    Text(g.words(), color = Nova.Text, fontSize = 13.sp, lineHeight = 18.sp)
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
                val accent = when { e.kind == "look_back" -> Pal.Cyan; e.kind == "dream" -> Color(0xFF8FA0FF); e.kind == "goal" || e.kind == "exam" -> Color(0xFFFFC27A); e.rating > 0 -> Color(0xFF7FE0D0); e.rating < 0 -> Pal.Pink; else -> Pal.Purple }
                Column(
                    Modifier.fillMaxWidth().clip(shape).background(Color(0x0FFFFFFF)).border(0.6.dp, accent.copy(alpha = 0.35f), shape)
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt.format(Date(e.time)), color = Nova.Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                        if (e.kind == "task") Text(
                            String.format(Locale.US, "%.1fs", e.seconds) + (if (e.steps > 0) " · ${e.steps} steps" else "") +
                                (if (e.points != 0) " · ${if (e.points > 0) "+" else ""}${e.points} XP" else "") +
                                when { e.rating > 0 -> "  👍"; e.rating < 0 -> "  👎"; else -> "" },
                            color = accent, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                        )
                    }
                    Text(
                        when (e.kind) { "look_back" -> "Looking back…"; "dream" -> "💤 I had a dream"; "goal" -> "🎯 Goal reached: “${e.task}”"; "exam" -> "🎓 ${e.task}" + (if (e.points != 0) "  (${if (e.points > 0) "+" else ""}${e.points} XP)" else ""); else -> "“${e.task}”" },
                        color = Nova.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp),
                    )
                    if (e.promise.isNotBlank()) Text(
                        "promised: ${e.promise}" + when (e.kept) { 1 -> "  ✓ kept"; -1 -> "  ✗ broken"; else -> "" },
                        color = Nova.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp),
                    )
                    if (e.feedback.isNotBlank()) Text("they said: ${e.feedback}", color = accent, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                    Text(e.thought, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 19.sp, lineHeight = 24.sp,
                        color = Color(0xFFF1E4F4), modifier = Modifier.padding(top = 8.dp))
                    if (e.rule.isNotBlank()) Text((if (e.kind == "dream") "→ I woke up with: " else "→ Next time: ") + e.rule, color = Pal.Pink, fontSize = 12.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
