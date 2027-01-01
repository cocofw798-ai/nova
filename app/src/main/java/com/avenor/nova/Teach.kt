package com.avenor.nova

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

/**
 * Teach by showing: "watch me order my usual coffee". The user does it once while Nova watches
 * (app opens, taps, scrolls, typing); she saves it as a learned skill and does it herself next time.
 * Password fields are never recorded.
 */
object Teach {
    val active = mutableStateOf(false)
    var task = ""
        private set
    val steps = mutableStateListOf<String>()
    /** The skill just learned, so "try it" runs it. */
    @Volatile var lastTaught: String? = null
    val TRY = Regex("(?i)^(ok(ay)?,? )?(try it|try it now|test it|show me|do it|do it now|go|yes,? try it)[.!]?$")

    private var lastPkg: String? = null
    private var typed: String? = null
    private var oldTypes = 0
    private var ignore = setOf<String>()
    private var launchable = mapOf<String, String>()

    val TRIGGER = Regex("(?i)^\\s*(?:hey nova,?\\s*)?(?:watch me|let me show you|i'?ll show you|i will show you|learn (?:this|how)|i'?ll teach you|let me teach you)(?:\\s+how)?(?:\\s+to)?\\s*(.*?)[.!]?\\s*$")

    fun taskFrom(said: String): String? = TRIGGER.matchEntire(said.trim())?.groupValues?.get(1)?.trim()

    fun start(svc: AgentService, name: String) {
        val home = runCatching {
            svc.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        val imes = runCatching {
            (svc.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList.map { it.packageName }
        }.getOrDefault(emptyList())
        begin(name, svc.launchableApps(), (imes + listOfNotNull(home, svc.packageName, "com.android.systemui", "android")).toSet())
        runCatching {
            val info = svc.serviceInfo
            oldTypes = info.eventTypes
            info.eventTypes = oldTypes or AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_LONG_CLICKED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
            svc.serviceInfo = info
        }
        active.value = true
        ActivityLog.log("task", "Watching you: $name")
        svc.showOverlay("watching you: $name")
        // Start from the home screen, like she will.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) }, 1200)
    }

    /** Resets the recording (also used by tests). */
    internal fun begin(name: String, apps: Map<String, String>, skip: Set<String>) {
        task = name
        steps.clear()
        typed = null
        lastPkg = null
        launchable = apps
        ignore = skip
        lastScrollY = -1; lastFromIndex = -1
        active.value = true
    }

    /** What she saw so far, with any half-typed text (tests). */
    internal fun snapshot(): List<String> { flushTyping(); return steps.toList() }

    private fun add(step: String) {
        if (steps.size >= 25) return
        if (steps.lastOrNull() == step && step.startsWith("scroll")) return
        steps.add(step)
        AgentService.instance?.showOverlay("watching you · ${steps.size} step${if (steps.size == 1) "" else "s"} · $step")
    }

    private fun flushTyping() {
        typed?.takeIf { it.isNotBlank() }?.let { add("type \"${it.take(200)}\"") }
        typed = null
    }

    /** Back on her own home screen: opening the same app again is a new step there too. */
    fun left() { lastPkg = null }

    fun onEvent(svc: AgentService?, e: AccessibilityEvent) {
        if (!active.value) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg in ignore) {
            // Back on the home screen: opening the same app again counts as a new step.
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != "com.avenor.nova" && pkg != "com.android.systemui") lastPkg = null
            return
        }
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg != lastPkg && pkg in launchable) {
                    flushTyping()
                    add("open ${launchable[pkg]}")
                }
                lastPkg = pkg
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> {
                val src = e.source
                if (src?.isEditable == true) return
                val label = labelOf(e, src) ?: return
                flushTyping()
                add((if (e.eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) "hold" else "tap") + " \"$label\"")
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                flushTyping()
                add(if (scrolledUp(e)) "scroll up" else "scroll down")
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                if (e.isPassword) { typed = null; return }
                typed = e.text.joinToString("").ifBlank { null }
            }
        }
    }

    private var lastScrollY = -1
    private var lastFromIndex = -1

    /** Direction of a scroll. Many apps don't say (-1 means unknown), so compare with the last scroll; default is down. */
    private fun scrolledUp(e: AccessibilityEvent): Boolean {
        val delta = if (Build.VERSION.SDK_INT >= 28) e.scrollDeltaY else -1
        val up = when {
            delta < -1 -> true
            delta > 0 -> false
            e.scrollY >= 0 && lastScrollY >= 0 && e.scrollY != lastScrollY -> e.scrollY < lastScrollY
            e.fromIndex >= 0 && lastFromIndex >= 0 && e.fromIndex != lastFromIndex -> e.fromIndex < lastFromIndex
            else -> false
        }
        lastScrollY = e.scrollY; lastFromIndex = e.fromIndex
        return up
    }

    internal fun labelOf(e: AccessibilityEvent, src: AccessibilityNodeInfo?): String? {
        fun clean(s: CharSequence?) = s?.toString()?.replace(Regex("\\s+"), " ")?.trim()?.take(60)?.takeIf { it.isNotEmpty() }
        clean(e.text.joinToString(" "))?.let { return it }
        clean(e.contentDescription)?.let { return it }
        if (src == null) return null
        clean(src.text)?.let { return it }
        clean(src.contentDescription)?.let { return it }
        // A button whose label sits in a child view.
        for (i in 0 until minOf(src.childCount, 8)) {
            val c = src.getChild(i) ?: continue
            (clean(c.text) ?: clean(c.contentDescription))?.let { return it }
        }
        return null
    }

    /** Stops watching and saves what she saw. */
    fun finish(cancelled: Boolean = false) {
        if (!active.value) return
        val svc = AgentService.instance
        flushTyping()
        active.value = false
        svc?.let { s ->
            runCatching { val info = s.serviceInfo; info.eventTypes = oldTypes; s.serviceInfo = info }
            s.hideOverlay()
        }
        val c = svc?.applicationContext ?: return
        val learned = steps.toList()
        when {
            cancelled -> Agent.say("Okay, I stopped watching. Nothing saved.")
            learned.isEmpty() -> Agent.say("I didn't catch any steps that time 😕 Try again and do it a little slower?")
            else -> {
                Procedures.addTaught(c, task, learned)
                lastTaught = task
                Mishaps.solved(c, task) // she knows the right way now
                Soul.lived(c, "You were stuck on something, your human showed you how, and you remembered it.")
                ActivityLog.log("done", "Learned \"$task\" by watching: ${learned.joinToString(" → ")}")
                Agent.say("Got it! I learned **$task** in ${learned.size} steps:\n" +
                    learned.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n") +
                    "\n\nSay **try it** and I'll do it right now so you can check. After that, just say \"$task\" anytime.")
            }
        }
        // Back to Nova so they see what she learned.
        runCatching { c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
