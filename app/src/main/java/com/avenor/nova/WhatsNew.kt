package com.avenor.nova

import android.content.Context

/** After a big update, Nova tells you herself what she can do now (once). */
object WhatsNew {
    internal const val KEY = "whats_new_5_0"

    fun check(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (p.getBoolean(KEY, false)) return
        p.edit().putBoolean(KEY, true).apply()
        // No list to read: she comes over and says it.
        Visits.come(c, Visits.Visit("hello", Visits.Kind.News, com.avenor.nova.ui.Signs.of("star"), "I can be your whole home screen now! Black wall, little lights, me in the middle. Come look?", "Show me!", "Later",
            "I can be your phone's home screen now: it's in Settings, under Your home screen. Your old one stays one tap away. And I read through typos, so type as sloppy as you like.", onNo = { "It's in Settings whenever you want 💜" }) { x -> MainActivity.openSettings.intValue++; open(x); "It's the button under Your home screen!" })
    }

    private fun open(c: Context) { MainActivity.openTab.value = Tab.Overview; if (!MainActivity.inFront) runCatching { c.startActivity(android.content.Intent(c, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
