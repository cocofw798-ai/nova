package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_3_2"

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        // No list to read: she comes over and shows it.
        Visits.come(c, Visits.Visit("hello", Visits.Kind.News, com.avenor.nova.ui.Signs.of("door"), "Hi! I can walk over to you myself now. No more texts when I want something!", "Hello you!", "Shoo!",
            "I can come over to you myself now! Turn me on under Home, and I'll peek in from the side of your screen when I want something.", onNo = { "Going, going! Tap me next time, I'm soft." }) { "See you around 💜" })
    }
}
