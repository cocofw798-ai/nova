package com.avenor.nova

/**
 * What you mean when you don't say all of it: "make it 20 instead", "turn it back off", "do that again", "no, the other
 * one", "the hoodie you found earlier". Worked out on the phone where it can be; otherwise her AI gets told what it's about.
 */
object Talk {
    /** After this long, "it" isn't about the last job any more. */
    const val FRESH = 15 * 60_000L
    private const val LEAD = "(?:(?:hey|ok|okay|and|now|so|well|hmm+|oh|wait|sorry|actually|no+|nope|nova|please|can you|could you),? +)*"
    private const val TAIL = "(?: (?:instead|then|please|now|rather|nova))*[.!? ]*$"
    private fun rx(s: String) = Regex("(?i)^\\s*$LEAD$s$TAIL")

    private val AGAIN = rx("(?:do (?:that|this|the same(?: thing)?|exactly that) (?:again|once more|one more time)|(?:the )?same (?:thing )?(?:again|once more)|once more|and again|repeat that)")
    private val MORE = rx("(?:(?:a (?:little|bit|little bit) )?(?:more|further)|(?:even|still) more)")
    private val NUMBER = Regex("(?i)^\\s*($LEAD)((?:make|set|put|change|turn) (?:it|that|this)(?: to| at)? )?(\\d{1,3}(?:[.:]\\d{2})?) ?(%|percent|minutes?|mins?|seconds?|secs?|hours?|am|pm)?((?: (?:instead|rather|then|please))*)[.!? ]*$")
    private val HAS_NUMBER = Regex("(?i)(?<![\\d.:])\\d{1,3}(?:[.:]\\d{2})?(?!\\d|:)(?: ?(%|percent|minutes?|mins?|seconds?|secs?|hours?|am|pm)\\b|%)?")
    private val VOLUME = rx("(?:(?:set|turn|put|change) )?(?:the |my )?(?:media |music )?volume (?:to |at |up to |down to )?\\d{1,3} ?(?:%|percent)?")
    private val FLIP = rx("(?:turn|switch|put|set) (?:it|that|them)(?: back)? (on|off)(?: again)?")
    private val HAS_FLIP = Regex("(?i)\\b(on|off)\\b")

    /** The whole command you meant, when only a piece of [last] changes. Null: not that kind of sentence. */
    fun whole(said: String, last: String): String? {
        if (last.isBlank()) return null
        if (AGAIN.matches(said)) return last
        val hand = Smarts.handJobs(last)?.singleOrNull()
        if (MORE.matches(said)) return last.takeIf { hand is Smarts.Hand.Dim || hand is Smarts.Hand.TextSize || Regex("(?i)\\b(louder|quieter|brighter|dimmer|darker|bigger|smaller|volume (up|down))\\b").containsMatchIn(last) }
        FLIP.find(said)?.let { m ->
            if (hand !is Smarts.Hand.Switch && hand !is Smarts.Hand.Setting && hand !is Smarts.Hand.AppNotifications && Smarts.wantsSwitch(last) == null) return null
            if (HAS_FLIP.findAll(last).count() != 1) return null
            return HAS_FLIP.replace(last, m.groupValues[1].lowercase())
        }
        NUMBER.find(said)?.let { m ->
            val (lead, verb, n, unit, tail) = m.destructured
            if (verb.isEmpty() && tail.isBlank() && !Regex("(?i)\\b(no+|nope|actually|sorry|wait)\\b").containsMatchIn(lead)) return null
            // Only where setting it again simply replaces it. A second timer or alarm would ring next to the first one.
            if (hand !is Smarts.Hand.Brightness && hand !is Smarts.Hand.ScreenTimeout && !VOLUME.matches(last)) return null
            val was = HAS_NUMBER.findAll(last).toList().singleOrNull() ?: return null
            val u = unit.ifEmpty { was.value.dropWhile { it.isDigit() || it == ':' || it == '.' }.trim() }
            return last.replaceRange(was.range, n + if (u.isEmpty()) "" else if (u == "%") "%" else " $u")
        }
        return null
    }

