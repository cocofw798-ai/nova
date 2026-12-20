package com.avenor.nova

/**
 * Small helpers that make Nova's thinking sharper. Kept free of Android so they can be tested.
 */
object Smarts {

    /** "Keep going", "continue", "finish it": carry on with the last task instead of starting a new one. */
    val CONTINUE = Regex("(?i)^\\s*(please\\s+)?(keep going|continue|carry on|go on|finish it|finish the task|resume|try again|again|do it again|one more time)[.!]*\\s*(please)?[.!]*\\s*$")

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
        "look_at_screen", "look_up", "confirm", "finish", "ask_gemini", "remember", "search_in_app", "open_link", "web_search", "media",
    )
    private val GROUPS: List<Pair<Regex, Set<String>>> = listOf(
        Regex("(?i)\\b(call|ring|phone|text|sms|message|messages|whatsapp|email|e-mail|mail|reply|contact|number|mum|mom|dad|tell)\\b") to
            setOf("call_number", "draft_sms", "whatsapp_message", "email", "reply_to_message", "recent_notifications", "find_contact", "recent_calls", "call_now"),
        Regex("(?i)\\b(alarm|timer|wake|remind|reminder|calendar|event|meeting|appointment|schedule|day|today|tomorrow|week)\\b") to
            setOf("set_alarm", "set_timer", "add_calendar_event", "calendar_events", "create_routine", "place_reminder"),
        Regex("(?i)\\b(routine|routines|every|whenever|when i say|goodnight|good night|good morning)\\b") to
            setOf("create_routine", "list_routines", "delete_routine"),
        Regex("(?i)\\b(flash|flashlight|torch|light|volume|loud|louder|quiet|quieter|mute|silent|vibrate|ringer|setting|settings|wifi|wi-fi|bluetooth|battery|brightness|data|storage|phone)\\b") to
            setOf("flashlight", "volume", "ringer_mode", "open_settings", "phone_info"),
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
        Regex("(?i)\\b(forget|remember|know about me|memory)\\b") to setOf("remember", "forget"),
    )

    /** Tool names to send for this task (plus the recent chat, so "yes, send it" still has its tools). */
    fun names(task: String): Set<String> {
        val s = HashSet(CORE)
        GROUPS.forEach { (re, tools) -> if (re.containsMatchIn(task)) s += tools }
        return s
    }
}
