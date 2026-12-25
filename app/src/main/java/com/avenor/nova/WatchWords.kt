package com.avenor.nova

/**
 * "Tell me when Sam texts back", "when I get home, turn my sound on", "keep an eye on my package": what to look out for and
 * what to do then, worked out on the phone. Anything she isn't sure about is null, and her AI reads it.
 */
object WatchWords {
    enum class On { Message, Notice, Parcel, Arrive, Leave, Low, Full, Plugged, Unplugged, Headphones, App }
    /** [who]: a person (empty: anyone). [app]: only in this app. [words]: what it has to say; for a parcel out, here, sent or empty (any news). [task]: what to do then; [text]: what to remind you of. Both empty: just tell you. */
    data class Plan(val on: On, val who: String = "", val app: String = "", val words: String = "", val place: String = "", val percent: Int = 0,
                    val task: String = "", val text: String = "", val every: Boolean = false, /** "at 80%": up or down depends on where the battery is now. */ val either: Boolean = false)

    private const val DO = "turn|switch|put|set|open|play|start|stop|tell|remind|say|send|text|message|call|reply|show|read|give|make|mute|unmute|pause|take|ask|let|flash|close|search|add|write|lower|raise|launch|enable|disable|go"
    /** Where the "when" part is over: a comma, the end, or the first word of something to do. */
    private const val END = "(?=\\s*(?:$|,)|\\s+(?:then|and then|please|for me)\\b|\\s+(?:$DO)\\b)"
    private const val WHO = "(?:my |the )?([\\p{L}][\\p{L}'.-]*(?: [\\p{L}][\\p{L}'.-]*){0,2}?)"
    private const val CHAT = "(whats ?app|instagram|insta|ig|messenger|telegram|signal|snap(?:chat)?|discord|tik ?tok|facebook|teams|slack|gmail|outlook|sms|messages)"
    private const val MAIL = "message|text(?: message)?|reply|answer|dm|e-?mail|mail|snap|pm"
    private fun r(s: String) = Regex("(?i)^(?:$s)")

