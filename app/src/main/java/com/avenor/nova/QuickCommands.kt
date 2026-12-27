package com.avenor.nova

import org.json.JSONObject

/**
 * Simple commands handled right on the phone, without asking Gemini.
 * Returns a reply if handled, or null to let the AI do it.
 */
object QuickCommands {

    private val fillers = Regex(
        "^(hey |hi |ok |okay )?(nova[,!]? )?(can you |can u |could you |would you |pls |please )?(please )?",
    )

    internal fun clean(input: String): String =
        input.lowercase().replace('’', '\'').trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
            .let { fillers.replace(it, "") }
            .removeSuffix(" please").removeSuffix(" pls").trim()

    private const val LABEL = "(?: (?:called|named|labell?ed|for|to) (.{1,40}))?"
    val OTHER_DAY = Regex("\\b(every|each|daily|weekdays?|weekends?|weekly|next|(mon|tues|wednes|thurs|fri|satur|sun)days?|day after|january|february|march|april|june|july|august|september|october|november|december|\\d+(st|nd|rd|th))\\b")
    private val AND = Regex("\\b(and|then|another)\\b|,")
    private val ALARM = Regex("^(?:set (?:an |a |the |my )?alarm|alarm|wake me(?: up)?)(?: (?:for|at))? (\\d{1,2})(?:[:.](\\d{2}))? ?(am|pm|a\\.m|p\\.m)?(?: (tomorrow|today|tonight))?(?: (?:in the )?(morning|evening|afternoon|night))?$LABEL$")
    private val TIMER = Regex("^(?:set |start )?(?:a |the |an )?(?:timer (?:for )?(\\d+) ?(s|sec|secs|seconds?|m|min|mins|minutes?|h|hrs?|hours?)|(\\d+) ?(s|sec|second|m|min|minute|h|hour)s? timer)$LABEL$")
    /** "wake me up at 7 every weekday": the repeat, wherever it stands. */
    private val REPEAT = Regex(" (?:(?:every|each) ?(day|morning|weekday|weekend|(?:mon|tues|wednes|thurs|fri|satur|sun)day)|(?:on |in the )?(weekdays|weekends)|(daily))\\b")

    /**
     * "set an alarm for 7:30 tomorrow morning", "set a timer for 5 minutes called pasta", "remind me to call mum at 6pm":
     * the skill and its arguments, done right away with no AI. Found on the test phone: a named timer took 44-70s
     * through the AI though the timer itself was set in the first second.
     */
    fun timeJob(t0: String, now: java.util.Calendar = java.util.Calendar.getInstance(), said: String = t0): Pair<String, JSONObject>? {
        // Reminders are hers: any day, and every day too. In the user's own capitals ("Aliza"), when they're at hand.
        Reminders.parse(t0, now)?.takeIf { !Smarts.multiStep(it.text) }?.let { r ->
            val at = said.indexOf(r.text, ignoreCase = true)
            return "set_reminder" to Reminders.args(if (at < 0) r else r.copy(text = said.substring(at, at + r.text.length).replaceFirstChar { it.uppercase() }))
        }
        val rep = if (Regex("^(wake me|set (an |a |the |my )?alarm|alarm)\\b").containsMatchIn(t0)) REPEAT.find(t0) else null
        val t = if (rep == null) t0 else t0.removeRange(rep.range)
        val repeat = rep?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { when (it) { "day", "morning", "daily" -> "daily"; "weekday" -> "weekdays"; "weekend" -> "weekends"; else -> it } }
        // Other days, repeats, or a second job in the same sentence: the AI reads those.
        if (OTHER_DAY.containsMatchIn(t) || Smarts.multiStep(t)) return null
        fun hour(h0: Int, ampm: String, part: String): Int? {
            var h = h0
            if (h > 12 && ampm.isNotEmpty()) return null
            if (ampm.isEmpty() && part in setOf("night", "tonight")) {
                if (h == 12) return 0
                if (h < 6) return null // "2 at night": could be either, so ask the AI
            }
            if (h == 12 && part == "morning") return 0
            val pm = ampm.startsWith("p") || (ampm.isEmpty() && part in setOf("evening", "afternoon", "night", "tonight") && h < 12)
            if (pm && h < 12) h += 12
            if (ampm.startsWith("a") && h == 12) h = 0
            return h.takeIf { it in 0..23 }
        }
        // The clock app rings at the next time it's 7:30. If that isn't the day the user said, it's not a quick job.
        fun rightDay(h: Int, min: Int, day: String) = day.isEmpty() || AlarmDays.next(h, min, now) == (if (day == "tomorrow") "tomorrow" else "today") ||
            (day == "tonight" && h < 6)
        ALARM.find(t)?.let { m ->
            val g = m.groupValues
            val h = hour(g[1].toInt(), g[3], g[5].ifEmpty { g[4] }) ?: return null
            val min = g[2].ifEmpty { "0" }.toInt().takeIf { it < 60 } ?: return null
            if (repeat != null && g[4].isNotEmpty() || (g[4] != "tomorrow" && !rightDay(h, min, g[4])) || AND.containsMatchIn(g[6])) return null
            return "set_alarm" to JSONObject().put("hour", h).put("minute", min).apply {
                if (repeat != null) put("repeat", repeat) else if (g[4] == "tomorrow") put("day", "tomorrow")
                if (g[6].isNotBlank()) put("label", g[6].trim()) }
        }
        TIMER.find(t)?.let { m ->
            val g = m.groupValues
            val n = g[1].ifEmpty { g[3] }.toIntOrNull() ?: return null
            val unit = g[2].ifEmpty { g[4] }
            val secs = when (unit.first()) { 'h' -> n * 3600; 'm' -> n * 60; else -> n }
            if (secs !in 1..86_400 || AND.containsMatchIn(g[5])) return null
            return "set_timer" to JSONObject().put("seconds", secs).apply { if (g[5].isNotBlank()) put("label", g[5].trim()) }
        }
        return null
    }

