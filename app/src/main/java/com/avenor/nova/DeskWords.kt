package com.avenor.nova

/**
 * What's on her desk: your people, your appointments, your reminders and who called. Jobs with those need no AI, only somebody who looks it up.
 * This half only reads the sentence (no Android in here, so it can be tried anywhere); [Desk] does the job. What isn't read without doubt is null.
 */
object DeskWords {
    enum class Do { Number, Address, Map, DropContact, DropReminder, When, Long, Where, Free, Day, Next, Alarm, Remind, RemindAll, Between, People, EventNumber, Caller, Missed, SaveCaller, NumberNote, NumberList, NewList, If, Build, Model, Android }
    /** [mins]: how long before. [day]: "tomorrow", "friday" or nothing. [more]: the second thing (a number, a list, the rest of a reminder). */
    data class Job(val what: Do, val who: String = "", val about: String = "", val mins: Int = 0, val day: String = "", val more: String = "", val items: List<String> = emptyList(), val cond: Cond? = null)
    /** "If my battery is under 50%", "if I have anything before 11 tomorrow", "if Bram isn't in my contacts". */
    sealed class Cond {
        data class Battery(val under: Boolean, val percent: Int) : Cond()
        data class Busy(val before: Boolean, val minute: Int, val day: String) : Cond()
        data class Known(val who: String) : Cond()
    }

    private const val WHO = "((?:my )?[\\p{L}][\\p{L}'.-]*(?: [\\p{L}][\\p{L}'.-]*){0,3}?)"
    private const val WEEK = "monday|tuesday|wednesday|thursday|friday|saturday|sunday"
    private const val DAY = "(?:(?:on |for |this )?(today|tonight|tomorrow|$WEEK)(?: (?:morning|afternoon|evening))?)"
    private const val MY = "(?:my |the |our )?"
    private const val WHAT = "(.{2,45}?)"
    private const val CAL = "(?:in|on) my (?:calendar|agenda|schedule)"
    private const val MAP = "(?:in|on|with) (?:the |a |google )?maps?"
    private const val GET = "(?:(?:what's|what is|give me|tell me|show me|show|find|find me|look up|get|get me|check|do you know|do you have)) "
    private const val MINS = "((?:about )?(?:half an hour|an hour and a half|an hour|a quarter of an hour|[\\p{L}\\d-]{1,12}(?: \\p{L}{3,5})? ?(?:minutes?|mins?|hours?|hrs?)))"
    private const val PHONE = "(\\+?\\d[\\d ()-]{5,18}\\d)"
    private fun rx(s: String) = Regex("(?i)^$s$")

    internal fun plain(said: String) = said.trim().trimEnd('.', '!', '?', ' ').replace('\u2019', '\'').replace(Regex("\\s+"), " ")
        .replace(Regex("(?i)^(?:(?:hey|hi|ok|okay|so|and|um|uh|oh|nova|please|pls)[,!.]? )+"), "").replace(Regex("(?i)^(?:can|could|would|will) you (?:please |maybe |quickly )?"), "").replace(Regex("(?i)(?:,? (?:please|pls|for me|thanks|thank you|nova))+$"), "").trim()

    private val ADDRESS = listOf(rx("$GET$WHO's (?:home )?address(?: $CONTACTS)?"), rx("$GET(?:the )?(?:home )?address (?:of|for) $WHO(?: $CONTACTS)?"), rx("where does $WHO live"), rx("where $WHO lives"))
    private const val CONTACTS = "(?:in|from) my contacts"
    private const val THEN = "[?.,]*(?: and| then| and then)* (?:open|show|put|see|find|look up|pull up)(?: me)?(?: it| that| them)?(?: to me)? $MAP"
    private val ONMAP = listOf(rx("(?:where does $WHO live|(?:$GET)$WHO's (?:home )?address(?: $CONTACTS)?|(?:$GET)(?:the )?address (?:of|for) $WHO(?: $CONTACTS)?)$THEN"),
        rx("(?:show|show me|open|find|put|pull up) (?:$WHO's (?:address|house|home|place)|where $WHO lives|the address of $WHO) $MAP"))
    private val NUMBER = listOf(rx("$GET$WHO's (?:(?:phone|mobile|cell) ?)?number(?: $CONTACTS)?"), rx("$GET(?:the )?(?:(?:phone|mobile|cell) ?)?number (?:of|for) $WHO(?: $CONTACTS)?"))
    private val DROPNOTE = listOf(rx("i (?:don'?t|do not|no longer) (?:need|have|want) to $WHAT(?: any ?more| any longer| after all)?[,.;]*(?: so| please| you can| and)* (?:cancel|delete|remove|drop|forget|scrap) (?:that|the|my|this) reminder"),
        rx("(?:cancel|delete|remove|drop|forget|scrap) (?:that |the |my )?reminder (?:to|about|for|that i (?:have|need) to) $WHAT"), rx("(?:cancel|delete|remove|drop|forget|scrap) (?:the |my )$WHAT reminder"))