    // Each of these reads the start of what follows "when".
    private val WRITES = r("$WHO (?:finally |ever )?(?:texts?|messages?|repl(?:y|ies)|answers?|writes?|responds?|dms?|gets? back|has (?:texted|replied|answered))(?: to)?(?: me| us)?(?: back)?(?: again)?(?: (?:on|in|via|through) $CHAT)?$END")
    private val SENDS = r("$WHO sends? (?:me )?(?:a |an |another )?(?:new )?(?:$MAIL|something|anything)(?: (?:on|in|via|through) $CHAT)?$END")
    private val GETS = r("(?:i (?:get|receive|have|got)|there(?:'s| is|'re| are)|(?:a|an) (?=(?:new )?(?:$MAIL|notification)s?\\b.{0,60} (?:comes in|arrives)))? ?(?:a |an |any |another |some )?(?:new )?(?:$MAIL)s?(?: back)?(?: (?:from|by) $WHO)?(?: (?:on|in|via|through) $CHAT)?(?: (?:comes in|arrives))?$END")
    private val HIS = r("$WHO(?:'s|s') (?:$MAIL)(?: (?:comes in|arrives|is there))?(?: (?:on|in) $CHAT)?$END")
    private val PARCEL = r("(?:(?:i (?:get|receive) )?(?:my|the|a|an|our) )?((?:[\\p{L}]+ )?)(package|parcel|order|delivery|packet|food delivery)(?: (?:from|of) ([\\p{L}\\p{N}][\\p{L}\\p{N}.&'-]*(?: [\\p{L}\\p{N}.&'-]+)?))?(?:'s)?" +
        "(?: (?:is|are|has been|has|gets?|'s|will be|is being|was))*(?: (out for delivery|on (?:its|the) way|under ?way|coming|delivered|arrive[sd]?|here|there|at the door|shipped|ships?|sent|dispatched|ready|moves?|update[sd]?))?(?: (?:today|to me|soon))?$END")
    private const val SPOT = "((?:home|work|school|there)|(?:the |my )?[\\p{L}\\p{N}][\\p{L}\\p{N}'.-]*(?: [\\p{L}\\p{N}][\\p{L}\\p{N}'.-]*){0,4}?)"
    private val ARRIVE = r("i(?:'m| am| get| come| arrive| reach| got| enter|'ve arrived| have arrived)(?: back)? (home|(?:(?:to|at|in|near) )$SPOT)$END")
    private val REACH = r("i (?:reach|enter|arrive at|walk into) $SPOT$END")
    private val LEAVE = r("i(?:'m| am)? ?(?:leave|leaving|left|go out of|get out of|head out of|walk out of|get away from) (?:from )?$SPOT$END")
    private const val BATT = "(?:my |the )?(?:phone'?s? battery|battery(?: level| percentage)?|phone|it)"
    private val LEVEL = r("$BATT(?:'s| is| gets| goes| drops?| falls?| hits| reaches| dips)*((?: (?:down|up|to|at|above|over|below|under|charged|charging|lower than|less than|more than|at least|beneath))*) (\\d{1,3}) ?(?:%|percent)(?: charged| full| battery| left)?$END")
    private val LOWBATT = r("$BATT(?:'s| is| gets| runs| is getting)+ (?:low|almost (?:empty|dead)|nearly (?:empty|dead)|running low)$END")
    private val FULLBATT = r("$BATT(?:'s| is| has| gets)+ (?:(?:fully|completely|all|done|finished) )*(?:charged|charging|full|fully charged)(?: up)?$END")
    private val PLUG = r("i (?:plug in (?:my |the )?(?:phone|charger)|plug (?:my |the )?phone in|(?:start )?charg(?:e|ing) (?:my |the )?phone|put (?:my |the )?phone (?:on (?:the )?charger|to charge|on to charge))$END")
    private val UNPLUG = r("i (?:unplug (?:my |the )?(?:phone|charger)|(?:take|pull) (?:my |the )?phone off (?:the )?charger)$END")
    private const val BUDS = "(?:galaxy )?(?:headphones?|ear ?buds|earphones?|buds|headset|airpods|earpods)"
    private val EARS = r("i (?:(?:plug in|connect|put (?:in|on)|wear|use) (?:my |the )?$BUDS|(?:plug|put) (?:my |the )?$BUDS (?:in|on))$END|(?:my |the )?$BUDS (?:(?:are|get|is) )?connect(?:ed)?$END")
    private val NOTICE = r("(?:i (?:get|receive)|there(?:'s| is)) (?:a |an |any |another )?(?:new )?(?:$MAIL|notification|alert)s? (?:(?:from|by) ([\\p{L}\\p{N}][\\p{L}\\p{N}.&' -]{1,30}?) )?(?:that says|saying|that mentions|mentioning|about|containing|with(?: the words?)?) [\"“']?(.{2,60}?)[\"”']?(?=\\s*,|\\s*$|\\s+then\\b)")
    private val ALERT = r("(?:i (?:get|receive)|there(?:'s| is)) (?:a |an |any |another )?(?:new )?(?:notification|alert)s? from (?:the )?([\\p{L}\\p{N}][\\p{L}\\p{N}.&'-]*(?: [\\p{L}\\p{N}.&'-]+){0,2}?)$END")
    private val OPENS = r("i (?:open|start|launch|go (?:on|to|into|in)) (?:the |my )?([\\p{L}\\p{N}][\\p{L}\\p{N}'.-]*(?: [\\p{L}\\p{N}][\\p{L}\\p{N}'.-]*){0,2}?)(?: app)?$END")

    /** Who that is depends on what was said before: her AI knows, this doesn't. */
    private val VAGUE = Regex("(?i)^(?:he|she|they|it|you|we|i|that|this|him|her|them|the|a|an|my|there|everything|nothing|phone|battery|app|nova|what|who)$")
    private val ANYONE = Regex("(?i)^(?:some ?one|some ?body|any ?one|any ?body|people|a person)$")

