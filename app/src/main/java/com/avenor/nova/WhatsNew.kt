package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_3_3"

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        // No list to read: she comes over and says it.
        Visits.come(c, Visits.Visit("hello", Visits.Kind.News, com.avenor.nova.ui.Signs.of("bell"), "New trick! Tap the BACK of your phone twice, in any app, and I'll come running.", "I'll try it!", "Okay",
            "New tricks! Tap the **back** of your phone twice in any app and I'll come running. Then try \"open a window for YouTube\". And I can keep an eye out for you now: \"tell me when Sam texts back\".", onNo = { "It'll be there when you need me 💜" }) { "Not too hard though. I'm ticklish." })
    }
}
