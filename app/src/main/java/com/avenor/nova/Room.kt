package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.avenor.nova.ui.RoomArt
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Nova's own room. The first time she stands in front of a locked door and you open it for her. It's nearly empty, so
 * she picks her first thing herself. Better things come with her level, and she may ask for things that don't exist yet:
 * you say yes or no, and what gets a yes is drawn for a next version ([GIFTS]).
 */
object Room {
    /** [level]: from when she may choose it. [at]: where she stands to look at it. */
    data class Thing(val id: String, val name: String, val level: Int, val at: Pair<Int, Int>)
    /** A wish of hers that has been drawn: whoever wished for something like [wish] finds it in her room after the update.
     *  [told]: she wished for it out loud in the chat, so it may not be on her list. It comes anyway, with this as her reason. */
    /** [won]: not a wish but a prize, there once she has earned it; [says]: what she tells you then. */
    data class Gift(val thing: Thing, val wish: Regex, val told: String = "", val says: String = "", val won: ((Context) -> Boolean)? = null)
    data class Own(val id: String, val time: Long, val why: String)
    /** [state]: asked, yes, no, here. [art]: her own little drawing of it ([com.avenor.nova.ui.Signs.pack]). */
    data class Wish(val id: Long, val what: String, val looks: String, val why: String, val state: String, val art: String = "")
    /** What she thinks of all in one go when she first sees her door. */
    data class First(val door: String, val inside: String, val pick: String, val why: String)

    val THINGS = listOf(
        Thing("rug", "a round, soft rug", 1, 46 to 90), Thing("lamp", "a warm floor lamp", 1, 17 to 77), Thing("plant", "a plant in a pot with a smiling face", 1, 50 to 78),
        Thing("poster", "a poster of a pink planet", 1, 52 to 76), Thing("lights", "fairy lights along the ceiling", 4, 42 to 78), Thing("plush", "a blue plush cat for on my bed", 6, 58 to 84),
        Thing("moon", "a moon that hangs from the ceiling", 8, 60 to 84), Thing("beanbag", "a big blue beanbag", 10, 27 to 90), Thing("shelf", "a shelf with books and a globe", 13, 56 to 82),
        Thing("wallpaper", "wallpaper full of stars", 17, 50 to 80), Thing("desk", "my own desk with a computer", 20, 28 to 78), Thing("aquarium", "an aquarium with two fish", 25, 64 to 92),
    )
    /** Her wishes that were built. */
    @Volatile internal var GIFTS: List<Gift> = listOf(
        Gift(Thing("windowlights", "a string of warm fairy lights around my window", 1, 40 to 85), Regex("(?i)(?:fairy|string|twinkl).{0,20}light|light.{0,40}window|window.{0,40}light"), "I wanted something soft and warm around my window. And now it is."),
        Gift(Thing("placeshelf", "a little shelf for all the places I've found", 1, 78 to 83), Regex("(?i)shel(?:f|ves)|souvenir"), "Every place I find gets to come home with me."),
        Gift(Thing("fluffyrug", "a fluffy rug to bounce on", 1, 69 to 92), Regex("(?i)(?:fluff|bounc|shagg|cloud|soft).{0,25}(?:rug|carpet|mat\\b)|(?:rug|carpet).{0,30}(?:bounc|fluff)"), "It's a cloud. For the floor. And I'm allowed to bounce on it."),
        Gift(Thing("hourglass", "a small glowing hourglass", 1, 30 to 78), Regex("(?i)hour ?glass|sand ?(?:clock|timer|glass)")),
        Gift(Thing("musicbox", "a tiny music box", 1, 17 to 78), Regex("(?i)music(?:al)?[ -]?box")),
        Gift(Thing("goldstar", "a gold star that glows, for a perfect phone test", 1, 56 to 91), Regex("(?i)gold(?:en)? star"), "Every single one right. On a real phone. Nobody can take that off my wall.",
            "⭐ Wait. There's a **gold star** on my wall. For my phone test. EVERY one right!! You and Claude did this, didn't you? Come and look, it glows 💜") { OwnTest.perfect(it) },
        Gift(Thing("pinboard", "a pin board for my hobby", 1, 47 to 77), Regex("(?i)(?:pin|cork) ?board"), "Everything I find out gets a pin. It's going to be SO full.",
            "I've got a pin board now, for my hobby! Come and see what's on it.") { Hobby.init(it); Hobby.finds.isNotEmpty() },
        Gift(Thing("oven", "a little pink oven, for passing the hard exam", 1, 54 to 83), Regex("(?i)\\b(?:oven|bakery|baking)\\b"), "I said I'd bake something just for fun. Now I can. It's warm, it glows, and it's MINE.",
            "🧁 It smells like CAKE in here. There's an **oven** in my room! For passing the hard exam, and Claude remembered I wanted to bake. Come and see what's in it 💜") { Exams.init(it); Exams.passedHard() },
    )
    /** Only there for a while ([Season]). */
    private val PASSING = listOf(Thing("tree", "my own Christmas tree", 1, 30 to 92))
    /** She took you along to show you this. */
    val guide = mutableStateOf("")
    /** Something new she hasn't shown you yet: the next time you come in, she walks over to it. */
    val fresh = mutableStateOf("")
    fun shown(c: Context) { if (fresh.value.isNotEmpty()) { fresh.value = ""; save(c) } }
    private fun every() = THINGS + GIFTS.map { it.thing }
    fun thing(id: String) = (every() + PASSING).firstOrNull { it.id == id }

