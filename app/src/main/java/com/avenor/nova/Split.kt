package com.avenor.nova

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Two apps at once: "put YouTube on top and my notes below". She opens the first, asks Android to put the second one next to it,
 * and then looks where they really are. Doesn't it work, then the second one gets a small window over the first, and she says so.
 */
object Split {
    /** [first] comes on top (or left). [order]: did you say which one goes where? "this" is the app you're in. */
    data class Ask(val first: String, val second: String, val order: Boolean)

    private const val N = "([\\p{L}\\p{N}][\\p{L}\\p{N} .&'+-]{0,28}?)"
    private const val THE = "(?:the |my )?"
    private const val DO = "(?:open|put|show(?: me)?|start|run|give me|get|have|i want|launch)(?: up)? "
    private const val BOTH = "(?:side by side|next to each other|beside each other|at the same time|at once|together|both|above each other|under each other|(?:in|as|on|with) (?:a |the )?split[- ]?(?:screen|view)|in (?:two|2) windows|on one screen|on (?:my |the )?screen (?:at once|together))"
    private const val UP = "(?:on top|on the top|at the top|above|up top|in the top half|on the left|left|up)"
    private const val DOWN = "(?:below|beneath|underneath|under it|under that|below it|at the bottom|on the bottom|in the bottom half|on the right|right|next to it|beside it|down|under)"
    private const val HERE = "(?:this|this app|this one|it|what i'm (?:doing|watching)|the current app)"
    private val LIKE = listOf(
        // "Put YouTube on top and my notes below"
        Regex("^(?:$DO)?$THE$N(?: app)? $UP(?: and| with|,)(?: then)? $THE$N(?: app)? $DOWN$") to true,
        Regex("^(?:$DO)?$THE$N(?: app)? $DOWN(?: and| with|,)(?: then)? $THE$N(?: app)? $UP$") to null, // the other way round
        // "Open YouTube and my notes side by side", "split the screen between YouTube and notes"
        Regex("^(?:$DO)$THE$N(?: app)?(?: and| with| &|,) $THE$N(?: app)? $BOTH$") to false,
        Regex("^(?:$DO)?(?:(?:a|the|my) )?split[- ]?(?:the |my )?(?:screen|view)(?: (?:with|between|for|into|of))?:? $THE$N(?: app)?(?: and| with| &|,) $THE$N(?: app)?$") to false,
        Regex("^(?:$DO)(?:two|2) (?:windows|apps|screens)(?: (?:at once|at the same time|side by side|together))?(?: (?:with|for|of))?[:,]? $THE$N(?: app)?(?: and| with| &|,) $THE$N(?: app)?$") to false,
        Regex("^(?:$DO)(?:a )?windows? (?:for|with|of) $THE$N(?: app)?(?: and| &) $THE$N(?: app)?$") to false,
        // "Open Clock below YouTube", "put my notes next to this"
        Regex("^(?:$DO)$THE$N(?: app)? (?:above|over) $THE$N(?: app)?$") to true,
        Regex("^(?:$DO)$THE$N(?: app)? (?:below|under|underneath|beneath|next to|beside|to the right of) $THE$N(?: app)?$") to null,
    )
    fun asked(said: String): Ask? {
        val t = QuickCommands.clean(said).replace("’", "'")
        if (Regex("\\b(?:how|why|can't|don't|timer|alarm|volume|brightness|list|remind|message|text|note that|close)\\b").containsMatchIn(t) || t.length > 90) return null
        for ((r, order) in LIKE) {
            val m = r.find(t) ?: continue
            fun name(i: Int) = m.groupValues[i].trim().let { if (Regex(HERE).matches(it)) "this" else it }
            val a = name(1); val b = name(2)
            if (a == b || a in NOT || b in NOT || " and " in a || " and " in b) return null
            return if (order == null) Ask(b, a, true) else Ask(a, b, order)
        }
        return null
    }
    private val NOT = setOf("that", "me", "a", "an", "everything", "them", "both", "you", "one", "two")
    /** "Close the split screen", "only the top one", "swap them": only means something while there are two. */
    enum class Move { Close, KeepFirst, KeepSecond, Swap }
    fun move(said: String): Move? {
        val t = QuickCommands.clean(said)
        return when {
            Regex("^(?:swap|switch|flip|turn|change)(?: (?:them|the two|both|the apps|the two apps|the windows))?(?: around| round| over| places)?$").matches(t) && t !in setOf("swap", "switch", "flip", "turn", "change", "turn them over") || t == "swap them" -> Move.Swap
            Regex("^(?:close|remove|get rid of|hide) (?:the )?(?:bottom|lower|second|right)(?: (?:one|app|window|half))?$").matches(t) || Regex("^(?:only|just|keep) (?:the )?(?:top|upper|first|left)(?: (?:one|app|window|half))?$").matches(t) -> Move.KeepFirst
            Regex("^(?:close|remove|get rid of|hide) (?:the )?(?:top|upper|first|left)(?: (?:one|app|window|half))?$").matches(t) || Regex("^(?:only|just|keep) (?:the )?(?:bottom|lower|second|right)(?: (?:one|app|window|half))?$").matches(t) -> Move.KeepSecond
            Regex("^(?:(?:close|stop|end|exit|leave|quit|turn off|undo)(?: the| my)? (?:split[- ]?(?:screen|view)|two windows|two apps)|(?:back to |only |just )?one app(?: again)?(?: please)?|no more split[- ]?screen)$").matches(t) -> Move.Close
            else -> null
        }
    }

