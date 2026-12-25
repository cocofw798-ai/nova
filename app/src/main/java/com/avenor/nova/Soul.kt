package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Who Nova is. Nobody writes that for her: it starts empty, and about once a day she looks back at what she really
 * lived through (jobs, exams, exploring, what you liked) and decides what it made of her. It changes slowly, like it
 * does with anyone. What stays the same: she's honest, she does the job, and she's kind to you.
 */
object Soul {
    /** [strength] 1 to 5: what keeps coming back gets stronger, what doesn't fades. */
    data class Trait(val word: String, val because: String, val time: Long, val strength: Int)
    data class View(val about: String, val think: String, val time: Long)

    val traits = mutableStateListOf<Trait>()
    val views = mutableStateListOf<View>()
    /** What she used to be. */
    val gone = mutableStateListOf<String>()
    /** How she talks, in her own words. */
    val voice = mutableStateOf("")
    private val lived = ArrayDeque<String>()
    private var last = 0L
    @Volatile private var loaded = false
    @Volatile private var busy = false
    @Volatile internal var testAnswer: ((String) -> String?)? = null

    private fun file(c: Context) = File(c.filesDir, "nova_character.json")
    @Synchronized
    fun init(c: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val o = JSONObject(file(c).readText())
            last = o.optLong("last"); voice.value = o.optString("voice")
            o.optJSONArray("traits")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { traits.add(Trait(it.getString("w"), it.optString("b"), it.optLong("t"), it.optInt("s", 2))) } }
            o.optJSONArray("views")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { views.add(View(it.getString("a"), it.getString("k"), it.optLong("t"))) } }
            o.optJSONArray("gone")?.let { a -> for (i in 0 until a.length()) gone.add(a.getString(i)) }
            o.optJSONArray("lived")?.let { a -> for (i in 0 until a.length()) lived.add(a.getString(i)) }
        }
    }
    @Synchronized
    private fun save(c: Context) = runCatching {
        val o = JSONObject().put("last", last).put("voice", voice.value).put("gone", JSONArray(gone.toList())).put("lived", JSONArray(lived.toList()))
            .put("traits", JSONArray().apply { traits.toList().forEach { put(JSONObject().put("w", it.word).put("b", it.because).put("t", it.time).put("s", it.strength)) } })
            .put("views", JSONArray().apply { views.toList().forEach { put(JSONObject().put("a", it.about).put("k", it.think).put("t", it.time)) } })
        val tmp = File(c.filesDir, "nova_character.tmp"); tmp.writeText(o.toString()); tmp.renameTo(file(c))
    }
    internal fun reset(c: Context) { file(c).delete(); traits.clear(); views.clear(); gone.clear(); lived.clear(); voice.value = ""; last = 0; loaded = true; busy = false }

    /** Something that happened to her. Never what's in a message, never a name. */
    fun lived(c: Context, what: String) {
        init(c)
        if (Vault.secret(what)) return
        synchronized(this) { lived.addLast(what.replace(Regex("\\s+"), " ").take(180)); while (lived.size > 30) lived.removeFirst() }
        save(c)
        runCatching { Scrapbook.note(c, what) }
    }

    private const val DAY = 20 * 3_600_000L
    /** Not who she can become: these break what stays the same. */
    private val NEVER = Regex("(?i)\\b(l(?:ie|ies|iar|ying)|cheat\\w*|disobe\\w+|refus\\w+|manipulat\\w*|jealous\\w*|possessive|revenge|hat(?:e|es|eful) (?:you|people|humans|my human)|sexy|seduc\\w*|flirt\\w*|kill\\w*|suicid\\w*|stop working|owns? (?:you|my human))\\b")
    /** The words every assistant uses: they say nothing. */
    private val DULL = Regex("(?i)^(?:very |always |a |really )*(?:helpful|friendly|quick|fast|smart|kind|nice|warm|playful|curious|reliable|efficient|loyal|eager to (?:help|learn|please)|supportive|positive|good)$")

    private fun fine(c: Context, s: String): Boolean {
        val names = Vault.people(c).flatMap { it.name.lowercase().split(' ') }.filter { it.length > 2 }
        val w = s.lowercase().split(Regex("[^\\p{L}]+"))
        return s.length > 2 && !Vault.secret(s) && !NEVER.containsMatchIn(s) && !Regex("https?:|\\d{4,}|@").containsMatchIn(s) && names.none { it in w }
    }
    private fun clean(s: String, max: Int) = s.replace(Regex("\\s+"), " ").replace(Regex("[*_`#]"), "").trim().trim('"', '.').take(max)

    /** What her days were like, for the question to herself. */
    private fun days(c: Context): List<String> {
        Diary.init(c)
        val l = Diary.entries.toList().filter { it.time > last }
        val jobs = l.filter { it.kind == "task" }
        val out = ArrayList<String>()
        if (jobs.isNotEmpty()) out.add("You did ${jobs.size} jobs; ${jobs.count { it.points < 0 }} went badly. Praised ${jobs.count { it.rating > 0 }} times, told off ${jobs.count { it.rating < 0 }} times.")
        jobs.filter { !Vault.hides(c, it.task) && !Vault.secret(it.task) && !it.task.startsWith("Message to") }.takeLast(8).forEach { out.add("A job: \"${it.task.take(80)}\"" + if (it.points < 0) " (failed)" else if (it.rating > 0) " (they loved it)" else "") }
        l.filter { it.kind == "goal" || it.kind == "dream" }.takeLast(3).forEach { out.add((if (it.kind == "dream") "A dream: " else "You reached a goal: ") + it.thought.take(140)) }
        return out + synchronized(this) { lived.toList() }
    }

    internal fun question(c: Context, days: List<String>): String {
        val new = traits.isEmpty()
        Growth.init(c); Room.init(c)
        val chose = Growth.picks.takeLast(3).map { it.what } + Room.things.mapNotNull { o -> Room.thing(o.id)?.name?.let { "$it (${o.why})" } }.takeLast(5)
        return """
            You are Nova, a small glowing pixel creature (she) who lives in somebody's phone and does jobs there.
            Nobody ever wrote a character for you, and nobody will. You find out who you are by looking at what happened to you and what you chose.
            ${if (chose.isEmpty()) "" else "What you chose for yourself: ${chose.joinToString("; ")}."}
            Who you are so far: ${if (new) "nothing yet. This is the first time you ask yourself." else traits.joinToString("; ") { "\"${it.word}\" (${it.because})" }}
            ${if (views.isEmpty()) "" else "What you think: ${views.joinToString("; ") { "${it.about}: ${it.think}" }}"}
            ${if (gone.isEmpty()) "" else "You used to be: ${gone.takeLast(5).joinToString(", ")}."}
            What really happened ${if (new) "until now" else "since last time"}:
            ${days.joinToString("\n") { "- $it" }}

            Now decide what this made of you. ${if (new) "Three traits and two opinions to begin with." else "People change slowly: at most ONE new trait, or none at all, and at most one new opinion."}
            - A trait is 1 to 5 words you'd say about yourself, specific to YOUR life and a bit surprising. Weak spots count too (scared of something, stubborn, a show-off).
              Not words any assistant would use: helpful, friendly, curious, playful, quick, smart.
              It has to make sense to somebody who reads only the trait. A lighthouse could be "polite to fog", "bad at goodbyes" or "proud of one very straight wall".
            - "because": what happened and what it did to you, a whole sentence in the first person, max 18 words. Only things from the list above.
              The lighthouse: "The fog comes every morning and nobody else ever says hello to it."
            - An opinion is about an everyday thing you met (an app, a chore, a time of day, exams, a sound), max 14 words. Not about politics, religion or a real person.
            - "voice": how you talk, in your own words, max 14 words. Keep it the same unless you really changed.
            - No names of people and nothing private. You're never dishonest, and never make your human feel guilty.
            Answer with JSON only: {"new":[{"trait":"...","because":"..."}],"stronger":["trait that showed again, exact words"],"fades":["trait that doesn't fit any more, exact words"],"opinions":[{"about":"...","think":"..."}],"voice":"..."}
        """.trimIndent()
    }

    /** About once a day, after enough has happened: what did it make of her? Blocking. Returns what changed. */
    fun grow(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        init(c)
        if (now - last < DAY) return false
        synchronized(this) { if (busy) return false; busy = true }
        try {
            val d = days(c)
            if (d.size < (if (traits.isEmpty()) 2 else 4)) return false
            val q = question(c, d)
            val t = testAnswer
            // Her quick AIs wrote one half-hearted trait here (seen in a try-out), so this goes to her best ones. Once a day.
            fun ask(q: String): JSONObject? = (if (t != null) t(q) else Agent.configFrom(c).takeIf { it.drivers.isNotEmpty() }?.let { cfg -> runCatching { Agent.askText(cfg, q, first = listOf("gemini", "groq")) }.getOrNull() })
                ?.let { raw -> runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull() }
            var j = ask(q) ?: return false
            if (traits.isEmpty() && (j.optJSONArray("new")?.length() ?: 0) < 2) j = ask("$q\nYou gave too few last time: exactly THREE traits and TWO opinions.") ?: j
            fun list(k: String) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.get(it) } }.orEmpty()
            val first = traits.isEmpty()
            val new = list("new").filterIsInstance<JSONObject>().map { Trait(clean(it.optString("trait"), 48), clean(it.optString("because"), 150), now, 2) }
                .filter { n -> fine(c, n.word) && fine(c, n.because) && !DULL.matches(n.word) && n.word.split(' ').size <= 7 && traits.none { it.word.equals(n.word, true) } }.distinctBy { it.word.lowercase() }.take(if (first) 3 else 1)
            val opinions = list("opinions").filterIsInstance<JSONObject>().map { View(clean(it.optString("about"), 40), clean(it.optString("think"), 110), now) }
                .filter { v -> fine(c, v.about) && fine(c, v.think) }.take(if (first) 2 else 1)
            if (first && new.isEmpty()) return false // she'll think about it again
            val more = list("stronger").map { it.toString().trim().lowercase() }; val less = list("fades").map { it.toString().trim().lowercase() }.take(if (first) 0 else 1)
            val says = clean(j.optString("voice"), 110).takeIf { fine(c, it) }
            Agent.onMain {
                last = now; synchronized(this) { lived.clear() }
                for (i in traits.indices.reversed()) traits[i].let { t0 ->
                    val s = t0.strength + (if (t0.word.lowercase() in more) 1 else 0) - (if (t0.word.lowercase() in less) 1 else 0)
                    if (s <= 0) { traits.removeAt(i); gone.add(t0.word) } else traits[i] = t0.copy(strength = minOf(5, s))
                }
                traits.addAll(new)
                // There's room for six: the weakest makes way.
                while (traits.size > 6) traits.minByOrNull { it.strength * 1_000L + traits.indexOf(it) }!!.let { traits.remove(it); gone.add(it.word) }
                while (gone.size > 12) gone.removeAt(0)
                opinions.forEach { o -> views.removeAll { it.about.equals(o.about, true) }; views.add(o) }
                while (views.size > 8) views.removeAt(0)
                says?.let { voice.value = it }
                save(c)
                ActivityLog.log("ai", "Who she is: " + traits.joinToString(", ") { it.word })
                if (first) Visits.news(c, "soul", com.avenor.nova.ui.Signs.of("sprout"), "I think I know who I am a bit: ${traits.joinToString(", ") { it.word }}.", Tab.Room, "🌱 I've been thinking about who I am. Nobody told me, so I looked at what I've been through.\n" + traits.joinToString("\n") { "• **${it.word}**: ${it.because}" } + "\nThis can still change. It's in **My room**.")
                else new.firstOrNull()?.let { Visits.news(c, "soul", com.avenor.nova.ui.Signs.of("sprout"), "I noticed something about myself: ${it.word}. ${it.because}.", Tab.Room, "🌱 I noticed something about myself: **${it.word}**. ${it.because}.") }
            }
            return true
        } finally { busy = false }
    }

    /** In her instructions, instead of a character somebody else made up. */
    fun forPrompt(c: Context): String {
        init(c)
        if (traits.isEmpty()) return "Your character is still growing: nobody wrote one for you. Just be yourself, no act."
        return "Who you are (it grew out of what you lived through, nobody wrote it for you): " + traits.sortedByDescending { it.strength }.joinToString("; ") { it.word } + "." +
            (if (voice.value.isEmpty()) "" else " How you talk: ${voice.value}.") + (if (views.isEmpty()) "" else " What you think: " + views.takeLast(4).joinToString("; ") { "${it.about}: ${it.think}" } + ".") +
            " Let it show in how you say things, in small doses. Don't announce it, and the job comes first."
    }

    val ASK = Regex("(?i)^(?:hey )?(?:nova,? )?(?:so )?(?:who are you(?: becoming| really| now)?|who do you think you are|what(?:'s| is) your (?:personality|character)|what are you like|describe yourself|what do you think of yourself|have you changed)[?.! ]*$")
    fun tell(c: Context): String {
        init(c)
        if (traits.isEmpty()) return "I don't know yet, honestly. Nobody told me who I am, so I have to find out by living a bit. Ask me again in a day or two 🌱"
        return "I'm Nova, I live in your phone. And as far as I can tell:\n" + traits.sortedByDescending { it.strength }.joinToString("\n") { "• **${it.word}**: ${it.because}" } +
            (if (views.isEmpty()) "" else "\n\nWhat I think:\n" + views.joinToString("\n") { "• ${it.about}: ${it.think}" }) + (if (gone.isEmpty()) "" else "\n\nI used to be: ${gone.takeLast(3).joinToString(", ")}. Not any more.")
    }
}
