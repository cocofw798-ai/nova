package com.avenor.nova

/**
 * Small helpers that make Nova's thinking sharper. Kept free of Android so they can be tested.
 */
object Smarts {
    /** Tools that read the phone's own data: their answer is the proof. */
    val DATA_TOOLS = setOf("apps_by_size", "calendar_events", "recent_calls", "find_contact", "phone_info", "recent_notifications", "list_show", "focus_status", "list_routines", "list_reminders", "screen_time")

    /** The user asked a question (wants information back), not for something to be done. */
    fun isQuestion(task: String) = task.trim().endsWith("?") ||
        Regex("(?i)^\\s*(what|which|who|when|where|how (much|many|long|old)|is|are|do|does|did|have|has|can|tell me|show me|list)\\b").containsMatchIn(task)

    private val APP_ERROR = Regex("(?i)(something went wrong|server error|error \\[?\\d{3}|an error occurred|couldn[’']?t load|can[’']?t load|failed to load|no (internet )?connection|you[’']?re offline|try again later|connection problem|not available right now)")

    /** An error her eyes reported ("shows a server error [400]"), as a short quote, or null. */
    fun errorIn(look: String): String? = APP_ERROR.find(look)?.let { m ->
        look.substring((m.range.first - 40).coerceAtLeast(0), (m.range.last + 40).coerceAtMost(look.length)).trim()
    }

    /** An error message the app shows on screen ("Something went wrong", "server error [400]"), or null. */
    fun appError(screen: String): String? = screen.lineSequence().filter { it.startsWith("[") }
        .mapNotNull { l -> Regex("\"([^\"]{3,120})\"").find(l)?.groupValues?.get(1)?.takeIf { APP_ERROR.containsMatchIn(it) } }.firstOrNull()

    /** The user wants to hear something back, anywhere in the task ("open the clock and tell me what alarms are set"). */
    fun wantsAnswer(task: String) = isQuestion(task.trim().replace(Regex("(?i)^(can|could|would|will) you (please )?"), "")) ||
        Regex("(?i)\\b(tell me|let me know|what|which|who|whose|when|where|why|how|whether|if there|check|read|look at|look up|summari[sz]e|find out|see if|show me|compare|count|list)\\b").containsMatchIn(task)

    private val CHANGES = Regex("(?i)\\b(turn|switch|set|change|make|enable|disable|add|delete|remove|send|create|put|choose|select|pick|increase|decrease|raise|lower)\\b")
    /** Only wants to know something, nothing changed: then a fact read off the screen is proof enough. */
    fun onlyAsks(task: String) = wantsAnswer(task) && !CHANGES.containsMatchIn(task.replace(Regex("(?i)\\b(?:are|is|was|were|have|has|got|i'?ve)(?: \\w+)? set\\b"), "")) // "what alarms are set" changes nothing

    /** "Done." to a question tells you nothing. */
    fun noAnswer(task: String, said: String) = onlyAsks(task) && Regex("(?i)^\\W*(?:(?:all |it'?s |i'?m |task )?(?:done|ok|okay|finished|completed?|ready|sure))?\\W*$").matches(said)

    /**
     * What her checker calls missing, but isn't: a slider that stands on its closest step ("15%" asked, 14% is what the
     * phone allows), or a way of getting there ("selecting the Alarms tab") when all you wanted was an answer.
     */
    fun notMissing(missing: String, task: String, steps: List<String>): Boolean {
        val want = Regex("(\\d{1,3}) ?%").find(missing)?.groupValues?.get(1)?.toInt()
        val at = steps.mapNotNull { Regex("is now at (\\d+)%").find(it)?.groupValues?.get(1)?.toInt() }
        return want != null && at.any { kotlin.math.abs(it - want) <= 5 } || onlyAsks(task) && Regex("(?i)^\\W*(?:the )?(?:select|open|tapp|click|switch|navigat|scroll|view|go)(?:ing|ion|ped|ed)\\b").containsMatchIn(missing)
    }

