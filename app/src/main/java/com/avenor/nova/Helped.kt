package com.avenor.nova

import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.avenor.nova.ui.Signs

/**
 * A helping hand. While she's doing a job you may just reach in and press the right thing yourself. She notices, goes on
 * from there instead of pressing on, and when she was stuck she remembers what you did for the next time. (On a real
 * phone somebody pressed TikTok's search button for her, and she didn't learn a thing from it.)
 */
object Helped {
    /** [label]: what you pressed; empty when the app doesn't say (then she only felt that you touched the screen). */
    data class Tap(val label: String, val app: String, val at: Long)

    @Volatile private var on = false
    /** She's in the middle of doing something herself: presses from then are hers. */
    @Volatile private var hersUntil = 0L
    /** The last thing she pressed, and when: its answer can come in late. */
    @Volatile private var lastHers = "" to 0L
    private var types = 0
    private val taps = ArrayList<Tap>()
    /** Where she worked when she began to watch; a tap in another app isn't help. */
    @Volatile private var pkg = ""
    /** What you did for her in this job while she was stuck. */
    private val lessons = ArrayList<Pair<String, Tap>>()

    fun start(svc: AgentService) {
        synchronized(taps) { taps.clear(); lessons.clear() }; pkg = ""; hersUntil = 0L; lastHers = "" to 0L
        if (on) return
        runCatching { val i = svc.serviceInfo; types = i.eventTypes; i.eventTypes = types or AccessibilityEvent.TYPE_VIEW_CLICKED; svc.serviceInfo = i }
        on = true
        WorkOverlay.felt = { at -> if (on && !OwnWindow.want && !mine(at) /* side by side you just use your phone */) add(Tap("", "", at)) }
    }
    /** The job is over. */
    fun stop(c: Context) {
        if (!on) return
        on = false; WorkOverlay.felt = null; WorkOverlay.plead("")
        AgentService.instance?.let { s -> runCatching { val i = s.serviceInfo; i.eventTypes = types; s.serviceInfo = i } }
        thank(c)
    }

    /** She's at it herself. [label]: what she presses. */
    fun hers(label: String = "", ms: Long = 60_000L) { val now = SystemClock.uptimeMillis(); hersUntil = now + ms; if (label.isNotEmpty()) lastHers = label to now }
    /** [exact]: her own finger was timed by itself ([WorkOverlay.isOwn]). */
    fun hersDone(exact: Boolean = false) { hersUntil = if (exact) 0L else SystemClock.uptimeMillis() + 700 }
    private fun mine(at: Long) = at <= hersUntil || WorkOverlay.isOwn(at)

    fun onEvent(svc: AgentService, e: AccessibilityEvent) {
        if (!on || e.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED || mine(e.eventTime)) return
        val p = e.packageName?.toString() ?: return
        // Her own windows, the keyboard and the status bar aren't the app she works in. Neither is a bank.
        if (p == svc.packageName || p == "com.android.systemui" || p != svc.currentPackage()) return
        val app = svc.launchableApps()[p] ?: return
        if (Explore.off(app, p)) return
        val src = e.source; if (e.isPassword || src?.isPassword == true || src?.isEditable == true) return
        val label = Teach.labelOf(e, src).orEmpty()
        if (label.isNotEmpty() && label == lastHers.first && e.eventTime - lastHers.second < 1500) return // hers, a bit late
        add(Tap(if (label.length > 60 || Vault.secret(label)) "" else label, app, e.eventTime))
    }
    /** One press can be felt twice (the touch, and the button that says it was pressed): the one with a name counts. */
    private fun add(t: Tap) = synchronized(taps) {
        val i = taps.indexOfLast { kotlin.math.abs(it.at - t.at) < 700 }
        if (i < 0) taps.add(t) else if (taps[i].label.isEmpty() && t.label.isNotEmpty()) taps[i] = t
        while (taps.size > 6) taps.removeAt(0)
    }

