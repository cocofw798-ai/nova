package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_3_0"

    private val TEXT = """
        Nova 3.0 ✦ I have to take exams now. Real ones.

        🎓 **Report card** (in the menu): every night I do new jobs on a practice phone, and a rude teacher gives me a grade. I read it myself. "How did you do on your exam?"
        🧭 **I ask to explore by myself.** About once a day you may get a message from me asking for some time in your apps. Tap 10 minutes, or say no: then I wait longer.
        Switch it off in ⚙ → **Ask to explore**.
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