    private val UNCHOSEN = Regex("^\\[\\d+] .*?(?:for \"([^\"]+)\"|\"([^\"]+)\"|\\(([^)]+)\\)).*\\{[^}]*\\bunchecked\\b")
    /**
     * An option the user asked for ("2 minutes") that's on this screen but not selected, or null.
     * Found on the test phone: she said "done" because the option was in the list, while nothing was chosen.
     */
    fun notChosen(task: String, screen: String): String? {
        // "…1 minute, otherwise 10 minutes": only one of them was meant to be picked. (Her checker once kept asking for the other.)
        if (wantsSwitch(task) == false || !CHANGES.containsMatchIn(task) || ifElse(task)) return null
        val t = " " + task.lowercase().replace(Regex("[^\\p{L}\\p{N}%]+"), " ").trim() + " "
        return screen.lines().firstNotNullOfOrNull { l ->
            UNCHOSEN.find(l)?.let { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } }
                ?.takeIf { it.any(Char::isDigit) && it.length >= 3 && t.contains(" " + it.lowercase().trim() + " ") }
        }
    }

    /** Buttons that send, spend, post or delete: never pressed from memory alone, so she still asks first. */
    val RISKY_TAP = Regex("(?i)\\b(send|sent|post|publish|share|tweet|buy|pay|order|checkout|purchase|subscribe|donate|transfer|book|delete|remove|erase|clear|uninstall|reset|format|confirm|accept|agree|allow|call|sign (in|out|up)|log ?(in|out)|block|report|unfollow|follow|submit)\\b")

    // ---------- Settings she can do by hand, one or several in one sentence ----------

    /** One job that needs no AI. */
    sealed class Hand {
        data class Switch(val names: List<String>, val on: Boolean) : Hand()
        data class Brightness(val percent: Int) : Hand()
        /** A switch somewhere in Settings (see [SettingsPages.row]). */
        data class Setting(val name: String, val on: Boolean) : Hand()
        data class Skill(val name: String, val args: org.json.JSONObject) : Hand()
        data class Contact(val name: String, val phone: String) : Hand()
        /** Somebody you know has another number. */
        data class NewNumber(val name: String, val phone: String) : Hand()
        /** Weather, calendar, messages (see [com.avenor.nova.Brief]). */
        object Brief : Hand()
        data class OpenApp(val name: String) : Hand()
        /** Works with the screen off or locked: nothing to open or tap. */
        val screenless: Boolean get() = this is Brief || (this is Skill && name in setOf("volume", "flashlight", "ringer_mode", "set_reminder"))
        /** The screen a good step brighter or darker than it is now. */
        data class Dim(val up: Boolean) : Hand()
        data class ScreenTimeout(val option: String) : Hand()
        data class TextSize(val bigger: Boolean) : Hand()
        data class AppNotifications(val app: String, val on: Boolean) : Hand()
        /** With your people, appointments, reminders or calls (see [Desk]). */
        data class Errand(val job: DeskWords.Job) : Hand()
    }
    private val SOUND_ON = Regex("^(?:(?:turn|put|switch|set) (?:the |my )?(?:phone'?s? |ringer |ring )?(?:sound|ringer|ringtone)s? (?:back )?(?:on|to normal)(?: again)?|(?:turn|put|switch) (?:back )?on (?:the |my )?(?:phone'?s? )?(?:sound|ringer|ringtone)s?(?: again)?|unmute (?:my |the )?(?:phone|ringer|sound)|(?:take|put|turn|set|switch) (?:the |my )?phone (?:off (?:silent|vibrate|mute)(?: mode)?|(?:back )?(?:to|on) (?:normal|sound|ring)(?: mode)?)|(?:the |my )?sound (?:back )?on(?: again)?)$")
    private val RINGER = Regex("^(?:(?:turn|put|switch|set) )?(?:on |the phone on |my phone on |to )?(silent|vibrate)(?: mode)?(?: on)?$")
    private val OPEN = Regex("^open (?:the |my )?([\\p{L}\\p{N} ]{2,25}?)(?: app)?$")
    private val TIMEOUT = Regex("^(?:find |set |change |put |make )?(?:the |my )?screen ?time ?out(?: setting)?(?: and (?:set|change|put) it)? (?:to )?(\\d{1,2}) ?(s|secs?|seconds?|m|mins?|minutes?)$")
    private val TEXT = Regex("^(?:make|turn|set) (?:the |my )?(?:text|font|letters)(?: size)? (bigger|larger|smaller)$|^(increase|decrease|enlarge|reduce) (?:the |my )?(?:text|font)(?: size)?$")
    private val NOTIF1 = Regex("^(?:turn|switch) (on|off) (?:the |all )?notifications (?:for|from|of) (?:the )?([\\p{L}\\p{N} ]{2,30}?)(?: app)?$")
    private val NOTIF2 = Regex("^(?:turn|switch) (on|off) (?:the |all )?([\\p{L}\\p{N}]{2,20}) notifications$")

    private val SWITCH_WORDS = "(?:the |my )?(dark (?:mode|theme)|airplane mode|aeroplane mode|flight mode|bluetooth|wi-?fi|flashlight|torch|do not disturb|dnd|location|gps|hotspot|auto[- ]?rotate(?: screen)?|auto(?:matic)?[- ](?:screen )?rotation|battery saver|power saving(?: mode)?|mobile data)"
    private val SW1 = Regex("^(?:turn|switch|put|set) (on|off) $SWITCH_WORDS$")
    private val SW2 = Regex("^(?:turn |switch |put |set )?$SWITCH_WORDS (?:to )?(on|off)$")
    private val SW3 = Regex("^(enable|disable) $SWITCH_WORDS$")
    private val SW4 = Regex("^$SWITCH_WORDS$")
    private val BRIGHT = Regex("^(?:(?:set|turn|put|lower|raise|reduce|increase|change|make) )?(?:the |my )?(?:screen )?brightness (?:up |down )?(?:to |at )?(?:(\\d{1,3}) ?(?:%|percent)?|(full|max|maximum|half))$")
    private const val IT = "(?:it'?s |it is |this is |that'?s |(?:the|my) (?:screen|phone|music|volume|sound|video|song|brightness) is )?"
    private val MUCH = "(?:way |much |far |a (?:bit|little) |so )?"
    private val TOO = Regex("^$IT${MUCH}too (bright|dark|dim|loud|quiet|soft)(?: (?:in )?here)?(?: now| for me)?$")
    private val MORE = Regex("^(?:(?:make|turn|set) (?:it|this|the (?:screen|music|volume|sound|phone|video)) )?(?:a (?:bit|little) |much )?(louder|quieter|softer|brighter|darker|dimmer)$")
    private val UPDOWN = Regex("^(?:turn |put )?(?:the |my )?(?:screen )?(volume|brightness|music|sound) (up|down)(?: a (?:bit|little))?$|^turn (up|down) (?:the |my )?(?:screen )?(volume|brightness|music|sound)(?: a (?:bit|little))?$|^(increase|raise|lower|decrease|reduce) (?:the |my )?(?:screen )?(volume|brightness|sound)(?: a (?:bit|little))?$")
    /** "Too bright", "make it louder", "turn the volume down": a step up or down from where it is now. */
    private fun nudge(p: String): Hand? {
        val w = TOO.find(p)?.let { it.groupValues[1] }
        if (w == "dark" && "here" in p) return null // the room, or the screen? her AI asks
        val more = MORE.find(p)?.groupValues?.get(1)
        val ud = UPDOWN.find(p)?.groupValues?.drop(1)?.filter { it.isNotEmpty() }
        val (light, up) = when {
            w != null -> (w in setOf("bright", "dark", "dim")) to (w in setOf("dark", "dim", "quiet", "soft"))
            more != null -> (more in setOf("brighter", "darker", "dimmer")) to (more in setOf("louder", "brighter"))
            ud != null -> ("brightness" in ud) to ud.any { it in setOf("up", "increase", "raise") }
            else -> return null
        }
        return if (light) Hand.Dim(up) else Hand.Skill("volume", org.json.JSONObject().put("by", if (up) 25 else -30))
    }
    private val VOLUME = Regex("^(?:(?:set|turn|put|lower|raise|change|play|make) )?(?:the |my )?(?:(?:media |music |sound )?volume|music|sound) (?:up |down )?(?:to |at )(\\d{1,3}) ?(?:%|percent)?$")
    private val CONTACT = Regex("(?i)^(?:please )?(?:add|create|save|make)(?: a| the)?(?: new)? contact (?:called |named |for )?([\\p{L}][\\p{L}'. -]{0,40}?),? (?:with|and)?(?: the| their| phone| mobile)*(?: ?number)?:? ?(\\+?[\\d][\\d ()-]{5,18})$")

    /** "Save Bram Ito in my contacts, number 06…", "new contact: Bram Ito, 06…". */
    private val CONTACT2 = Regex("(?i)^(?:please )?(?:(?:add|save|put|store)\\s+(?=.{2,60} (?:in|to|as) )|(?:a )?new contact:? )([\\p{L}][\\p{L}'. -]{0,40}?)(?: (?:in|to) (?:my |the )?(?:phone )?contacts?| as (?:a )?(?:new )?contact)?,? ?(?:with |and )?(?:(?:the|their|phone|mobile) )*(?:number(?: is)?)?:? ?(\\+?[\\d][\\d ()-]{5,18})$")

    /** "Casper has a new number, it's 06… now. Update the contact", "change Casper's number to 06…". */
    private val NUMBER1 = Regex("(?i)^(?:please )?([\\p{L}][\\p{L}'. -]{0,40}?) (?:has|got) a new (?:phone |mobile )?number[,:.]? ?(?:it'?s |it is |namely )?(?:now )?(\\+?[\\d][\\d ()-]{5,18}?)(?: now)?[,.;]? (?:and |so |can you |could you |please )*(?:update|change|save|put)\\b[^\\d]{0,40}$")
    private val NUMBER2 = Regex("(?i)^(?:please )?(?:change|update|set) (?:the )?(?:(?:phone |mobile )?number (?:of|for) ([\\p{L}][\\p{L}'. -]{0,40}?)|([\\p{L}][\\p{L}'. -]{0,40}?)(?:'s|\u2019s|') (?:phone |mobile )?number)(?: in my contacts?)? (?:to|into) (\\+?[\\d][\\d ()-]{5,18})$")
    private fun newNumber(t: String): Hand? = (NUMBER1.find(t) ?: NUMBER2.find(t))?.groupValues?.drop(1)?.filter { it.isNotEmpty() }?.takeIf { it.size == 2 }?.let { Hand.NewNumber(it[0].trim(), it[1].trim()) }

    /** "That one's old. Change it to 0657987892": the new number of whoever it was just about. */
    fun changeIt(task: String): String? = Regex("(?i)^(?:.{2,60}[.,;!] )?(?:please )?(?:change|update|set|make) (?:it|that|this|that one|the number|his number|her number|their number)(?: number)? (?:to|into) (\\+?[\\d][\\d ()-]{5,18})$").find(plain(task))?.groupValues?.get(1)?.trim()

    /** She says a number is saved or changed: that number, so the phone book can be asked. Null when it's about something else. */
    fun claimsNumber(task: String, said: String): String? {
        if (Regex("(?i)\\b(?:remind\\w*|list|text|message|send|sms|whatsapp|note|call|timer|alarm|calendar)\\b").containsMatchIn(task) || !Regex("(?i)\\b(?:contacts?|number|it to|save|change|update)\\b").containsMatchIn(task)) return null
        val nr = Regex("\\+?\\d[\\d ()-]{6,18}\\d").find(task)?.value ?: return null
        return nr.takeIf { Regex("(?i)\\b(?:updated|saved|added|changed|replaced|is now|now has|done)\\b").containsMatchIn(said) && !Regex("(?i)\\b(?:already|couldn.t|could not|wasn.t|not (?:saved|changed|updated)|unable|failed)\\b").containsMatchIn(said) }
    }

    private val LOOK_ONLY = setOf("calendar_events", "find_contact", "recent_calls", "recent_notifications", "phone_info", "list_show", "list_reminders", "list_routines", "list_watches", "screen_time", "apps_by_size", "note", "wait", "look_at_screen", "look_up", "ask_gemini", "focus_status")
    /** What she really did, without what only looked and what didn't work. */
    private fun acts(steps: List<String>) = steps.filter { s -> s.substringBefore('(') !in LOOK_ONLY && !Regex("→ (?:Not |Skipped|Couldn't|No |Nothing|Unknown)").containsMatchIn(s) }

    /** "Done.", with nothing done at all. (She once "moved" a reminder that way.) */
    fun emptyDone(task: String, said: String, steps: List<String>): Boolean = !isQuestion(task) && acts(steps).isEmpty() && steps.none { "already" in it.substringAfter("→ ") } &&
        !Regex("(?i)\\b(?:already|couldn.t|could not|can.t|cannot|isn.t|not|nothing|no)\\b|\\?").containsMatchIn(said) &&
        Regex("(?i)^[^\\p{L}]*(?:done|all set|all done|(?:(?:ok|okay|sure)[,.!]? )?(?:i(?:'|\u2019)?ve |i have |it(?:'|\u2019)?s )?(?:just |now )?(?:done|set|saved|updated|changed|moved|added|removed|deleted|turned (?:on|off|it)|made|created))\\b").containsMatchIn(said)

    /** Something she was asked to make and hasn't: a list, a reminder, an alarm. What to tell her, or null. */
    fun forgot(task: String, said: String, steps: List<String>): String? {
        val t = task.lowercase(); if (Regex("\\b(?:if|unless|whenever|once)\\b|(?<!\\b(?:check|see|look|find|look up|find out|calendar) )\\bwhen\\b").containsMatchIn(t) || Regex("(?i)\\b(?:couldn.t|could not|can.t|cannot|isn.t|no such|nothing|not (?:find|found|in|set|there)|don.t)\\b|\\?").containsMatchIn(said)) return null
        fun did(vararg n: String) = steps.any { s -> n.any { s.startsWith("$it(") } }
        return when {
            Regex("\\b(?:make|start|create|put|add|write)\\b.{0,80}\\b(?:list|lijst)\\b").containsMatchIn(t) && !Regex("\\bplaylist\\b").containsMatchIn(t) && !did("list_add", "list_remove", "list_done", "type_text") -> "the list the user asked for isn't made yet: call list_add with its name and everything that belongs on it"
            Regex("\\bremind me\\b|\\b(?:set|make|create) (?:me )?(?:a |an )?reminder").containsMatchIn(t) && !did("set_reminder", "place_reminder", "keep_watch", "create_routine", "add_calendar_event") -> "the reminder isn't set yet: call set_reminder"
            Regex("\\bset (?:me )?(?:an |the |my )?alarm\\b|\\bi need an alarm\\b").containsMatchIn(t) && !did("set_alarm", "click", "tap") -> "the alarm isn't set yet: call set_alarm"
            else -> null
        }
    }

    /** "Hmm, an hour later please", right after something was set: by how many minutes (earlier is below zero). */
    fun shift(task: String): Int? {
        val m = Regex("(?i)^(?:(?:hmm+|no|actually|wait|sorry|oh)[,.]? )*(?:(?:can you )?(?:make|move|set|put|do) (?:it|that|this|the reminder) )?(?:to )?(half an hour|an hour and a half|(\\d{1,3}|an?|one|two|three|four|five|ten|fifteen|twenty|thirty) ?(minutes?|mins?|hours?|days?)) (later|earlier|sooner)(?: instead)?$").find(plain(task)) ?: return null
        val n = m.groupValues[2].lowercase().let { it.toIntOrNull() ?: mapOf("a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30)[it] ?: 0 }
        val min = when { m.groupValues[1].lowercase() == "half an hour" -> 30; "half" in m.groupValues[1].lowercase() -> 90; m.groupValues[3].lowercase().startsWith("h") -> n * 60; m.groupValues[3].lowercase().startsWith("d") -> n * 1440; else -> n }
        return (if (m.groupValues[4].lowercase() == "later") min else -min).takeIf { it != 0 }
    }

    /** People she was to put on a list, in the calendar ([cal]) and not on it. (A quick AI once left out the last of three.) */
    fun missedPeople(task: String, cal: String, listed: String): List<String> {
        val t = task.lowercase(); if (cal.isEmpty() || !Regex("\\blist\\b").containsMatchIn(t) || !Regex("\\b(?:who(?:m| i.m)?|people|everyone|everybody|names)\\b").containsMatchIn(t)) return emptyList()
        return Regex("\\bwith ((?:\\p{Lu}[\\p{L}'-]+)(?: \\p{Lu}[\\p{L}'-]+)*)").findAll(cal).map { it.groupValues[1] }.distinct().filter { !listed.contains(it.substringBefore(' '), true) }.toList()
    }

    /** A button that starts signing in: never hers to press, unless you asked. */
    fun signsIn(label: String) = Regex("(?i)^\\W*(?:sign[ -]?in|log[ -]?in|sign[ -]?up|create (?:an )?account|inloggen|aanmelden)\\b.{0,30}$").containsMatchIn(label)

    /** What has to be set depends on what's in the calendar now, not on what was said about it earlier. */
    fun needsCalendar(task: String) = Regex("(?i)\\b(?:calendar|agenda|appointments?|meetings?)\\b|\\bbefore (?:my|tomorrow's|today's|the) (?!bed|sleep)").containsMatchIn(task.replace('\u2019', '\''))

    /** "I'm unable to change that directly, you can find it in Settings": but she can. */
    fun givesUpOnSetting(said: String): Boolean { val s = said.replace('\u2019', '\'')
        return !Regex("(?i)android (?:doesn't|won't)|is yours|sign in|password|no such|isn't (?:on|available)|doesn't have").containsMatchIn(s) &&
            Regex("(?i)\\b(?:unable to|not able to|can't|cannot)\\b.{0,80}\\b(?:settings?|directly|timeout|toggle|switch)\\b").containsMatchIn(s) && Regex("(?i)\\byou(?:'ll| will)? (?:can|could|need to|have to)\\b.{0,60}\\b(?:find|change|set|adjust|do|turn|open|go)\\b|\\byourself\\b").containsMatchIn(s) }

    /** She calls the user by a name that isn't theirs ("Done, Bram!", after saving Bram in the contacts): that name, and the sentence without it. */
    fun wrongName(text: String): Pair<String, String>? {
        val m = Regex("^((?:⚡ )?(?:Done|Hey|Hi|Hello|Okay|Ok|Sure|Got it|All set|All done|There you go|Of course|Yes|No)),? (\\p{Lu}\\p{Ll}{1,20})(?=[!.,])").find(text)?.let { it.groupValues[2] to text.replaceRange(it.range, it.groupValues[1]) }
            ?: Regex("(?<=[\\p{Ll}\\d*]), (\\p{Lu}\\p{Ll}{1,20})(?=!)").findAll(text).firstOrNull { x -> !text.take(x.range.first).split(' ').last().first().isUpperCase() }?.let { it.groupValues[1] to text.removeRange(it.range) }
            ?: Regex("^(\\p{Lu}\\p{Ll}{1,20}), (?=(?:I|you|your|it|the)\\b)").find(text)?.let { it.groupValues[1] to text.removeRange(it.range).replaceFirstChar { c -> c.uppercase() } }
        return m
    }

    /** "Scroll down", "next video", "swipe to the next one": true when it goes back up, null when it is something else. */
    fun scrolls(task: String): Boolean? {
        val m = SCROLL.find(QuickCommands.clean(task)) ?: return null
        val w = m.value.split(' ')
        // "Swipe up" is what the finger does: that shows what comes next. "Scroll up" goes back.
        return if ("previous" in w || "back" in w) true else if ("next" in w) false else if ("swipe" in w) "down" in w else "up" in w
    }
    private val SCROLL = Regex("^(?:(?:scroll|swipe)(?: (?:up|down))?(?: (?:a (?:bit|little)(?: more)?|more|once|one|once more|again))?|(?:(?:scroll|swipe|go|skip)(?: (?:up|down|back|on))? (?:to )?)?(?:the )?(?:next|previous) (?:video|reel|short|tiktok|post)|(?:scroll|swipe)(?: (?:up|down))? to the (?:next|previous) one)$")

    /**
     * The whole task as jobs she can do by hand, or null when any part needs thinking.
     * "Turn on dark mode and set the brightness to 30%" took 38s with her AIs, mostly waiting for them.
     */
    fun handJobs(task: String): List<Hand>? = handParts(task)?.map { it.second }

    private fun timeout(m: MatchResult): Hand {
        val n = m.groupValues[1].toInt()
        val unit = if (m.groupValues[2].startsWith("s")) "second" else "minute"
        return Hand.ScreenTimeout("$n $unit" + if (n == 1) "" else "s") // as the phone writes it: "2 minutes"
    }
    private val ONOFF = Regex("^(?:turn|switch|put|set) (on|off) (.+)$|^(?:turn|switch|put|set) (.+?) (on|off)$")
    private val ENABLE = Regex("^(enable|activate|disable|deactivate) (.+)$")
    private val SURE = Regex("^(?:please )?(?:make sure|see to it|ensure)(?: that)? (.+?) (?:is|are|gets?) (?:turned |switched )?(on|off)\\??$|^i(?: want| need|'d like| would like) (.+?) (?:turned |switched )?(on|off)$|" +
        "^(?:find|look for|look up|go to) (.+?)(?: (?:in|on) (?:the |my )?(?:phone )?settings)?,? and (?:turn|switch|put) (?:it|them|that) (on|off)$")
    /** "Make sure bold text is on", "I want bold text on", "find bold text in the settings and switch it on": all the same job. */
    internal fun plainSwitch(t: String): String = SURE.find(t)?.groupValues?.drop(1)?.filter { it.isNotEmpty() }?.takeIf { it.size == 2 && !Regex("\\b(and|then)\\b(?! click)|,").containsMatchIn(it[0]) }?.let { "turn ${it[1]} ${it[0]}" } ?: t

    /** The language of a message, when it's clear: she answers in the same one. (In her exam she answered English questions in Dutch.) */
    fun language(s: String): String? {
        val w = s.lowercase().split(Regex("[^\\p{L}']+"))
        val en = w.count { it in EN }; val nl = w.count { it in NL }
        return if (en >= 1 && en > nl) "English" else if (nl >= 1 && nl > en) "Dutch" else null
    }
    private val EN = "the what's what who which when where how why is are my me you your to and of on off for it i do does did can could turn set tell make find open show with from this that please".split(' ').toSet()
    private val NL = "de het een wat wie welke waar hoe waarom zijn mijn mij jij je jouw naar en van aan uit voor ik doe doet kan kun zet vertel maak zoek laat zien met dit dat niet wordt heb ook geen graag even".split(' ').toSet()

    /** Asks about earlier questions or whether something was really done. */
    fun asksBack(s: String) = BACK.containsMatchIn(s)
    private val BACK = Regex("(?i)\\b(i|we) (?:just |already )?(?:asked|told|said)\\b|\\bdid i (?:just )?(?:ask|say|tell)\\b|\\b(?:what|which).{0,30}\\byou (?:do|done|did|get done)\\b.{0,20}\\b(?:today|so far|for me)\\b|\\bdid you (?:really|actually)\\b")
    private val TINY = Regex("^(?:i can'?t (?:read|see)|i can (?:hardly|barely) (?:read|see)|(?:everything|the (?:text|letters|font)|it|this)(?:'s| is| are)).{0,60}\\b(?:tiny|too small|so small|way too small)\\b[^,]{0,25}$")

    /** Big settings she never changes on the way to something else without asking: what they're called, and the words in a task that make them part of it. */
    private val SIDES = listOf(
        Triple("Power saving", Regex("(?i)\\b(?:power|battery)[ _-]?(?:saving|saver)"), Regex("(?i)batter|power|saver|saving|charge|last longer")),
        Triple("Airplane mode", Regex("(?i)\\b(?:airplane|aeroplane|flight)(?:[ _-]?mode)?\\b"), Regex("(?i)plane|flight|fly|offline")),
        Triple("Do not disturb", Regex("(?i)\\bdo[ _-]not[ _-]disturb"), Regex("(?i)disturb|\\bdnd\\b|quiet|silen|sleep|\\bbed|focus|notif|peace|night|mute|meeting|work|movie|cinema|interrupt")),
        Triple("Location", Regex("(?i)^(?:use )?location\\b"), Regex("(?i)locat|\\bgps\\b|where|\\bmaps?\\b|navig|find|track|weather|near")),
        Triple("Wi-Fi", Regex("(?i)\\bwi[-\u2010\u2011 ]?fi\\b"), Regex("(?i)wi[-\u2010\u2011 ]?fi|internet|online|offline|network|connect|data")),
        Triple("Mobile data", Regex("(?i)\\bmobile[ _]data\\b"), Regex("(?i)data|internet|online|offline|network|connect")),
        Triple("Bluetooth", Regex("(?i)\\bbluetooth\\b"), Regex("(?i)bluetooth|headphone|earbud|buds|speaker|connect|pair|\\bcar\\b|watch")),
    )
    /**
     * The big setting behind the switch [label] when [task] never mentioned it, or null. A main switch is often just called "On": then the page ([above] it) says what it is.
     * (On a real phone, asked for dark mode off, she turned Power saving off because it was in the way.)
     */
    fun sideSwitch(label: String, above: String, task: String): String? {
        val l = label.trim()
        val name = if (Regex("(?i)^(?:on|off)\\b").containsMatchIn(l)) above else l
        return SIDES.firstOrNull { it.second.containsMatchIn(name) }?.takeIf { !it.third.containsMatchIn(task) }?.first
    }
    /** Learned steps that flip such a setting on the way: never to be repeated. */
    fun sideSteps(task: String, steps: List<String>): Boolean {
        var page = ""
        return steps.any { s ->
            if (s.startsWith("open settings page ")) page = s.substringAfter('"').substringBefore('"')
            s.startsWith("switch \"") && sideSwitch(s.substringAfter('"').substringBeforeLast('"'), page, task) != null
        }
    }

    /** A switch that turns something off when it's on: "Hide silent notifications" for "turn off silent notifications". */
    fun upsideDown(label: String, task: String): Boolean {
        // Samsung has no dark mode switch but two choices: dark mode off means "Light" on. (On a real S23 FE she was told 8 times that "Light" was already off.)
        if (Regex("(?i)^light(?: mode| theme)?(?:,.*)?$").matches(label.trim()) && Regex("(?i)\\bdark\\b").containsMatchIn(task)) return true
        if (Regex("(?i)^dark(?: mode| theme)?(?:,.*)?$").matches(label.trim()) && Regex("(?i)\\blight (?:mode|theme)\\b").containsMatchIn(task)) return true
        val w = Regex("(?i)^(?:always )?(hide|mute|block|disable|silence|pause|stop|don'?t|do not(?! disturb)|remove|skip|avoid|prevent)\\b").find(label.trim())?.groupValues?.get(1)?.lowercase() ?: return false
        return !Regex("(?i)\\b${Regex.escape(w)}").containsMatchIn(task)
    }
    /** A job for her own lists, unless another app is named. */
    fun ownList(task: String) = Regex("(?i)\\b(add|put|start|make|create|write|swap|note)\\b.*\\blists?\\b|\\blists?\\b.*\\b(add|put|swap)\\b").containsMatchIn(task) &&
        !Regex("(?i)\\b(keep|notes? app|samsung notes|calendar|google|whatsapp|playlist|spotify|youtube|wish ?list|watch ?list|contact list|block ?list|email|mail)\\b").containsMatchIn(task)

    /** The app itself says it found nothing: that's an answer, not a reason to search again. */
    fun nothingFound(screen: String): String? = NOTHING.find(screen)?.value
    private val NOTHING = Regex("(?i)\\b(no (?:search )?results(?: found)?(?: for [^\"\\n]{1,40})?|nothing found|found nothing(?: for [^\"\\n]{1,40})?|0 results|(?:couldn['’]?t|could not|can['’]?t) find any(?:thing)?(?: for [^\"\\n]{1,40})?|no matches(?: found)?|no messages found|didn't match any|geen resultaten(?: gevonden)?)\\b")

    /** The same, each with its own words, so what doesn't work by hand can go to her AIs without the rest. */
    fun handParts(task: String): List<Pair<String, Hand>>? {
        (CONTACT.find(task.trim().trimEnd('.', '!')) ?: CONTACT2.find(task.trim().trimEnd('.', '!')))?.let { return listOf(task to Hand.Contact(it.groupValues[1].trim(), it.groupValues[2].trim())) }
        newNumber(task.trim().trimEnd('.', '!', '?'))?.let { return listOf(task to it) }
        val t = task.lowercase().trim().trimEnd('.', '!').replace('‑', '-').replace(Regex("\\s+"), " ").replace("tap and click", "tap & click").replace(Regex("\\b(sounds?) and (vibrations?)\\b"), "$1 & $2")
            .let { if (Regex("^(?:nova,? )?(?:can|could|will|would) you ").containsMatchIn(it)) it.trimEnd('?', ' ') else it }
            .replace(Regex("^(hey |hi |ok )?(nova,? )?(can you |could you |please )?"), "").removeSuffix(" please")
            .replace(Regex("^(open|go to|go into|in) (the )?settings( app)?(,? (and |then |to )|, )"), "")
            .let(::plainSwitch)
        TIMEOUT.find(t)?.let { return listOf(task to timeout(it)) }
        // "I can't read anything on this phone, it's all so tiny": bigger text. (In her exam that took her 30 steps and a bridge.)
        if (TINY.matches(t.replace(",", "")) && !Regex("\\b(photo|picture|image|video|room|house|button|icon)s?\\b").containsMatchIn(t)) return listOf(task to Hand.TextSize(true))
        val parts = t.split(Regex("\\s*(?:,\\s*(?:and then |and |then )?|\\band then\\b|\\band also\\b|\\band\\b|\\bthen\\b)\\s*")).filter { it.isNotBlank() }
        if (parts.isEmpty() || parts.size > 5) return null
        val out = ArrayList<Pair<String, Hand>>()
        var last: Boolean? = null // "turn on dark mode and battery saver": the second one is "on" too
        for ((n, p) in parts.withIndex()) {
            val sw = SW1.find(p)?.let { it.groupValues[2] to (it.groupValues[1] == "on") }
                ?: SW2.find(p)?.let { it.groupValues[1] to (it.groupValues[2] == "on") }
                ?: SW3.find(p)?.let { it.groupValues[2] to (it.groupValues[1] == "enable") }
                ?: SW4.find(p)?.let { m -> last?.let { m.groupValues[1] to it } }
            if (sw != null) {
                val names = switchNames(sw.first.replace("wifi", "wi-fi").replace(Regex("auto[- ]?rotate|auto(?:matic)?[- ](?:screen )?rotation|screen rotation"), "auto rotate")) ?: return null
                val cutsOff = (names.contains("airplane") && sw.second) || (!sw.second && (names.contains("wifi") || names.contains("mobile data")))
                if (cutsOff && parts.size > 1) return null // going offline halfway a list: the AI plans that (and asks)
                last = sw.second
                out.add("turn ${if (sw.second) "on" else "off"} ${sw.first}" to if (names.contains("flashlight")) Hand.Skill("flashlight", org.json.JSONObject().put("on", sw.second)) else Hand.Switch(names, sw.second))
                continue
            }
            // "Turn on color inversion": a switch somewhere in Settings.
            val m = ONOFF.find(ENABLE.find(p)?.let { "turn ${if (it.groupValues[1] in setOf("enable", "activate")) "on" else "off"} ${it.groupValues[2]}" } ?: p)
            val what = m?.let { (it.groupValues[2] + it.groupValues[3]).removePrefix("the ").removePrefix("my ") }.orEmpty()
            if (m != null && SettingsPages.row(what) != null) {
                val on = (m.groupValues[1] + m.groupValues[4]) == "on"
                last = on
                out.add("turn ${if (on) "on" else "off"} $what" to Hand.Setting(what, on))
                continue
            }
            last = null
            val tm = TIMEOUT.find(p)
            if (tm != null) { out.add(p to timeout(tm)); continue }
            if (com.avenor.nova.Brief.ASK.matches(p)) { out.add(p to Hand.Brief); continue }
            if (SOUND_ON.matches(p)) { out.add(p to Hand.Skill("ringer_mode", org.json.JSONObject().put("mode", "normal"))); continue }
            val ringer = RINGER.find(p)
            if (ringer != null) { out.add(p to Hand.Skill("ringer_mode", org.json.JSONObject().put("mode", ringer.groupValues[1]))); continue }
            // Opening an app comes last, or the next job would close it again. On its own it's a quick command already.
            val open = if (n > 0 && n == parts.lastIndex) OPEN.find(p) else null
            if (open != null) { out.add(p to Hand.OpenApp(open.groupValues[1])); continue }
            BRIGHT.find(p)?.let { m ->
                val pct = m.groupValues[1].toIntOrNull() ?: if (m.groupValues[2] == "half") 50 else 100
                if (pct > 100) return null
                out.add(p to Hand.Brightness(pct))
            } ?: TEXT.find(p)?.let { m ->
                out.add(p to Hand.TextSize((m.groupValues[1] + m.groupValues[2]) in setOf("bigger", "larger", "increase", "enlarge")))
            } ?: (NOTIF1.find(p) ?: NOTIF2.find(p))?.let { m ->
                out.add(p to Hand.AppNotifications(m.groupValues[2].trim(), m.groupValues[1] == "on"))
            } ?: VOLUME.find(p)?.let { m ->
                val pct = m.groupValues[1].toInt()
                if (pct > 100) return null
                out.add(p to Hand.Skill("volume", org.json.JSONObject().put("percent", pct)))
            } ?: nudge(p)?.let { out.add(p to it) } ?: QuickCommands.timeJob(p, said = task)?.let { (n, a) -> out.add(p to Hand.Skill(n, a)) } ?: run {
                // Nothing she knows by name, but it sounds like a switch in Settings: search for it.
                if (m == null || !Finder.isOne(what)) return null
                val on = (m.groupValues[1] + m.groupValues[4]) == "on"
                last = on
                out.add("turn ${if (on) "on" else "off"} $what" to Hand.Setting(what, on))
            }
        }
        return out
    }

    /** Shortcuts that finish a one-job task by themselves: their answer goes straight to the user. */
    val ONE_SHOT = setOf("set_timer", "set_alarm", "list_add", "list_done", "list_remove", "volume", "flashlight", "ringer_mode",
        "create_routine", "delete_routine", "remember", "forget", "start_focus", "stop_focus", "copy_text", "place_reminder", "keep_watch", "stop_watch", "remember_place", "send_message", "set_reminder", "delete_reminder", "add_calendar_event")

    /** What those shortcuts say when it clearly worked. Anything else goes back to the AI. */
    val ONE_SHOT_OK = Regex("^(Alarm set|Timer started|Added |Those are already|Saved[! ]|Okay, I stopped|I'm not watching|It's at \\d+% already|Volume set|(?:Alarm|Ring|Notification) volume set|Sent to |Flashlight o|Sound mode:|Copied\\.|Reminder set|Deleted (the|\\d+) reminder|That reminder is already gone)")

    private val MULTI_STEP = Regex("(?i)(\\b(and|then|after that|also|plus|but)\\b|,)\\s+(?:\\w+\\s+){0,2}?(leave|keep|open|tell|send|text|call|play|turn|set|check|show|read|find|search|go|take|make|start|put|switch|lower|raise|change|reply|message|remind)\\b")

    /** "Actually, swap cheese for pasta": what was said first isn't what's wanted, so one shortcut isn't the end of it. */
    fun secondThought(task: String) = Regex("(?i)\\b(actually|instead|swap|scratch that|on second thought|no wait|wait,|never ?mind|i mean|or rather|make that)\\b").containsMatchIn(task)

    /** The task asks for more than one job ("set a timer and tell me the weather"). */
    fun multiStep(task: String) = MULTI_STEP.containsMatchIn(task)

    /** "Search", and nothing else: the button that starts it. */
    fun searchButton(label: String) = Regex("(?i)^\\W*(search|zoeken|suchen)( button)?\\W*$").matches(label)

    // ---------- People in the contacts ----------
    private val OWN = Regex("(?i)\\bmy\\b|\\b(?:phone|mobile|telephone)? ?(?:number|address|e-?mail|birthday)s? (?:of|for|from)\\b|['\u2019]s (?:phone |mobile |home |e-?mail )?(?:number|address|e-?mail|birthday)\\b|\\bin (?:the |my )?(?:contacts|calendar|agenda|notes|messages|photos)\\b")
    private const val WHO = "([\\p{L}][\\p{L}'.-]*(?: [\\p{L}][\\p{L}'.-]*){0,3}?)"
    private val NUMBER_OF = Regex("(?i)^(?:(?:look up|find|get|give me|tell me|show me|what is|what's|do you (?:know|have))(?: me)? )(?:the )?(?:(?:phone|mobile|telephone|cell) ?)?number (?:of|for) (?:my )?$WHO(?: (?:for me|please|up))*$")
    private val HIS_NUMBER = Regex("(?i)^(?:(?:look up|find|get|give me|tell me|show me|what is|what's|do you (?:know|have))(?: me)? )(?:my )?$WHO's (?:(?:phone|mobile|telephone|cell) ?)?number(?: (?:for me|please|up))*$")
    private fun plain(task: String) = task.trim().trimEnd('.', '!', '?', ' ').replace('\u2019', '\'').replace(Regex("\\s+"), " ").replace(Regex("(?i)^(?:hey |hi |ok |okay )?(?:nova[,!.]? )?(?:(?:can|could|would|will) you )?(?:please )?"), "").replace(Regex("(?i),? please$"), "")
    /** "Look up the number of Bram Moreau for me" → "Bram Moreau". Only a try: nobody called that in the contacts means her AI reads it. */
    fun numberOf(task: String): String? = plain(task).let { NUMBER_OF.find(it) ?: HIS_NUMBER.find(it) }?.groupValues?.get(1)?.trim()

    private val DROP = listOf(Regex("(?i)^(?:delete|remove|erase|throw out|get rid of) (?:the )?(?:contact )?$WHO (?:from|out of|in) (?:my |the )?(?:contacts?(?: list)?|phone ?book|address ?book)$"),
        Regex("(?i)^(?:delete|remove|erase|get rid of) (?:the |my )?contact $WHO$"), Regex("(?i)^(?:delete|remove|erase|get rid of) $WHO's contact$"))
    private val NOT_A_NAME = Regex("(?i)\\b(?:all|every|everyone|everybody|any|anyone|duplicates?|double|doubles|old|unused|empty|who|whose|without|with|and|or|the|this|that|these|those|him|her|them|it|contacts?|number|numbers|first|last|second|people|person|from|list|names?)\\b")
    /** "Delete Priya Novak from my contacts" → "Priya Novak": is there anybody called that? Looked up before anything is opened. */
    fun dropContact(task: String): String? = plain(task).let { t -> DROP.firstNotNullOfOrNull { it.find(t) } }?.groupValues?.get(1)?.trim()?.takeIf { !NOT_A_NAME.containsMatchIn(it) }

    /** "If my battery is under 50% do this, otherwise that": about right now, nothing to wait for. */
    fun ifElse(task: String) = Regex("(?i)\\b(?:if|when)\\b.{3,120}?\\b(?:otherwise|or else|if not)\\b").containsMatchIn(task)

    /** The task only reads the calendar: then the app itself has no part in it. */
    fun onlyReadsCalendar(task: String) = !Regex("(?i)\\b(?:open|show|delete|remove|move|change|edit|add|put|create|cancel|clear|make an? (?:event|appointment)|reschedule|rename|schedule|calendar app)\\b").containsMatchIn(task)

    // ---------- Plain web searches ----------
    private val WEB = Regex("(?i)^\\s*(?:please\\s+)?(?:(?:open|go to|use|in)\\s+(?:the\\s+)?(chrome|google chrome|samsung internet|firefox|(?:the\\s+)?browser|google)\\s*(?:,|and|then)?\\s*)?(?:google|search(?: the web| google| online)?(?: for)?|look up)\\s+(.{2,80}?)(?:\\s+(?:in|on|with)\\s+(chrome|google|the browser|samsung internet|firefox))?\\s*[.!]?\\s*$")

    /**
     * "Open Chrome and search for cute cats" → ("cute cats", "chrome"): done in one step, no AI.
     * Found on the test phone: tapping through Chrome's welcome screens took 72-84s.
     * Not for searches inside other apps ("search YouTube for…") or questions she should answer herself.
     */
    fun webSearch(task: String): Pair<String, String?>? {
        val m = WEB.find(task.trim()) ?: return null
        val q = m.groupValues[2].trim().removeSurrounding("\"").trim()
        if (q.isEmpty() || Regex("(?i)\\b(on|in) (youtube|spotify|tiktok|maps|instagram|play store|amazon|ebay|netflix)\\b|\\band\\b.*\\b(tell|send|open|tap|play)\\b").containsMatchIn(q)) return null
        // "Search for tiny houses here, open the first one": that's for the app in front, and there's more to do.
        if (Regex("(?i)\\bhere\\b|(?:,| and| then) (?:then |and )?(?:open|play|tap|click|skip|scroll|send|tell|show|watch|read|save|pick|compare)\\b").containsMatchIn(q)) return null
        val app = (m.groupValues[1].ifEmpty { m.groupValues[3] }).lowercase()
        // "Look up the number of Bram": that's in the contacts, not on Google. (In her exam she googled him.)
        if (app.isEmpty() && !Regex("(?i)^\\s*(?:please\\s+)?(?:google|search (?:the web|google|online))\\b").containsMatchIn(task) && OWN.containsMatchIn(q)) return null
        val browser = when {
            "chrome" in app -> "chrome"
            "samsung" in app -> "samsung"
            "firefox" in app -> "firefox"
            else -> null
        }
        return q to browser
    }

    // ---------- Sign-in walls ----------
    private val SIGN_IN = Regex("(?i)\\b(sign in|sign-in|log in|login|email or phone|use your google account|enter your password|forgot (email|password)|create account)\\b")

    /** A screen asking to sign in: sign-in words and a text field. */
    fun signInWall(screen: String) = SIGN_IN.containsMatchIn(screen) && screen.contains("input")

    /** The user asked her to sign in / log in (she still never types the password). */
    fun wantsSignIn(task: String) = Regex("(?i)\\b(sign|log)\\s*(in|into|on)\\b|\\blog-?in\\b").containsMatchIn(task)

    private val SIGN_IN_BLOCKER = Regex("(?i)(need(s)? (you )?to|have to|must|can[’']?t|cannot|won[’']?t|not able to|unable to|asking you to)[^.]{0,80}\\b(sign|log)(ged)?[ -]?in|\\b(sign|log)[ -]?in\\b[^.]{0,60}\\b(yourself|first)\\b|\\bplease (sign|log)[ -]?in\\b")

    /** Her answer honestly says the app needs the user to sign in, and the screen shows a sign-in wall: that's a real end. */
    fun honestSignInStop(answer: String, task: String, screen: String) =
        !wantsSignIn(task) && SIGN_IN_BLOCKER.containsMatchIn(answer) && (signInWall(screen) || SIGN_IN.containsMatchIn(screen))

    /** The app the user named isn't on the phone and her answer says so: a real end, no reason to push her into another app. (In her exam that cost her a minute.) */
    fun noSuchApp(answer: String, task: String, steps: List<String>): Boolean {
        val name = steps.firstNotNullOfOrNull { NO_APP.find(it)?.groupValues?.get(1)?.trim() }?.takeIf { it.length > 2 } ?: return false
        return task.contains(name, true) && answer.contains(name, true) && Regex("(?i)\\b(?:isn|not|don|doesn|no app|couldn|can).{0,60}\\b(?:installed|have|find|there|among|on your phone)\\b").containsMatchIn(answer.replace('\u2019', '\''))
    }
    private val NO_APP = Regex("No app called \"([^\"]+)\" is installed")

    /** An action without the bits that vary (key order, ids from different screens stay as they are). */
    fun actionKey(name: String, args: org.json.JSONObject): String =
        name + args.keys().asSequence().sorted().joinToString(",", "(", ")") { "$it=${args.opt(it).toString().lowercase().trim()}" }

    /** The same action 3 times in the last 8, even with other steps in between: she's going round in circles. */
    fun goingInCircles(recent: List<String>): Boolean =
        recent.takeLast(8).groupingBy { it }.eachCount().values.any { it >= 3 }

    /** Labels on screen that share a real word with what she looked for ("About phone" → "About emulated device"). */
    fun similar(want: String, labels: List<String>): List<String> {
        val words = want.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 && it !in SMALL }
        if (words.isEmpty()) return emptyList()
        return labels.map { it.trim() }.filter { it.isNotEmpty() && it.length < 60 }.distinct()
            .filter { l -> val lw = l.lowercase(); words.any { lw.contains(it) } }.take(5)
    }
    private val SMALL = setOf("the", "and", "for", "you", "your", "with", "button", "tap", "icon", "menu", "phone", "settings")


    /** "Keep going", "continue", "finish it": carry on with the last task instead of starting a new one. */
    val CONTINUE = Regex("(?i)^\\s*(please\\s+)?(keep going|continue|carry on|go on|finish it|finish the task|resume|try again|again|do it again|one more time)[.!]*\\s*(please)?[.!]*\\s*$")

    /**
     * Actions after which the element numbers she saw are no longer right (they re-read the screen or
     * move to another screen). A plain tap doesn't renumber, so "tap the field, then type" still works.
     */
    val RENUMBERS = setOf("go_to", "scroll", "find_and_click", "open_app", "press", "swipe", "search_in_app", "open_link", "change_setting")

    /** Actions that point at an element by its number on the last screen read. */
    fun usesId(name: String, args: org.json.JSONObject) =
        (name == "click" || name == "long_click") || (name in setOf("type_text", "scroll") && args.has("id"))

    private val INTENT = Regex("(?i)^\\s*\\**plan\\**:|\\b(i'?ll|i will|let me|let'?s|i'?m going to|i am going to|going to|next,? i|now i'?ll|first,? i)\\b")

    /**
     * Text that announces an action instead of doing it ("Plan: open WhatsApp → …", "Let me open Settings").
     * A question for the user isn't that: she's waiting for an answer.
     */
    fun soundsUnfinished(text: String) = text.isNotBlank() && !text.trimEnd().endsWith("?") && (INTENT.containsMatchIn(text) || writesACall(text))

    /** A whole job in one message needs nothing from before. (A lamp from an earlier job once ended up in the plan of the next.) */
    fun standsAlone(task: String) = task.trim().split(Regex("\\s+")).size >= 8 && !Regex("(?i)\\b(him|her|them|they|same|again|before|earlier|we|those|these|this|instead|also|too|other|else)\\b").containsMatchIn(task)

    /** The id of a call she wrote as text: its result goes back as plain text too, or the service refuses it. */
    const val WRITTEN = "written"
    fun told(results: List<Pair<Call, String>>, screen: String) = "I did that for you (next time really call the tool):\n" + results.joinToString("\n") { it.first.name + " → " + it.second } + "\n\nScreen now:\n" + screen
    /** "Step 2: open_app({"name":"Zuma"})": she means it, so it's done. Only plain moves; the last one she wrote. */
    fun writtenCall(text: String): Call? {
        val m = Regex("\\b(open_app|open_settings|find_and_click|click|type_text|scroll|press|list_add|note|set_reminder|calc)\\s*\\(\\s*(\\{[^{}]*\\}|\"[^\"]{1,80}\")\\s*\\)").findAll(text).lastOrNull() ?: return null
        val a = m.groupValues[2]; val one = mapOf("open_app" to "name", "find_and_click" to "text", "note" to "text", "calc" to "sum", "press" to "key", "open_settings" to "page", "scroll" to "direction")
        val j = if (a[0] == '{') runCatching { org.json.JSONObject(a) }.getOrNull() ?: return null else org.json.JSONObject().put(one[m.groupValues[1]] ?: return null, a.trim('"'))
        return Call(WRITTEN, m.groupValues[1], j)
    }

    /** She wrote a tool call as text ("Step 1: open_app("Settings")") instead of making it. */
    fun writesACall(text: String) = WRITTEN_CALL.containsMatchIn(text) || BARE_STEP.matches(text.trim())
    /** A reply that is only her next step ("open Settings app", "tap About phone"): found on the test phone. */
    private val BARE_STEP = Regex("(?i)^(step \\d+:?\\s*)?(open|launch|tap|click|go to|scroll|find|type|press|search|swipe|select)\\b[^.!?\\n]{0,50}$")
    private val WRITTEN_CALL = Regex("\\b(open_app|open_settings|find_and_click|click|long_click|type_text|scroll|tap|swipe|press|search_in_app|open_link|look_at_screen|finish)\\s*\\(")

    /** On or off, when the task clearly asks for one of them (null when it's unclear or both). */
    fun wantsSwitch(task: String): Boolean? {
        val on = Regex("(?i)\\b(turn|switch|put|set) (it |that |this )?on\\b|\\benable\\b|\\bturn .{1,30} on\\b").containsMatchIn(task)
        val off = Regex("(?i)\\b(turn|switch|put|set) (it |that |this )?off\\b|\\bdisable\\b|\\bturn .{1,30} off\\b").containsMatchIn(task)
        return if (on == off) null else on
    }

    /**
     * The names a quick-settings tile for the switch in a task may have ("turn off airplane mode" → airplane, flight).
     * Null when the task isn't a plain switch.
     */
    fun switchNames(task: String): List<String>? {
        val t = task.lowercase()
        for ((keys, names) in SWITCHES) if (keys.any { t.contains(it) }) return names
        return null
    }
    private val SWITCHES = listOf(
        listOf("airplane", "aeroplane", "flight") to listOf("airplane", "flight", "aeroplane"),
        // Not "internet": on Android 14 that tile mixes Wi-Fi and mobile data (found on the test phone).
        listOf("wifi", "wi-fi", "wi‑fi") to listOf("wi-fi", "wi‑fi", "wifi"),
        listOf("bluetooth") to listOf("bluetooth"),
        listOf("flashlight", "torch") to listOf("flashlight", "torch"),
        listOf("mobile data", "data") to listOf("mobile data", "internet"),
        listOf("do not disturb", "dnd") to listOf("do not disturb"),
        listOf("location", "gps") to listOf("location"),
        listOf("hotspot") to listOf("hotspot"),
        listOf("dark mode", "dark theme") to listOf("dark theme", "dark mode"),
        listOf("auto rotate", "rotation", "rotate") to listOf("rotate", "rotation"),
        listOf("battery saver", "power saving") to listOf("battery saver", "power saving"),
    )

    /**
     * Her answer quotes facts that are visibly on screen ("2.7 GB", "Android 14", "47°F"): it's proven, no check needed.
     * Needs a number-ish fact from the answer to appear on screen, word for word.
     */
    fun quotesScreen(answer: String, screen: String): Boolean {
        if (screen.isBlank()) return false
        // Only the words shown on screen (in quotes or brackets), never ids or positions like [14] @540,1724.
        val shown = Regex("\"([^\"]*)\"|\\(([^)]*)\\)").findAll(screen).joinToString(" | ") { it.groupValues[1] + it.groupValues[2] }
            .lowercase().replace(Regex("\\s+"), " ")
        val facts = Regex("[\\p{L}%°]*\\d[\\d.,:/]*\\s?(?:gb|mb|tb|%|°[cf]?|am|pm|min|minutes|hours|h)?", RegexOption.IGNORE_CASE)
            .findAll(answer.lowercase()).map { it.value.trim().trimEnd('.', ',') }.filter { it.length >= 2 && it.any(Char::isDigit) }.toList()
        return facts.isNotEmpty() && facts.any { shown.contains(it) }
    }

    /** She lists things by name ("Alarm, Timer and Stopwatch") and every one of them is on the screen. */
    fun namesShown(answer: String, screen: String, task: String): Boolean {
        val shown = Regex("\"([^\"]*)\"|\\(([^)]*)\\)").findAll(screen).joinToString(" | ") { it.groupValues[1] + it.groupValues[2] }.lowercase()
        val asked = task.lowercase()
        // Names: words with a capital that don't start a sentence and weren't in the question.
        val names = Regex("(?<!\\A)(?<![.!?]\\s)(?<!\\p{L})\\p{Lu}\\p{L}{2,}").findAll(answer).map { it.value.lowercase() }.filter { it !in asked }.distinct().toList()
        return names.size >= 2 && names.all { Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(shown) }
    }

    private val JUST_OPEN = Regex("(?i)^(?:hey )?(?:nova,? )?(?:please )?(?:open|go to|show me) (?:the |my )?(.+?)(?: (?:page|tab|screen))? (?:on|in) (?:the |my )?([^,]+?)(?: app)?[.! ]*$")

    /** One step, as she remembers it: with the name of the button, not only its number (numbers mean nothing on the next screen). */
    /**
     * Time to ask you instead of trying on and on: about a minute without getting anywhere, and a new plan didn't help.
     * [stuck]: how often she noticed it. [still]: ms since she last saw a new screen. [total]: ms on this task.
     */
    fun askForHelp(on: Boolean, stuck: Int, still: Long, total: Long, actions: Int) =
        on && actions >= 3 && (stuck >= 2 && still >= 35_000 && total >= 60_000 || stuck >= 4 && total >= 90_000)

    fun step(tool: String, args: Any, result: String) = "$tool($args) → ${result.take(150)}"

    /**
     * "Open Timer on Clock", and her last step was tapping "Timer": that's all there was to it. Found on the test
     * phone: her checker made up a next job ("set the duration") and she kept tapping for a minute.
     */
    fun justOpened(task: String, steps: List<String>): Boolean {
        val m = JUST_OPEN.find(task.trim())?.takeIf { !Regex("(?i)\\b(and|then)\\b").containsMatchIn(task) } ?: return false
        val last = steps.lastOrNull { !it.startsWith("read") } ?: return false
        return last.contains("\"${m.groupValues[1].trim()}\"", true) && Regex("^(click|find_and_click|go_to)\\(").containsMatchIn(last) && !Regex("(?i)not found|couldn'?t|no element").containsMatchIn(last)
    }

    /** A step written out as text ("click({"id": 3})") is never something to tell the user. */
    private val CALL_LINE = Regex("(?im)^\\W*(?:step\\s*\\d{1,2}\\W*)?[a-z]+(?:_[a-z]+)*\\s*\\(\\s*(?:\\{.*\\}|\"[^\"]*\")?\\s*\\)\\W*$")

    /** Her "Step 3:" bookkeeping isn't for the user. */
    /** Notes between her and her AIs that one of them copied into its answer. (In her exam: "Your human just helped you: they tapped…") */
    private val NOTES = Regex("(?is)(?:^|\\n)\\s*(?:Your human just helped you:|Check \\(your eyes|Your plan:).*$")
    private val STEP_DONE = Regex("(?i)^\\s*step \\d{1,2} (?:is )?(?:done|complete[d]?)[.!:]\\s*(?=\\S)")
    fun forUser(text: String) = text.replace(NOTES, "").replace(STEP_DONE, "").replace(CALL_LINE, "").replace(Regex("(?im)^\\s*\\**\\s*step\\s*\\d{1,2}\\**\\s*[:.\\-–]\\s*\\**\\s*"), "").trim()
        .removePrefix("⚡").trim() // ⚡ means "no AI needed": her AI copying it from the chat would be a fib

    /** A message's text; JSON null (sent when it only made tool calls) is no text, not the word "null". */
    fun content(msg: org.json.JSONObject): String = if (msg.isNull("content")) "" else msg.optString("content", "")

    private val SCREEN_TASK = Regex("(?i)\\b(open|launch|go (on|to|in|into)|tap|click|scroll|swipe|search (on|in)|use (the|my) apps?|in the app)\\b|\\bapps?\\b.*\\b(check|look)|\\b(check|look)\\b.*\\b(apps?|instagram|tiktok|snapchat|whatsapp|facebook|messenger|discord|reddit|telegram|x)\\b")

    /** The user wants it done in the apps themselves, not answered from notifications or memory. */
    fun needsScreen(task: String) = SCREEN_TASK.containsMatchIn(task)

    /** "Why did you do that?", "what went wrong?": questions about her last task. */
    val WHY = Regex("(?i)\\b(why did you|why didn'?t you|why do you keep|what did you do|what went wrong|how did you do( it| that)?|explain what you did)\\b")

    private val APP = Regex("^Current app: (.+?)(?: \\(.*\\))?$", RegexOption.MULTILINE)

    /** One screen line without its id and position, so the same thing matches across screens. */
    private fun key(line: String) = line.replace(Regex("^\\[\\d+]\\s*"), "").replace(Regex("\\s*@\\d+,\\d+$"), "")
        .replace(Regex(",?focused"), "").trim()

    private fun items(screen: String) = screen.lines().filter { it.startsWith("[") }.map(::key).filter { it.isNotEmpty() }

    /**
     * What changed between two screen reads, in one line, so she notices the effect of her action
     * (or that it did nothing) instead of guessing.
     */
    fun diff(before: String, after: String): String {
        if (before.isBlank()) return ""
        val a1 = APP.find(before)?.groupValues?.get(1)
        val a2 = APP.find(after)?.groupValues?.get(1)
        if (a1 != null && a2 != null && a1 != a2) return "Change: you're now in $a2 (was $a1)."
        val old = items(before).toSet()
        val new = items(after)
        if (new.toSet() == old) return "Change: nothing on screen changed."
        val added = new.filter { it !in old }
        val gone = old.count { it !in new.toSet() }
        val texts = added.mapNotNull { Regex("\"([^\"]{2,60})\"").find(it)?.groupValues?.get(1) }.distinct().take(4)
        return "Change: ${added.size} new, $gone gone" +
            if (texts.isEmpty()) "." else ". New: " + texts.joinToString(", ") { "\"$it\"" } + "."
    }
}