    /** Did you just do something? A nameless touch only counts when it's really there for a while: maybe its name is still coming. */
    fun waiting() = synchronized(taps) { taps.any { it.label.isNotEmpty() } }
    /** What you did since she last looked. */
    fun take(): List<Tap> = synchronized(taps) { taps.toList().also { taps.clear() } }

    /** For her AI. [stuckOn]: what she kept trying; empty when she wasn't stuck. [moved]: the screen is another one now. */
    fun note(taps: List<Tap>, stuckOn: String, moved: Boolean): String {
        val named = taps.filter { it.label.isNotEmpty() }
        if (named.isEmpty()) return if (moved && taps.isNotEmpty()) "Your human just touched the screen themselves to help you, and it changed. Don't undo that: go on from the screen as it is now." else ""
        return "Your human just helped you: they tapped ${named.joinToString(", then ") { "\"${it.label}\"" }} themselves. Don't tap it again and don't undo it. Go on from the screen as it is now." +
            if (stuckOn.isEmpty() || !moved) "" else " (That was the way out of where you were stuck.)"
    }

    /** She was stuck on [stuckOn] and what you did got her further: worth remembering. */
    fun learn(c: Context, app: String, stuckOn: String, taps: List<Tap>, testing: Boolean) {
        val t = taps.lastOrNull { it.label.isNotEmpty() } ?: taps.lastOrNull() ?: return
        synchronized(this.taps) { lessons.add(stuckOn to t) }
        ActivityLog.log("ai", "You helped: " + if (t.label.isEmpty()) "a touch, I couldn't see on what" else "tap \"${t.label}\"")
        if (testing || t.label.isEmpty() || personal(c, t.label)) return
        Procedures.addTip(c, app, tip(stuckOn, t.label))
    }
    internal fun tip(stuckOn: String, label: String) =
        if (stuckOn.isEmpty() || stuckOn.equals(label, true)) "Tap \"$label\" to get on: the user had to do that for me once. If my tap doesn't react, try once more or use find_and_click."
        else "Not \"$stuckOn\" but \"$label\" is the one to tap when I'm stuck there: the user showed me."
    /** Somebody's name on a chat isn't a lesson about the app. */
    private fun personal(c: Context, label: String): Boolean {
        val names = Vault.people(c).flatMap { it.name.lowercase().split(' ') }.filter { it.length > 2 }.toSet()
        return label.lowercase().split(Regex("[^\\p{L}]+")).any { it in names } || Regex("\\d{4,}|@").containsMatchIn(label)
    }

    /** What the test report says about it. */
    @Volatile internal var inTest = ""

    /** She doesn't text you about it: she comes over to say it. */
    private fun thank(c: Context) {
        inTest = synchronized(taps) { if (lessons.isEmpty()) "" else "you helped her: " + lessons.joinToString(", ") { if (it.second.label.isEmpty()) "a touch" else "“${it.second.label}”" } }
        val (stuck, t) = synchronized(taps) { lessons.lastOrNull().also { lessons.clear() } } ?: return
        if (Agent.testing || OwnTest.running.value) return
        Soul.lived(c, "You were stuck on a button, and your human reached in and pressed it for you.")
        val line = if (t.label.isEmpty()) "You helped me! I felt it, but I couldn't see what you pressed. Thank you!"
            else if (personal(c, t.label)) "You helped me when I was stuck. Thank you!"
            else if (stuck.isEmpty() || stuck.equals(t.label, true)) "You pressed “${t.label}” for me! I'll remember how it goes there."
            else "Aha, “${t.label}”, not “$stuck”! You showed me, so I'll do it myself next time."
        Visits.come(c, Visits.Visit("helped", Visits.Kind.News, Signs.of("heart"), line, "Anytime!", "Shh, go on", until = System.currentTimeMillis() + 10 * 60_000L) { listOf("We're a good team, you and me.", "High five! Well, high pixel.", "I owe you one 💜").random() })
    }
}
