package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_2_4"

    private val TEXT = """
        Nova 2.4 ✦ I have a **vault** now, two little worlds that are linked:

        💗 **Your world**: your people, places and notes. Tell me "my girlfriend is called Aliza and her Instagram is aliza.x" and I'll never ask again.
        💎 **My world**: every app I use for you, and what I learned in it.
        💬 **"Text my girlfriend that I'll be late"**: I walk the links, open the right chat, check it's really them and send your words. Before the first message to a new name I show it to you once.
        📝 **"Note: …"** saves something, "what did I say about …" finds it, "who is Aliza?" tells you what I know.
        🔒 Lock a page and nothing on it goes to my AIs. Passwords, codes and card numbers I never keep.

        Tap **Vault** in the menu (or ✧) to look around 💜
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
