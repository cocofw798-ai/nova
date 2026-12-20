package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    private const val KEY = "whats_new_1_50"

    private val TEXT = """
        I got a big upgrade while you slept ✨ Here's what's new:

        👀 **Teach me by showing**: say "watch me order my usual coffee", do it once, then tap **Done** on the little pill on the right. Next time I do it myself.
        🔒 **Focus mode**: "I'm studying for an hour". I bounce you out of TikTok, Instagram and co, and quiet notifications.
        🪐 **Home screen widget**: long-press your home screen → Widgets → Nova. It shows my mood and level, tap it to talk.
        ⚡ **Quick tile**: swipe down twice → edit tiles → drag **Nova** in.
        ✨ **Suggested replies**: in the Inbox, tap ✨ next to a message and I'll draft a reply in your style.
        🖼 **Photos**: "what's in my last screenshot?" or "send my last photo to Mum" (allow it in ⚙ Settings → Photos).
        ⚡ **Instant commands**: "pause the music", "skip this song", "focus for 30 minutes", "add milk to my shopping list" now happen instantly, no AI needed.
        🌙 **Night summary**: around 9pm I tell you what I did for you today.
        📊 **My card** on the Overview: my level, XP and one-tap Focus / Teach / Lists.
        🧠 Smarter planning: easy things I just do, hard things I plan first, and Groq and Gemini cover for each other.

        Try one and tell me how I did 💜
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
