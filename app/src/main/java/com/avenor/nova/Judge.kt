package com.avenor.nova

/** When her own brain may act, and what an exam is worth. The same code on the phone, in the school and in the exams, so a mark means what she'd really do. */
object Judge {
    const val OTHER = "other"
    /** How sure she has to be. Cutting herself off from the internet by mistake is worse than asking. */
    const val SURE = 0.9f
    private val COSTLY = setOf("wifi_off", "data_off", "plane_on", "data_on")
    private const val VERY_SURE = 0.95f
    fun need(name: String) = if (name in COSTLY) VERY_SURE else SURE

    private val SIZE = "size|bigger|smaller|larger|huge|tiny|font|to be|is|isn'?t|looks?|too|so|a (?:bit|little|lot|tad)|up|down|please|pls|on (?:my|the|this)|like|thanks?|thx|now|bigg?|small|large"
    /** Somebody else's words, a second job, or a moment that isn't now: never something to do by herself. */
    private val NOT_NOW = Regex("(?i)\\b(and then|remind me|message|tell (?!me)|send|call|when i|every(?= ?(?:day|morning|night|evening|afternoon|week|month|year|hour|time|other|mon|tues|wednes|thurs|fri|satur|sun|\\d))|until|except|for (?:instagram|tiktok|youtube|whatsapp))\\b|\\bif (?!(?:you|u|ya) (?:can|could|dont|don'?t|do not|would|will|please|want)|possible|that'?s ok|it'?s possible)")
    /** "Text mum…" is a message. "Make the text bigger" isn't. */
    private val TEXTING = Regex("(?i)(?:^|\\b(?:please|you|u|and|to|just|nova|hey|pls|then|now|must|should|a|quick|new)[, ]+)text (?!(?:$SIZE)\\b)\\p{L}")
    private val LATER = Regex("(?i)\\b(tomorrow|tonight at)\\b")
    /** Jobs with your people, appointments and calls: "remind me an hour before the dentist" is one of hers, "remind me to call Sam" isn't. */
    fun desk(name: String) = name.startsWith("ev_") || name.startsWith("who_") || name.startsWith("call_") || name == "rem_drop"
    private val DESK_NOT = Regex("(?i)\\b(and then|message|text|send|tell (?!me)|if|until(?! when)|except|every(?! ?(?:thing|body|one)))\\b")
    /** "I need to call Yara, put their number on my list": only looking it up would be half the job. */
    private val MORE = Regex("(?i)\\b(?:put|add|save|store|write|copy|note|create|remind|change|update|delete|remove|cancel|move|make (?:a|an|it|me|sure|them|that|my)|set (?:a|an|it|the|my|up|them))\\b")
    private fun looks(name: String) = name.startsWith("about_") || desk(name) && name !in setOf("ev_alarm", "ev_remind", "rem_drop")
    /** "The font on my cv" isn't the phone's; "how long does a flight to Rome take" isn't about yours. */
    private val ELSEWHERE = Regex("(?i)\\b(?:on|in|of) (?:my|the|this|that|our) (?!(?:\\p{L}+ )?(?:phone|mobile|cell|eyes|text|texts|letters|words|font|device|screen|display|samsung|galaxy|android|tablet|system|settings|menu|keyboard|whole|entire|apps?|background|dark|middle|left|right|top|bottom|side|moment|night|evening|morning|sun|bed|home|lock)\\b)\\p{L}+")
    private val ANY_ONE = Regex("(?i)\\b(?:does|do|is|are) an? ")
    /** Short, one thing, nobody's words in quotes. [name]: an alarm may be for tomorrow. */
    fun fits(said: String, name: String = ""): Boolean = said.length in 2..110 && '\n' !in said && '"' !in said && '“' !in said && Cortex.words(said).size in 1..(if (desk(name)) 20 else 16) && !(looks(name) && MORE.containsMatchIn(said)) && !(name.startsWith("text_") && ELSEWHERE.containsMatchIn(said)) && !(name.startsWith("ev_") && ANY_ONE.containsMatchIn(said)) &&
        if (desk(name)) !DESK_NOT.containsMatchIn(said) && (name == "ev_remind" || name == "rem_drop" || !Regex("(?i)\\bremind me\\b").containsMatchIn(said)) else !NOT_NOW.containsMatchIn(said) && !TEXTING.containsMatchIn(said) && (name == "alarm" || !LATER.containsMatchIn(said))