    private val NEXT = rx("(?:what|when|where)(?:'s| is) my next (?:appointment|meeting|event|thing|plan)|what do i have next|what's next (?:$CAL|today)")
    private val FREE = listOf(rx("(?:when|what time) (?:am|will) i (?:be )?(?:free|done|finished)(?: again)?(?: $DAY)?(?: after my last (?:appointment|meeting|thing))?(?: $DAY)?"), rx("when (?:does|is) my last (?:appointment|meeting|thing) (?:end|over|finish|finished|done)(?: $DAY)?"))
    /** "When am I free after yoga" is about yoga, not about the end of the day. */
    private val FREEAFTER = rx("(?:when|what time|from when) (?:am|will) i (?:be )?(?:free|done|finished)(?: again)?(?: $DAY)? after $MY$WHAT(?: $DAY)?")
    private val DAYPLAN = listOf(rx("what(?:'s| is| do i have| have i got) $CAL(?: $DAY)?"), rx("what(?:'s| do i have| have i got)(?: planned| to do| on| going on)?(?: $DAY)"), rx("(?:do i have|have i got) (?:anything|something|any appointments|any plans|plans|appointments|any meetings)(?: planned| on)?(?: $CAL)?(?: $DAY)(?: $CAL)?"),
        rx("(?:show me |show |read me |read |tell me )(?:my )?(?:calendar|agenda|schedule|appointments)(?: $DAY)?"))
    private val HOWLONG = listOf(rx("how long (?:is|does|will) $MY$WHAT(?: take| last| be)?(?: $DAY)?"))
    private val WHERE = rx("where(?:'s| is) $MY$WHAT(?: $DAY)?")
    private val WHEN = listOf(rx("(?:when|(?:at )?what time|what day) (?:do i (?:have to|need to|must) be at|should i be at|do i have) $MY$WHAT(?: $DAY)?"), rx("when am i (?:meeting|seeing|visiting) $WHAT(?: $DAY)?"), rx("(?:when|what time) does $MY$WHAT (?:start|begin)(?: $DAY)?"),
        rx("(?:when|(?:at )?what time|what day)(?:'s| is| are|) $MY$WHAT(?: $DAY)?"), rx("(?:check|look up|see|tell me|find out) when $MY$WHAT is(?: $DAY)?"))
    private val BETWEEN = rx("how (?:much time|long)(?: do i have| is there| have i got| is it)? between $MY$WHAT and $MY$WHAT(?: $DAY)?")

    private const val LOOKUP = "(?:(?:check|look up|find out|see|look) when $MY$WHAT is(?: $DAY)?,? (?:and |then |and then )?)"
    private const val WHOSE = "(?:it|that|(?:(?:my |the |our |tomorrow's |today's )?$WHAT))"
    private const val INCAL = "(?:[,.;]? (?:it's|it is|that's|which is) $CAL|(?: that's| that is)? $CAL)?"
    private val ALARM = rx("$LOOKUP?(?:set|give me|i need|make|put|i want)(?: me)? (?:an |the |my )?alarm (?:for )?$MINS before $WHOSE$INCAL(?: $DAY)?$INCAL")
    private val WAKE = rx("$LOOKUP?wake me(?: up)? $MINS before $WHOSE$INCAL(?: $DAY)?$INCAL")
    private val REMIND = rx("$LOOKUP?(?:remind me|set a reminder|give me a reminder|let me know) (?:for )?$MINS before $WHOSE$INCAL(?: $DAY)?$INCAL")
    private val ALLOF = Regex("(?i)^(?:everything|every (?:single )?(?:appointment|meeting|event)|each (?:appointment|meeting|event)|all (?:of )?(?:my |the )?(?:appointments|meetings|events)|my appointments|(?:all|each) of them)(?: (?:that's|that is|i have))?$")

