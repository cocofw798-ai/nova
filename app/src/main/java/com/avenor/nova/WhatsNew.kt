package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    private const val KEY = "whats_new_2_2"

    private val TEXT = """
        Nova 2.2 ✨ I have my own face on your home screen now, and:

        🌅 **My brief**: say "brief me" or "good morning" for the weather, your calendar, new messages, missed calls and to-dos. It's also my morning message now.
        🌙 **Better routines**: say "When I say goodnight, turn on do not disturb, set the brightness to 10% and set an alarm for 7:00". Saved right away, and it runs without any AI.
        🔒 If a timed routine comes up while your phone is locked, I do it once you unlock.
        🎓 **"Learn my phone"**: I look around your Samsung's settings (I change nothing) so I know where everything is. Takes about a minute.

        Try "learn my phone" first 💜
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