/**
 * Picks which tools to send the AI for a task. Sending all ~58 every step made each request
 * ~8–10K tokens: slow, quickly over the free limits, and confusing for the fast model.
 * The tap/scroll/type tools are always there; the extras only when the task is about them.
 */
object ToolPick {
    val CORE = setOf(
        "open_app", "click", "find_and_click", "long_click", "type_text", "scroll", "tap", "swipe", "press", "wait",
        "look_at_screen", "look_up", "confirm", "finish", "note", "calc", "ask_gemini", "remember", "search_in_app", "open_link", "web_search", "media", "set_slider",
    )
    private val GROUPS: List<Pair<Regex, Set<String>>> = listOf(
        Regex("(?i)\\b(call|ring|phone|text|sms|message|messages|whatsapp|email|e-mail|mail|reply|contact|contacts|number|mum|mom|dad|tell|dm|ask|write|send|let|girlfriend|boyfriend|wife|husband|partner|friend|sister|brother|boss)\\b") to
            setOf("send_message", "call_number", "draft_sms", "whatsapp_message", "email", "reply_to_message", "recent_notifications", "find_contact", "new_contact", "recent_calls", "call_now"),
        Regex("(?i)\\b(alarm|timer|wake|remind|reminder|calendar|event|meeting|appointment|schedule|day|today|tomorrow|week)\\b") to
            setOf("set_reminder", "list_reminders", "delete_reminder", "set_alarm", "set_timer", "add_calendar_event", "calendar_events", "create_routine", "place_reminder"),
        Regex("(?i)\\b(screen ?time|how long|how much time|most used|use most|used most|usage)\\b") to setOf("screen_time"),
        Regex("(?i)\\b(update|updated|security|model|samsung)\\b") to setOf("phone_info", "open_settings"),
        Regex("(?i)\\b(routine|routines|every|whenever|when i say|goodnight|good night|good morning)\\b") to
            setOf("create_routine", "list_routines", "delete_routine"),
        Regex("(?i)\\b(windows?|pop-?up|floating|split|side by side|next to|beside|both|below|above|at once|at the same time)\\b") to setOf("open_window", "split_screen"),
        Regex("(?i)\\b(when|whenever|once|as soon as|the moment|next time|keep (?:an )?eye|look out|watch(?:ing)?|let me know|if)\\b") to setOf("keep_watch", "list_watches", "stop_watch"),
        Regex("(?i)\\b(flash|flashlight|torch|light|volume|loud|louder|quiet|quieter|mute|silent|vibrate|ringer|setting|settings|wifi|wi-fi|bluetooth|battery|brightness|data|storage|phone|android|version|notifications?|timeout|font|text|dark|language|keyboard|location|hotspot|airplane|flight|disturb|privacy|security|default)\\b") to
            setOf("flashlight", "volume", "ringer_mode", "open_settings", "phone_info"),
        Finder.ABOUT to setOf("change_setting", "open_settings"),
        Regex("(?i)\\b(setting|settings|turn (?:on|off)|switch (?:on|off)|enable|disable)\\b") to setOf("change_setting", "open_settings"),
        Regex("(?i)\\b(navigate|directions|drive|route|map|maps|how far|get to|way to|home|work|leave|arrive|place|here)\\b") to
            setOf("navigate", "remember_place", "place_reminder", "list_place_reminders", "delete_place_reminder"),
        Regex("(?i)\\b(list|lists|shopping|todo|to-do|to do|groceries|buy)\\b") to
            setOf("list_add", "list_show", "list_done", "list_remove"),
        Regex("(?i)\\b(camera|photo|photos|picture|pic|screenshot|image|what is this|what's this|sign|translate|read this|scan)\\b") to
            setOf("use_camera", "look_at_photo", "share_photo"),
        Regex("(?i)\\b(focus|study|studying|concentrate|distract|distracting|block)\\b") to
            setOf("start_focus", "stop_focus", "focus_status"),
        Regex("(?i)\\b(notification|notifications|unread|who texted|who messaged|missed)\\b") to
            setOf("recent_notifications", "reply_to_message", "recent_calls"),
        Regex("(?i)\\b(copy|clipboard|share|paste)\\b") to setOf("copy_text", "share_text", "share_photo"),
        Regex("(?i)\\b(delete|uninstall|remove|unused|space|storage|free up|apps installed|installed apps|big|biggest|largest|room)\\b") to setOf("apps_by_size", "open_settings"),
        Regex("(?i)\\b(forget|remember|know about me|memory)\\b") to setOf("remember", "forget"),
    )