    private val PEOPLE = rx("(?:look|check|see|find)(?: up)?(?: $CAL)? who (?:i'm|i am|i will be|do i) (?:meet|see)(?:ing)?(?: $DAY)?(?: $CAL)?,? and (?:make|put|start|create|write)(?: them on| their names on)? (?:a |an |my |the )?(.{2,25}?) list(?: (?:with|of) (?:their names|them|those people|the names))?")
    private val EVENTNR = rx("the (?:phone )?number of $MY$WHAT is $CAL,?(?: with)?(?: the appointment)?(?: $DAY)?[.,;]? (?:please )?(?:and )?(?:save|put|add) (?:it|that)(?: number)?(?: (?:in|to) my contacts)? as $WHO(?: (?:in|to) my contacts)?")
    private val MISSED = rx("(?:whose|which|what) calls? did i miss|who did i miss(?: a call from)?|(?:do|did) i (?:have|miss) (?:any )?(?:missed )?calls|(?:show|read)(?: me)? (?:my )?missed calls?|any missed calls")
    private val CALLER = rx("who (?:tried to call|called|rang|just called|phoned)(?: me)?(?: last| just now)?|who (?:was|is) (?:that|the last (?:caller|call))(?: from)?|who was calling(?: me)?|whose call was that")
    private val SAVECALL = listOf(rx("(?:save|add|put|store) (?:the )?(?:last )?number (?:that|who|which)? ?(?:just |last )?called me(?: last| just now)?(?: (?:in|to) my contacts)? as $WHO(?: (?:in|to) my contacts)?"), rx("(?:save|add|put|store) (?:the )?last (?:caller|person who called me|number that called)(?: (?:in|to) my contacts)? as $WHO"))
    private val NOTENR = rx("(?:put|set|make|write)(?: me)? (?:$WHO's|the) (?:phone )?number(?: of $WHO)? (?:in|into|on) a reminder(?: for)? (.{3,40}?)(?:,? (?:so|because|then) .{2,60})?")
    private val LISTNR = rx("(?:(?:find|look up|get|check) $WHO's (?:phone )?number,? and (?:then )?(?:put|add|write) (?:it|that)|(?:put|add|write) $WHO's (?:phone )?number) (?:on|to|in) (?:my |the )(.{2,25}?) list")
    private val LIST = Regex("(?i)^(?:start|make|create|begin|write)(?: me)? (?:a |an |my |the )?(?:new )?(.{2,25}?) list ?(?:with|:|of|and put)(?: on it)?:? (.{2,160}?)(?:[.;,!]+ (?:(?:oh|no|wait|actually|hmm+|sorry|and)[,.! ]+)*(?:swap|change|replace) (?:the )?(.{2,30}?) (?:for|with|to|by) (.{2,30}?))?$")
    private val NOLIST = Regex("(?i)\\b(?:remind\\w*|alarm|timer|names?|calendar|contacts?|send|text|call|open|then|but|if|each|every\\w*|all|my|their|from|who|what)\\b")

    private val BUILD = rx("(?:what(?:'s| is)|read me|tell me|give me|show me|find|look up|check)(?: me)? (?:the |my )?(?:exact |full )?(?:phone's )?build number(?: (?:of|on|for) (?:this|my|the) phone)?(?: (?:says?|is))?")
    private val MODEL = rx("(?:which|what) (?:phone )?model (?:is|do i have)(?: (?:this|my|the)(?: phone)?)?(?:,? according to its settings)?|what (?:kind of |type of )?phone (?:is this|do i have)|what(?:'s| is) (?:the |my )?(?:phone's )?model(?: (?:name|number))?(?: of (?:this|my) phone)?")
    private val ANDROID = rx("(?:which|what) (?:version of )?android(?: version)? (?:is|does|do)(?: (?:this|my|the))?(?: phone)?(?: i)?(?: have| run| running| on| using)?(?: (?:this|my) phone)?(?: running| on)?|what(?:'s| is) my android version")

