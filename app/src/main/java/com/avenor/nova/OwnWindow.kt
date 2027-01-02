package com.avenor.nova

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Side by side: for a job she opens a small window of her own and works in there, while you go on with your phone.
 * Everything she does goes through a few places in [AgentService] (opening, looking, tapping, scrolling, back), and those ask
 * here first. As long as her window is open she sees only that, and her finger stays inside it. Your app she neither reads nor touches.
 * Doesn't an app go in a window, or are you using it yourself, then she works the way she always did: on the whole screen.
 */
object OwnWindow {
    // ---------- The switch ----------

    private fun prefs(c: Context) = c.getSharedPreferences("nova_popup", Context.MODE_PRIVATE)
    fun on(c: Context) = prefs(c).getBoolean("own", false)
    fun set(c: Context, on: Boolean) { prefs(c).edit().putBoolean("own", on).apply(); NovaHome.version.intValue++ }

    private const val MINE = "(?:your|her|its|a|an) (?:(?:own|small|little|separate|floating) )*(?:pop[- ]?up )?window"
    val TRY = Regex("(?i)^(?:please )?(?:try|test|check)(?: out)? (?:working in |to work in )?(?:your|her) own window[.!]?$")
    private val ALWAYS = Regex("(?i)^(?:please )?(?:always |from now on )?(?:work|do (?:your |the )?(?:jobs|work|things)|use the phone|stay) in $MINE(?: from now on| always)?[.!]?$")
    private val NEVER = Regex("(?i)^(?:please )?(?:stop (?:working|doing things) in $MINE|(?:don'?t|do not|never) (?:work in|use) $MINE(?: any ?more)?|(?:always |from now on )?(?:work (?:on|in)|use) the (?:whole|full|entire) (?:screen|phone)(?: from now on| again| always)?)[.!]?$")
    /** "Work in your own window": true; "use the whole screen": false; something else: null. */
    fun wish(said: String): Boolean? = said.trim().let { if (ALWAYS.matches(it)) true else if (NEVER.matches(it)) false else null }

    private val INSIDE = Regex("(?i)[,.]?\\s+(?:but |and )?(?:do (?:it|this|that) )?(?:in|using|inside) (?:your|her) (?:(?:own|small|little) )*window(?: please)?[.!]?\\s*$")
    private val WHOLE = Regex("(?i)[,.]?\\s+(?:but |and )?(?:do (?:it|this|that) )?(?:on|using|in|with) the (?:whole|full|entire) screen(?: please)?[.!]?\\s*$")
    /** "Set an alarm for 7 in your own window": the job itself, and where you want it (null: you didn't say). */
    fun split(said: String): Pair<String, Boolean?> = when {
        INSIDE.containsMatchIn(said) -> INSIDE.replace(said, "").trim() to true
        WHOLE.containsMatchIn(said) -> WHOLE.replace(said, "").trim() to false
        else -> said to null
    }

    /** Things you want to see yourself ("open Instagram", "play lo-fi"), or that happen in the app you're in ("next video"): those belong on your own screen. */
    private val YOURS = Regex("(?i)^(?:(?:can|could|would|will) you |please |hey |nova,? )*(?:open|launch|start (?!an? (?:timer|stopwatch))|show|watch|play|resume|pause|go (?:to|back|home)|navigate|take me|bring (?:up|me)|call|dial|video ?call|take an? |record|scroll|swipe|next|previous|skip|close|type|tap|press|like)\\b")
    /** About what's in front of you right now: then she has to look at your screen. */
    private val HERE = Regex("(?i)\\b(?:here|(?:my|the|this|on) screen(?![- ]?(?:time|saver|bright|lock|rotat|resol|zoom|size|light|record|off\\b|record|protect|dim|mode|refresh))|this (?!week|evening|morning|afternoon|month|year|weekend|time|sunday|monday|tuesday|wednesday|thursday|friday|saturday)\\w*|these|what (?:am i|do i) (?:seeing?|looking))\\b")
    fun fits(task: String) = !YOURS.containsMatchIn(task.trim()) && !HERE.containsMatchIn(task)
    /** What she looked up is there to be read: then the window stays. */
    private val LOOKS = Regex("(?i)\\b(?:find|search|look for|browse|show)\\b")

    // ---------- Which window is hers ----------

