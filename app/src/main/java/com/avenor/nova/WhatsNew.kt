package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_2_5"

    private val TEXT = """
        Nova 2.5 ✦ My **vault** grows by itself now. It's two little worlds that are linked:

        💗 **Your world**: your people, places and notes. Tell me "my girlfriend is called Aliza and her Instagram is aliza.x" and I'll never ask again.
        💎 **My world**: my apps, and what's **inside** them. The first time I do something in an app, it becomes a new node: Instagram → Messages → Aliza. Next time I just walk there.
        💬 **"Text my girlfriend that I'll be late"**: I walk the nodes, check it's really them and send your words. Before the first message to a new name I show it to you once.
        🧭 **"Open my messages on Instagram"**: a place I've been before, no AI needed.
        📝 **"Note: …"** saves something, "what did I say about …" finds it.
        🔒 Lock a page and nothing on it goes to my AIs. Passwords, codes and card numbers I never keep.

        Tap **Vault** in the menu (or ✧), then tap an app to open it up 💜
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
