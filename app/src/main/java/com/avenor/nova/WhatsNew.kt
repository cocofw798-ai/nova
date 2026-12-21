package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    private const val KEY = "whats_new_2_0"

    private val TEXT = """
        Nova 2 ✨ I got a new body and a control room:

        🫧 **This is me now**: a drop of glowing pixels. I swirl when I think, reach out when I work, bounce when I'm done and go blue when I'm stuck.
        🛰 **Mission control** on the home screen: my brains and how much free use each has left, my record, today's missions, your phone and a log of what I did.
        🎯 **Missions**: the jobs you give me most become one-tap buttons. Tap one and I go.
        📋 **Live plan**: while I work you see my plan, the step I'm on and which AI is thinking. Stop anytime.
        🧾 **Reports**: my answers after a mission show if it worked, how long it took and how many actions.
        🔁 Tap a mission in the log to have me do it again.

        Give me a mission 💜
    """.trimIndent()

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        Agent.say(TEXT)
    }
}