    private const val N = "(\\d{1,3}(?:[.:]\\d{2})?)( ?(?:%|percent|minutes?|mins?|seconds?|secs?|hours?|am|pm)(?![\\p{L}\\p{N}]))?"
    private val MIND = Regex("(?i)^([^\\d]{3,60}?)$N([^\\d]{0,60}?)[ ,.…;-]+(?:(?:oh|uh|uhm|hmm+|eh)[ ,.]+)?(?:no+[ ,.]+wait|wait[ ,.]+no+|no+|nope|wait|actually|sorry|or rather|scratch that|i mean)[ ,.!]+(?:i mean[ ,]+)?(?:(?:make|set|put) (?:it|that)(?: to| at)? )?$N(?: (?:instead|please|then|rather))*[.!? ]*$")
    private val OWN = Regex("(?i)\\b(?:text|message|send|tell|write|say|reply|e?mail|whatsapp|note|caption|post|ask|call)\\b")
    /** You change your mind halfway: "set the volume to 20%, no wait, make it 45%" is "set the volume to 45%". Not in words meant for somebody else. */
    fun mind(said: String): String? {
        val (before, _, unit, after, n, u) = MIND.find(said.trim())?.destructured ?: return null
        if (OWN.containsMatchIn(before + " " + after) && !Regex("(?i)\\bremind me\\b").containsMatchIn(before)) return null
        return before + n + u.ifEmpty { unit } + after.trimEnd()
    }

    private val POLITE = Regex("(?i)^\\s*(?:no+|nope)[,.! ]*(?:thanks?|thank you|problem|worries|need|idea|way|nevermind|never ?mind|nvm|it'?s (?:fine|ok|okay|good)|that'?s (?:fine|ok|okay|all|it|good|right))\\b.*$")
    private val WRONG = Regex("(?i)^\\s*(?:(?:no+|nope|wrong)[,.! ]+\\S.*|(?:nova,? )?(?:the other (?:one|\\w+)|not (?:that|this)\\b.*|(?:that'?s|that is|it'?s|this is) (?:not|the wrong)\\b.*|wrong (?:one|\\w+)|i (?:said|meant|asked)\\b.*|(?:the )?(?:first|second|third|fourth|last|next|top|bottom) one))[.!? ]*$")
    /** "No, the other one": about the job she just did, and it has to be done again, better. */
    fun wrong(said: String) = WRONG.matches(said) && !POLITE.matches(said)
    /** "Make it 8 instead" after an alarm, a timer or a reminder: the old one has to go, or it rings too. */
    fun another(said: String, last: String): Boolean = NUMBER.find(said)?.let { it.groupValues[2].isNotEmpty() || it.groupValues[5].isNotBlank() } == true && Regex("(?i)\\b(alarms?|timers?|remind\\w*|wake me|wekker|appointment|event|meeting)\\b").containsMatchIn(last.substringBefore(MARK)) && last.any { it.isDigit() }
    /** "No, open Spotify" is simply a new job. */
    fun afterNo(said: String) = said.replace(Regex("(?i)^\\s*(?:(?:no+|nope|wrong|wait|sorry|actually|i said|i meant)[,.! ]+)+"), "").trim()

    private const val MARK = " (then the user said: “"
    /** The job with what you said about it: "open the red panda video (then the user said: “no, the other one”)". */
    fun corrected(last: String, said: String): String {
        val base = last.substringBefore(MARK)
        val before = Regex("then the user said: “([^”]*)”").findAll(last).map { it.groupValues[1] }.toList().takeLast(2)
        return base + (before + said.trim().replace('”', '"').take(160)).joinToString("") { "$MARK$it”)" }
    }
    fun isCorrected(task: String) = MARK in task

