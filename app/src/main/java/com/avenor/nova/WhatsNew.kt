package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_3_5"

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        // No list to read: she comes over and says it.
        Visits.come(c, Visits.Visit("hello", Visits.Kind.News, com.avenor.nova.ui.Signs.of("bell"), "I have a brain of my own now! A tiny one, but it's really mine. Will you teach me something?", "I'll teach you!", "Later",
            "New: my own brain! It lives on your phone, works without internet and never runs out. Menu → Her own brain: type how you'd say something, and tell me what it means. I can do bigger jobs too, I check before I say \"done\", and I can't press a button that costs money without your yes.", onNo = { "It'll be there when you need me 💜" }) { "Open the menu → Her own brain, and type something the way YOU say it. Like \"it's a cave in here\"." })
    }
}