    /** One window on the screen, without Android around it, so this can be tested. [app]: a window of an app (not the keyboard, a bar or hers). */
    internal data class Win(val id: Int, val pkg: String, val l: Int, val t: Int, val r: Int, val b: Int, val layer: Int, val app: Boolean = true, val focused: Boolean = false) {
        val area get() = (r - l).coerceAtLeast(0).toLong() * (b - t).coerceAtLeast(0)
        fun inside(o: Win, slack: Int = 48) = l >= o.l - slack && t >= o.t - slack && r <= o.r + slack && b <= o.b + slack
        fun over(l2: Int, t2: Int, r2: Int, b2: Int): Float {
            val w = (minOf(r, r2) - maxOf(l, l2)).coerceAtLeast(0).toLong(); val h = (minOf(b, b2) - maxOf(t, t2)).coerceAtLeast(0)
            val both = w * h; val all = area + (r2 - l2).toLong() * (b2 - t2) - both
            return if (all <= 0) 0f else both.toFloat() / all
        }
    }
    private const val SYSTEM = "com.android.systemui"
    internal fun small(w: Win, sw: Int, sh: Int) = w.app && w.area > 0 && w.area < sw.toLong() * sh * 82 / 100

    /**
     * Her window among all of them: small, not one that was there before, not of an app that fills the screen behind it, and either of the
     * app she opened or in the place where hers was. First the window itself, second what lies on top of it inside it (a question, a menu).
     */
    internal fun pick(ws: List<Win>, sw: Int, sh: Int, target: String, old: Set<Int>, mine: Set<String>, was: List<Int>?): Pair<Win, Win>? {
        val big = ws.filter { it.app && it.pkg.isNotEmpty() && !small(it, sw, sh) }.map { it.pkg }.toSet()
        val can = ws.filter { small(it, sw, sh) && it.id !in old && it.pkg.isNotEmpty() && it.pkg !in big && it.pkg !in mine }
        fun there(w: Win) = was != null && w.over(was[0], was[1], was[2], was[3]) >= 0.5f
        val main = can.filter { it.pkg == target || was != null && it.over(was[0], was[1], was[2], was[3]) >= 0.85f /* an app that opened another one; half of a split screen is not that */ }.maxWithOrNull(compareBy<Win>({ if (there(it)) 1 else 0 }, { if (it.pkg == target) 1 else 0 }, { it.area }, { it.layer })) ?: return null
        // Android's own slider for the brightness: a page of the system over everything, that she opened. (The strip along the top of a window is the system's too: that isn't it. While a second app opens, the strip can already be there and its window not yet: it's low, and never has the keyboard's attention.)
        ws.filter { it.app && it.pkg == SYSTEM && it.focused && it.id !in old && it.layer > main.layer && it.b - it.t > sw * 13 / 100 && !(it.l >= main.l - 60 && it.r <= main.r + 60) }.maxByOrNull { it.layer }?.let { return main to it }
        val top = can.filter { it.id != main.id && it.layer > main.layer && it.inside(main) }.maxByOrNull { it.layer } ?: main
        return main to top
    }

    // ---------- This job ----------