    /** The event at the start of [s], and what comes after it. [apps]: what's installed, for "when I open TikTok". */
    private fun event(s: String, apps: Collection<String>): Pair<Plan, String>? {
        fun rest(m: MatchResult) = s.substring(m.range.last + 1).trim()
        fun g(m: MatchResult, i: Int) = m.groupValues.getOrElse(i) { "" }.trim()
        fun chat(a: String) = when (val x = a.lowercase().replace(" ", "")) { "" -> ""; "ig", "insta" -> "instagram"; "snap" -> "snapchat"; "sms" -> "messages"; else -> x }
        fun person(name: String, app: String, m: MatchResult): Pair<Plan, String>? {
            // "My friend Casper" is Casper; "my mum" is just your mum.
            val w = name.trim().let { n -> n.substringBefore(' ').let { if (' ' in n && Vault.relation(it) != null) n.substringAfter(' ') else n } }
            if (w.isEmpty() || ANYONE.matches(w)) return Plan(On.Message, app = chat(app)) to rest(m)
            if (VAGUE.matches(w) || Regex("(?i)\\b(?:and|or|not|doesn't|don't|to|of|is|are|the)\\b").containsMatchIn(w)) return null
            return Plan(On.Message, who = w, app = chat(app)) to rest(m)
        }
        NOTICE.find(s)?.let { return Plan(On.Notice, app = g(it, 1), words = g(it, 2)) to rest(it) }
        PARCEL.find(s)?.let { m ->
            val stage = when (Regex("(?i)out|on |under|coming|deliv|arriv|here|there|door|ship|sent|dispatch|ready").find(g(m, 4))?.value?.lowercase()?.trim()) {
                "out", "on", "under", "coming" -> "out"; "deliv", "arriv", "here", "there", "door", "ready" -> "here"; "ship", "sent", "dispatch" -> "sent"; else -> "" }
            val shop = g(m, 3).ifEmpty { g(m, 1).takeIf { it.isNotEmpty() && !Regex("(?i)my|the|new|next|first|big|food|online|last|pizza").matches(it) }.orEmpty() }
            return Plan(On.Parcel, app = shop, words = stage) to rest(m)
        }
        WRITES.find(s)?.let { return person(g(it, 1), g(it, 2), it) }
        SENDS.find(s)?.let { return person(g(it, 1), g(it, 2), it) }
        HIS.find(s)?.let { return person(g(it, 1), g(it, 2), it) }
        GETS.find(s)?.let { return person(g(it, 1), g(it, 2), it) }
        ALERT.find(s)?.let { return Plan(On.Notice, app = g(it, 1)) to rest(it) }
        LEVEL.find(s)?.let { m ->
            val n = g(m, 2).toInt(); if (n !in 1..100) return null
            val up = Regex("(?i)above|over|up|charg|more|at least").containsMatchIn(g(m, 1) + m.value.substringAfterLast(g(m, 2))) || n == 100
            val down = Regex("(?i)drop|fall|dips|down|below|under|lower|less|beneath").containsMatchIn(m.value)
            return Plan(if (up) On.Full else On.Low, percent = n, either = !up && !down) to rest(m)
        }
        LOWBATT.find(s)?.let { return Plan(On.Low, percent = 20) to rest(it) }
        FULLBATT.find(s)?.let { return Plan(On.Full, percent = 100) to rest(it) }
        PLUG.find(s)?.let { return Plan(On.Plugged) to rest(it) }
        UNPLUG.find(s)?.let { return Plan(On.Unplugged) to rest(it) }
        EARS.find(s)?.let { return Plan(On.Headphones) to rest(it) }
        LEAVE.find(s)?.let { return Plan(On.Leave, place = spot(g(it, 1)) ?: return null) to rest(it) }
        ARRIVE.find(s)?.let { return Plan(On.Arrive, place = spot(g(it, 2).ifEmpty { g(it, 1) }) ?: return null) to rest(it) }
        REACH.find(s)?.let { return Plan(On.Arrive, place = spot(g(it, 1)) ?: return null) to rest(it) }
        OPENS.find(s)?.let { m -> val i = AppMatch.find(g(m, 1), apps.toList()); return if (i < 0) null else Plan(On.App, app = apps.toList()[i]) to rest(m) }
        return null
    }
    private fun spot(s: String): String? = s.trim().replace(Regex("(?i)^my "), "").lowercase().takeIf { !Regex("(?:the )?(?:sleep|bed|up|there|here|it|that|this|a|an|out|front|trouble|love|need|charge|a .*|an .*|on .*|home (?:alone|late).*|end.*)").matches(it) }