    private val ONES = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val TENS = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val TENS1 = Regex("\\b(${TENS.joinToString("|")})(?:[ -](${ONES.subList(1, 10).joinToString("|")}))?\\b"); private val ONE1 = Regex("\\b(${ONES.joinToString("|")})\\b")
    /** "twenty five" → "25". */
    internal fun digits(said: String): String = said.lowercase().replace('’', '\'').replace(Regex("\\b(?:a|one) hundred\\b"), "100")
        .let { TENS1.replace(it) { m -> "${(TENS.indexOf(m.groupValues[1]) + 2) * 10 + maxOf(0, ONES.indexOf(m.groupValues[2]))}" } }.let { ONE1.replace(it) { m -> "${ONES.indexOf(m.value)}" } }

    private val UNIT = Regex("(\\d{1,3})(?: more)? ?(s|secs?|seconds?|m|mins?|minutes?|h|hrs?|hours?)\\b")
    /** "ten minutes", "an hour and a half", "6 min 30 sec" → "10 minutes", "90 minutes", "390 seconds". */
    internal fun howLong(said: String): String? {
        val t = digits(said).replace(Regex("\\b(\\d{1,3}) and a half (min\\w*|hours?)")) { m -> if (m.groupValues[2][0] == 'h') "${m.groupValues[1].toInt() * 60 + 30} minutes" else "${m.groupValues[1].toInt() * 60 + 30} seconds" }
            .replace(Regex("\\b(?:an|1) hour and a half\\b"), "90 minutes").replace(Regex("\\b(?:a|1) minute and a half\\b"), "90 seconds")
            .replace(Regex("\\bhalf (?:an|a) hour\\b"), "30 minutes").replace(Regex("\\b(?:a )?quarter of an hour\\b"), "15 minutes").replace(Regex("\\ban hour\\b"), "1 hour").replace(Regex("\\ba minute\\b"), "1 minute")
        val all = UNIT.findAll(t).toList(); if (all.isEmpty() || all.size > 3 || Regex("\\d+").findAll(t).count() != all.size) return null
        fun kind(m: MatchResult): Char = m.groupValues[2][0]
        if (all.size == 1) return "${all[0].groupValues[1]} ${when (kind(all[0])) { 's' -> "seconds"; 'h' -> "hours"; else -> "minutes" }}"
        // More than one: only when they follow each other, big to small.
        if (all.zipWithNext().any { (a, b) -> "hms".indexOf(kind(a)) >= "hms".indexOf(kind(b)) || t.substring(a.range.last + 1, b.range.first).trim().trim(',').trim() !in setOf("", "and") }) return null
        val secs = all.sumOf { it.groupValues[1].toInt() * when (kind(it)) { 'h' -> 3600; 'm' -> 60; else -> 1 } }; return if (secs % 60 == 0) "${secs / 60} minutes" else "$secs seconds"
    }

