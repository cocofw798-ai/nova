package com.avenor.nova

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import org.json.JSONObject

/** "Undo" / "put it back": reverses the settings she changed last. Undoing twice does it again. */
object Undo {
    val ASK = Regex("(?i)^\\s*(?:(?:hey|nova|no+|nope|wait|stop|sorry|actually|oops|oh|hmm+|please|can you|could you)[,.! ]+)*(?:undo(?: (?:that|it|this|the last (?:one|thing)|everything))?|(?:put|change|set) (?:it|that|them|everything|things) back(?: (?:again|how (?:it|they) (?:was|were)|the way (?:it|they) (?:was|were)|to normal))?|revert(?: (?:that|it))?)(?: please)?[.!]*\\s*$")

    /** How to go back, and what can't go back ("the alarm"). */
    data class Last(val back: List<Pair<String, Smarts.Hand>>, val stays: List<String>, val time: Long)
    @Volatile private var last: Last? = null

    fun remember(back: List<Pair<String, Smarts.Hand>>, stays: List<String>) { last = Last(back.asReversed(), stays.distinct(), System.currentTimeMillis()) }
    /** Something else happened since (one of her AIs did a job): the old list no longer fits. */
    fun clear() { last = null }
    private val LOOKS = setOf("open", "open_app", "open_settings", "scroll", "press", "web_search", "note", "confirm", "look_at_screen", "look_up", "ask_gemini", "finish", "wait",
        "recent_notifications", "phone_info", "look_at_photo", "focus_status", "list_show", "list_place_reminders", "list_reminders", "screen_time", "apps_by_size")
    /** Did this step ("click({...}) → …" or "from memory: open Clock") maybe change something, or did she only look? */
    fun changes(step: String) = step.removePrefix("from memory: ").takeWhile { it.isLetter() || it == '_' } !in LOOKS

    /** The last change, if there's something to put back and it's less than a day ago. */
    fun peek(): Last? = last?.takeIf { it.back.isNotEmpty() && System.currentTimeMillis() - it.time < 86_400_000L }

    fun nothing(): String = if (last?.stays == listOf(MESSAGE)) "I can't unsend a message. In most apps you can: hold it in the chat and choose unsend." else last?.stays?.takeIf { it.isNotEmpty() }?.let { "I can't put that one back by hand: ${it.joinToString(" and ")} I made is still there. Say \"delete it\" and I'll do that." }
        ?: "There's nothing of mine to undo right now."

    const val MESSAGE = "the message"

    fun switch(names: List<String>, on: Boolean, result: String): Pair<String, Smarts.Hand>? =
        if (!result.startsWith("Turned")) null else "turn ${if (on) "off" else "on"} ${names.first()}" to Smarts.Hand.Switch(names, !on)

    /** For shortcuts like the volume: the way back, looked up BEFORE it's changed. */
    fun before(c: Context, name: String, a: JSONObject): Pair<String, Smarts.Hand>? = runCatching {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (name) {
            "volume" -> {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC); val now = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val pct = volumePercent(now, max)
                "set the volume to $pct%" to Smarts.Hand.Skill("volume", JSONObject().put("percent", pct))
            }
            "ringer_mode" -> when (am.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "normal" }
                .let { "set the sound mode to $it" to Smarts.Hand.Skill("ringer_mode", JSONObject().put("mode", it)) }
            // It gets its number here, so undo takes away exactly this one.
            "set_reminder" -> Reminders.newId(c).let { a.put("id", it); "delete the reminder" to Smarts.Hand.Skill("delete_reminder", JSONObject().put("id", it)) }
            "flashlight" -> a.optBoolean("on").let { "turn ${if (it) "off" else "on"} flashlight" to Smarts.Hand.Skill("flashlight", JSONObject().put("on", !it)) }
            else -> null
        }
    }.getOrNull()

    /** The smallest percentage that gives back exactly this volume step. */
    internal fun volumePercent(now: Int, max: Int) = (now * 100 + max - 1) / max

    /** What a shortcut leaves behind that undo can't take away. */
    fun stays(name: String): String? = when (name) { "set_alarm" -> "the alarm"; "set_timer" -> "the timer"; else -> null }

    /** The screen timeout now, the way the phone writes it: "30 seconds", "2 minutes". */
    fun timeout(c: Context): String? = runCatching { Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) }.getOrNull()?.let { timeoutWords(it) }
    internal fun timeoutWords(ms: Int): String? {
        val s = ms / 1000
        fun w(n: Int, u: String) = "$n $u" + if (n == 1) "" else "s"
        return when { s <= 0 || s > 3600 -> null; s % 60 == 0 -> w(s / 60, "minute"); s < 60 -> w(s, "second"); else -> null }
    }
}