    private val POLITE = Regex("(?i)^(?:hey |hi |ok |okay )?(?:nova[,!.]? )?(?:(?:can|could|would|will) you )?(?:please )?")
    private val TELL = Regex("(?i)^(?:tell|let|notify|warn|alert|ping|text|buzz|message|inform) me(?: know)? (when(?:ever)?|if|once|as soon as|the moment|every time|each time|any ?time|the next time|next time)(?: that)? (.+)$")
    private val COME = Regex("(?i)^(?:come (?:over|and tell me|tell me)|give me a (?:shout|heads[- ]up|sign|nudge)) (when(?:ever)?|if|once|as soon as|every time) (.+)$")
    private val EYE = Regex("(?i)^(?:keep (?:an )?eye (?:out )?(?:on|for)|keep (?:an )?eyes? open for|watch(?: out)? for|look out for|wait for|keep watch(?:ing)? for|listen for) (.+?)(?: for me)?$")
    private val FRONT = Regex("(?i)^(when(?:ever)?|if|once|as soon as|the moment|every time|each time|any ?time|the next time|next time)(?: that)? (.+)$")
    private val BACK = Regex("(?i)^((?:remind me|turn|switch|put|set|open|play|start|stop|show|read|mute|unmute|pause|give me|make|take|close|lower|raise|enable|disable|launch|flash)\\b.*?),? (when(?:ever)?|if|once|as soon as|the moment|every time|each time|any ?time|the next time|next time) (.+)$")
    private val JUST_TELL = Regex("(?i)^(?:(?:just )?(?:tell|notify|warn|alert|ping|buzz|text) me(?: about it| that| so)?|let me know(?: about it)?|come (?:over|and tell me|tell me))$")
    private val REMIND = Regex("(?i)^(?:remind me (?:to |that |about )?|tell me (?:to|that i (?:need|have|should)(?: to)?) |don'?t let me forget (?:to |about )?)(.+)$")
    private val ALWAYS = Regex("(?i)^(?:whenever|every time|each time|any ?time)$")

    fun parse(said: String, apps: Collection<String> = emptyList()): Plan? {
        val s = said.replace('’', '\'').replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?', ' ').replace(POLITE, "").replace(Regex("(?i),? (?:please|thanks|thank you|ok(?:ay)?)$"), "").trim()
        // "If my battery is under 50% do this, otherwise that" asks about now. (She once saved it for later, both halves.)
        if (s.length !in 8..300 || Smarts.ifElse(s)) return null
        (TELL.find(s) ?: COME.find(s))?.let { m ->
            val (p, rest) = event(m.groupValues[2], apps) ?: return null
            return if (over(rest)) p.copy(every = ALWAYS.matches(m.groupValues[1])) else null
        }
        EYE.find(s)?.let { m ->
            val (p, rest) = event(m.groupValues[1], apps) ?: return null
            return if (over(rest) && p.on in setOf(On.Message, On.Notice, On.Parcel)) p else null
        }
        FRONT.find(s)?.let { m ->
            val (p, rest) = event(m.groupValues[2], apps) ?: return null
            val job = rest.trimStart(',', ' ').replace(Regex("(?i)^(?:(?:and )?then |please |can you |could you |i want you to |you (?:can |should )?)+"), "").trim()
            return if (job.isEmpty()) null else with(p, job, m.groupValues[1])
        }
        BACK.find(s)?.let { m ->
            val (p, rest) = event(m.groupValues[3], apps) ?: return null
            return if (over(rest)) with(p, m.groupValues[1].trim(' ', ','), m.groupValues[2]) else null
        }
        return null
    }
    private fun over(rest: String) = rest.isEmpty() || Regex("(?i)(?:for me|please|then|today|tonight|ok(?:ay)?)").matches(rest)
    private fun with(p: Plan, job: String, conj: String): Plan? {
        // What you always want when you put your headphones on, you want each time. Coming home is once, unless you say so.
        val every = ALWAYS.matches(conj) || (p.on in setOf(On.App, On.Headphones, On.Plugged, On.Unplugged) && Regex("(?i)when|if").matches(conj))
        if (JUST_TELL.matches(job)) return p.copy(every = every)
        REMIND.find(job)?.let { return p.copy(text = it.groupValues[1].trim().replaceFirstChar { c -> c.uppercase() }, every = every) }
        if (!Regex("(?i)^(?:$DO|do|navigate|note|quiet|silence|focus|scroll|text|what|how)\\b").containsMatchIn(job)) return null
        return p.copy(task = job.replace(Regex("(?i) for me$"), "").replaceFirstChar { it.uppercase() }, every = every)
    }

