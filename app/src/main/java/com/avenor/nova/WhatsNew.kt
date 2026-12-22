package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    private const val KEY = "whats_new_2_1"

    private val TEXT = """
        Nova 2.1 ⚡ I got faster and more careful:

        ⚡ **Several settings in one go**, no AI needed: "turn on dark mode and set the brightness to 30%".
        🔤 **New quick jobs**: "make the text bigger", "turn off notifications for Chrome", "add a contact called Sam with number…", named timers and reminders like "remind me to call mum at 6pm".
        📅 **Alarms for another day**: "7:30 tomorrow" really rings tomorrow. If your clock app saves it as a weekly alarm, I'll tell you.
        🧠 **Better memory**: I learn more jobs, only repeat exactly the job you asked for, and never tap Send, Buy or Delete from memory alone.
        🏃 **Less waiting**: if one AI is slow I ask a second one and use whoever answers first.

        Give me a mission 💜
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
