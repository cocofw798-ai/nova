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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val first = intent.getStringExtra("first"); val next = intent.getStringExtra("next"); val h = Handler(Looper.getMainLooper())
        if (savedInstanceState != null || next == null) { finish(); return }
        fun go(pkg: String, flags: Int) = runCatching { startActivity(packageManager.getLaunchIntentForPackage(pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flags)) }.onFailure { ActivityLog.log("warn", "Next to it: ${it.message?.take(120)}") }
        if (first != null) go(first, 0)
        h.postDelayed({ go(next, Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT); h.postDelayed({ finish() }, 1500) }, if (first != null) 1200 else 0)
    }
    @Suppress("DEPRECATION") override fun onPause() { super.onPause(); overridePendingTransition(0, 0) }

    companion object {
        /** [first] (when given) opens again, on top; [next] comes next to it. */
        fun ask(c: Context, first: String?, next: String) = runCatching { c.startActivity(Intent(c, BesideActivity::class.java).putExtra("first", first).putExtra("next", next).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)) }
            .onFailure { ActivityLog.log("warn", "Next to it: ${it.message?.take(120)}") }
    }
}
