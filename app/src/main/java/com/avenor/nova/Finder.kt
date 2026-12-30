package com.avenor.nova

/**
 * Search first, scroll second. Settings on any phone has a search box that knows every switch, and it says where each one
 * lives. She used to scroll up and down for two minutes and only then use it. This is the reading of that page: which
 * result is the one that was asked for? Sure of it: she goes there by hand. Not sure: her AI picks, with the results open.
 * No Android in here.
 */
object Finder {
    /** One search result. [id]: its row on the screen; [path]: "Accessibility > Color and motion"; [switch]: the row of its own switch, when the page has one; [on]: what that says now. */
    data class Hit(val id: Int, val title: String, val path: String = "", val switch: Int? = null, val on: Boolean? = null)

    private val LINE = Regex("^\\[(\\d+)] (\\w+)(?: for)?(?: \"([^\"]*)\")?(?: \\(([^)]*)\\))?")
    private val NOT_ONE = Regex("(?i)^(back|navigate up|clear.*|search.*|voice.*|close|cancel|recent.*|try searching.*|no results.*|showing results.*|suggest.*|filter.*|more options)$")

    fun hits(screen: String): List<Hit> {
        val out = ArrayList<Hit>()
        for (l in screen.lines()) {
            val m = LINE.find(l) ?: continue
            val id = m.groupValues[1].toInt(); val kind = m.groupValues[2]; val name = m.groupValues[3].ifEmpty { m.groupValues[4] }.trim()
            if (kind == "Field" || kind == "List" || Regex("\\{[^}]*\\binput\\b").containsMatchIn(l)) continue
            val checked = Regex("\\b(un)?checked\\b").find(l.substringAfterLast('{', ""))?.let { it.groupValues[1].isEmpty() }
            val last = out.lastOrNull()
            when {
                checked != null && last != null && last.switch == null && (name.isEmpty() || name.equals(last.title, true)) -> out[out.lastIndex] = last.copy(switch = id, on = checked)
                name.length < 2 || NOT_ONE.matches(name) -> {}
                "{tap" in l -> if (last?.title != name) out.add(Hit(id, name, switch = id.takeIf { checked != null }, on = checked))
                // The line under a result says where it is.
                last != null && last.path.isEmpty() && name != last.title -> out[out.lastIndex] = last.copy(path = name)
            }
        }
        return out
    }