    fun tryHandle(svc: AgentService, input: String): String? {
        val t = clean(input)
        // "When I say goodnight, ..." / "Every weekday at 7:30, ...": saved as a routine right away.
        Routines.addFromWords(svc, input)?.let { return it }
        // "Tell me when Sam texts back", "when I get home, turn my sound on"
        Watch.byHand(svc, input)?.let { return it }
        if (Ears.ASK.matches(t)) { if (Ears.on.value) return "My better ears are on already 👂"; Ears.ask(svc); return "Here's the page. Put the switch next to Nova on, that one is yours to press." }

        if (Popup.asked(input) != null || Split.asked(input) != null) return null // "open YouTube in a window" isn't "open YouTube"

        // "Show my lists": they're her own, so no AI is needed to read them out.
        if (Regex("^(?:show|list|open|read)(?: me)? (?:all )?(?:of )?my lists$|^(?:what|which) lists do i have$").matches(t)) return Lists.show(svc, "")

        // Flashlight
        Regex("^(turn|switch|put) (on|off) (the |my )?(flash ?light|torch|flash)$").find(t)?.let {
            return skill(svc, "flashlight", JSONObject().put("on", it.groupValues[2] == "on"))
        }
        Regex("^(turn |switch )?(the |my )?(flash ?light|torch|flash) (on|off)$").find(t)?.let {
            return skill(svc, "flashlight", JSONObject().put("on", it.groupValues[4] == "on"))
        }

        itself(svc, t)?.let { return it }

        // Alarms, timers and reminders, with an optional name ("called pasta", "to call mum")
        timeJob(t, said = input)?.let { (name, args) -> return skill(svc, name, args) }
        Reminders.byHand(svc, t)?.let { return it }

        // Volume: "volume 50", "set volume to 30%", "mute"
        Regex("^(set |turn )?(the )?volume (to |at )?(\\d{1,3}) ?%?$").find(t)?.let {
            return skill(svc, "volume", JSONObject().put("percent", it.groupValues[4].toInt().coerceIn(0, 100)))
        }
        if (t == "mute" || t == "mute the volume") return skill(svc, "volume", JSONObject().put("percent", 0))

        // Sound mode
        Regex("^(put |set |turn )?(my |the )?(phone )?(on |to )?(silent|vibrate)( mode)?$").find(t)?.let {
            return skill(svc, "ringer_mode", JSONObject().put("mode", it.groupValues[5]))
        }

        tryExtras(svc, t)?.let { return it }

        // Navigation keys
        when (t) {
            "go home", "home", "home screen" -> return svc.press("home")
            "go back", "back" -> return svc.press("back")
            "recent apps", "recents" -> return svc.press("recents")
            "show notifications", "open notifications" -> return svc.press("notifications")
        }

        // Open an app: "open instagram", "launch the youtube app", "go to whatsapp"
        Regex("^(open( up)?|launch|start|go to|show me) (the |my )?(.+?)( app)?$").find(t)?.let {
            val name = it.groupValues[4]
            if (name.split(' ').size > 3) return null // sounds like a longer task: let the AI do it
            val r = svc.openApp(name)
            return if (r.startsWith("Opened")) r else null
        }

        return null
    }

