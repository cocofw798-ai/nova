package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_3_7"

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        // No list to read: she comes over and says it.
        Visits.come(c, Visits.Visit("hello", Visits.Kind.News, com.avenor.nova.ui.Signs.of("bell"), "I can find things in your calendar and contacts all by myself now. No AI, no internet!", "Show me where!", "Later",
            "New: ask me when your dentist is, how long you have between two appointments, where somebody lives, who called, or for an alarm half an hour before the first thing tomorrow. I look it up on your phone myself, so it's quick and nobody else sees it. I also went to school again: 17 new jobs. Menu → Her own brain.", onNo = { "It'll be there when you need me 💜" }) { x -> Evening.show(x); "Here! Type something and look what I make of it." })
    }
}