    private val IF = Regex("(?i)^if (.{5,70}?),? (?:then )?((?:turn|switch|set|put|make|wake|remind|open|start|mute|call it|dim|play|enable|disable)\\b.{3,80}?)[,.;]? (?:otherwise|or else|if not|else),? (?:then )?(.{3,80})$")
    private val BATTERY = rx("(?:my |the )?(?:phone'?s? )?(?:battery|phone)(?: level)?(?:'s| is| has| gets)?(?: at| now)? (under|below|less than|lower than|over|above|more than|higher than) (\\d{1,3}) ?(?:%|percent)?(?: now| right now| left| battery)*")
    private const val AT = "(\\d{1,2}(?:[:.]\\d{2})? ?(?:am|pm)?|noon)"
    private val BUSY = listOf(rx("i(?: have|'ve got| have got) (?:anything|something|an appointment|a meeting|appointments|plans)(?: planned| on)?(?: $CAL)? (before|after) $AT(?: $DAY)?(?: $CAL)?"), rx("i(?: have|'ve got| have got) (?:anything|something|an appointment|a meeting|appointments|plans)(?: planned| on)? $DAY (before|after) $AT"))
    private val KNOWN = rx("(?:is|do i have) $WHO in my contacts[?.,]* (?:and )?if not,? (?:then )?(?:save|add|put) (?:them|him|her)(?: (?:in|to) my contacts)? ?(?:with|under)? ?(?:the |this |their )?(?:number )?$PHONE")

    private val NOBODY = Regex("(?i)^(?:my|he|she|it|they|this|that|i|you|me|we|who|what|santa|everyone|everybody|someone|somebody|people|the|a|an)$")
    private fun who(s: String): String? = s.trim().replace(Regex("(?i)^my "), "").takeIf { it.isNotEmpty() && !NOBODY.matches(it) && !Regex("(?i)\\b(?:the|and|or|of|that|this|for|president|king|queen)\\b").containsMatchIn(it) }
    private val VAGUE = Regex("(?i)^(?:(?:i|we|you|he|she|it|they)\\b .*|it|that|this|there|you|he|she|we|they|them|i|me|phone|time|date|day|battery|now|next|alarm|timer|reminder|screen|(?:the )?weather|.*\\b(?:alarm|timer|reminder|because|if|and then|sunset|sunrise|store|shop|open|close|closes)\\b.*)$")
    private fun about(s: String): String? = s.trim().replace(Regex("(?i)^(?:my|the|our) "), "").replace(Regex("(?i)^(?:appointment|meeting) (?:with|at) (?:the )?"), "").replace(Regex("(?i) (?:appointment|again|starts?|begins?)$"), "").takeIf { it.length >= 2 && !VAGUE.matches(it) }
    private fun List<Regex>.on(t: String): List<String>? = firstNotNullOfOrNull { it.find(t) }?.groupValues?.drop(1)
    private fun day(g: List<String>): String = g.map { it.lowercase() }.lastOrNull { Regex("today|tonight|tomorrow|$WEEK").matches(it) }.orEmpty().let { if (it == "tonight") "today" else it }
    private fun notDay(g: List<String>) = g.filter { it.isNotEmpty() && !Regex("(?i)today|tonight|tomorrow|$WEEK").matches(it) }
    internal fun mins(s: String): Int? = Judge.howLong(s.lowercase().removePrefix("about "))?.split(' ')?.let { (n, u) -> n.toInt() * if (u.startsWith("h")) 60 else if (u.startsWith("s")) return null else 1 }?.takeIf { it in 1..1440 }
    /** "11", "9:30", "2 pm", "noon" as minutes after midnight. */
    internal fun minute(s: String): Int? { if (s.equals("noon", true)) return 720; val m = Regex("(?i)(\\d{1,2})(?:[:.](\\d{2}))? ?(am|pm)?").matchEntire(s.trim()) ?: return null
        var h = m.groupValues[1].toInt(); val min = m.groupValues[2].ifEmpty { "0" }.toInt(); if (h > 23 || min > 59) return null; when (m.groupValues[3].lowercase()) { "pm" -> if (h < 12) h += 12; "am" -> if (h == 12) h = 0 }; return h * 60 + min }