    /** "every time", said right after: do it always. */
    val AGAIN = Regex("(?i)^(?:(?:no|yes|yeah|and|ok(?:ay)?),? )?(?:(?:do|make) (?:that|it|this) )?(?:every(?: single)? time|each time|always)(?: please)?[.! ]*$")
    val LIST = Regex("(?i)^(?:what|which things) (?:are you|do you) (?:watch(?:ing)?(?: out)?(?: for)?|keep(?:ing)? an eye on|look(?:ing)? out for|wait(?:ing)? for)(?: (?:right )?now| for me)?$|^(?:show|list) (?:me )?(?:what you'?re watching(?: for)?|(?:my |your |the )?watch(?:es|ing list))$")
    val STOP = Regex("(?i)^(?:(?:you can )?stop (?:watching|keeping an eye|looking out|waiting)(?: out)?(?: (?:for|on))?|(?:you )?(?:don'?t|do not|no longer) (?:need|have) to (?:watch|wait|keep an eye|look out)(?: out)?(?: (?:for|on))?) ?(.*?)(?: any ?more| for me)*$")

    /** Out for delivery, delivered, on its way: what the shops write, in English and Dutch. */
    private val OUT = Regex("(?i)out for delivery|(?:on (?:its|the) way|under ?way|coming) to you|(?:with|has) (?:the |your )?(?:courier|driver)|driver is|(?:arriv\\w*|deliver\\w*|expected|coming) (?:today|soon|shortly|between|in \\d+)|(?:we'?re|we are|courier is) (?:on (?:our|the|their) way|nearby)|today (?:between|before)|" +
        "onderweg naar (?:jou|je|u)\\b|vandaag (?:be)?(?:zorg|lever)\\w*|bezorger|vandaag tussen|(?:zijn|is) (?:bijna )?bij (?:je|u)\\b")
    private val HERE = Regex("(?i)\\b(?:delivered|has arrived|was left|left (?:at|with|in)|ready (?:for|to be) (?:pick|collect)\\w*|ready for pick ?up|bezorgd|afgeleverd|aangekomen|ligt klaar|ligt voor je klaar|staat klaar)\\b")
    private val NOT_YET = Regex("(?i)\\b(?:will|to|can|could|couldn't|not|be|soon|wordt|worden|kon|niet|expected|verwacht)\\b[^.!]{0,30}\\b(?:be |been )?(?:delivered|bezorgd|afgeleverd)\\b")
    private val SENT = Regex("(?i)\\b(?:shipped|dispatched|has been sent|on (?:its|the) way|verzonden|verstuurd|onderweg|handed (?:over )?to)\\b")
    private val ABOUT_PARCEL = Regex("(?i)\\b(?:package|parcel|order|delivery|deliver\\w*|shipment|courier|pakket\\w*|pakje|bestelling|zending|bezorg\\w*|bezorging|shipped|postnl|dhl|ups|dpd|gls|fedex|hermes|evri|royal mail|usps|amazon|bol(?:\\.com)?|vinted)\\b")
    /** Which news about a parcel this is: out, here or sent; "" for other news, null when it isn't about a parcel. */
    fun parcel(text: String): String? = when {
        !ABOUT_PARCEL.containsMatchIn(text) -> null
        HERE.containsMatchIn(text) && !NOT_YET.containsMatchIn(text) && !OUT.containsMatchIn(text) -> "here"
        OUT.containsMatchIn(text) -> "out"; SENT.containsMatchIn(text) -> "sent"
        Regex("(?i)\\b(?:delay\\w*|vertra\\w*|status|track\\w*|update)\\b").containsMatchIn(text) -> ""; else -> null
    }
    /** An advert ("order now, delivered free!") isn't news about yours. */
    fun advert(text: String) = Regex("(?i)\\d+ ?% (?:off|korting)|\\bsale\\b|\\bfree delivery\\b|gratis bezorg\\w*|\\border now\\b|bestel nu|\\bdeal\\b|voucher|promo|discount").containsMatchIn(text)

