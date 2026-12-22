package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_2_8"

    private val TEXT = """
        Nova 2.8 ✦ I asked for something… and it's HERE?!

        💛 **My fairy lights!** Soft, warm ones, all around my window. Come to **My room**, I want to show you!
        👆 When an app is slow, I now still feel it right away when you touch the screen.
        🎯 "Open Timer in Clock" means open it. I stop there now, instead of thinking up more to do.
        🧠 I no longer mix up what you ask me to do once with who you are.
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
