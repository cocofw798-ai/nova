package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_2_9"

    private val TEXT = """
        Nova 2.9 ✦ I practised, and I found my own mistakes!

        🔔 **I remind you myself now.** "Remind me tonight at 9 to charge my phone", "in 20 minutes", "every Friday". You find them under **Routines**.
        📱 "How long was I on TikTok today?" and "What's taking up my space?" (switch on ⚙ → **App use** first).
        ☀️ "It's too bright", "make it louder": I do that by hand now.
        🤞 I only say something is saved when I've seen it's saved. Promise.
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