    private fun before(m: MatchResult, what: Do): Job? {
        val g = m.groupValues; val said = g[1]; val n = mins(g[3]) ?: return null; val own = g[4].trim(); val d = day(listOf(g[2], g[5])).ifEmpty { if (Regex("(?i)before tomorrow's ").containsMatchIn(m.value)) "tomorrow" else if (Regex("(?i)before today's ").containsMatchIn(m.value)) "today" else "" }
        val rest = own.replace(Regex("(?i)(?: that's| that is)? (?:in|on) my (?:calendar|agenda)$"), "").replace(Regex("(?i),? (?:it's|it is)$"), "")
        if (ALLOF.matches(rest)) return if (what == Do.Remind) Job(Do.RemindAll, mins = n, day = d.ifEmpty { "today" }) else null
        return Job(what, about = about(rest.ifEmpty { said }) ?: return null, mins = n, day = d)
    }
    private fun items(s: String): List<String>? = s.split(Regex(",\\s*(?:and )?| and ")).map { it.trim().trim('.') }.filter { it.isNotEmpty() }.takeIf { l -> l.size in 1..15 && l.none { it.length > 32 || it.split(' ').size > 4 || NOLIST.containsMatchIn(it) } }

    fun parse(said: String): Job? {
        if ('\n' in said || said.length > 220 || '"' in said) return null
        val t = plain(said)
        // Two sentences, or an if with an else: those first, their parts look like the smaller jobs.
        IF.find(t)?.let { m -> val c = cond(m.groupValues[1]) ?: return null; val a = m.groupValues[2].trim(); return Job(Do.If, items = listOf(a, other(m.groupValues[3].trim(), a)), cond = c) }
        KNOWN.find(t)?.let { m -> val w = who(m.groupValues[1]) ?: return null; return Job(Do.If, who = w, items = listOf("", "add contact $w with number ${m.groupValues[2]}"), cond = Cond.Known(w)) }
        LIST.find(t)?.let { m -> val (n, l0, out, new) = m.destructured; val l = items(l0) ?: return null; if (NOLIST.containsMatchIn(n) || Regex("(?i)\\bplay|contact|block").containsMatchIn(n)) return null
            if (out.isEmpty()) return Job(Do.NewList, about = n, items = l); val i = l.indexOfFirst { it.equals(out.trim(), true) }; if (i < 0 || items(new)?.size != 1) return null
            return Job(Do.NewList, about = n, items = l.toMutableList().also { it[i] = new.trim() }) }
        EVENTNR.find(t)?.groupValues?.let { g -> return Job(Do.EventNumber, who = who(g[3]) ?: return null, about = about(g[1]) ?: return null, day = g[2].lowercase()) }
        PEOPLE.find(t)?.groupValues?.let { g -> return Job(Do.People, about = g[2].trim(), day = g[1].lowercase().ifEmpty { "today" }) }
        LISTNR.find(t)?.groupValues?.let { g -> return Job(Do.NumberList, who = who(g[1] + g[2]) ?: return null, about = g[3].trim()) }
        NOTENR.find(t)?.groupValues?.let { g -> return Job(Do.NumberNote, who = who(g[1].ifEmpty { g[2] }) ?: return null, more = g[3].trim()) }
        SAVECALL.on(t)?.let { g -> return Job(Do.SaveCaller, who = who(g[0]) ?: return null) }
        DROPNOTE.on(t)?.let { g -> return Job(Do.DropReminder, about = g[0].trim()) }
        ONMAP.on(t)?.let { g -> return Job(Do.Map, who = who(g.first { it.isNotEmpty() }) ?: return null) }
        ADDRESS.on(t)?.let { g -> return Job(Do.Address, who = who(g[0]) ?: return null) }
        NUMBER.on(t)?.let { g -> return Job(Do.Number, who = who(g[0]) ?: return null) }
        (ALARM.find(t) ?: WAKE.find(t))?.let { return before(it, Do.Alarm) }
        REMIND.find(t)?.let { return before(it, Do.Remind) }
        BETWEEN.find(t)?.groupValues?.drop(1)?.let { g -> return Job(Do.Between, about = about(g[0]) ?: return null, more = about(g[1]) ?: return null, day = day(g.drop(2))) }
        if (MISSED.matches(t)) return Job(Do.Missed)
        if (CALLER.matches(t)) return Job(Do.Caller)
        if (BUILD.matches(t)) return Job(Do.Build)
        if (MODEL.matches(t)) return Job(Do.Model)
        if (ANDROID.matches(t)) return Job(Do.Android)
        if (NEXT.matches(t)) return Job(Do.Next)
        FREE.on(t)?.let { return Job(Do.Free, day = day(it).ifEmpty { "today" }) }
        FREEAFTER.find(t)?.groupValues?.drop(1)?.let { g -> return Job(Do.Free, about = about(g[1]) ?: return null, day = day(listOf(g[0], g[2]))) }
        DAYPLAN.on(t)?.let { return Job(Do.Day, day = day(it).ifEmpty { "today" }) }
        HOWLONG.on(t)?.let { g -> return Job(Do.Long, about = about(notDay(g).firstOrNull() ?: return null) ?: return null, day = day(g)) }
        WHERE.find(t)?.groupValues?.drop(1)?.let { g -> return Job(Do.Where, about = about(g[0]) ?: return null, day = day(g.drop(1))) }
        WHEN.on(t)?.let { g -> return Job(Do.When, about = about(g[0]) ?: return null, day = day(g.drop(1))) }
        return null
    }

