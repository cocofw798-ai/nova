package com.avenor.nova

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * Nothing to see: it opens the first app, then asks Android to put the second one next to it, and goes. Android ignores "next to it"
 * when a service asks (then the second app simply takes the whole screen), so this small see-through screen does the asking.
 */
class BesideActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private var next: String? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        next = intent.getStringExtra("next"); val first = intent.getStringExtra("first")
        if (savedInstanceState != null || next == null) { finish(); return }
        if (first == null) second() else { go(first, 0); h.postDelayed(::second, 5000) }
    }
    /** The first app covers this screen: it's really there. A moment to stand still, then the other one. */
    override fun onStop() { super.onStop(); if (next != null) { h.removeCallbacksAndMessages(null); h.postDelayed(::second, settle) } }
    override fun onDestroy() { h.removeCallbacksAndMessages(null); super.onDestroy() }
    private fun second() { val n = next ?: return; next = null; asked = System.currentTimeMillis(); go(n, Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT); h.postDelayed({ finish() }, stay) }
    private fun go(pkg: String, flags: Int) { runCatching { startActivity(packageManager.getLaunchIntentForPackage(pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flags)) }.onFailure { ActivityLog.log("warn", "Next to it: ${it.message?.take(120)}") } }
    @Suppress("DEPRECATION") override fun onPause() { super.onPause(); overridePendingTransition(0, 0) }

    companion object {
        /** How long the first app stands still before the second one is asked for, and how long this screen stays after that. */
        @Volatile internal var settle = 400L; @Volatile internal var stay = 1500L
        /** When Android was asked for the second app; 0 while the first one is still opening. */
        @Volatile internal var asked = 0L; private set
        /** [first] (when given) opens again, on top; [next] comes next to it. */
        fun ask(c: Context, first: String?, next: String) = runCatching { asked = 0L;  c.startActivity(Intent(c, BesideActivity::class.java).putExtra("first", first).putExtra("next", next).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)) }
            .onFailure { ActivityLog.log("warn", "Next to it: ${it.message?.take(120)}") }
    }
}
