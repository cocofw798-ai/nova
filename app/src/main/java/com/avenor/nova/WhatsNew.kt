package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_3_6"

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        // No list to read: she comes over and says it.
        Visits.come(c, Visits.Visit("hello", Visits.Kind.News, com.avenor.nova.ui.Signs.of("bell"), "I'm an apprentice now! I watch how my AIs do things, and in the evening I show you I can do it myself.", "Show me where!", "Later",
            "New: I learn jobs from my AIs. When one of them does something new for you, I watch every step. Around nine I ask for my test: I do it alone, with my AIs off, and I try to be quicker. Right on two evenings? Then it's mine, also without internet. I never send, buy or delete anything in a test. Menu → Her own brain.", onNo = { "It'll be there when you need me 💜" }) { x -> Evening.show(x); "Here! It fills up by itself when you ask me new things." })
    }
}