    private val FILLERS = ("the a an my your this that these it its to of on in at under for from with and or is are be when while if so by as i me you we " +
        "option options setting settings switch toggle feature effect effects thing mode phone phone's phones please back again up down little small use using show shows showing display's enable enabled").split(' ').toSet()
    /** The same thing, said by people, by Android and by Samsung. */
    private val SAME = listOf(listOf("colour", "color"), listOf("vibrate", "vibration", "vibrating", "haptic", "buzz"), listOf("large", "larger", "big", "bigger"), listOf("text", "font", "letter"), listOf("animation", "animate"),
        listOf("remove", "reduce"), listOf("sound", "tone", "audio"), listOf("tap", "touch"), listOf("lockscreen", "lock"), listOf("end", "hang", "finish"), listOf("picture", "photo"), listOf("mouse", "cursor"), listOf("dark", "night"), listOf("charge", "charging"), listOf("side", "power"))
        .flatMap { l -> l.map { it to l[0] } }.toMap()
    private fun stem(w: String): String = SAME[w] ?: w.removeSuffix("'s").let { x -> SAME[x] ?: (if (x.length > 3 && x.endsWith("s") && !x.endsWith("ss")) x.dropLast(1) else x).let { SAME[it] ?: it } }
    /** What it's about: "the option that the power button ends a call" → power, button, end, call. */
    fun words(s: String): List<String> = s.lowercase().replace('\u2011', '-').split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() && it !in FILLERS }.map(::stem).distinct()

    /** How well [h] is what was asked for: 0 is not at all, 1 is word for word. */
    fun fit(asked: String, h: Hit): Double {
        val a = words(asked); val t = words(h.title); if (a.isEmpty() || t.isEmpty()) return 0.0
        val p = words(h.path); val inTitle = a.count { it in t }; val inPath = a.count { it !in t && it in p }
        if (inTitle == 0) return 0.0
        return (inTitle + 0.8 * inPath) / a.size * (0.55 + 0.45 * inTitle / t.size)
    }
    private val INSIDE = Regex("(?i)do not disturb|bedtime|\\bmodes\\b|routines")
    /**
     * The one that was asked for, or null when she can't be sure: every word has to be in it, it has to be about little else, and nothing
     * else may fit as well. (A wrong switch is worse than asking her AI.)
     */
    fun best(asked: String, hits: List<Hit>): Hit? {
        val a = words(asked)
        // "Touch sounds" is also in Do not disturb: what may still make a sound then. Only when that was asked for.
        val ok = hits.filter { h -> !INSIDE.containsMatchIn(h.path) || INSIDE.containsMatchIn(asked) }.filter { h -> val t = words(h.title); val p = words(h.path); a.all { it in t || it in p } && a.count { it in t } * 2 >= a.size && t.count { it !in a } <= if (a.size >= 2) 2 else 0 }
            .map { it to fit(asked, it) }.sortedByDescending { it.second }
        val top = ok.firstOrNull() ?: return null
        // The same switch can be listed twice; two different ones that fit as well: not sure.
        if (ok.drop(1).any { it.second > top.second - 0.05 && !it.first.title.equals(top.first.title, true) }) return null
        return top.first
    }
    /** The closest few, for her AI: "Large mouse pointer" (Accessibility > Color and motion, off). */
    fun close(asked: String, hits: List<Hit>): String = hits.map { h ->
            // For "pointer size" the one result with "pointer" in it says more than the seven with "size".
            val a = words(asked).associateWith { w -> 1.0 / maxOf(1, hits.count { w in words(it.title) }) }; val t = words(h.title)
            h to a.filterKeys { it in t }.values.sum() / maxOf(0.001, a.values.sum()) + fit(asked, h) / 10
        }.filter { it.second > 0.05 }.sortedByDescending { it.second }.take(4)
        .joinToString("; ") { (h, _) -> "[${h.id}] \"${h.title}\"" + listOfNotNull(h.path.ifEmpty { null }, h.on?.let { if (it) "on" else "off" }).joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" } }

    /** What to type in the search box: the words that matter, the same without the s's, then the longest one. */
    fun queries(asked: String): List<String> {
        val plain = asked.lowercase().replace(Regex("[^\\p{L}\\p{N}' -]+"), " ").trim()
        val main = plain.split(' ').filter { it.isNotEmpty() && it !in FILLERS }.joinToString(" ")
        // "Audio descriptions" finds nothing where it's called "Audio description".
        val single = main.split(' ').joinToString(" ") { if (it.length > 4 && it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it }
        return listOf(main, single, main.split(' ').filter { it.length > 3 }.maxByOrNull { it.length }.orEmpty()).filter { it.length > 2 }.distinct()
    }

    val ABOUT = Regex("(?i)\\b(sounds?|audio|tones?|vibrat\\w*|haptics?|pointer|cursor|animations?|screen|display|lock ?screen|power button|side (?:key|button)|captions?|subtitles?|notifications?|gestures?|keyboard|swipe|navigation|wake|time to take action|" +
        "magnif\\w*|contrast|talkback|read(?:ing)? aloud|font|colou?rs?|battery|charg\\w*|refresh|motion|smooth\\w*|always[- ]on|edge|bubbles?|spell ?check\\w*|autocorrect|auto-correct|predictive|suggestions?|assistant|clipboard|screensaver|screen saver|wallpaper|icons?|quick settings|" +
        "calls?|flash|blur|transparency|touch|taps?|one-handed|split|multi window|updates?|widgets?|nearby|cast|ringtone|time ?zone|24-hour|optimi[sz]\\w*|adaptive|media|recommendations?|descriptions?)\\b")
    private val ALONE = Regex("(?i)^(?:the |my )?(magnification|talkback|autocorrect|auto-correct|bubbles|haptics|spell ?check(?:er)?|screensaver|screen saver|gestures|animations|predictive text)$")
    /** Not a switch in Settings: something that plays, rings, or is about one app. */
    private val OTHER = Regex("(?i)\\b(music|song|podcast|video|alarms?|timers?|reminders?|lights?|lamp|tv|radio|heating|all|everything|instagram|whatsapp|tiktok|youtube|snapchat|spotify|telegram|facebook)\\b|\\bnotifications? (?:for|from|of|in)\\b")
    /** "Mono audio", "the option that the power button ends a call": sounds like a switch somewhere in Settings, so worth a search before thinking about it. */
    fun isOne(what: String): Boolean {
        val w = what.trim(); if (w.length > 70 || CAREFUL.containsMatchIn(w) || OTHER.containsMatchIn(w) || Regex("[,;?!\"]").containsMatchIn(w)) return false
        return ALONE.matches(w) || ABOUT.containsMatchIn(w) && words(w).size in 2..7
    }

    private val CHOICE = Regex("(?i)^(?:(?:can|could|would|will) you )?(?:please )?(?:set|change|put|switch|make) (?:the |my )?(.{3,50}) (?:to|on) (?:the )?([\\p{L}\\p{N}][\\p{L}\\p{N} -]{0,24}?)(?: please)?$")
    /** Has a way of its own, or isn't a setting. */
    private val NO_CHOICE = Regex("(?i)\\b(?:volume|brightness|ringtone|wallpaper|language|font|text|screen time ?out|time ?zone|default|name|list|calendar|reminder|appointment|number|picture|photo)\\b")
    /** "Set the touch and hold delay to long" → that setting, and which of its choices. Also after a sentence about why. */
    fun choice(task: String): Pair<String, String>? {
        val m = CHOICE.find(task.trim().trimEnd('.', '!', '?').split(Regex("(?<=[.!?;]) +")).last()) ?: return null
        val name = m.groupValues[1].trim(); val v = m.groupValues[2].trim().lowercase()
        if (Regex("(?:on|off|max\\w*|min|minimum|full|half|\\d+ ?(?:%|percent)?|it|that|me)|.*\\b(?:and|then|for|when|if|so|because)\\b.*").matches(v)) return null
        return (name to v).takeIf { !NO_CHOICE.containsMatchIn(name) && isOne(name) }
    }
    /** Is this line on the screen the choice that was asked for? "1 minute", "Long", "Use long"? */
    fun isChoice(label: String, v: String): Boolean { val a = label.trim().lowercase(); val b = v.trim().lowercase(); return a == b || a.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() == b.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() }

    /** Opens the phone up, costs money or can lock you out: never flipped just because the name fits. */
    val CAREFUL = Regex("(?i)\\b(usb|debug\\w*|developer|oem|unknown (?:apps|sources)|roaming|vpn|dns|passwords?|sync\\w*|back-?ups?|autofill|admin|encrypt\\w*|find my|nfc|screen lock|pin|fingerprint|face|smart lock|extend unlock|factory|reset)\\b")

    /** Looking for something in Settings by scrolling: after three times without tapping anything it's time to search. */
    fun wandering(app: String, moves: List<String>): Boolean = app.contains("settings", true) && moves.takeLastWhile { it == "scroll" || it == "swipe" || it == "wait" }.count { it != "wait" } >= 3
}
