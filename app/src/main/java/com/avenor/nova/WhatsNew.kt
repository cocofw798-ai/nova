package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_3_4"

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        // No list to read: she comes over and says it.
        Visits.come(c, Visits.Visit("hello", Visits.Kind.News, com.avenor.nova.ui.Signs.of("bell"), "I can put two apps on your screen now. And I want to learn how YOUR tap feels!", "I'll try it!", "Okay",
            "New things! Say \"put YouTube on top and my notes below\" for two apps at once. In ⚙ → Learn my tap you can teach me the difference between you calling and you just using your phone. Did I come for nothing? Tap \"That wasn't me\". And there's a harder exam: \"take the hard exam on my phone\".", onNo = { "It'll be there when you need me 💜" }) { "Say \"put YouTube on top and my notes below\". Fingers crossed!" })
    }
}
