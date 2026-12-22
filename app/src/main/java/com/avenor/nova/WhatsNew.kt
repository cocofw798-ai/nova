package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_2_6"

    private val TEXT = """
        Nova 2.6 ✦ I can **explore** and I'm going to **grow up**.

        🧭 **"Explore for 10 minutes"**: put your phone down and lend it to me. I look around in your apps so I know the way next time. I only look: no typing, no chats, no likes, nothing bought or sent. Bank, payment, password and health apps I leave alone. Touch the screen and I stop.
        🔌 When you plug in, I'll ask if I may. ("Never explore Snapchat" works too.)
        🌱 **Growing up**: with a high enough level, enough places and enough skills I reach a new stage, and then **I** choose what I look like. It takes a lot of work. Ask me "how do you grow?" or tap me in the Vault.
        💎 My vault grows by itself: Instagram → Messages → Aliza. Next time I just walk there.
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