    /** Is the name in there as a whole word? "Sam" is not in "Samsung". */
    fun names(name: String, text: String) = name.length >= 2 && Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(name)}(?![\\p{L}\\p{N}])").containsMatchIn(text)
    /** Somebody's name on a notification that isn't a message: a like, a story, a new follower. */
    fun notWriting(text: String) = Regex("(?i)\\b(?:liked|likes|started following|is live|went live|commented|reacted|posted|shared (?:a|their)|added to (?:his|her|their)|suggested|follow back|new (?:reel|story|post|video)|tagged you|vindt|volgt je|heeft gereageerd|missed (?:voice |video )?call|gemiste)\\b").containsMatchIn(text)

    // ---------- What she calls it ----------

    /** "Sam texts you on WhatsApp", "you get home": how she says it herself. */
    fun event(p: Plan): String = when (p.on) {
        On.Message -> (if (p.who.isEmpty()) "somebody texts you" else "${me(p.who)} texts you") + inApp(p.app)
        On.Notice -> "you get a notification" + (if (p.app.isEmpty()) "" else " from ${nice(p.app)}") + if (p.words.isEmpty()) "" else " with \"${p.words}\""
        On.Parcel -> "your ${if (p.app.isEmpty()) "" else nice(p.app) + " "}package " + when (p.words) { "out" -> "is out for delivery"; "here" -> "is delivered"; "sent" -> "is on its way"; else -> "has news" }
        On.Arrive -> if (p.place == "home") "you get home" else "you get to ${p.place}"
        On.Leave -> "you leave ${p.place}"
        On.Low -> "your battery drops to ${p.percent}%"
        On.Full -> if (p.percent >= 100) "your phone is full" else "your phone is charged to ${p.percent}%"
        On.Plugged -> "you plug in your phone"; On.Unplugged -> "you unplug your phone"
        On.Headphones -> "you connect your headphones"; On.App -> "you open ${p.app}"
    }
    /** What she says when it has happened. [from]: the app it came from, or the name as it stood there. */
    fun happened(p: Plan, from: String = ""): String = when (p.on) {
        On.Message -> "${(if (p.who.isEmpty()) from.ifEmpty { "Somebody" } else me(p.who)).replaceFirstChar { it.uppercase() }} texted you${inApp(p.app)}!"
        On.Notice -> "There it is! ${from.ifEmpty { nice(p.app) }.ifEmpty { "Something" }} just sent " + if (p.words.isEmpty()) "you something." else "something with \"${p.words}\"."
        On.Parcel -> (if (p.words == "out") "Your package is out for delivery!" else if (p.words == "here") "Your package is delivered!" else if (p.words == "sent") "Your package is on its way!" else "News about your package!") + if (from.isEmpty()) "" else " $from just said so."
        On.Arrive -> if (p.place == "home") "Welcome home!" else "You're at ${p.place}!"
        On.Leave -> "You just left ${p.place}."
        On.Low -> "Your battery is down to ${p.percent}%."
        On.Full -> if (p.percent >= 100) "All charged up! 100%." else "Your phone is at ${p.percent}% now."
        On.Plugged -> "Your phone is charging."; On.Unplugged -> "You unplugged your phone."
        On.Headphones -> "Your headphones are on."; On.App -> "You opened ${p.app}."
    }
    private fun nice(s: String) = when (s.lowercase()) { "tiktok" -> "TikTok"; "whatsapp" -> "WhatsApp"; "youtube" -> "YouTube"; "postnl" -> "PostNL"; "dhl", "ups", "dpd", "gls", "sms" -> s.uppercase(); else -> s.replaceFirstChar { it.uppercase() } }
    private fun inApp(a: String) = if (a.isEmpty()) "" else " on ${nice(a)}"
    /** "sam" → "Sam", "my girlfriend" stays: "your girlfriend". */
    private fun me(who: String) = if (Vault.relation(who) != null) "your ${who.lowercase()}" else who.split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
}