    /** This job goes in her own window, when that works. */
    @Volatile var want = false; private set
    /** Her window is open: that's all she sees. */
    @Volatile var open = false; private set
    /** This time on the whole screen after all, and why. */
    @Volatile var whole = ""; private set
    /** She pulled down one of Android's own panels: that one always covers the whole screen. */
    @Volatile private var panel = false
    @Volatile private var closed = false
    @Volatile private var askedAt = 0L
    @Volatile private var target = ""
    @Volatile private var behind = ""
    @Volatile private var old = emptySet<Int>()
    @Volatile private var was: List<Int>? = null
    @Volatile private var lostAt = 0L
    @Volatile private var spot = 0
    @Volatile private var gen = 0
    @Volatile private var did = false
    /**
     * Android (not Samsung's) remembers that an app was a small window, and would open it like that forever. So on the whole screen she says so.
     * Null: nothing to say, open it the normal way.
     */
    fun full(c: Context): Bundle? = if (Samsung.isSamsung || want && whole.isEmpty() || !prefs(c).getBoolean("own_used", false)) null else ActivityOptions.makeBasic().toBundle().apply { putInt("android.activity.windowingMode", 1) }
    /** Brings the window that's already there back in front, the way she left it. */
    @Volatile private var again: (() -> Unit)? = null
    @Volatile private var rescues = 0
    @Volatile private var rescuedAt = 0L
    /** When she last pressed or opened something herself. */
    @Volatile private var acted = 0L
    fun acts() { if (want) acted = SystemClock.uptimeMillis() }
    /** Where her window is, for the purple edge; null when there's none. */
    val frame = mutableStateOf<Rect?>(null)
    private var watch: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun clear() { want = false; open = false; whole = ""; panel = false; closed = false; askedAt = 0L; target = ""; behind = ""; old = emptySet(); was = null; lostAt = 0L; did = false; closing = false; again = null; rescues = 0; rescuedAt = 0L; watch?.cancel(); watch = null; show(null) }
    /** You want something else already: her old window stays where it is. */
    fun drop() { if (closing) hurry = true else if (want) { gen++; clear() } }
    private var tail: Job? = null
    @Volatile private var hurry = false
    /** A new job right after the last one: first her old window away. (Left standing, she took it for one of yours, and the next page came up in it.) */
    suspend fun tidy() { if (!closing) return; hurry = true; withTimeoutOrNull(7000) { tail?.join() }; if (want) { gen++; clear() } }
    private fun show(r: Rect?) { if (frame.value != r) { frame.value = r; Agent.onMain { WorkOverlay.dock(frame.value) } } }

    private fun wins(svc: AgentService): List<Pair<Win, AccessibilityWindowInfo>> = runCatching { svc.windows }.getOrNull().orEmpty().mapNotNull { w ->
        val app = w.type == AccessibilityWindowInfo.TYPE_APPLICATION; if (!app) return@mapNotNull null
        val r = Rect().also { w.getBoundsInScreen(it) }
        Win(w.id, runCatching { w.root?.packageName?.toString() }.getOrNull().orEmpty(), r.left, r.top, r.right, r.bottom, w.layer, true, w.isFocused) to w
    }
    private fun find(svc: AgentService): Triple<Win, Win, AccessibilityWindowInfo>? {
        val l = wins(svc); val (sw, sh) = svc.realSize()
        val (main, top) = pick(l.map { it.first }, sw, sh, target, old, setOf(svc.packageName, SYSTEM), was) ?: return null
        return Triple(main, top, l.first { it.first.id == top.id }.second)
    }

    /** A job starts. Nothing changes yet: her window comes when she opens the first app for it. */
    suspend fun begin(svc: AgentService, task: String, asked: Boolean? = null) {
        gen++; clear()
        if (asked == false || asked == null && (!on(svc) || !fits(task)) || !Popup.can(svc)) return
        withContext(Dispatchers.Default) {
            val (sw, sh) = svc.realSize(); val l = wins(svc).map { it.first }
            old = l.filter { small(it, sw, sh) }.map { it.id }.toSet()
            behind = l.filter { !small(it, sw, sh) && it.pkg.isNotEmpty() }.maxByOrNull { it.layer }?.pkg.orEmpty()
        }
        want = true
    }

    /** Where it comes: the top half, so your thumb keeps the bottom. Her little bar sits on its upper edge. */
    private fun place(svc: AgentService): Rect { val (w, h) = svc.realSize(); return Rect((w * 0.08f).toInt(), (h * 0.145f).toInt(), (w * 0.95f).toInt(), (h * 0.56f).toInt()) }