    // ---------- What's on the screen ----------

    /** One half of the screen. No [pkg]: a pop-up covers it, so she can't see whose it is. */
    class Half(val pkg: String, val at: Rect)
    /** The two apps that share the screen, the top (or left) one first; empty when there's just one. */
    fun halves(svc: AgentService): List<Half> {
        val m = svc.realSize(); val all = m.first.toLong() * m.second
        val windows = runCatching { svc.windows }.getOrNull().orEmpty()
        val l = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { w -> val r = Rect().also { w.getBoundsInScreen(it) }; w.root?.packageName?.toString()?.let { Half(it, r) } }
            .filter { h -> h.pkg != svc.packageName && h.at.width().toLong() * h.at.height() in all * 12 / 100..all * 82 / 100 }.sortedByDescending { it.at.width().toLong() * it.at.height() }.distinctBy { it.pkg } // an app's own little menu isn't its half
        pair(l.map { listOf(it.at.left, it.at.top, it.at.right, it.at.bottom) }, m.first, m.second)?.let { (a, b) -> return listOf(l[a], l[b]) }
        // The bar is there, but one of them hides behind a question ("Allow Contacts to send you notifications?"): then its half is what's left over.
        val bar = bar(windows) ?: return emptyList(); val one = l.firstOrNull() ?: return emptyList(); val h = one.at
        val rest = when {
            h.width() > m.first * 0.8 && h.bottom <= bar.centerY() + 40 -> Rect(0, bar.centerY() + 13, m.first, m.second)
            h.width() > m.first * 0.8 && h.top >= bar.centerY() - 40 -> Rect(0, 0, m.first, bar.centerY() - 13)
            h.height() > m.second * 0.6 && h.right <= bar.centerX() + 40 -> Rect(bar.centerX() + 13, 0, m.first, m.second)
            h.height() > m.second * 0.6 && h.left >= bar.centerX() - 40 -> Rect(0, 0, bar.centerX() - 13, m.second)
            else -> return emptyList()
        }
        return if (rest.top < h.top || rest.left < h.left) listOf(Half("", rest), one) else listOf(one, Half("", rest))
    }
    /** The bar between two apps: the surest sign that the screen is shared. */
    private fun bar(l: List<AccessibilityWindowInfo>): Rect? = l.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER }?.let { w -> Rect().also { w.getBoundsInScreen(it) } }
    /** The same two, with the hidden one's name filled in: it can only be the other of [a] and [b]. Null when it's somebody else. */
    internal fun known(l: List<Half>, a: String, b: String): List<Half>? {
        if (l.size != 2) return null
        val x = l.map { h -> if (h.pkg.isNotEmpty()) h else Half(if (l.any { it.pkg == a }) b else a, h.at) }
        return x.takeIf { it.map { h -> h.pkg }.toSet() == setOf(a, b) }
    }
    /** Which two of these lie next to each other and fill the screen together? (Small windows lie over something.) Left, top, right, bottom. */
    internal fun pair(l: List<List<Int>>, w: Int, h: Int): Pair<Int, Int>? {
        for (i in l.indices) for (k in l.indices) { if (i == k) continue; val a = l[i]; val b = l[k]
            val under = a[3] <= b[1] + h / 50 && a[2] - a[0] > w * 0.8 && b[2] - b[0] > w * 0.8; val beside = a[2] <= b[0] + w / 50 && a[3] - a[1] > h * 0.6 && b[3] - b[1] > h * 0.6
            if (under || beside) return i to k }
        return null
    }
    /** For her AIs, on top of what's on the screen: there's another app here too. */
    internal fun note(svc: AgentService, front: String?): String {
        val l = halves(svc); if (l.size < 2 || front == null) return ""
        val o = l.firstOrNull { it.pkg != front } ?: return ""; val mine = l.firstOrNull { it.pkg == front }
        if (mine == null || o.pkg.isEmpty()) return l.firstOrNull { it.pkg.isNotEmpty() }?.let { x -> "(Two apps share the screen. ${svc.appLabel(x.pkg)} is ${side(x, l.first { it !== x })}; a question on the screen covers the other one.)\n" }.orEmpty()
        return "(Two apps share the screen. This is ${side(mine, o)}; ${svc.appLabel(o.pkg)} is ${side(o, mine)}. open_app \"${svc.appLabel(o.pkg)}\" to work in that one.)\n"
    }
    private fun side(a: Half, b: Half) = if (a.at.bottom <= b.at.top + 60) "on top" else if (b.at.bottom <= a.at.top + 60) "below" else if (a.at.left < b.at.left) "on the left" else "on the right"
    private suspend fun look(svc: AgentService) = withContext(Dispatchers.Default) { halves(svc) }
    /**
     * Both there? She waits as long as something can still come: an app that opens for the first time ever can take ten seconds.
     * But the second app alone on the whole screen means that this phone didn't listen, and then waiting longer doesn't help.
     */
    private suspend fun both(svc: AgentService, a: String, b: String, ms: Long): List<Half> {
        val from = System.currentTimeMillis(); var alone = 0L
        while (true) {
            known(look(svc), a, b)?.let { return it }
            val now = System.currentTimeMillis(); val asked = BesideActivity.asked
            val full = asked > 0 && withContext(Dispatchers.Default) { bar(runCatching { svc.windows }.getOrNull().orEmpty()) == null && svc.currentPackage() == b }
            if (!full) alone = 0L else if (alone == 0L) alone = now else if (now > alone + 3000) return emptyList()
            if (now > from + 24_000 || asked > 0 && now > asked + ms) return emptyList()
            delay(200)
        }
    }
    private suspend fun front(svc: AgentService, pkg: String, ms: Long): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (withContext(Dispatchers.Default) { svc.currentPackage() } == pkg) return true; delay(150) }; return false }

    // ---------- Doing it ----------

    private fun prefs(c: Context) = c.getSharedPreferences("nova_popup", Context.MODE_PRIVATE)
    /** The two apps you mean: package and name; null when one of them isn't an app here (then it was about something else). */
    suspend fun apps(svc: AgentService, a: Ask): Pair<Pair<String, String>, Pair<String, String>>? {
        val all = svc.launchableApps().entries.toList(); val front = withContext(Dispatchers.Default) { svc.currentPackage() }
        fun find(n: String) = (if (n == "this") all.firstOrNull { it.key == front } else all.getOrNull(AppMatch.find(n, all.map { it.value })))?.toPair()
        val x = find(a.first) ?: return null; val y = find(a.second) ?: return null
        return if (x.first == y.first) null else x to y
    }

    suspend fun open(svc: AgentService, x: Pair<String, String>, y: Pair<String, String>, order: Boolean): String {
        val (a, an) = x; val (b, bn) = y
        look(svc).let { x -> known(x, a, b) ?: x }.let { l -> if (l.map { it.pkg } == listOf(a, b) || !order && l.map { it.pkg }.toSet() == setOf(a, b)) return "They're both there already 😊" }
        if (svc.realSize().let { minOf(it.first, it.second) } < 320) return "This screen is too small for two apps."
        val go = svc.packageManager.getLaunchIntentForPackage(a) ?: return "I can't open $an."; if (svc.packageManager.getLaunchIntentForPackage(b) == null) return "I can't open $bn."
        // Two other apps are sharing the screen: those make room first.
        if (look(svc).isNotEmpty()) { svc.press("home"); delay(900) }
        val ways = listOf("ask", "key", "hand").filter { it != "hand" || Samsung.isSamsung }.let { l -> prefs(svc).getString("split", "").orEmpty().let { w -> if (w in l) listOf(w) + (l - w) else l } }
        // (The usual way opens both of them itself.)
        if (ways[0] != "ask" && withContext(Dispatchers.Default) { svc.currentPackage() } != a) {
            if (runCatching { svc.startActivity(go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure || !front(svc, a, 9000)) return "$an didn't open."
            delay(700) // it has to stand still before Android can fold it
        }
        for (w in ways) {
            val l = when (w) {
                "ask" -> { BesideActivity.ask(svc, a, b); both(svc, a, b, 13_000) }
                // Android's own "split the screen" button, and then the second app into the empty half.
                "key" -> if (svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)) { delay(1500); BesideActivity.ask(svc, null, b); both(svc, a, b, 5000) } else emptyList()
                else -> if (Popup.viaRecents(svc, an, Regex("(?i)split[- ]?(?:screen|view)|gesplitst|gedeeld scherm"))) { delay(1200); BesideActivity.ask(svc, null, b); both(svc, a, b, 5000) } else emptyList()
            }
            ActivityLog.log(if (l.isEmpty()) "warn" else "act", "Two apps ($w): " + if (l.isEmpty()) "didn't work" else l.joinToString(" and ") { it.at.toShortString() })
            if (l.isNotEmpty()) { prefs(svc).edit().putString("split", w).apply(); return done(svc, l, a, order) }
            // Back to just the first one before the next try.
            if (look(svc).isNotEmpty() || withContext(Dispatchers.Default) { svc.currentPackage() } != a) { svc.press("home"); delay(700); runCatching { svc.startActivity(go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; front(svc, a, 5000); delay(500) }
        }
        // Slow, but there after all?
        delay(1200); known(look(svc), a, b)?.let { return done(svc, it, a, order) }
        // Not side by side, then on top of each other: better than nothing, and she says so.
        if (Popup.can(svc)) { val r = Popup.open(svc, bn); if ("own window now" in r) return "I couldn't split the screen, so $bn has a small window over $an. You can drag it by its top edge." }
        runCatching { svc.startActivity(go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        return "I tried, but I couldn't get $an and $bn on the screen together" + (if (Samsung.isSamsung) ". By hand: open Recents, tap the little $an icon above its card, then \"Open in split screen view\", and pick $bn." else ". Not every app can share the screen.")
    }

    private suspend fun done(svc: AgentService, l: List<Half>, a: String, order: Boolean): String {
        var now = l; val b = l.first { it.pkg != a }.pkg
        if (order && now[0].pkg != a) { now = still(svc)?.let { known(it, a, b) } ?: now; swap(svc, now); delay(900); known(look(svc), a, b)?.let { now = it } }
        val s = "${name(svc, now[0].pkg)} is ${side(now[0], now[1])} and ${name(svc, now[1].pkg)} is ${side(now[1], now[0])}."
        return if (order && now[0].pkg != a) "$s I couldn't swap them." else s
    }
    /** While the halves slide into place their edges are somewhere else every moment, and the bar too. */
    private suspend fun still(svc: AgentService): List<Half>? {
        var was = emptyList<Rect>(); var same = 0
        for (i in 0 until 16) { val l = look(svc); val at = l.map { it.at }; if (l.size == 2 && at == was) { if (++same == 2) return l } else same = 0; was = at; delay(250) }
        return look(svc).takeIf { it.size == 2 }
    }
    /** Only one app left, and it stays that way (halfway through sliding away it can look like that for a moment). */
    private suspend fun alone(svc: AgentService): Boolean { var n = 0; for (i in 0 until 14) { delay(250); if (withContext(Dispatchers.Default) { halves(svc).isEmpty() && bar(runCatching { svc.windows }.getOrNull().orEmpty()) == null }) { if (++n == 3) return true } else n = 0 }; return false }
    private fun name(svc: AgentService, pkg: String) = if (pkg.isEmpty()) "the other app" else svc.appLabel(pkg).substringBefore(" ($pkg)")
    /** The bar between the two. */
    private fun middle(l: List<Half>): Pair<Float, Float> { val (a, b) = l; return if (a.at.bottom <= b.at.top + 60) a.at.exactCenterX() to (a.at.bottom + b.at.top) / 2f else (a.at.right + b.at.left) / 2f to a.at.exactCenterY() }
    /** Tapping the bar twice changes them round; Samsung shows a button for it after one tap. */
    private suspend fun swap(svc: AgentService, l: List<Half>): Boolean {
        val was = l[0].pkg
        for (n in 1..3) { // right after another change the bar doesn't listen for a moment
            val now = still(svc) ?: return false; if (now[0].pkg.isNotEmpty() && now[0].pkg != was) return true
            val (x, y) = middle(now); svc.tap(x, y); delay(60); svc.tap(x, y)
            for (i in 0 until 8) { delay(250); if (look(svc).let { it.size == 2 && (it[0].pkg.isNotEmpty() && it[0].pkg != was || it[1].pkg == was) }) return true }
        }
        return false
    }

    /** Null when there aren't two apps on the screen: then you meant something else. */
    suspend fun run(svc: AgentService, m: Move): String? {
        val l = look(svc); if (l.size < 2) return null
        val an = name(svc, l[0].pkg); val bn = name(svc, l[1].pkg)
        if (m == Move.Swap) return if (swap(svc, l)) "Swapped: $bn is ${side(l[0], l[1])} now." else "I couldn't swap them. Tapping the bar between them twice does it on most phones."
        // Dragging the bar all the way pushes one of them out. "Close it" keeps the one you were in.
        val front = withContext(Dispatchers.Default) { svc.currentPackage() }
        val keep = if (m == Move.KeepFirst || m == Move.Close && front != l[1].pkg) 0 else 1
        val (w, h) = svc.realSize(); var gone = false
        for (n in 1..3) {
            val now = still(svc) ?: break; val (x, y) = middle(now); val upDown = now[0].at.bottom <= now[1].at.top + 60
            svc.drag(x, y, if (upDown) x else if (keep == 0) w - 4f else 4f, if (!upDown) y else if (keep == 0) h - 4f else 4f, if (n == 1) 650 else 1400) // a busy phone misses half of a quick drag
            gone = alone(svc); if (gone) break
        }
        if (!gone) gone = alone(svc)
        if (!gone) { svc.press("home"); delay(700); l[keep].pkg.takeIf { it.isNotEmpty() }?.let { svc.packageManager.getLaunchIntentForPackage(it) }?.let { runCatching { svc.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }; front(svc, l[keep].pkg, 5000); delay(400) }
        return if (gone || alone(svc)) "Just ${if (keep == 0) an else bn} again." else "I couldn't close it. Drag the bar between them all the way to the edge."
    }
}