    /** The phone itself: the time, the space that's left, a screenshot, the lock. */
    private fun itself(svc: AgentService, t: String): String? {
        fun soon(ms: Long, then: () -> Unit) = android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ runCatching(then) }, ms)
        told(t)?.let { return it }
        return when (t) {
            "open quick settings", "show quick settings", "quick settings" -> svc.press("quick_settings").also {
                // Now and then a busy phone says yes and nothing comes down: look, and press once more.
                soon(1300) { if (svc.rootInActiveWindow?.packageName != "com.android.systemui") svc.press("quick_settings") } }
            "take a screenshot", "screenshot" -> if (android.os.Build.VERSION.SDK_INT < 28) null else {
                // Without her own window in it.
                WorkOverlay.setHidden(true); soon(450) { svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }; soon(1500) { WorkOverlay.setHidden(false) }
                "Taking a screenshot 📸 You'll find it with your photos."
            }
            "lock my phone", "lock the phone", "lock my screen" -> if (android.os.Build.VERSION.SDK_INT < 28) null else {
                soon(900) { svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }; "Locking your phone 🌙"
            }
            else -> null
        }
    }
    /** What she can just tell you, without touching anything. */
    internal fun told(t: String, now: java.util.Date = java.util.Date()): String? = when {
        Regex("^what(?:'?s| is) the time$|^what time is it$|^what(?:'?s| is)? (?:the )?(?:date|day)(?: is it)?(?: today)?$").matches(t) -> {
            val l = java.util.Locale.getDefault(); "It's ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, l).format(now)}, ${java.text.SimpleDateFormat("EEEE d MMMM", java.util.Locale.ENGLISH).format(now)}."
        }
        t == "how much storage do i have left" || t == "how much storage is left" -> runCatching { Stats.storage() }.getOrNull()?.takeIf { it.totalGb > 0 }?.let { s ->
            val free = s.totalGb - s.usedGb; "You have ${if (free < 10) "%.1f".format(java.util.Locale.ENGLISH, free) else "${Math.round(free)}"} GB free of ${Math.round(s.totalGb)} GB." + if (free / s.totalGb < 0.08f) " That's getting tight." else "" }
        else -> null
    }

    private val LIST_NAMES = Regex("^(shopping|groceries|grocery|todo|to do|to-do|ideas|movies|books|packing|gifts|wishlist)$")

    /** Music, focus and lists: instant, no AI (works with any context, so it can be tested). */
    fun tryExtras(c: android.content.Context, t: String): String? {
        // What she noticed about when you ask what
        if (Habits.ASK.matches(t)) return Habits.describe(c)
        if (Habits.FORGET.matches(t)) return Habits.forgetAll(c)
        // About the phone itself
        if (Regex("^(when|what|which|how (old|recent)|is|do i have)\\b.*\\bsecurity (update|patch)\\b.*").matches(t) && !Regex("\\b(install|download|open|check for|new)\\b").containsMatchIn(t))
            return "Your phone's last security update is from ${Skills.patch()}."
        if (Regex("^(what|which) (android version|version of android|android)( (is|do i have|am i on|is this|does my phone have|is on).*| am i using.*)?$").matches(t)) return "Android ${android.os.Build.VERSION.RELEASE}."
        if (Regex("^(how (full|charged) is|what'?s|what is|how is|how'?s) my (phone'?s )?battery( level| percentage| at)?( right now| now)?$|^how much (battery|charge) (do i have|is|have i got)?( left)?$|^battery( level| percentage)?$").matches(t))
            return "Your battery is at ${Stats.battery(c).percent}%."
        // Music / video
        if (Regex("^pause( the)?( music| song| video| it| this)?$|^stop( the)? (music|song|video)$").matches(t)) return Media.act(c, "pause")
        if (Regex("^(play|resume|unpause)( the)?( music| song| video| it)?$").matches(t)) return Media.act(c, "play")
        if (Regex("^(next|skip)( the)?( song| track| video| this( song)?| it)?$").matches(t)) return Media.act(c, "next")
        if (Regex("^(previous|last|go back a|back a)( song| track)$|^previous$").matches(t)) return Media.act(c, "previous")
        if (Regex("^(what'?s|what is) (playing|this song)( right now| now)?$|^what song is (this|playing)$").matches(t)) return Media.act(c, "now_playing")

        // Focus: "focus for 30 minutes", "focus mode", "stop focus"
        Regex("^(start |turn on |begin )?(a )?focus( mode| session)?( for)? (\\d+) ?(m|min|mins|minutes?|h|hr|hrs|hours?)$").find(t)?.let {
            val n = it.groupValues[5].toInt()
            val mins = if (it.groupValues[6].startsWith("h")) n * 60 else n
            return Focus.start(c, mins, "", "").substringBefore(" Tell the user") + " You've got this 💪"
        }
        if (Regex("^(start |turn on )?(focus mode|focus)$").matches(t)) return Focus.start(c, 25, "", "").substringBefore(" Tell the user") + " You've got this 💪"
        if (Regex("^(stop|end|turn off|cancel) (the )?focus( mode| session)?$").matches(t)) return Focus.stop(c, early = true)

        // Lists: "add milk and eggs to my shopping list", "show my todo list"
        Regex("^(put|add) (.+) (to|on) (my |the )?(.+?)( list)?$").find(t)?.let {
            val list = it.groupValues[5].trim()
            val known = Lists.all(c).keys.any { k -> k == list }
            if (!known && !LIST_NAMES.matches(list)) return null
            val items = it.groupValues[2].replace(Regex(",? and "), ", ")
            return Lists.add(c, list, items)
        }
        // "Make a party list with rice, honey and apples". (With a second thought in it, her AI sorts that out.)
        Regex("^(?:start|make|create|begin)(?: me)? (?:a |my |the )?(?:new )?([\\p{L} ]{2,20}?) list (?:with|of|:) ?(.+)$").find(t)?.let {
            val rest = it.groupValues[2]
            if (Regex("[.;!?]|\\b(actually|instead|but|then|except|without|send|swap|remind)\\b").containsMatchIn(rest) || !Smarts.ownList(t)) return null
            return Lists.add(c, it.groupValues[1].trim(), rest.replace(Regex(",? and "), ", "))
        }
        Regex("^(show|read|what'?s on|whats on|what is on) (me )?(my |the )?(.+?) list$").find(t)?.let {
            return Lists.show(c, it.groupValues[4])
        }
        return null
    }

    private fun skill(svc: AgentService, name: String, args: JSONObject): String {
        val back = Undo.before(svc, name, args)
        return Skills.run(svc, name, args).also { if (Smarts.ONE_SHOT_OK.containsMatchIn(it)) Undo.remember(listOfNotNull(back), listOfNotNull(Undo.stays(name))) }
    }
}

