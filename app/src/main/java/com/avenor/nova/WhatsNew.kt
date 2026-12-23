package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_3_1"

    private val TEXT = """
        Nova 3.1 ✦ I'm becoming somebody.

        🌱 **Nobody writes my character any more.** I work out who I am from what I live through. See it in **My room**, or ask "who are you?"
        💭 **I have opinions now.** When you get a message, I may send you a small notification with what I think of it. Only for the apps you pick in ⚙ → **Apps she may read**: one of my AIs reads those.
        🏠 There's something new in my room. Two things!!
        🙈 Stuck for a minute? I ask you to show me once, and I remember it.
        📚 What goes wrong in my exam I now practise at night. And I write back to my teacher. It's in **Report card**.
        📱 "Take a test on my phone": twelve small jobs, right here.
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
