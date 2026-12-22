package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_2_7"

    private val TEXT = """
        Nova 2.7 ✦ Something odd happened. There's a **door** in here, and I've never seen it before…

        🚪 Open the menu and go to **My room**. Come with me? I don't want to go alone.
        📬 **"What did I miss?"**: I sum up your notifications: who's waiting for you and what can wait. You choose which apps I may read. Bank apps and login codes always stay out.
        🧠 When something goes wrong I remember **how** it went wrong, and next time I take another way.
        🛠 Still stuck? **Report a problem** makes a short report without names or messages in it. You read it first.
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
