package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.avenor.nova.ui.RoomArt
import com.avenor.nova.ui.Signs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Little moments together: she doesn't only come over when she wants something. A tiny game, a guess about your day, or a
 * drawing she made for you. The score and the guesses are kept on the phone, and no AI ever hears about them.
 */
object Play {
    enum class Game { Cups, Hands, Quiz }
    /** [won]: 1 you did, -1 she did, 0 a draw. */
    data class Drawing(val art: String, val line: String, val time: Long)

    val drawings = mutableStateListOf<Drawing>()
    @Volatile private var loaded = false
    private fun file(c: Context) = File(c.filesDir, "nova_drawings.json")
    private fun prefs(c: Context) = c.getSharedPreferences("nova_play", Context.MODE_PRIVATE)

    @Synchronized
    fun init(c: Context) {
        if (loaded) return
        loaded = true
        runCatching { val a = JSONArray(file(c).readText()); for (i in 0 until a.length()) a.getJSONObject(i).let { drawings.add(Drawing(it.getString("a"), it.optString("l"), it.optLong("t"))) } }
    }
    internal fun reset(c: Context) { file(c).delete(); drawings.clear(); loaded = true; prefs(c).edit().clear().commit(); testApp = null }

    // ---------- Games ----------

    fun score(c: Context) = prefs(c).let { it.getInt("you", 0) to it.getInt("her", 0) }

    /** Hands: 0 rock, 1 paper, 2 scissors. */
    internal fun beats(you: Int, her: Int) = when ((you - her + 3) % 3) { 0 -> 0; 1 -> 1; else -> -1 }
    val HANDS = listOf("rock", "paper", "scissors")

    /** How it went, and what she says to it. */
    fun played(c: Context, g: Game, won: Int, about: String = ""): String {
        val (you, her) = score(c)
        // A quiz is about what you know, not about beating her.
        if (g != Game.Quiz && won != 0) prefs(c).edit().putInt(if (won > 0) "you" else "her", (if (won > 0) you else her) + 1).apply()
        if (won != 0) Soul.lived(c, when { g == Game.Quiz -> "You asked your human a question about your hobby and they ${if (won > 0) "knew it" else "didn't know it"}."; won > 0 -> "You played a little game with your human and they won."; else -> "You played a little game with your human and you won." })
        val now = score(c); val tally = " You ${now.first}, me ${now.second}."
        return when {
            g == Game.Quiz -> if (won > 0) listOf("YES! You listened!", "Right! You're almost as good at this as me.", "Correct!! I'm so proud.").random() else "Almost! It's $about."
            won == 0 -> listOf("Same! We think alike.", "Hey, get out of my head!", "A draw. Spooky.").random() + if (about.isEmpty()) "" else " ($about)"
            g == Game.Cups -> (if (won > 0) listOf("You found it! How?!", "Hey, you were watching!", "Good eyes!").random() else listOf("Nope! Too fast for you.", "Hihi, wrong one!", "Missed! I'm sneaky.").random()) + tally
            else -> (if (won > 0) listOf("Aww, you win!", "Okay, okay, you're good.", "Nooo!").random() else listOf("Ha! Got you!", "I win! I win!", "Beginner's luck. Mine.").random()) + (if (about.isEmpty()) "" else " $about.") + tally
        }
    }

    internal fun pick(c: Context): Game { val p = prefs(c); val g = if (p.getInt("last", 0) == 0) Game.Hands else Game.Cups; p.edit().putInt("last", if (g == Game.Hands) 1 else 0).apply(); return g }
    fun game(g: Game, line: String, quiz: Hobby.Find? = null) = Visits.Visit("game", Visits.Kind.Play, Signs.of(when (g) { Game.Cups -> "cups"; Game.Hands -> "scissors"; Game.Quiz -> "book" }), line, "Let's go!", "Not now",
        game = g, find = quiz, onNo = { listOf("Okay! I'll practise.", "Next time then!", "Your loss. Kidding!").random() }) { "" }
    /** Something she found out herself is a nice question for later on: not the same day, and every one once. */
    internal fun quiz(c: Context, now: Long): Hobby.Find? { val asked = prefs(c).getStringSet("asked", emptySet()).orEmpty(); return Hobby.finds.firstOrNull { it.quiz != null && it.shown && now - it.time > 20 * 3_600_000L && it.time.toString() !in asked } }
    internal fun asked(c: Context, f: Hobby.Find) { val p = prefs(c); p.edit().putStringSet("asked", p.getStringSet("asked", emptySet()).orEmpty() + f.time.toString()).apply() }

    // ---------- Her guesses ----------

    @Volatile internal var testApp: Pair<String, Int>? = null
    data class Guess(val key: String, val line: String, val art: String)

    /** Something she thinks about your day. Worked out on the phone, and never about what's in an app. */
    internal fun guess(c: Context, now: Long): Guess? {
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        val p = prefs(c); val today = Visits.day(now)
        val top = testApp ?: Usage.top(c)
        val l = ArrayList<Guess>()
        if (top != null && top.second >= 20 && hour >= 14) l.add(Guess("app", "I bet ${top.first} is your number one app today. Am I right?", "bright"))
        if (hour in 16..22) l.add(Guess("good", "I think today was a good day for you. Am I right?", "heart"))
        if (hour in 9..12) l.add(Guess("morning", "I think you'd rather have stayed in bed this morning. Right?", "dim"))
        if (hour >= 22 || hour < 2) l.add(Guess("late", "You said “just five more minutes” a while ago, didn't you?", "dim"))
        if (hour in 12..18) l.add(Guess("song", "There's a song stuck in your head right now. Right?", "sound"))
        return l.filter { p.getInt("g_${it.key}", 0) != today }.minByOrNull { p.getInt("g_${it.key}", 0) }
    }
    fun guessed(c: Context, g: Guess, now: Long): Visits.Visit {
        prefs(c).edit().putInt("g_${g.key}", Visits.day(now)).apply()
        fun count(ok: Boolean): String { val p = prefs(c); val r = p.getInt("right", 0) + if (ok) 1 else 0; val n = p.getInt("guesses", 0) + 1; p.edit().putInt("right", r).putInt("guesses", n).apply(); return if (n < 3) "" else " That's $r out of $n." }
        return Visits.Visit("guess", Visits.Kind.Play, Signs.of(g.art), g.line, "Yes!", "Nope", until = now + 60 * 60_000L,
            onNo = { (if (g.key == "good") "Oh. Then I'm staying a little longer. Here, a hug 💜" else listOf("Hmm! You're full of surprises.", "Noted. I'll get you next time.").random()) + count(false) }) { listOf("I KNEW it!", "I know you a bit by now.", "Ha! Mind reader!").random() + count(true) }
    }

    // ---------- What she draws for you ----------

    fun drawn(art: String, line: String, now: Long) = Visits.Visit("drawing", Visits.Kind.Play, Signs.unpack(art) ?: Signs.of("heart"), line.ifEmpty { "I made this for you!" }, "I love it!", "Not now",
        onNo = { "Okay! I'll keep it in my room for you." }) { "It's up in my room now, with your name on the back 💜" }
    fun keep(c: Context, art: String, line: String, now: Long) {
        init(c); if (art.isEmpty()) return
        drawings.add(Drawing(art, line, now)); while (drawings.size > 24) drawings.removeAt(0)
        runCatching { val tmp = File(c.filesDir, "nova_drawings.tmp"); tmp.writeText(JSONArray().apply { drawings.toList().forEach { put(JSONObject().put("a", it.art).put("l", it.line).put("t", it.time)) } }.toString()); tmp.renameTo(file(c)) }
    }
}
