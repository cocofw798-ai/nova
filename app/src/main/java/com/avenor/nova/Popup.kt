package com.avenor.nova

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * "Open a window for YouTube": the app comes in a small window on top of the one you're in (Samsung calls it pop-up view).
 * She asks Android for it, looks whether it really became a window, and tries it by hand when it didn't. Works neither way,
 * then she puts you back where you were and says so.
 */
object Popup {
    private const val NAME = "([\\p{L}\\p{N}][\\p{L}\\p{N} .&'+-]{0,28}?)"
    private const val WIN = "(?:(?:new|small|little|tiny|floating|mini|samsung|separate) )*(?:pop[- ]?up(?: (?:window|view))?|window)"
    private const val THEN = "(?: (?:and|with|to)(?: then)? (?:(?:search(?:ing)?|look(?:ing)?|find)(?: (?:for|up))?|play(?:ing)?|show(?:ing)?(?: me)?) (.{2,60}))?"
    private val ASKS = listOf(
        Regex("^(?:open|make|give me|start|show(?: me)?|put|create|get me)(?: up)? (?:a |an |another |the )?$WIN (?:for|of|with|from) (?:the |my )?$NAME(?: app)?$THEN$"),
        Regex("^(?:open|start|show(?: me)?|put|launch|get|run|have)(?: up)? (?:the |my )?$NAME(?: app)? (?:in|as|into) (?:a |an |its own |another )?$WIN$THEN$"),
        Regex("^(?:the |my )?$NAME(?: app)? in (?:a |an |its own )?$WIN$"), Regex("^pop (?:out |up )(?:the |my )?$NAME$"), Regex("^(?:open )?(?:a )?window for (?:the |my )?$NAME$"))
    /** The app, and what to look for in it; null when it's something else. */
    fun asked(said: String): Pair<String, String>? {
        val t = QuickCommands.clean(said)
        if (Regex("\\b(?:incognito|private|chat|close|browser) window\\b").containsMatchIn(t)) return null
        return ASKS.firstNotNullOfOrNull { it.find(t) }?.let { it.groupValues[1].trim() to it.groupValues.getOrElse(2) { "" }.trim() }?.takeIf { it.first !in setOf("it", "that", "me", "a", "an") && " and " !in it.first }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("nova_popup", Context.MODE_PRIVATE)
    /** Has this phone floating windows at all? Samsung always has. */
    internal fun can(c: Context) = Samsung.isSamsung || c.packageManager.hasSystemFeature("android.software.freeform_window_management") ||
        runCatching { android.provider.Settings.Global.getInt(c.contentResolver, "enable_freeform_support", 0) == 1 }.getOrDefault(false)

    /** Where [pkg] is on the screen when it's a window smaller than the screen. */
    private suspend fun small(svc: AgentService, pkg: String): Rect? = withContext(Dispatchers.Default) {
        val m = svc.resources.displayMetrics
        runCatching { svc.windows }.getOrNull().orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.firstNotNullOfOrNull { w ->
            val r = Rect().also { w.getBoundsInScreen(it) }
            if (w.root?.packageName == pkg && r.width() > 0 && r.width().toLong() * r.height() < m.widthPixels.toLong() * m.heightPixels * 82 / 100) r else null
        }
    }
    private suspend fun became(svc: AgentService, pkg: String, ms: Long): Rect? { val end = System.currentTimeMillis() + ms; while (true) { small(svc, pkg)?.let { return it }; if (System.currentTimeMillis() > end) return null; delay(200) } }

    suspend fun open(svc: AgentService, name: String, query: String = ""): String {
        val apps = svc.launchableApps().entries.toList()
        val front = withContext(Dispatchers.Default) { svc.currentPackage() }
        val here = Regex("(?i)^(?:this|this app|the app|this one)$").matches(name)
        val app = (if (here) apps.firstOrNull { it.key == front } else apps.getOrNull(AppMatch.find(name, apps.map { it.value })))
            ?: return "I couldn't find an app called \"$name\". Closest: ${AppMatch.suggest(name, apps.map { it.value }).joinToString(", ")}."
        val pkg = app.key; val label = app.value
        if (small(svc, pkg) != null && query.isEmpty()) return "$label already has a window 😊"
        if (!can(svc)) return "This phone doesn't do floating windows. I can open $label normally if you like."
        val go = Skills.searchIntent(label, query)?.takeIf { query.isNotEmpty() } ?: svc.packageManager.getLaunchIntentForPackage(pkg) ?: return "I can't open $label."
        go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val done = "$label has its own window now" + (if (query.isEmpty()) "." else ", looking for \"$query\".") + " You can drag it by its top edge."
        val way = prefs(svc).getString("way", "").orEmpty()
        for (w in if (way == "hand") listOf("hand", "ask") else listOf("ask", "hand")) {
            val r = when (w) { "ask" -> ask(svc, go, pkg); else -> if (Samsung.isSamsung) byHand(svc, pkg, label) else null }
            ActivityLog.log(if (r != null) "act" else "warn", "Window for $label ($w): ${r?.toShortString() ?: "didn't become one"}")
            if (r != null) { prefs(svc).edit().putString("way", w).apply(); return done }
        }
        // A slow phone: it can still have come up in the meantime.
        if (small(svc, pkg) != null) return done
        // It opened big, or not at all: back to where you were.
        if (front != null && front != pkg) svc.packageManager.getLaunchIntentForPackage(front)?.let { runCatching { svc.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        return "I tried, but $label wouldn't go in a window" + (if (Samsung.isSamsung) ". By hand: open Recents, tap the little $label icon above its card, then \"Open in pop-up view\"." else " on this phone.")
    }

    /** Android's own way: the app starts with a place and a size, as a floating window (mode 5). */
    private suspend fun ask(svc: AgentService, go: Intent, pkg: String): Rect? {
        val m = svc.resources.displayMetrics; val w = m.widthPixels; val h = m.heightPixels
        // A second window doesn't cover the first one.
        val taken = withContext(Dispatchers.Default) { runCatching { svc.windows }.getOrNull().orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.map { x -> Rect().also { x.getBoundsInScreen(it) } }.any { it.width() < w * 0.95f && it.height() < h * 0.7f && it.height() > h * 0.15f && it.centerY() < h / 2 } }
        val o = ActivityOptions.makeBasic().setLaunchBounds(if (taken) Rect((w * 0.04f).toInt(), (h * 0.50f).toInt(), (w * 0.87f).toInt(), (h * 0.94f).toInt()) else Rect((w * 0.13f).toInt(), (h * 0.09f).toInt(), (w * 0.96f).toInt(), (h * (if (Samsung.isSamsung) 0.48f else 0.60f)).toInt()))
        val b = o.toBundle().apply { putInt("android.activity.windowingMode", 5) }
        return if (runCatching { svc.startActivity(go, b) }.onFailure { ActivityLog.log("warn", "A window: ${it.message?.take(120)}") }.isSuccess) became(svc, pkg, if (Samsung.isSamsung) 4500 else 9000) else null
    }

    /** Samsung's way with a finger: Recents, the app's little icon, "Open in pop-up view". */
    private suspend fun byHand(svc: AgentService, pkg: String, label: String): Rect? = if (viaRecents(svc, label, Regex("(?i)pop[- ]?up(?: view| weergave|weergave)?"))) became(svc, pkg, 4000) else null

    /** Recents, the app's little icon, and then the choice that says [choice]. False when it isn't there. */
    internal suspend fun viaRecents(svc: AgentService, label: String, choice: Regex): Boolean {
        svc.press("recents"); delay(1200)
        val m = svc.resources.displayMetrics
        fun all(): List<AccessibilityNodeInfo> { val l = ArrayList<AccessibilityNodeInfo>(); fun walk(n: AccessibilityNodeInfo?, d: Int) { if (n == null || d > 25 || l.size > 400) return; l.add(n); for (i in 0 until n.childCount) walk(n.getChild(i), d + 1) }; runCatching { svc.windows }.getOrNull().orEmpty().filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.forEach { walk(it.root, 0) }; return l }
        fun words(n: AccessibilityNodeInfo) = "${n.text ?: ""} ${n.contentDescription ?: ""}"
        fun tap(n: AccessibilityNodeInfo): Boolean { var x: AccessibilityNodeInfo? = n; for (i in 0..3) { if (x?.isClickable == true) return x.performAction(AccessibilityNodeInfo.ACTION_CLICK); x = x?.parent }; return false }
        // The icon, not the card: that would open the app big.
        val icon = withContext(Dispatchers.Default) { all().filter { n -> val r = Rect().also { n.getBoundsInScreen(it) }; WatchWords.names(label, words(n)) && n.isVisibleToUser && r.width() in 1..(m.widthPixels / 5) }.minByOrNull { Rect().also { r -> it.getBoundsInScreen(r) }.width() } }
        val ok = icon != null && tap(icon) && run {
            var item: AccessibilityNodeInfo? = null
            for (t in 0 until 10) { delay(250); item = withContext(Dispatchers.Default) { all().firstOrNull { choice.containsMatchIn(words(it)) && it.isVisibleToUser } }; if (item != null) break }
            item?.let { tap(it) } == true
        }
        if (!ok) { svc.press("back"); delay(400) }
        return ok
    }
    internal fun reset(c: Context) = prefs(c).edit().clear().commit()
}
