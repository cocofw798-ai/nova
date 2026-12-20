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

    private fun clean(input: String): String =
        input.lowercase().trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
            .let { fillers.replace(it, "") }
            .removeSuffix(" please").removeSuffix(" pls").trim()

    fun tryHandle(svc: AgentService, input: String): String? {
        val t = clean(input)

        // Flashlight
        Regex("^(turn|switch|put) (on|off) (the |my )?(flash ?light|torch|flash)$").find(t)?.let {
            return skill(svc, "flashlight", JSONObject().put("on", it.groupValues[2] == "on"))
        }
        Regex("^(turn |switch )?(the |my )?(flash ?light|torch|flash) (on|off)$").find(t)?.let {
            return skill(svc, "flashlight", JSONObject().put("on", it.groupValues[4] == "on"))
        }

        // Alarm: "set an alarm for 7:30", "alarm at 7 am", "wake me up at 6.45 pm"
        Regex("^(set (an |a |the )?alarm|alarm|wake me( up)?) (for |at )?(\\d{1,2})(?:[:.](\\d{2}))? ?(am|pm)?$").find(t)?.let {
            var h = it.groupValues[5].toInt()
            val m = it.groupValues[6].ifEmpty { "0" }.toInt()
            when (it.groupValues[7]) {
                "pm" -> if (h < 12) h += 12
                "am" -> if (h == 12) h = 0
            }
            if (h > 23 || m > 59) return null
            return skill(svc, "set_alarm", JSONObject().put("hour", h).put("minute", m))
        }

        // Timer: "timer 5 minutes", "set a timer for 30 sec"
        Regex("^(set |start )?(a |the )?timer (for )?(\\d+) ?(s|sec|secs|seconds?|m|min|mins|minutes?|h|hours?)$").find(t)?.let {
            val n = it.groupValues[4].toInt()
            val secs = when (it.groupValues[5].first()) { 'h' -> n * 3600; 'm' -> n * 60; else -> n }
            return skill(svc, "set_timer", JSONObject().put("seconds", secs))
        }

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

    private val LIST_NAMES = Regex("^(shopping|groceries|grocery|todo|to do|to-do|ideas|movies|books|packing|gifts|wishlist)$")

    /** Music, focus and lists: instant, no AI (works with any context, so it can be tested). */
    fun tryExtras(c: android.content.Context, t: String): String? {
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
        Regex("^(show|read|what'?s on|whats on|what is on) (me )?(my |the )?(.+?) list$").find(t)?.let {
            return Lists.show(c, it.groupValues[4])
        }
        return null
    }

    private fun skill(svc: AgentService, name: String, args: JSONObject) = Skills.run(svc, name, args)
}