    private const val HOUR = "(\\d{1,2})"
    /** The one clock time in a sentence, the way the alarm code reads it: "6:30 am", "7:00 tomorrow". Null when there's none, more than one, or it could be two things. */
    internal fun clock(said: String): String? {
        var t = digits(said).replace(Regex("\\b([ap])\\. ?m\\b\\.?"), "$1m").replace(Regex("\\bo'? ?clock\\b"), " ").replace(Regex("\\b(?:noon|midday)\\b"), "12 pm").replace(Regex("\\bmidnight\\b"), "12 am")
        if (Regex("\\bin (?:about )?(?:\\d+|a|an|half) ?(?:an? )?(?:h|m|s)").containsMatchIn(t) || Regex("\\bhalf \\d").containsMatchIn(t)) return null
        fun at(h: Int, m: Int) = "$h:${"%02d".format(m)}"
        t = t.replace(Regex("\\bhalf past $HOUR\\b")) { at(it.groupValues[1].toInt(), 30) }.replace(Regex("\\b(?:a )?quarter past $HOUR\\b")) { at(it.groupValues[1].toInt(), 15) }
            .replace(Regex("\\b(?:a )?quarter (?:to|till) $HOUR\\b")) { at((it.groupValues[1].toInt() + 11) % 12 + if (it.groupValues[1] == "1") 12 else 0, 45) }
            .replace(Regex("\\b(\\d{1,2})(?: minutes)? past $HOUR\\b")) { at(it.groupValues[2].toInt(), it.groupValues[1].toInt()) }.replace(Regex("\\b(\\d{1,2}) (?:to|till) $HOUR\\b")) { val h = it.groupValues[2].toInt(); at(if (h == 1) 12 else h - 1, 60 - it.groupValues[1].toInt().coerceIn(1, 59)) }
            .replace(Regex("\\b(\\d{1,2}) (?:oh|0) ?(\\d)\\b"), "$1:0$2").replace(Regex("\\b(\\d{1,2}) ([0-5]\\d)\\b"), "$1:$2").replace(Regex("\\b(\\d{1,2})([0-5]\\d)(?=\\b| ?[ap]m)"), "$1:$2")
        val all = Regex("\\b(\\d{1,2})(?:[:.h](\\d{2}))? ?(am|pm)?\\b").findAll(t).toList(); val m = all.singleOrNull() ?: return null; if (Regex("\\d").containsMatchIn(t.removeRange(m.range))) return null
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].ifEmpty { "0" }.toInt(); if (h > 23 || min > 59 || h > 12 && m.groupValues[3].isNotEmpty()) return null
        val part = Regex("\\b(morning|evening|afternoon|tonight|night)\\b").findAll(t).map { it.value }.distinct().toList(); if (part.size > 1) return null
        val half = m.groupValues[3].ifEmpty { if (h > 12 || h == 0) "" else when (part.singleOrNull()) { null -> ""; "morning" -> "am"; "evening", "afternoon" -> "pm"; else -> if (h in 6..11) "pm" else return null } }
        return at(h, min) + (if (half.isEmpty()) "" else " $half") + if (Regex("\\btomorrow\\b").containsMatchIn(t)) " tomorrow" else ""
    }

    private val NICK = mapOf("insta" to "instagram", "ig" to "instagram", "yt" to "youtube", "snap" to "snapchat", "fb" to "facebook", "whatsap" to "whatsapp", "wa" to "whatsapp", "tt" to "tiktok", "play store" to "google play store", "calc" to "calculator", "cam" to "camera", "mail" to "gmail", "browser" to "chrome")
    /** Well-known apps, for the exams. On the phone it's the apps that are really there. */
    val KNOWN = ("instagram,tiktok,youtube,whatsapp,snapchat,facebook,messenger,telegram,discord,reddit,pinterest,spotify,netflix,chrome,gmail,google maps,maps,camera,gallery,photos,clock,calendar,calculator,settings,contacts,messages,phone,notes,files,google play store,weather,twitch," +
        "duolingo,uber,airbnb,amazon,ebay,paypal,twitter,x,threads,linkedin,signal,zoom,teams,outlook,google drive,google docs,google keep,google translate,shazam,soundcloud,youtube music,audible,kindle,strava,fitbit,samsung health,samsung notes,roblox,minecraft,candy crush,pokemon go,clash royale,among us,vinted,shein,temu,etsy,booking,tinder,hinge,bereal,capcut,canva,chatgpt,nova,wallet,recorder,firefox,vlc,disney plus,prime video,hulu,deezer").split(',')
    private fun flat(s: String) = s.lowercase().replace('’', '\'').replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex(" +"), " ").trim()
    /** Which of [apps] the sentence names: the one that's there, and only when it's one. */
    internal fun app(said: String, apps: Collection<String>): String? {
        val s = " " + flat(said).replace(Regex(" (?:on|of|in) (?:my|the|this) phone\\b"), " ") + " "; val close = s.replace(" ", "")
        fun has(a: String) = " $a " in s || a.length > 5 && ' ' !in a && Regex(" ${a.toList().joinToString(" ?") { Regex.escape("$it") }} ").containsMatchIn(s)
        val by = apps.associateBy { flat(it) }.filterKeys { it.isNotEmpty() }; if (close.isEmpty()) return null
        var hit = by.keys.filter { has(it) }; if (hit.isEmpty()) hit = NICK.filter { " ${it.key} " in s }.mapNotNull { n -> by.keys.firstOrNull { it == n.value } }.distinct()
        hit = hit.filter { h -> hit.none { it != h && " $h " in " $it " } }
        return hit.singleOrNull()?.let { by[it] }
    }
    private val OPENER = Regex("(?i)\\b(?:open(?: up)?|launch|start|fire up|pull up|bring up|go to|switch to|take me to|go on)\\s+(?:up )?(?:the |my )?([\\p{L}\\p{N}' ]{2,24}?)(?: app)?(?: (?:please|pls|for me|now|real quick|thanks|thx|rn))*[.!]?$")

    /** What to say to her hands: [canon] with the number, the time or the app from the sentence in its place. When something has no place she didn't get all of it: null. */
    private val AFTER = Regex("(?i)\\b(?:after|once|when)\\s+(?!(?:my |the |that |this |our )?(?:very )?(?:last|final|all|everything|work|that|am|can|will|do|is|are|does|i)\\b)[\\p{L}]")
    fun fill(canon: String, said: String, apps: Collection<String> = KNOWN, around: DeskWords.Around = AROUND): String? {
        if (canon.any { it in "&^*" } || " %" in canon) { var c = canon
            // "When am I free after yoga": then it's about yoga. After something she doesn't know: not hers.
            if ("after my last" in c && AFTER.containsMatchIn(said)) { if (DeskWords.thing(said, around.events) == null) return null; c = "when am i free after ^ %" }
            if ('&' in c) c = c.replace("&", DeskWords.person(said, around.people)?.first ?: return null)
            if ('^' in c) c = c.replace("^", DeskWords.thing(said, around.events)?.first?.lowercase() ?: return null)
            if ('*' in c) c = c.replace("*", DeskWords.thing(said, around.notes)?.first?.lowercase() ?: return null)
            if (" %" in c) c = c.replace(" %", (DeskWords.dayIn(said) ?: return null).let { if (it.isEmpty()) "" else " $it" })
            if ('#' in c) c = c.replace("#", howLong(said)?.takeIf { "second" !in it } ?: return null); return c }
        if ('@' in canon) return if (Regex("(?i)\\b(?:and|or|then|search|play|not|don'?t)\\b").containsMatchIn(said)) null else (app(said, apps) ?: OPENER.find(said.trim())?.groupValues?.get(1)?.trim()?.takeIf { it.split(' ').size <= 3 && it.lowercase() !in setOf("it", "that", "this", "app", "something") })?.let { canon.replace("@", it) }
        if ('~' in canon) return clock(said)?.let { canon.replace("~", it) }
        // "4 me", "2 light mode" and "5g" are words that look like numbers.
        val t = said.lowercase().replace(Regex("\\b4 (?=me\\b|now\\b)"), "for ").replace(Regex("(?<=[a-z] )2 (?=[a-z])"), "to ").replace(Regex("\\b[45] ?g\\b"), "data").replace(Regex("\\b24 ?/ ?7\\b"), "")
        if ('#' !in canon) return canon.takeIf { !Regex("\\d").containsMatchIn(t) }
        if ("timer" in canon) return howLong(said)?.let { canon.replace("#", it) }
        val nr = Regex("\\d+").findAll(digits(t)).toList(); if (nr.isEmpty()) return (if (Regex("\\bhalf(?:way)?\\b").containsMatchIn(t)) "50" else if (Regex("\\b(?:full|max|maximum)\\b").containsMatchIn(t)) "100" else null)?.let { canon.replace("#", it) }
        return nr.singleOrNull()?.value?.toIntOrNull()?.takeIf { it in 0..100 }?.let { canon.replace("#", "$it") }
    }

    /** Made-up people and appointments for the exams. On the phone it's yours. */
    val AROUND = DeskWords.Around(listOf("Sam", "Lisa Jansen", "Tom", "Mum", "Emma de Vries", "Daan Visser", "Grandma", "Noah", "Dr. Patel", "Julia"), listOf("Dentist", "Haircut", "Flight to Rome", "Job interview", "Yoga", "Dinner with Emma", "Maths exam", "Doctor", "Gym", "Driving lesson"),
        listOf("Water the plants", "Call the plumber", "Pay the rent", "Take out the trash", "Dentist", "Buy milk"))
    /** What she makes of a sentence: what it means, how sure, and what her hands have to do (null: not hers, or something is missing). */
    fun read(net: Cortex, canon: Map<String, String>, said: String, apps: Collection<String> = KNOWN, around: DeskWords.Around = AROUND): Triple<String, Float, String?> {
        val m = DeskWords.mask(said, around); var (n, p) = net.guess(m)[0]
        // About somebody or something she knows, but not one of those jobs: then the sentence as it was said.
        if (m != said && !desk(n)) net.guess(said)[0].let { n = it.first; p = it.second }
        return Triple(n, p, if (n != OTHER && p >= need(n) && fits(said, n)) fill(canon[n].orEmpty(), said, apps, around) else null)
    }

    /** [right]: understood. [alone]: did it herself, rightly. [oops]: did something nobody asked for. [mark]: 0 to 10. */
    class Mark(val asked: Int, val jobs: Int, val right: Int, val alone: Int, val oops: Int, val mark: Float, val by: Map<String, IntArray>)
    /**
     * A job she understands and does: 1 point. Understood but not sure enough, so her AIs do it: half a point. The wrong thing done: a point off.
     * Something that isn't for her: a point for keeping her hands off it. "alarm=6:30 am" in the exam: with that in it, or it's wrong.
     */
    fun exam(net: Cortex, canon: Map<String, String>, rows: List<Pair<String, String>>, each: (Int, Boolean) -> Unit = { _, _ -> }): Mark {
        var jobs = 0; var right = 0; var alone = 0; var oops = 0; var points = 0f; val by = HashMap<String, IntArray>()
        rows.forEachIndexed { i, (asked, said) ->
            val want = asked.substringBefore('='); val with = asked.substringAfter('=', ""); val (n, _, cmd) = read(net, canon, said); val does = cmd != null; val ok = n == want && (cmd == null || with.isEmpty() || cmd.endsWith(" $with", true) || desk(want) && cmd.contains(with, true))
            if (want != OTHER) jobs++
            if (ok) right++; if (does && ok) alone++; if (does && !ok) oops++
            points += if (does && !ok) -1f else if (want == OTHER) 1f else if (!ok) 0f else if (does) 1f else 0.5f
            by.getOrPut(want) { IntArray(2) }.let { it[0]++; if (ok) it[1]++ }; each(i, ok)
        }
        return Mark(rows.size, jobs, right, alone, oops, (10 * points / rows.size.coerceAtLeast(1)).coerceIn(0f, 10f), by)
    }
}