    private fun stubborn(c: Context) = prefs(c).getStringSet("own_no", emptySet()).orEmpty()
    /** Settings she couldn't find in her small window on this phone. */
    fun far(c: Context, name: String, add: Boolean = false): Boolean { val s = prefs(c).getStringSet("own_far", emptySet()).orEmpty(); if (add && name !in s) prefs(c).edit().putStringSet("own_far", s + name).apply(); return name in s }
    private fun never(i: Intent) = i.hasCategory(Intent.CATEGORY_HOME) || i.action in setOf(Intent.ACTION_CALL, Intent.ACTION_DIAL, Intent.ACTION_CHOOSER) || i.action?.contains("IMAGE_CAPTURE") == true || i.action?.contains("STILL_IMAGE") == true ||
        i.scheme in setOf("tel", "geo", "google.navigation") || i.getBooleanExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false)

    /** She opens something: in her window. False: it isn't for there, open it the normal way. */
    fun launch(svc: AgentService, i: Intent, start: (Intent, Bundle) -> Unit): Boolean {
        if (!want || whole.isNotEmpty() || never(i)) return false
        val pkg = i.`package` ?: i.component?.packageName ?: svc.packageManager.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (pkg == null || pkg == "android" || pkg == svc.packageName) return false
        val (sw, sh) = svc.realSize(); val big = wins(svc).map { it.first }.filter { !small(it, sw, sh) }.map { it.pkg }
        // The one you're using yourself would shrink under your hands. And some apps simply won't.
        if (!open && (pkg in big || wins(svc).any { it.first.pkg == pkg && it.first.id in old })) { back("you're using that app yourself"); return false }
        if (pkg in stubborn(svc)) { did = true; back("that app doesn't go in a window"); return false }
        target = pkg; askedAt = SystemClock.uptimeMillis(); closed = false; panel = false; lostAt = 0L; did = true; open = false; acted = askedAt
        val at = was?.let { Rect(it[0], it[1], it[2], it[3]) } ?: place(svc); was = listOf(at.left, at.top, at.right, at.bottom)
        val o = ActivityOptions.makeBasic().setLaunchBounds(at).toBundle().apply { putInt("android.activity.windowingMode", 5) }
        start(i, o); follow(svc); if (!prefs(svc).getBoolean("own_used", false)) prefs(svc).edit().putBoolean("own_used", true).apply()
        again = { runCatching { start(Intent(i).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }, o) } }
        return true
    }
    private fun back(why: String) { whole = why; open = false; closed = false; show(null); ActivityLog.log("info", "Not in my own window this time: $why") }

    /** Keeps the purple edge on her window, also while she's thinking and you drag it somewhere else. */
    private fun follow(svc: AgentService) {
        if (watch?.isActive == true) return
        val g = gen
        watch = scope.launch { while (isActive && want && g == gen) { delay(400); if (open) runCatching { find(svc)?.first?.let { note(it) } } } }
    }
    /** A new window takes the keyboard away from you: so not while you're typing. */
    suspend fun calm(svc: AgentService) { if (want && whole.isEmpty() && !open) for (t in 0 until 24) { if (svc.keyboardTop() == null) return; delay(250) } }
    private fun note(m: Win) { was = listOf(m.l, m.t, m.r, m.b); show(Rect(m.l, m.t, m.r, m.b)) }

    sealed interface Look {
        /** The whole screen, as always. */ data object Screen : Look
        /** Her window isn't there (yet): she sees nothing, and certainly not your app instead. */ data object Nothing : Look
        data class Mine(val root: AccessibilityNodeInfo) : Look
    }
    /** What may she see now? */
    fun look(svc: AgentService): Look {
        if (!want || whole.isNotEmpty() || panel) return Look.Screen
        if (askedAt == 0L) return Look.Nothing
        val f = find(svc)
        // It was only slow, not closed.
        if (closed) { if (f == null) return Look.Nothing; closed = false; open = true }
        if (f != null) {
            val root = f.third.root ?: return Look.Nothing
            if (!open) { open = true; ActivityLog.log("info", "In my own window: ${f.first.pkg} ${f.first.r - f.first.l}x${f.first.b - f.first.t}") }
            lostAt = 0L; note(f.first); return Look.Mine(root)
        }
        val now = SystemClock.uptimeMillis()
        if (!open) {
            // It came up big: this app doesn't do windows. (Right after opening it can still be on its way.)
            val (sw, sh) = svc.realSize(); val big = wins(svc).any { it.first.pkg == target && !small(it.first, sw, sh) }
            if (big && now - askedAt > 2200) { prefs(svc).edit().putStringSet("own_no", stubborn(svc) + target).apply(); back("that app doesn't go in a window"); return Look.Screen }
            if (now - askedAt > 9000) { back("the window didn't come"); return Look.Screen }
            return Look.Nothing
        }
        // Between two pages Android sometimes shows no windows at all for a moment: that says nothing.
        if (wins(svc).none { it.first.pkg.isNotEmpty() }) return Look.Nothing
        if (lostAt == 0L) lostAt = now
        // What she pressed opened something big, over your app: then she goes on in there, and you get your app back afterwards.
        if (now - lostAt > 900 && lostAt - acted < 9000 && WorkOverlay.yours < acted) {
            val (sw, sh) = svc.realSize(); val top = wins(svc).map { it.first }.filter { !small(it, sw, sh) && it.pkg.isNotEmpty() }.maxByOrNull { it.layer }
            if (top != null && top.pkg != behind && top.pkg != svc.packageName && top.pkg != Moments.home(svc)) { back("${top.pkg} opened on the whole screen"); return Look.Screen }
        }
        // On some phones your app slides over her window as soon as you touch it (Samsung keeps small windows on top). Then it comes back when your finger is off.
        // (Without having felt a touch: a try or two. You can also have put it away.)
        val front = wins(svc).map { it.first }.filter { it.pkg.isNotEmpty() }.maxByOrNull { it.layer }?.pkg
        if (!Samsung.isSamsung && front == behind && rescues < (if (lostAt - WorkOverlay.yours < 4000) 5 else 2)) {
            // (A busy phone needs a few seconds to bring it: asking again and again only makes that longer.)
            if (now - WorkOverlay.yours > 1200 && now - rescuedAt > 4000) { rescues++; rescuedAt = now; acted = now; ActivityLog.log("info", "My own window was behind your app, back in front"); again?.invoke() }
            return Look.Nothing
        }
        if (now - lostAt > 2000 && now - rescuedAt > 6000) { open = false; closed = true; show(null); ActivityLog.log("info", "My own window is closed (on the screen now: ${wins(svc).joinToString { (w, _) -> "${w.pkg} ${w.r - w.l}x${w.b - w.t}" }})") }
        return Look.Nothing
    }
    /** Her window is out of sight for a moment (another page is coming up, or your app slid over it): looking only makes sense when it's back. */
    suspend fun present(svc: AgentService) {
        if (!want || !open || whole.isNotEmpty() || panel) return
        for (t in 0 until 90) { if (withContext(Dispatchers.Default) { look(svc) } != Look.Nothing || !open) return; delay(150) }
    }
    /** For her AI, instead of a screen. */
    fun gone() = if (closed) "(Your own window is closed: the app closed it when it was done, or the user put it away. You can't see the user's screen. If the job is done, finish. Otherwise open the app again, once.)"
        else if (want && whole.isEmpty() && !panel && askedAt == 0L) "(You work in a small window of your own, and nothing is open in it yet. The user is using the rest of the screen, so you don't see that. Open the app or settings page you need: it comes in your window.)" else null
    /** For her AI, under every screen. */
    fun size(): String? = if (!open) null else was?.let { "Your own window: x ${it[0]} to ${it[2]}, y ${it[1]} to ${it[3]}. The user is using the rest of the screen: stay inside your window." }
    /** The part of the screen she works on: her window, or null for all of it. */
    fun area(): Rect? = if (!open || panel) null else was?.let { Rect(it[0], it[1], it[2], it[3]) }

    // ---------- Her finger ----------

    private suspend fun quiet(ms: Long, max: Long): Boolean { val end = SystemClock.uptimeMillis() + max; while (SystemClock.uptimeMillis() - WorkOverlay.yours < ms) { if (SystemClock.uptimeMillis() > end) return false; delay(60) }; return true }

    /**
     * May her finger go here? Only inside her window, and not while you're touching the screen: two fingers at once and Android drops yours.
     * Most buttons she presses without a finger, so this is for the few that need one.
     */
    suspend fun finger(svc: AgentService, x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        if (!want || whole.isNotEmpty() || panel) return true
        if (askedAt == 0L || closed) return false
        for (t in 0 until 3) {
            quiet(900, 12_000)
            val w = withContext(Dispatchers.Default) { find(svc) }?.first ?: return false
            fun ok(x: Float, y: Float) = x >= w.l && x < w.r && y >= w.t && y < w.b
            if (!ok(x1, y1) || !ok(x2, y2)) { ActivityLog.log("warn", "My finger stays in my own window"); return false }
            val keys = svc.keyboardTop()
            if (keys == null || keys <= 0 || maxOf(y1, y2) < keys - 8) return true
            delay(1500) // your keyboard lies over it
        }
        return false
    }

    /** One of Android's own panels comes over everything: then she looks at that, until it's gone again. */
    fun panel(on: Boolean) { if (want && whole.isEmpty()) panel = on }
    /** Home and recent apps would take away your app. Null: this isn't her own window, just press it. */
    fun noHome(): String? = if (!want || whole.isNotEmpty()) null else "There's no home screen in your own window. Open the app you need with open_app."

    private fun upButton(n: AccessibilityNodeInfo?, d: Int = 0): AccessibilityNodeInfo? {
        if (n == null || d > 14) return null
        if (n.isClickable && n.isVisibleToUser && n.contentDescription?.let { UP.matches(it.trim()) } == true) return n
        for (i in 0 until n.childCount) upButton(n.getChild(i), d + 1)?.let { return it }
        return null
    }
    private val UP = Regex("(?i)navigate up|back|go back|terug|omhoog|omhoog navigeren")
    /** Words in her window that do nothing when touched: a touch there only puts it in front. */
    private fun still(n: AccessibilityNodeInfo?, w: Win, busy: Boolean = false, d: Int = 0): Rect? {
        if (n == null || d > 25) return null
        val b = busy || n.isClickable || n.isLongClickable || n.isEditable || n.isCheckable
        if (!b && n.childCount == 0 && n.isVisibleToUser && !n.text.isNullOrBlank()) { val r = Rect().also { n.getBoundsInScreen(it) }; if (r.width() > 20 && r.height() > 14 && r.centerX() in (w.l + 8)..(w.r - 8) && r.centerY() in (w.t + 8)..(w.b - 8)) return r }
        for (i in 0 until n.childCount) still(n.getChild(i), w, b, d + 1)?.let { return it }
        return null
    }

    /**
     * Back, in her own window. Android's back key goes to whatever is in front, and that may be your app: so only when it's really hers.
     * Null: not in her own window. Otherwise whether it worked.
     */
    fun goBack(svc: AgentService): Boolean? {
        if (!want || whole.isNotEmpty()) return null
        // One of Android's panels is down: that goes first, whatever lies under it.
        if (panel) { panel = false; return svc.performGlobalAction(if (android.os.Build.VERSION.SDK_INT >= 31) AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE else AccessibilityService.GLOBAL_ACTION_BACK) }
        val f = find(svc) ?: return false
        if (f.third.isFocused) return svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        upButton(f.third.root)?.let { val t = SystemClock.uptimeMillis(); WorkOverlay.ownTouch(t, t + 1500); if (it.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true }
        val g = gen; scope.launch { if (front(svc) && g == gen) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
        return true
    }
    /** Puts her window in front with a touch on a harmless spot, when your hands are off the screen and you aren't typing. */
    private suspend fun front(svc: AgentService): Boolean {
        val f = find(svc) ?: return false; if (f.third.isFocused) return true
        for (t in 0 until 20) { if (svc.keyboardTop() == null) break; delay(500) }
        if (svc.keyboardTop() != null) return false
        val r = still(f.third.root, f.second) ?: return false
        if (!svc.gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 50)) return false
        for (t in 0 until 8) { delay(120); if (find(svc)?.third?.isFocused == true) return true }
        return false
    }

    /**
     * It doesn't work in her own window (too small, or the page wants the whole screen): she puts it away and goes on the way she always did.
     * [reopen]: with the app she was in, so that nobody gets to see yours instead. False when she already had the whole screen.
     */
    suspend fun widen(svc: AgentService, why: String, reopen: Boolean = false): Boolean {
        if (!want || whole.isNotEmpty()) return false
        val g = gen; val t = target; panel = false
        if (open && !closed) close(svc, g)
        if (g != gen) return false
        did = true; back(why)
        if (reopen && t.isNotEmpty()) { svc.packageManager.getLaunchIntentForPackage(t)?.let { runCatching { svc.plainStart(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }; svc.settledScreen(t) }
        return true
    }

    // ---------- The end ----------

    /** The job is over. Done: her window goes. Not done, or something to read: it stays, so you can see how far she got. */
    fun end(svc: AgentService, ok: Boolean, task: String) {
        if (!want) return
        val g = gen; closing = ok && did && whole.isEmpty() && !closed && !LOOKS.containsMatchIn(task)
        if (!ok || !did || LOOKS.containsMatchIn(task)) { clear(); return }
        val to = behind; hurry = false
        tail = scope.launch {
            runCatching {
                if (whole.isNotEmpty()) {
                    // She needed the whole screen: then you get your app back.
                    val pm = svc.packageManager
                    if (to.isNotEmpty() && to != svc.packageName && to != Moments.home(svc) && g == gen && svc.currentPackage() != to) { delay(900); if (g == gen) pm.getLaunchIntentForPackage(to)?.let { svc.plainStart(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                } else if (!closed) { Agent.onMain { if (!Agent.running.value) WorkOverlay.status.value = "putting my window away" }; for (t in 0 until 9) { if (hurry) break; delay(100) }; close(svc, g) }
            }
            if (g == gen) { clear(); Agent.onMain { if (!Agent.running.value) svc.hideOverlay() } }
        }
    }
    /** She's putting her window away: her little bar stays until that's done, because that's also how she notices where you touch. */
    @Volatile var closing = false; private set
    /** The window's own ✕, in the strip along its top edge: pressing that can't end up in your app. */
    private fun cross(svc: AgentService, m: Win): AccessibilityNodeInfo? {
        fun f(n: AccessibilityNodeInfo?, d: Int): AccessibilityNodeInfo? {
            if (n == null || d > 12) return null
            if (n.isClickable && CROSS.matches((n.contentDescription ?: n.text)?.toString()?.trim().orEmpty())) return n
            return (0 until n.childCount).firstNotNullOfOrNull { f(n.getChild(it), d + 1) }
        }
        for (w in runCatching { svc.windows }.getOrNull().orEmpty()) {
            val r = Rect().also { w.getBoundsInScreen(it) }; val p = w.root?.packageName?.toString() ?: continue
            if (p != "com.android.systemui" && p != "android" || r.height() > (m.b - m.t) / 3 || r.left < m.l - 60 || r.right > m.r + 60 || r.bottom < m.t - 160 || r.top > m.t + 60) continue
            f(w.root, 0)?.let { return it }
        }
        return null
    }
    private val CROSS = Regex("(?i)close|close (?:window|app|button|pop-?up(?: view)?)|sluiten|venster sluiten|app sluiten|pop-?up(?:weergave)? sluiten")

    /**
     * Puts her window away. With its own ✕ when it has one. Otherwise with Back, and then only one at a time: the next one not before she has seen
     * what the last one did. On a slow phone a Back too many would close your app. A question ("Discard your changes?") isn't hers to answer: then it stays open.
     */
    private suspend fun close(svc: AgentService, g: Int): Boolean {
        suspend fun left(ms: Long): Boolean { val end = SystemClock.uptimeMillis() + ms; while (SystemClock.uptimeMillis() < end) { if (g != gen) return false; if (find(svc) == null) { delay(400); if (find(svc) == null) return true }; delay(200) }; return false }
        val first = find(svc) ?: run { delay(600); find(svc) } ?: return true
        if (first.second.pkg == SYSTEM && first.third.isFocused) { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); for (t in 0 until 12) { delay(200); if (find(svc)?.second?.pkg != SYSTEM) break } }
        else if (first.second.id != first.first.id && first.second.area < first.first.area * 7 / 10) return false
        cross(svc, first.first)?.let { val t = SystemClock.uptimeMillis(); WorkOverlay.ownTouch(t, t + 1200); if (it.performAction(AccessibilityNodeInfo.ACTION_CLICK) && left(4000)) return true }
        for (k in 0 until 6) {
            if (g != gen) return false
            val f = find(svc) ?: return left(1500)
            if (k > 0 && f.second.id != f.first.id && f.second.area < f.first.area * 7 / 10) return false
            fun print(x: Triple<Win, Win, AccessibilityWindowInfo>) = "${x.first.id} ${x.second.id} ${words(x.third.root)}"
            val was = print(f)
            if (!front(svc) || g != gen) { ActivityLog.log("info", "My own window stays open: it isn't in front"); return false }
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            var new = false
            for (t in 0 until 20) { delay(200); val now = find(svc); if (now == null) return left(1500); if (print(now) != was) { new = true; break } }
            if (!new) { ActivityLog.log("info", "My own window stays open: Back did nothing that I can see"); return false }
            delay(300)
        }
        return find(svc) == null
    }
    /** The first words in a window, to see whether it's another page now. */
    private fun words(n: AccessibilityNodeInfo?, d: Int = 0, out: ArrayList<String> = ArrayList()): String {
        if (n != null && d < 25 && out.size < 12) { (n.text ?: n.contentDescription)?.let { out.add(it.toString().take(40)) }; for (i in 0 until n.childCount) words(n.getChild(i), d + 1, out) }
        return if (d == 0) out.joinToString("|") else ""
    }

    // ---------- Does it work on this phone? ----------

    /** The same things a job needs, one by one, in the settings. Changes nothing. What it says is what really happened. */
    suspend fun tryOut(svc: AgentService, say: (String) -> Unit = {}): String {
        if (!Popup.can(svc)) { set(svc, false); return "This phone has no floating windows, so I can't work in my own. I'll keep using the whole screen." }
        prefs(svc).edit().remove("own_no").apply()
        begin(svc, "", true); val first = behind
        val ok = ArrayList<String>(); val no = ArrayList<String>()
        fun mark(what: String, yes: Boolean) { (if (yes) ok else no).add(what); ActivityLog.log(if (yes) "act" else "warn", "My own window: $what → ${if (yes) "works" else "doesn't work"}") }
        try {
            if (first == "com.android.settings") { return "You're in the settings right now, and I need those to try it. Go to another app or the home screen and ask me once more." }
            say("opening my own window")
            svc.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            val end = SystemClock.uptimeMillis() + 9500
            while (SystemClock.uptimeMillis() < end && !open && whole.isEmpty()) { svc.read(); delay(250) }
            if (!open) { mark("opening a small window", false); set(svc, false); return "I tried, but on your phone the app filled the whole screen instead of a small window. So I'll keep working the way I did. Send a screenshot of this to Claude, then we'll find another way." }
            mark("opening a small window", true)
            val page = svc.settledScreen(maxMs = 4000)
            val a = area()!!; fun rows(s: String) = Regex("@(\\d+),(\\d+)\\s*$", RegexOption.MULTILINE).findAll(s).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
            mark("reading what's in it", rows(page).size >= 4 && rows(page).all { (x, y) -> x in (a.left - 60)..(a.right + 60) && y in (a.top - 60)..(a.bottom + 60) })
            say("scrolling in my own window")
            mark("scrolling in it", ScrollRules.moved(svc.scroll(null, "down")))
            svc.scroll(null, "up", again = false)
            // With a real finger: does it land where she thinks? (Some phones shrink what's in a window.)
            say("tapping in my own window")
            val list = svc.settledScreen(maxMs = 2500)
            val row = Regex("^\\[(\\d+)] .*@(\\d+),(\\d+)$", RegexOption.MULTILINE).findAll(list).filter { "\"" in it.value && "tap}" in it.value && "input" !in it.value && "Search" !in it.value && it.groupValues[3].toInt() in (a.top + a.height() * 35 / 100)..(a.bottom - a.height() / 8) && it.groupValues[2].toInt() in a.left..a.right }.firstOrNull()
            val tapped = row != null && svc.gesture(row.groupValues[2].toFloat(), row.groupValues[3].toFloat(), row.groupValues[2].toFloat(), row.groupValues[3].toFloat(), 60)
            val next = svc.settledScreen(maxMs = 4000, before = list)
            val moved = tapped && open && !Ways.same(next, list); mark("tapping in it", moved)
            if (moved) { say("going back in my own window"); svc.press("back"); val b = svc.settledScreen(maxMs = 4000, before = next); mark("going back in it", open && !Ways.same(b, next)) }
            val (sw, sh) = svc.realSize()
            mark("leaving your own app alone", first.isEmpty() || withContext(Dispatchers.Default) { wins(svc) }.any { it.first.pkg == first && !small(it.first, sw, sh) })
            say("closing my own window")
            val g = gen; mark("closing it again", close(svc, g))
        } finally { clear() }
        // Opening, reading and your own app: without those it makes no sense. The rest she can work around.
        val must = setOf("reading what's in it", "leaving your own app alone"); val works = no.none { it in must } && no.size <= 2
        set(svc, works)
        return if (no.isEmpty()) "It works on your phone: I can open my own window, read, scroll, tap, go back and close it, and your app stays. From now on I do my jobs in there 💜"
        else if (works) "My own window mostly works on your phone. Not everything: ${Lane.list(no)} didn't work. I'll use it, and wait or take the whole screen when I have to."
        else "My own window doesn't work well enough on your phone yet: ${Lane.list(no)} didn't work. So I left it off and keep using the whole screen."
    }

    internal fun reset(c: Context) { gen++; clear(); prefs(c).edit().remove("own").remove("own_no").remove("own_far").commit() }
}