/** Which day an alarm really rings: the clock app only takes a time, or weekly repeats. */
object AlarmDays {
    /** "today" or "tomorrow": when it's next [h]:[m]. */
    fun next(h: Int, m: Int, now: java.util.Calendar = java.util.Calendar.getInstance()): String {
        val nowMin = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
        return if (h * 60 + m > nowMin) "today" else "tomorrow"
    }

    private val NAMES = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    fun name(day: Int) = NAMES[day - 1]

    /** "tomorrow" or a weekday → Calendar day number, or null. */
    fun dayNumber(day: String, now: java.util.Calendar = java.util.Calendar.getInstance()): Int? {
        val today = now.get(java.util.Calendar.DAY_OF_WEEK)
        if (day == "tomorrow") return today % 7 + 1
        return NAMES.indexOfFirst { day.removePrefix("on ").removePrefix("next ").trim().startsWith(it.take(3).lowercase()) }.takeIf { it >= 0 }?.plus(1)
    }

    /** "weekdays", "monday,friday" → Calendar day numbers (empty = once). */
    fun repeat(text: String): List<Int> {
        val t = text.lowercase()
        if (t.isBlank()) return emptyList()
        if (Regex("daily|every ?day").containsMatchIn(t)) return (1..7).toList()
        val out = sortedSetOf<Int>()
        if ("weekday" in t) out.addAll(2..6)
        if ("weekend" in t) out.addAll(listOf(1, 7))
        listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat").forEachIndexed { i, d -> if (Regex("\\b$d").containsMatchIn(t)) out.add(i + 1) }
        return out.toList()
    }
}