    /** Tool names to send for this task (plus the recent chat, so "yes, send it" still has its tools). */
    fun names(task: String): Set<String> {
        val s = HashSet(CORE)
        if (Looked.FOLLOWS.containsMatchIn(task)) return s + GROUPS.flatMap { it.second }
        GROUPS.forEach { (re, tools) -> if (re.containsMatchIn(task)) s += tools }
        return s
    }
}

/** Finds the app the user meant, forgiving spaces, "the … app" and small typos ("tik tok", "instagarm"). */
object AppMatch {
    fun norm(s: String) = s.lowercase().replace(Regex("^(the|my)\\s+"), "").replace(Regex("\\s+app$"), "")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")

    private fun distance(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val t = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
            }
        }
        return d[b.length]
    }

    /** Index of the best match in [labels], or -1. */
    fun find(query: String, labels: List<String>): Int {
        val q = norm(query)
        if (q.isEmpty()) return -1
        val n = labels.map(::norm)
        n.indexOf(q).let { if (it >= 0) return it }
        n.withIndex().filter { it.value.startsWith(q) }.minByOrNull { it.value.length }?.let { return it.index }
        if (q.length >= 4) n.withIndex().filter { it.value.contains(q) }.minByOrNull { it.value.length }?.let { return it.index }
        if (q.length >= 5) n.withIndex().map { it.index to distance(q, it.value) }.filter { it.second <= 2 }.minByOrNull { it.second }?.let { return it.first }
        return -1
    }

    /** A few close names, for "did you mean…". */
    fun suggest(query: String, labels: List<String>): List<String> {
        val q = norm(query)
        return labels.map { it to distance(q, norm(it).take(q.length + 2)) }.sortedBy { it.second }.take(3).map { it.first }
    }
}