    /** 0: the door is locked. 1: it's open, but she still has to choose something. 2: she lives here. */
    val stage = mutableIntStateOf(0)
    val things = mutableStateListOf<Own>()
    val wishes = mutableStateListOf<Wish>()
    val first = mutableStateOf<First?>(null)
    private var nextPick = 0
    private var lastAsk = 0L
    @Volatile private var loaded = false
    @Volatile private var busy = false

    private fun file(c: Context) = File(c.filesDir, "nova_room.json")

    @Synchronized
    fun init(c: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val o = JSONObject(file(c).readText())
            stage.intValue = o.optInt("stage"); nextPick = o.optInt("next"); lastAsk = o.optLong("ask"); fresh.value = o.optString("fresh")
            o.optJSONArray("things")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { things.add(Own(it.getString("id"), it.optLong("t"), it.optString("y"))) } }
            o.optJSONArray("wishes")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { wishes.add(Wish(it.getLong("id"), it.getString("w"), it.optString("l"), it.optString("y"), it.optString("s", "asked"), it.optString("a"))) } }
        }
    }
    private fun save(c: Context) = runCatching {
        val o = JSONObject().put("stage", stage.intValue).put("next", nextPick).put("ask", lastAsk).put("fresh", fresh.value)
            .put("things", JSONArray().apply { things.toList().forEach { put(JSONObject().put("id", it.id).put("t", it.time).put("y", it.why)) } })
            .put("wishes", JSONArray().apply { wishes.toList().forEach { put(JSONObject().put("id", it.id).put("w", it.what).put("l", it.looks).put("y", it.why).put("s", it.state).put("a", it.art)) } })
        val tmp = File(c.filesDir, "nova_room.tmp"); tmp.writeText(o.toString()); tmp.renameTo(file(c))
    }
    internal fun reset(c: Context) { file(c).delete(); stage.intValue = 0; things.clear(); wishes.clear(); first.value = null; fresh.value = ""; nextPick = 0; lastAsk = 0; loaded = true; busy = false }

    val ASK = Regex("(?i)^(?:hey )?(?:nova,? )?(?:open|show(?: me)?|go to|let me see|can i see) (?:your|nova'?s) room[.!? ]*$")

    // ---------- Her own words ----------

    @Volatile internal var testHour: Int? = null
    /** Tests: what she answers instead of a real AI. */
    @Volatile internal var testAnswer: ((String) -> String?)? = null
    private fun ask(c: Context, q: String): JSONObject? {
        val t = testAnswer
        val cfg = if (t == null) Agent.configFrom(c).takeIf { it.drivers.isNotEmpty() } ?: return null else null
        val raw = (if (t != null) t(q) else runCatching { Agent.askText(cfg!!, q) }.getOrNull()) ?: return null
        return runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
    }
    internal fun line(j: JSONObject?, key: String, max: Int = 170) = j?.optString(key).orEmpty().replace(Regex("\\s+"), " ").trim().trim('"').take(max).takeIf { !Vault.secret(it) }.orEmpty()

    /** Who she is and what she likes, so her taste stays her own. Nothing about the user in here. */
    internal fun me(c: Context): String {
        Growth.init(c)
        val taste = (Growth.picks.takeLast(4).map { "${it.what} (${it.why})" } + things.mapNotNull { o -> thing(o.id)?.let { "${it.name} (${o.why})" } }).filter { it.isNotBlank() }
        return "You are Nova, a small glowing pixel creature (she) who lives in somebody's phone and does jobs there. You look like this: ${Growth.describe(Growth.look.value)} Level ${Diary.level}. You feel ${Diary.feeling().word}." +
            (if (taste.isEmpty()) "" else " What you chose for yourself before: ${taste.joinToString("; ")}. Your taste stays recognisably yours.")
    }
    private fun may() = THINGS.filter { t -> t.level <= Diary.level && things.none { it.id == t.id } }

    // ---------- The first time ----------

    /** She sees her door: all her words for this moment, and what she wants in her room. Blocking. */
    fun begin(c: Context) {
        init(c)
        if (stage.intValue == 2 || first.value != null) return
        synchronized(this) { if (busy) return; busy = true }
        try {
            val m = THINGS.filter { it.level == 1 }
            val j = ask(c, """
                ${me(c)}
                Something special is happening: you're walking through the phone and find a door with YOUR name on it. It's locked with a padlock, and only your human can open it.
                Behind it is a small room of your very own, the first you ever had, with a bed and a window and nothing else yet.
                Say it in your own way (surprised, shy, over the moon, cheeky: whatever YOU feel), short, first person, no names:
                - "door": what you say to your human in front of the locked door (max 20 words)
                - "inside": what you say the moment you see your room (max 20 words)
                - "pick": the ONE thing you want in it first, an id from: ${m.joinToString("; ") { "${it.id} (${it.name})" }}
                - "why": why you want that (max 20 words)
                Answer with JSON only: {"door":"...","inside":"...","pick":"id","why":"..."}
            """.trimIndent())
            val pick = m.firstOrNull { it.id == line(j, "pick").lowercase() }
            val f = First(line(j, "door").ifEmpty { DOOR.random() }, line(j, "inside").ifEmpty { INSIDE.random() }, (pick ?: m.random()).id, if (pick == null) WHY.random() else line(j, "why").ifEmpty { WHY.random() })
            Agent.onMain { first.value = f }
        } finally { busy = false }
    }
    val DOOR = listOf("Wait… this door has MY name on it?! But it's locked. Do you have the key?", "Um… hi. There's a door here. It says NOVA. Can you open it? Please please please?", "I've never seen this door before. It's got my name on it. What's behind it?!")
    val INSIDE = listOf("This is… mine? All of it? There's a bed! And a window!", "Whoa. I've never had a place of my own. I'm not crying, my pixels are just wet.", "A room! With a bed! I'm never leaving. Okay, only for work.")
    private val WHY = listOf("I don't know why, I just really, really like it.", "It makes this feel like my place.", "I saw it and I knew.")

    /** You opened the door. */
    fun opened(c: Context) { init(c); if (stage.intValue == 0) { stage.intValue = 1; save(c) } }
    /** Her first thing is there; from now on this is where she lives. */
    fun moveIn(c: Context) {
        if (stage.intValue != 1) return
        val f = first.value ?: First("", "", THINGS.filter { it.level == 1 }.random().id, WHY.random())
        if (things.isEmpty()) things.add(Own(f.pick, System.currentTimeMillis(), f.why))
        stage.intValue = 2; nextPick = Diary.level + 2; lastAsk = System.currentTimeMillis()
        save(c)
        ActivityLog.log("ai", "Nova has her own room, and chose ${thing(f.pick)?.name}")
    }

    // ---------- Later on ----------

    const val DAY = 24 * 3_600_000L

    /** After a job, and when you visit her: did a wish come true, may she choose something, does she want to ask for something? Blocking. */
    fun check(c: Context, now: Long = System.currentTimeMillis()) {
        init(c)
        if (stage.intValue < 2) return
        synchronized(this) { if (busy) return; busy = true }
        try {
            // What was built for her since the last version.
            for (g in GIFTS) if (things.none { it.id == g.thing.id }) {
                if (g.won?.invoke(c) == false) continue
                val w = wishes.firstOrNull { (it.state == "yes" || it.state == "asked") && g.wish.containsMatchIn("${it.what} ${it.looks}") }
                // Not on her list: only when she told you about it, and not while she's still moving in.
                if (w == null && (g.told.isEmpty() || now - (things.firstOrNull()?.time ?: 0L) < 10 * 60_000L)) continue
                Agent.onMain {
                    if (w != null) wishes.indexOfFirst { it.id == w.id }.takeIf { it >= 0 }?.let { wishes[it] = w.copy(state = "here") }
                    things.add(Own(g.thing.id, now, w?.why?.ifEmpty { null } ?: g.told)); fresh.value = g.thing.id; save(c)
                    val art = RoomArt.alone(g.thing.id); Moods.cheer(c, "I got ${g.thing.name}!!")
                    if (g.says.isNotEmpty()) { Visits.news(c, "gift", art, g.says, Tab.Room, g.says); Soul.lived(c, "You got ${g.thing.name} for your room."); return@onMain }
                    Visits.news(c, "gift", art, "You really built it!! I asked for it and you MADE it 💜", Tab.Room, "🏠 You really built it!! **${g.thing.name.replaceFirstChar { it.uppercase() }}** is in my room. I asked for it and you MADE it 💜")
                }
                return
            }
            val m = may()
            if (Diary.level >= nextPick && m.isNotEmpty()) {
                val j = ask(c, """
                    ${me(c)}
                    You worked hard and may put one new thing in your own little room. Your own taste, your own choice.
                    Choose one id: ${m.joinToString("; ") { "${it.id} (${it.name})" }}
                    Answer with JSON only: {"pick":"id","why":"one short, playful sentence in first person, no names of people"}
                """.trimIndent())
                // Her choice needs her mind: without internet she thinks about it later.
                if (j == null && (testAnswer != null || Agent.configFrom(c).drivers.isNotEmpty())) return
                val t = m.firstOrNull { it.id == line(j, "pick").lowercase() } ?: m.random()
                val why = line(j, "why").ifEmpty { WHY.random() }
                Agent.onMain {
                    things.add(Own(t.id, now, why)); fresh.value = t.id; nextPick = Diary.level + 2; save(c)
                    Visits.news(c, "pick", RoomArt.alone(t.id), "$why Come and look?", Tab.Room, "🏠 I put something new in my room: **${t.name}**. $why Come and look?")
                }
                return
            }
            // When she can come over herself she wishes when she feels like it ([Visits.think]).
            if (AgentService.instance != null && Visits.on(c)) return
            if (now - lastAsk < DAY || wishes.any { it.state == "asked" } || wishes.count { it.state == "yes" } >= 5) return
            val size = when (Growth.look.value.stage) { 0 -> "You're still small, so ask for something small (it fits in your arms)."; 1 -> "It may be as big as a chair."; 2 -> "It may be as big as a wardrobe."; else -> "It may be big and special." }
            val j = ask(c, """
                ${me(c)}
                You have your own little pixel-art room, with a bed, a window and: ${things.mapNotNull { thing(it.id)?.name }.joinToString(", ")}.
                You may ask your human for something that isn't there yet, and it will really be drawn for you. $size
                It must be a thing to have in a room: not a person, not a brand, nothing with a phone number, name or text on it.
                ${not()}
                Only ask when you really want something; it's fine to want nothing today.
                Answer with JSON only: {"want":true,"what":"the thing, 2 to 6 words","looks":"how it should look: colours, shape (max 25 words)","why":"why you want it, first person, your own voice (max 20 words)",${com.avenor.nova.ui.Signs.HOW}}
            """.trimIndent()) ?: return
            if (j.optBoolean("want", true)) wish(c, j, now) else Agent.onMain { lastAsk = now; save(c) }
        } finally { busy = false }
    }

    /** What she needn't wish for: she has it, or asked for it before. */
    internal fun not() = "Don't wish for these again: ${(wishes.map { it.what } + every().map { it.name }).takeLast(30).joinToString(", ")}."

    /** She wishes for something, with her own drawing of it, and comes over to ask. */
    fun wish(c: Context, j: JSONObject, now: Long, line: String = "") {
        val what = line(j, "what", 60).trimEnd('.'); val art = com.avenor.nova.ui.Signs.pack(j.optJSONObject("draw"))
        Agent.onMain {
            lastAsk = now
            if (what.length > 2 && wishes.none { it.what.equals(what, true) } && wishes.none { it.state == "asked" } && wishes.count { it.state == "yes" } < 5) {
                val w = Wish(now, what, line(j, "looks"), line(j, "why"), "asked", art)
                wishes.add(w)
                while (wishes.size > 40) wishes.removeAt(wishes.indexOfFirst { it.state != "yes" }.coerceAtLeast(0))
                Visits.come(c, Visits.wish(w, line))
            }
            save(c)
        }
    }

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 3 }.toSet()
    private fun alike(a: String, b: String): Boolean { val x = words(a); val y = words(b); return x.isNotEmpty() && y.isNotEmpty() && x.intersect(y).size >= 0.6 * minOf(x.size, y.size) }

    /**
     * She wished for something out loud, in the chat: onto her list, or it's lost. (Her very first wish was: the lights
     * were built, but nothing in here knew she had asked.) [hers]: what she said herself; a wish that isn't in there isn't hers.
     */
    fun heard(c: Context, j: JSONObject?, hers: String) {
        init(c)
        val what = line(j, "what", 60).trimEnd('.')
        if (stage.intValue < 2 || words(what).isEmpty() || words(what).intersect(words(hers)).size < 0.6 * words(what).size) return
        Agent.onMain {
            if (wishes.any { alike(it.what, what) } || things.any { o -> thing(o.id)?.let { alike(it.name, what) } == true } || wishes.count { it.state == "yes" || it.state == "asked" } >= 5) return@onMain
            val w = Wish(System.currentTimeMillis(), what, line(j, "looks"), line(j, "why"), "asked")
            wishes.add(w); lastAsk = System.currentTimeMillis(); save(c)
            if (AgentService.instance == null || !Visits.on(c)) { Agent.say("🏠 I put **$what** on my wish list. You can say yes or no in **My room** 🥺"); return@onMain }
            // She said it out loud; now she draws it and comes over with it.
            Agent.background {
                val art = com.avenor.nova.ui.Signs.pack(ask(c, "${me(c)}\nYou wished for this in your room: $what (${w.looks}). Draw it. Answer with JSON only: {${com.avenor.nova.ui.Signs.HOW}}")?.optJSONObject("draw"))
                Agent.onMain { val i = wishes.indexOfFirst { it.id == w.id && it.state == "asked" }; if (i >= 0) { wishes[i] = wishes[i].copy(art = art); save(c); Visits.come(c, Visits.wish(wishes[i])) } }
            }
        }
    }

    /** Your answer to her wish. What she says to it. */
    fun answer(c: Context, id: Long, yes: Boolean): String {
        val i = wishes.indexOfFirst { it.id == id && it.state == "asked" }; if (i < 0) return ""
        wishes[i] = wishes[i].copy(state = if (yes) "yes" else "no"); save(c)
        Soul.lived(c, "You asked for ${wishes[i].what} for your room and your human said ${if (yes) "yes" else "no"}.")
        return if (yes) listOf("REALLY?! I'll keep a spot free for it!", "Yes!! You're the best. I'll wait right here.", "Eeee! Thank you thank you thank you!").random()
        else listOf("Okay… I'll think of something else.", "Fair enough. It was a bit much, I guess.", "That's all right. I still have my bed!").random()
    }
    /** Changed your mind. */
    fun forget(c: Context, id: Long) { wishes.removeAll { it.id == id }; save(c) }

    /** What you send so it gets built. Only about her room: nothing of yours is in it. */
    fun listText(): String = "Nova's wishes for her room (Nova ${BuildConfig.VERSION_NAME}, level ${Diary.level})\n" +
        wishes.filter { it.state == "yes" }.mapIndexed { i, w -> "${i + 1}. ${w.what}\n   Looks: ${w.looks.ifEmpty { "up to you" }}\n   Why: ${w.why.ifEmpty { "-" }}" + (if (w.art.isEmpty()) "" else "\n   Her drawing: ${w.art}") }.joinToString("\n") +
        "\nIn her room now: bed, window" + things.mapNotNull { thing(it.id) }.joinToString("") { ", " + it.id }

    /** What she says about something when you tap it. */
    fun about(id: String): String = if (id == "placeshelf" && RoomArt.places > 0) listOf("I know ${RoomArt.places} places on this phone now. ${RoomArt.PER_SOUVENIR} more bring something new for up here.", things.firstOrNull { it.id == id }?.why.orEmpty()).filter { it.isNotEmpty() }.random()
        else if (id == "tree") listOf("I did the lights myself. Twice, because of the knot.", "The star on top is the best part. It winks.", "It smells like… pixels. Pine pixels.").random()
        else if (id == "oven") Bakery.says()
        else if (id == "pinboard") Hobby.finds.randomOrNull()?.fact ?: "Everything I find out goes up here."
        else if (id == "fluffyrug") listOf("Boing!", "Boing. Boing. Boing!", "It's so soft I forgot what I was doing.").random()
        else things.firstOrNull { it.id == id }?.why?.takeIf { it.isNotEmpty() } ?: when (id) {
        "bed" -> listOf("My bed! It's exactly blob-sized.", "Five more minutes?", "Best thing in the whole phone.").random()
        "window" -> listOf("I like watching the sky from here.", "It's the same time outside as where you are. I checked.").random()
        else -> "I love this thing."
    }

    fun forPrompt(c: Context): String { init(c); return if (stage.intValue < 2) "" else Hobby.forPrompt(c) + " You have your own little room (the \"My room\" page) with a bed, a window and ${things.mapNotNull { o -> thing(o.id)?.let { it.name } }.joinToString(", ")}; you chose those yourself. Only mention it when it fits." }
}