    private fun did(task: String, steps: List<String>, answer: String) = buildString {
        append("The job: \"").append(task.substringBefore(MARK).take(300)).append("\".\n")
        if (steps.isNotEmpty()) append("What you did (action → result):\n").append(steps.takeLast(10).joinToString("\n") { "- " + it.take(160) }).append('\n')
        if (answer.isNotBlank()) append("What you told them: \"").append(answer.take(300)).append("\"\n")
    }
    fun fixNote(last: String, steps: List<String>, answer: String, said: String) =
        "The user says your last job isn't right yet.\n" + did(last, steps, answer) +
            "What they say about it now: \"${said.trim().take(200)}\"\nDo that same job again with this put right. Work out what they mean from what you picked last time: never pick that same one again. " +
            "Look at the screen first, maybe you only need to go one step back. If you set or made something that no longer fits (an alarm, a timer, a reminder, a setting), change or delete that one (alarms and timers: in the Clock app), so there's only one left. If that doesn't work, say in your answer that the old one is still there. " +
            "Never send the same message to the same person twice. If they're just talking and there's nothing to redo, simply answer.\n\n"

    private val POINTS = Regex("(?i)\\b(it|its|that|this|there|them|those|these|same|one|ones|him|her|he|she|they|instead|also|too|another|else)\\b")
    private val HERE = Regex("(?i)\\b(this|that) (phone|device|mobile|samsung|galaxy)\\b|\\b(it'?s|it is) (on|off)\\b")
    private val TO_WHOM = Regex("(?i)^\\W*(?:(?:please|nova|can you|could you) )*(send|forward|share|tell|text|message|write|ask|reply|answer)(?: to)? (it|this|that|these|those|them|him|her|the same)\\b")
    /** Does it only mean something after what was said before? "This phone" is always the same one, "this" isn't. */
    fun leans(said: String) = POINTS.containsMatchIn(HERE.replace(said, " "))
    /** The same for a message: "tell Sam I miss that place" stands on its own, "send it to Sam" and "tell her I'm late" don't. */
    fun leansOn(said: String) = TO_WHOM.containsMatchIn(said)
    const val BEFORE = "Just before this"
    /** "Now send it to Sam": what "it" is about. Empty when the sentence stands on its own. */
    fun beforeNote(said: String, last: String, steps: List<String>, answer: String, ago: Long): String =
        if (last.isBlank() || ago > FRESH || said.length > 160 || !leans(said)) ""
        else "$BEFORE (${maxOf(1, ago / 60_000)} min ago), and finished. If \"it\", \"that\", \"there\" or \"the same\" in the task points at something, it's probably this:\n" + did(last, steps.takeLast(6), answer) + "\n"

    private val EARLIER = Regex("(?i)\\b(earlier|before|last time|yesterday|this morning|the other day|remember|again|you (?:said|told|found|showed|sent|opened|mentioned)|i (?:said|told|asked|mentioned|sent)|we (?:talked|spoke|did|said))\\b")
    private val STOP = ("earlier before last time yesterday morning other remember again said told found showed sent opened mentioned asked talked spoke about that this what when where which would could should have with from your they them then than there their please nova open show want need " +
        "just like some more make look tell send find back give does did were been into over know").split(' ').toSet()
    private fun words(s: String) = Regex("[\\p{L}\\p{N}]{4,}").findAll(s.lowercase()).map { it.value.removeSuffix("s") }.filter { it !in STOP && "${it}s" !in STOP }.toSet()
    /** What was said about it earlier, from further back in this chat than she normally reads. */
    fun recall(said: String, older: List<ChatMsg>): String {
        if (!EARLIER.containsMatchIn(said)) return ""
        val w = words(said); if (w.isEmpty()) return ""
        val hits = older.indices.map { it to words(older[it].text).count { x -> x in w } }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenByDescending { it.first }).take(3)
        if (hits.isEmpty()) return ""
        val show = hits.flatMap { (i, _) -> if (older[i].fromUser) listOf(i, i + 1) else listOf(i - 1, i) }.filter { it in older.indices }.distinct().sorted()
        return "From earlier in this chat, maybe what they mean:\n" + show.joinToString("\n") { (if (older[it].fromUser) "User: " else "Nova: ") + older[it].text.take(300) } + "\n\n"
    }
}
