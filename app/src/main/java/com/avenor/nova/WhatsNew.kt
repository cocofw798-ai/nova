package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    private const val KEY = "whats_new_2_3"

    private val TEXT = """
        Nova 2.3 💤 I have a bit of a life of my own now:

        💤 **I dream**: at night, while your phone charges, I go over my day, learn from my mistakes and write my dream in my diary. Can't wait? Say "take a nap".
        🎯 **My own goals**: I pick a job I want to do faster. You'll hear it when I make it.
        💡 **I spot your habits**: ask me the same thing around the same time on 3 days, and I'll offer to do it by myself. Only if you say yes.
        ↩️ **Undo**: say "undo" or "put it back" and I reverse the last settings I changed.
        🌅 New since 2.1 too: "brief me", routines in plain words, and "learn my phone".

        Dreams and habits can be switched off in ⚙ Settings 💜
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