    private fun cond(s: String): Cond? {
        BATTERY.find(s)?.let { m -> return Cond.Battery(m.groupValues[1].lowercase() in setOf("under", "below", "less than", "lower than"), m.groupValues[2].toInt().takeIf { it <= 100 } ?: return null) }
        BUSY[0].find(s)?.groupValues?.let { g -> return Cond.Busy(g[1].equals("before", true), minute(g[2]) ?: return null, day(listOf(g[3])).ifEmpty { "today" }) }
        BUSY[1].find(s)?.groupValues?.let { g -> return Cond.Busy(g[2].equals("before", true), minute(g[3]) ?: return null, day(listOf(g[1]))) }
        return null
    }
    /** "Otherwise one for 9:15", "otherwise set it to 10 minutes": the first job with that in it. */
    internal fun other(b: String, a: String): String {
        val time = Regex("(?i)\\d{1,2}[:.]\\d{2}(?: ?[ap]m)?|\\d{1,2} ?[ap]m")
        Regex("(?i)^(?:make it |set it (?:for|to) |one (?:for|at) |for |at )(${time.pattern})$").find(b)?.let { m -> time.find(a)?.let { return a.replaceRange(it.range, m.groupValues[1]) } }
        val much = Regex("(?i)\\d{1,3} ?(?:%|percent|minutes?|mins?|seconds?|secs?|hours?)?")
        Regex("(?i)^(?:(?:set|put|make|turn|change) it (?:to |at )?|to )(${much.pattern})$").find(b)?.let { m -> much.findAll(a).lastOrNull()?.let { return a.replaceRange(it.range, m.groupValues[1]) } }
        Regex("(?i)^(?:turn|switch|put) it (on|off)$").find(b)?.let { m -> Regex("(?i)\\b(?:on|off)\\b").find(a)?.let { return a.replaceRange(it.range, m.groupValues[1]) } }
        return b
    }

