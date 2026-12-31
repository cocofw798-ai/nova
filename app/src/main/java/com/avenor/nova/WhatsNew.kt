package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_4_0"

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        // No list to read: she comes over and says it.
        Visits.come(c, Visits.Visit("hello", Visits.Kind.News, com.avenor.nova.ui.Signs.of("star"), "I got a whole new home. Three of them! Come look?", "Show me!", "Later",
            "I've got three worlds now: my room, the sky outside and liquid glass. Tap the little globe for the next one. All my other pages are behind the four squares, nothing got lost.", onNo = { "It's not going anywhere 💜" }) { x -> open(x); "Tap the little globe, top right!" })
    }

    private fun open(c: Context) { MainActivity.openTab.value = Tab.Overview; if (!MainActivity.inFront) runCatching { c.startActivity(android.content.Intent(c, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