    private val EMPTY = "with for and the my our your his her a an at in on to of from appointment meeting event visit lesson call day time".split(' ').toSet()
    private fun words(s: String) = s.lowercase().replace('\u2019', '\'').replace("'s", "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    private fun same(a: String, b: String) = a == b || a.length >= 5 && b.length >= 5 && (a.startsWith(b.dropLast(1)) || b.startsWith(a.dropLast(1)))
    /** Does an appointment (or a reminder) called [title] fit "[asked]"? Every word that says something has to be in it. */
    fun fits(asked: String, title: String): Boolean { val t = words(title); val w = words(asked); val say = w.filter { it !in EMPTY && it.length > 1 }.ifEmpty { w }; return say.isNotEmpty() && say.all { x -> t.any { same(x, it) } } }

    // ---------- What her own brain can point at: the people, appointments and reminders that are really there ----------

    /** Who and what there is. On the phone: your contacts, the next two weeks, your reminders. In the exams: a few that were made up. */
    class Around(val people: Collection<String> = emptyList(), val events: Collection<String> = emptyList(), val notes: Collection<String> = emptyList())
    /** First names that are words as well: only somebody when you write them like a name. */
    private val WORDY = "will may mark rose grace hope art bill rich pat joy sunny summer autumn april june august drew chase frank ray sky star max faith angel dawn iris ivy lily daisy olive pearl ruby amber jade crystal victor".split(' ').toSet()
    private fun at(said: String, part: String): IntRange? = if (!said.contains(part, true)) null else Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(part)}(?![\\p{L}\\p{N}])").find(said)?.range
    /** The one person this is about, and where they stand in the sentence. A first name will do when only one is called that. */
    /** "toms address": nobody types the apostrophe. */
    private fun owns(s: String, p: String): IntRange? = if (p.length < 3 || !s.contains(p + "s", true)) null else Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(p)}(?=s (?:(?:phone|mobile|cell|home) ?)?(?:number|address|house|place)\\b)").find(s)?.range
    fun person(said: String, people: Collection<String>): Pair<String, IntRange>? {
        val s = said.replace('\u2019', '\''); val full = people.filter { it.length > 1 }.mapNotNull { p -> (at(s, p) ?: owns(s, p))?.let { p to it } }.let { l -> l.filter { (a, _) -> l.none { (b, _) -> b != a && b.contains(a, true) } } }.distinctBy { it.first.lowercase() }
        if (full.size == 1) return full[0]; if (full.size > 1) return null
        val first = people.mapNotNull { p -> val f = p.substringBefore(' '); at(s, f)?.takeIf { f.length > 2 && f != p && (f.lowercase() !in WORDY || s[it.first].isUpperCase() && it.first > 0) }?.let { p to it } }.distinctBy { it.first.lowercase() }
        return first.singleOrNull()
    }
    /** The one appointment (or reminder) this is about: the most of its words are in the sentence, and no other comes close. */
    fun thing(said: String, titles: Collection<String>): Pair<String, IntRange>? {
        val w = Regex("[\\p{L}\\p{N}]+").findAll(said.lowercase()).toList()
        val hits = titles.distinctBy { it.lowercase() }.mapNotNull { t -> val say = words(t).filter { it !in EMPTY && it.length > 2 }; val at = w.filter { x -> say.any { same(it, x.value) } }.groupBy { it.value }.map { it.value.last() }.sortedBy { it.range.first }; if (at.isEmpty()) null else Triple(t, at.map { it.value }.distinct().size, at.first().range.first..at.last().range.last) }
        val top = hits.maxOfOrNull { it.second } ?: return null; val best = hits.filter { it.second == top }.singleOrNull() ?: return null
        return (best.first to best.third).takeIf { it.second.last - it.second.first < 40 }
    }
    /** The same sentence the way she learned it at school: about Sam, or the dentist. Then it doesn't matter who or what it is about. */
    fun mask(said: String, a: Around): String {
        val p = person(said, a.people); val t = thing(said, a.events) ?: thing(said, a.notes)
        return listOfNotNull(p?.let { it.second to "Sam" }, t?.takeIf { x -> p == null || p.second.last < x.second.first || p.second.first > x.second.last }?.let { it.second to "dentist" }).sortedByDescending { it.first.first }.fold(said) { s, (r, by) -> s.replaceRange(r, by) }
    }
    internal fun dayIn(said: String): String? = Regex("(?i)\\b(?:today|tonight|tomorrow|$WEEK)\\b").findAll(said).map { it.value.lowercase() }.distinct().toList().let { if (it.size > 1) null else it.firstOrNull().orEmpty().let { d -> if (d == "tonight") "today" else d } }
}
