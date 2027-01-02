package com.avenor.nova

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The "hands" of Nova: an accessibility service that reads what's on screen
 * and taps / types / scrolls on the user's behalf.
 */
class AgentService : AccessibilityService() {

    companion object {
        const val SHIELDED = "Android hides this page of Settings from assistants, so what's on it is your human's to tap. Don't tap it from a picture. Finish: say plainly that you couldn't do it, and which page and which button it is."
        @Volatile
        var instance: AgentService? = null
    }

    /** Elements from the last screen read, indexed by the [id] the AI sees. */
    /** What's on the last screen read. Swapped in one go, so an id never points into a half-read screen. */
    @Volatile private var nodes = ArrayList<AccessibilityNodeInfo>()
    private var reading = ArrayList<AccessibilityNodeInfo>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Agent.init(this)
        Focus.init(this)
        Nudges.schedule(this)
        Dreams.schedule(this)
        Explore.loud(this)
        runCatching { Explore.plan(this) }
        Moments.start(this)
        runCatching { contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, changes) }
        runCatching { val f = android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"); if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(volume, f, android.content.Context.RECEIVER_NOT_EXPORTED) else registerReceiver(volume, f) }
        runCatching { registerReceiver(power, android.content.IntentFilter(Intent.ACTION_POWER_CONNECTED)) }
        runCatching { registerReceiver(charge, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
        runCatching { Watch.soundSince = System.currentTimeMillis(); getSystemService(android.media.AudioManager::class.java).registerAudioDeviceCallback(Watch.sound, android.os.Handler(android.os.Looper.getMainLooper())) }
        runCatching { Watch.places(this) }
        runCatching { BackTap.watch(this) }
        Agent.serviceOn.value = true
        // Android stopped her in the middle of a job: she says so, once. She never just takes over the phone again by herself.
        Agent.background { runCatching { OwnBrain.wake(applicationContext); Recall.warm(applicationContext) } }
        Agent.background { Notebook.interrupted(applicationContext)?.let { t -> Agent.say(t); runCatching { Nudges.notify(applicationContext, "I was halfway", t) } } }
        if (WakeService.enabled(this) && WakeService.instance == null) WakeService.start(this)
        runCatching { registerReceiver(dark, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF)) }
        Routines.schedule(this)
        runCatching { Reminders.schedule(applicationContext) }
        // Routines that came up while the phone was locked run as soon as it's unlocked.
        runCatching {
            val f = android.content.IntentFilter(Intent.ACTION_USER_PRESENT)
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(unlocked, f, android.content.Context.RECEIVER_NOT_EXPORTED) else registerReceiver(unlocked, f)
        }
    }

    private val power = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            runCatching { Explore.plugged(this@AgentService) }
            // In a minute: then it's really charging, and you've probably put it down.
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Agent.background { runCatching { Hobby.maybe(applicationContext) } } }, 60_000)
        }
    }
    /** For "tell me when my battery is at 80%" ([Watch]). */
    private val charge = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) { runCatching { Watch.battery(this@AgentService, i) } }
    }
    private val unlocked = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) { runCatching { Routines.unlocked(this@AgentService) }; runCatching { Visits.awake(this@AgentService) } }
    }
    private val dark = object : android.content.BroadcastReceiver() { override fun onReceive(c: android.content.Context, i: Intent) { runCatching { LockScreen.dark(this@AgentService) } } }
    /** What you change by hand, for [Moments]. */
    private val changes = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(self: Boolean, uri: android.net.Uri?) {
            when (uri?.lastPathSegment) { "accelerometer_rotation" -> "rotate"; "screen_brightness" -> "light"; else -> null }?.let { k -> runCatching { Moments.changed(this@AgentService, k) } }
        }
    }
    private val volume = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) { if (i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) == android.media.AudioManager.STREAM_MUSIC) runCatching { Moments.changed(this@AgentService, "volume") } }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (Teach.active.value) runCatching { Teach.onEvent(this, event) } else runCatching { Helped.onEvent(this, event) }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()?.let { if (it != packageName) { front = it; shownAt = System.currentTimeMillis() } }
            runCatching { Stats.sampleBattery(this) }
            runCatching { Routines.unlocked(this) }
            event.packageName?.toString()?.let { p ->
                runCatching { Focus.onApp(this, p) }
                fun opened() { runCatching { Moments.onApp(this, p) }; runCatching { Watch.app(this, p) } }
                // An app that's closing sometimes speaks up when you're already on her home screen: that isn't opening it. Look again in a moment.
                if (HomeActivity.inFront && p != packageName) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (!HomeActivity.inFront) opened() }, 700) else opened()
            }
            runCatching { Visits.awake(this) }
            runCatching { BackTap.check(this) }
        }
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            if (event.parcelableData == null && pkg != packageName) event.text.joinToString(" ").trim().takeIf { it.isNotEmpty() }?.let { popped = it.take(160) to System.currentTimeMillis() }
            runCatching { Ears.overheard(this, pkg, event.parcelableData as? android.app.Notification, event.text.joinToString(" ")) }
        }
    }

    /** Screenshot as small JPEG (base64), for Gemini to look at. Android 11+. */
    suspend fun screenshotJpeg(): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        // Android allows about one a second: too quick after the last one, then once more.
        return shoot() ?: run { kotlinx.coroutines.delay(1100); shoot() }
    }
    private suspend fun shoot(): String? {
        read(); if (OwnWindow.look(this) == OwnWindow.Look.Nothing) return null
        val mine = OwnWindow.area()
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val out = runCatching {
                        val hw = android.graphics.Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)!!
                        val bmp = hw.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                        result.hardwareBuffer.close()
                        // In her own window: your app is nobody's business, so it's painted black before anyone sees it.
                        if (mine != null) android.graphics.Canvas(bmp).let { c -> c.clipOutRect(mine); c.drawColor(Color.BLACK) }
                        val scale = 1024f / maxOf(bmp.width, bmp.height)
                        val small = android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
                        val bos = java.io.ByteArrayOutputStream()
                        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, bos)
                        android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP)
                    }.getOrNull()
                    if (cont.isActive) cont.resumeWith(Result.success(out))
                }
                override fun onFailure(errorCode: Int) {
                    if (cont.isActive) cont.resumeWith(Result.success(null))
                }
            })
        }
    }
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        runCatching { contentResolver.unregisterContentObserver(changes) }; runCatching { unregisterReceiver(volume) }; runCatching { unregisterReceiver(charge) }
        runCatching { getSystemService(android.media.AudioManager::class.java).unregisterAudioDeviceCallback(Watch.sound) }
        runCatching { unregisterReceiver(dark) }; Visits.leave()
        runCatching { BackTap.unwatch(this) }
        MiniPanel.close()
        Agent.stop()
        hideOverlay()
        instance = null
        Agent.serviceOn.value = false
    }

    // ---------- Reading the screen ----------

    /**
     * The window the user is actually looking at. rootInActiveWindow can lag behind
     * or point at the wrong window, so look through all windows (skipping Nova's own overlays).
     */
    @Volatile private var blindSince = 0L
    @Volatile private var front = ""
    /**
     * A page of Settings that stays unreadable: Android keeps it from assistants on purpose (its Privacy page, where it warns about apps
     * with full access). She doesn't go around that by tapping from a picture: that page is her human's.
     */
    fun shielded(): Boolean = blindSince > 0L && System.currentTimeMillis() - blindSince > 2500 && (front.contains("settings") || front.contains("permissioncontroller"))

    private fun screenRoot(): AccessibilityNodeInfo? {
        when (val l = OwnWindow.look(this)) { is OwnWindow.Look.Mine -> return l.root; OwnWindow.Look.Nothing -> return null; OwnWindow.Look.Screen -> Unit }
        val ws = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
        val pick = ws.firstOrNull { it.isActive } ?: ws.firstOrNull { it.isFocused }
            ?: ws.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
        return pick?.root ?: rootInActiveWindow
    }

    /** Waits until [ready] is true for the screen (at most [maxMs]) and returns it, or null. */
    suspend fun waitFor(maxMs: Long, ready: (String) -> Boolean): String? {
        val end = System.currentTimeMillis() + maxMs
        while (true) {
            val now = read()
            if (ready(now)) return now
            if (System.currentTimeMillis() > end) return null
            kotlinx.coroutines.delay(200)
        }
    }

    /**
     * Runs [open] (which should bring up another page) and makes sure a new page really appears:
     * if the old one is still there, home first and once more.
     */
    suspend fun arrive(open: () -> String): String {
        OwnWindow.calm(this)
        // The quick panel still hangs over everything (on a busy phone it can come seconds late): a page opened now would stay hidden under it.
        if (Build.VERSION.SDK_INT >= 31 && currentPackage() == "com.android.systemui") { performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE); for (t in 0 until 10) { kotlinx.coroutines.delay(150); if (currentPackage() != "com.android.systemui") break } }
        val before = read(); val home = Moments.home(this)
        fun blank(s: String) = s.startsWith("(") || s.contains("(no readable elements)")
        fun atHome(s: String) = home != null && s.lineSequence().first().contains("($home)") && (home != packageName || HomeActivity.inFront) // her own app isn't her home screen
        val t0 = System.currentTimeMillis()
        val r = open(); val page = r.startsWith("Opened") // then the home screen is never the answer
        fun fresh(s: String) = s != before && !blank(s) && !(page && atHome(s))
        var got = waitFor(2500, ::fresh) != null
        // A slow phone isn't a missing page: as long as Android hasn't shown anything new, it's still on its way.
        // (Pressing Home here used to throw away the page that was almost there, on a phone that needed 3 to 5 seconds.)
        if (!got && page && shownAt < t0) got = waitFor(4500, ::fresh) != null
        if (!got) {
            press("home"); waitFor(2000, ::atHome); kotlinx.coroutines.delay(400)
            val was = read()
            open()
            waitFor(if (page) 6000 else 2500) { it != was && !blank(it) && !(page && atHome(it)) }
        }
        settledScreen(maxMs = 1500)
        // An older Home press came after all: it's being opened again (see startActivity).
        if (page && atHome(read())) { waitFor(4000) { !blank(it) && !atHome(it) }; settledScreen(maxMs = 1500) }
        return r
    }
    /** When Android last put something else in front. */
    @Volatile private var shownAt = 0L

    /** Android's "Font size added to Quick Settings" bubble covers the page she just changed: close it. True if it was there. */
    private fun closeTip(): Boolean {
        val there = readScreen().let { it.lines().size < 8 && it.contains("added to Quick Settings", true) }
        // Once per bubble: a second "back" while it's still fading would close the page under it.
        if (there && System.currentTimeMillis() - tipClosedAt > 5000) { tipClosedAt = System.currentTimeMillis(); press("back") }
        return there
    }
    private var tipClosedAt = 0L

    /** Where the slider called [name] is now, in %. */
    fun sliderAt(name: String): Int? {
        if (closeTip()) return null // look again in a moment
        return sliderNode(name)?.rangeInfo?.let { sliderPercent(it) } // (closeTip has just read the screen)
    }

    /** The slider called [name]; or a page's only slider, when the page is about [name] and nothing says it's another one. */
    private fun sliderNode(name: String): AccessibilityNodeInfo? {
        fun lbl(x: AccessibilityNodeInfo) = (x.contentDescription?.toString() ?: x.text?.toString() ?: rowLabel(x)).orEmpty()
        val all = nodes.filter { x -> x.rangeInfo?.let { it.max > it.min } == true }
        all.firstOrNull { lbl(it).contains(name, true) }?.let { return it }
        // Samsung's Display page has a brightness slider AND a "Font size" row: never take that slider for this one.
        val other = Regex("(?i)bright|volume|zoom|contrast")
        fun said(n: AccessibilityNodeInfo) = (n.text ?: n.contentDescription)?.toString().orEmpty()
        return all.singleOrNull()?.takeIf { !other.containsMatchIn(lbl(it)) && nodes.any { n -> said(n).contains(name, true) } && (name.equals("brightness", true) || nodes.none { n -> said(n).contains("brightness", true) }) }
    }

    /** One notch up or down, the way a screen reader does it. */
    fun stepSlider(name: String, up: Boolean): Boolean {
        readScreen()
        return sliderNode(name)?.performAction(if (up) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
    }

    /** Package of the app on screen right now. */
    fun currentPackage(): String? = screenRoot()?.packageName?.toString()

    /**
     * Waits until the screen stops changing (and, after opening an app, until that app
     * is really in front), then reads it. Much more reliable than a fixed pause.
     */
    suspend fun settledScreen(expectPkg: String? = null, maxMs: Long = if (expectPkg != null) 4000 else 2200, before: String? = null): String {
        val start = System.currentTimeMillis()
        var last = ""
        var stableCount = 0
        suspend fun front() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { currentPackage() }
        val startPkg = if (expectPkg != null) front() else null
        kotlinx.coroutines.delay(120)
        while (true) {
            val now = read()
            val pkg = if (expectPkg != null) front() else null
            val pkgOk = expectPkg == null || pkg == expectPkg
            // Still exactly the screen from before the action: it may not have reacted yet, so give it a moment.
            // (Found on the test phone: she read the old page, thought nothing happened and went looking elsewhere.)
            // (A slow page took longer than the 1.1 seconds she used to give it, and she lost her way.)
            val notYet = before != null && Ways.same(now, before) && System.currentTimeMillis() - start < maxMs - 200
            if (pkgOk && now == last && !notYet && !now.startsWith("(") && !now.contains("(no readable elements)")) stableCount++ else stableCount = 0
            // The app she opened isn't in front yet and nothing else is either: a slow phone is still starting it.
            // (Found on the test phone: after 4 seconds she read the old screen and thought it hadn't opened.)
            val starting = expectPkg != null && startPkg != expectPkg && pkg == startPkg
            if (stableCount >= 1 || System.currentTimeMillis() - start > if (starting) maxOf(maxMs, 8000L) else maxMs) return now
            last = now
            kotlinx.coroutines.delay(180)
        }
    }

    /**
     * Reads the screen away from the main thread. An app that is slow to answer used to hold up all of Nova with it:
     * she couldn't feel a touch until it was done. (Found on the test phone: 5 seconds deaf while exploring.)
     */
    suspend fun read(): String { OwnWindow.present(this); return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { readScreen() } }

    @Synchronized
    fun readScreen(): String {
        reading = ArrayList(); val shown = ArrayList<Pilot.Companion.Raw>()
        val root = screenRoot() ?: run { nodes = reading; raws = shown; if (blindSince == 0L) blindSince = System.currentTimeMillis()
            return OwnWindow.gone() ?: if (shielded()) "($SHIELDED)" else "(The screen can't be read right now. Try waiting or pressing back.)" }
        blindSince = 0L
        val sb = StringBuilder()
        val pkg = root.packageName?.toString()
        sb.append("Current app: ").append(appLabel(pkg)).append('\n')
        if (pkg == packageName) sb.append("(This is Nova's own app. To work in another app, open it first.)\n")
        if (pkg != packageName) sb.append(runCatching { Split.note(this, pkg) }.getOrDefault(""))
        seen.clear(); glass = realSize()
        walk(root, sb, null, shown)
        nodes = reading; raws = shown
        if (nodes.isEmpty()) sb.append("(no readable elements)\n")
        val dm = resources.displayMetrics
        val (sw, sh) = realSize()
        sb.append("Screen size: ${sw}x$sh"); OwnWindow.size()?.let { sb.append('\n').append(it) }
        return if (sb.length > 10_000) sb.substring(0, 10_000) + "\n…(cut)" else sb.toString()
    }

    /** The same screen the way her own eyes ([Pilot]) look at it. Belongs to the last [readScreen]. */
    @Volatile internal var raws: List<Pilot.Companion.Raw> = emptyList(); private set
    /** Labels already listed (with rough position), so the same thing isn't listed twice. */
    private val seen = HashSet<String>()
    @Volatile private var glass = 0 to 0
    /** The last short message that popped up over an app (a toast), and when: "Added to basket". */
    @Volatile private var popped = "" to 0L
    fun popup(since: Long): String = popped.let { if (it.second >= since) it.first else "" }

    /** Short type names: fewer words for the AI to read, so it answers faster. */
    private fun shortType(cls: CharSequence?): String = when (val c = cls?.toString()?.substringAfterLast('.') ?: "") {
        "TextView", "AppCompatTextView" -> "Text"
        "ImageView", "AppCompatImageView" -> "Image"
        "ImageButton", "AppCompatImageButton", "Button", "AppCompatButton", "MaterialButton" -> "Button"
        "EditText", "AppCompatEditText", "AutoCompleteTextView" -> "Field"
        "View", "ViewGroup", "FrameLayout", "LinearLayout", "RelativeLayout", "ConstraintLayout", "CardView" -> "Box"
        "RecyclerView", "ListView", "ScrollView", "HorizontalScrollView", "NestedScrollView", "ViewPager" -> "List"
        "CheckBox", "Switch", "SwitchCompat", "SwitchMaterial", "ToggleButton", "RadioButton" -> "Toggle"
        else -> c.ifEmpty { "Box" }
    }

    /** [named]: the name already given to the row this is in, so the row's own title isn't listed a second time. */
    private fun walk(n: AccessibilityNodeInfo, sb: StringBuilder, named: String?, shown: ArrayList<Pilot.Companion.Raw>) {
        if (!n.isVisibleToUser) return
        var rowName = named
        val text = n.text?.toString()?.trim()?.replace("\n", if (n.isEditable) " / " else " ")
        val desc = n.contentDescription?.toString()?.trim()?.replace('\n', ' ')
        val hint = n.hintText?.toString()?.trim()
        val range = n.rangeInfo?.takeIf { it.max > it.min }
        val useful = n.isClickable || n.isEditable || n.isScrollable || n.isCheckable || range != null ||
            !text.isNullOrEmpty() || !desc.isNullOrEmpty()

        val r = Rect().also { n.getBoundsInScreen(it) }
        val dm = resources.displayMetrics
        // The whole glass, not Android's "usable" part: "Added to your basket" sits right at the bottom edge. (In her big exam she never saw it and added the jacket three times.)
        val onScreen = r.width() > 1 && r.height() > 1 && r.bottom > 0 && r.right > 0 && r.top < maxOf(glass.second, dm.heightPixels) && r.left < maxOf(glass.first, dm.widthPixels)
        val interactive = n.isClickable || n.isEditable || n.isScrollable || n.isCheckable
        val key = (text.orEmpty() + "|" + desc.orEmpty()) + "@" + r.centerX() / 24 + "," + r.centerY() / 24
        // Plain text that repeats a label already listed at the same spot adds nothing.
        val duplicate = !interactive && key in seen

        if (useful && onScreen && !duplicate && reading.size < 300 && !interactive && range == null && desc.isNullOrEmpty() && named != null && text == named) {
            reading.add(n) // still findable by name, just not worth a second line for the AI to read
        } else if (useful && onScreen && !duplicate && reading.size < 300) {
            seen.add(key)
            val id = reading.size; var row = ""
            reading.add(n)
            sb.append('[').append(id).append("] ")
            sb.append(if (range != null) "Slider" else shortType(n.className))
            if (!text.isNullOrEmpty()) sb.append(" \"").append(text.take(if (n.isPassword) 90 else if (n.isEditable) 1000 else if (interactive) 90 else 300)).append('"')
            if (!desc.isNullOrEmpty() && desc != text) sb.append(" (").append(desc.take(90)).append(')')
            // A bare switch or icon button says nothing on its own: name it after the row it sits in.
            if (text.isNullOrEmpty() && desc.isNullOrEmpty() && (n.isCheckable || n.isClickable || range != null)) rowLabel(n)?.let { row = it.take(60); rowName = it.takeIf { l -> l.length <= 60 }; sb.append(" for \"").append(it.take(60)).append('"') }
            if (n.isEditable && !hint.isNullOrEmpty() && hint != text) sb.append(" hint:\"").append(hint.take(60)).append('"')
            val flags = buildList {
                if (n.isClickable) add("tap")
                if (n.isLongClickable) add("hold")
                if (n.isEditable) add("input")
                if (n.isScrollable) add(when (axisOf(n)) { "horizontal" -> "scroll↔"; "vertical" -> "scroll↕"; else -> "scroll" })
                if (n.isSelected) add("selected")
                if (n.isCheckable) add(if (n.isChecked) "checked" else "unchecked")
                if (n.isFocused) add("focused")
                if (!n.isEnabled) add("disabled")
                if (range != null) add("at ${sliderPercent(range)}%")
            }
            if (flags.isNotEmpty()) sb.append(" {").append(flags.joinToString(",")).append('}')
            sb.append(" @").append(r.centerX()).append(',').append(r.centerY()).append('\n')
            val f = (if (n.isClickable) Pilot.TAP else 0) or (if (n.isLongClickable) Pilot.LONG else 0) or (if (n.isEditable) Pilot.INPUT else 0) or (if (n.isScrollable) Pilot.SCROLL else 0) or (if (n.isSelected) Pilot.SELECTED else 0) or
                (if (!n.isCheckable) 0 else if (n.isChecked) Pilot.CHECKED else Pilot.UNCHECKED) or (if (n.isFocused) Pilot.FOCUSED else 0) or (if (n.isEnabled) 0 else Pilot.OFF) or (if (n.isPassword) Pilot.SECRET else 0)
            val own = if (interactive) n.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.trim()?.take(40).orEmpty() else ""
            shown.add(Pilot.Companion.Raw(id, if (range != null) "Slider" else shortType(n.className), if (n.isPassword) "" else text.orEmpty().take(90), if (desc == text) "" else desc.orEmpty().take(90), row, if (n.isEditable) hint.orEmpty().take(60) else "", own, f, r.left, r.top, r.right, r.bottom))
        }
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, sb, rowName, shown) }
    }

    /**
     * A name for a bare switch or button: first its own inner text, then the row it sits in
     * (e.g. "Dark theme" for its switch). Never climbs into a list, or every row would get the list's first name.
     */
    private fun rowLabel(n: AccessibilityNodeInfo): String? {
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> firstText(c, n, 1)?.let { return it } }
        var p = n.parent
        repeat(2) {
            val row = p ?: return null
            if (row.isScrollable || row.childCount > 4) return null
            firstText(row, n, 0)?.let { return it }
            p = row.parent
        }
        return null
    }

    private fun firstText(n: AccessibilityNodeInfo, skip: AccessibilityNodeInfo, depth: Int): String? {
        if (depth > 4 || n == skip) return null
        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> firstText(c, skip, depth + 1)?.let { return it } }
        return null
    }

    // ---------- Actions ----------

    private fun node(id: Int): AccessibilityNodeInfo? = nodes.getOrNull(id)

    /** Is element [id] on the last screen a text field? */
    fun editable(id: Int): Boolean = node(id)?.isEditable == true

    suspend fun click(id: Int, long: Boolean = false): String {
        val n = node(id) ?: return "No element [$id] on the last screen."
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var c: AccessibilityNodeInfo? = n
        while (c != null && !(if (long) c.isLongClickable else c.isClickable)) c = c.parent
        if (AppsTest.lookOnly) for (x in listOfNotNull(n, c)) AppsTest.refuse(fullLabel(x), x.viewIdResourceName, long)?.let { return it }
        // Nothing is bought without your yes, whatever her AI wants.
        Wallet.check(this, listOfNotNull(n, c).map(::fullLabel))?.let { return it }
        val r = Rect().also { n.getBoundsInScreen(it) }
        // Android itself tells other windows "touched outside" when a button is pressed this way: that's her, not you.
        val from = android.os.SystemClock.uptimeMillis()
        WorkOverlay.ownTouch(from, from + 5000)
        OwnWindow.acts()
        val pressed = c != null && c.performAction(action)
        WorkOverlay.ownTouch(from, android.os.SystemClock.uptimeMillis() + 800)
        if (pressed) { WorkOverlay.touch(r.exactCenterX(), r.exactCenterY()); return "Done." }
        val search = !long && Smarts.searchButton(fullLabel(n)) && !n.isEditable
        val was = if (search) read() else ""
        if (!gesture(r.centerX().toFloat(), r.centerY().toFloat(), r.centerX().toFloat(), r.centerY().toFloat(), if (long) 700 else 60)) return "Couldn't tap it."
        if (!search) return "Done (tapped its position)."
        // Did the search start? Not while the words, the cursor and the button are all still there. Then once more, and
        // then the keyboard's own search key, which does the same.
        fun typing() = focusedInput()?.let { it.isFocused && !it.isPassword && !it.text.isNullOrBlank() && !it.isShowingHintText } ?: false
        suspend fun started() = waitFor(1500) { !Ways.still(it, was) && !(typing() && nodes.any { b -> Smarts.searchButton(fullLabel(b)) && !b.isEditable }) } != null
        if (!typing() || started()) return "Done (tapped its position)."
        nodes.firstOrNull { Smarts.searchButton(fullLabel(it)) && !it.isEditable }?.let { b ->
            b.getBoundsInScreen(r)
            if (gesture(r.centerX().toFloat(), r.centerY().toFloat(), r.centerX().toFloat(), r.centerY().toFloat(), 90) && started()) return "Done (tapped its position, the second time it worked)."
        }
        if (typing() && pressEnter().startsWith("Pressed") && started()) return "Done (the button didn't react, so I used the keyboard's search key)."
        return "Tapped it twice and pressed the keyboard's search key, but the search didn't start. Try a suggestion under the search box instead."
    }

    /**
     * Without any AI (fast, and works offline): opens the settings page for a switch, flips it and checks it.
     * Found on the test phone: airplane mode sits on the 2nd page of quick settings, she wandered for minutes,
     * and once it was on she couldn't think any more to turn it back off.
     */
    suspend fun quickSwitch(names: List<String>, want: Boolean, again: Boolean = true): String {
        val word = if (want) "on" else "off"
        // With "Do not disturb" access it needs no screen at all, so it also works while the phone is locked.
        if (names.contains("do not disturb")) Focus.setSilence(this, want)?.let { return it }
        if (names.contains("dark theme") && Samsung.isSamsung) lightOrDark(want, Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS), ::isDark)?.let { return it }
        // Android says itself whether Wi-Fi is on: nothing to open when it's already how you want it.
        if (names.contains("wifi")) runCatching { android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.WIFI_ON) }.getOrNull()?.let { if ((it == 1 || it == 2) == want) return "Wi-Fi was already $word." }
        // The same for auto-rotate; and afterwards it's the phone itself that says whether it worked.
        fun turns(): Boolean? = if (!names.contains("rotate")) null else runCatching { android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.ACCELEROMETER_ROTATION) == 1 }.getOrNull()
        if (turns() == want) return "Auto-rotate was already $word."
        val page = when {
            names.contains("airplane") -> android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS
            names.contains("bluetooth") -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
            // Samsung: "Connections" has the Wi-Fi switch right on it.
            names.contains("wifi") -> if (Samsung.isSamsung) android.provider.Settings.ACTION_WIRELESS_SETTINGS else android.provider.Settings.ACTION_WIFI_SETTINGS
            names.contains("location") -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
            // Its own page where the phone has one (Android 10+); Samsung has it on the Display page.
            names.contains("dark theme") -> Intent("android.settings.DARK_THEME_SETTINGS").resolveActivity(packageManager)?.let { "android.settings.DARK_THEME_SETTINGS" } ?: android.provider.Settings.ACTION_DISPLAY_SETTINGS
            names.contains("battery saver") -> android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
            names.contains("hotspot") -> "android.settings.TETHER_SETTINGS"
            else -> null
        }
        // On a settings page the switch's row says e.g. "Use Wi‑Fi" or "Airplane mode".
        val rowNames = names + when {
            names.contains("wifi") -> listOf("use wi")
            names.contains("bluetooth") -> listOf("use bluetooth")
            names.contains("location") -> listOf("use location")
            names.contains("battery saver") -> listOf("use battery saver")
            names.contains("hotspot") -> listOf("use wi-fi hotspot", "use wi‑fi hotspot", "mobile hotspot")
            else -> emptyList()
        }
        if (page != null) {
            val t0 = System.currentTimeMillis()
            val ok = runCatching { startActivity(Intent(page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }.isSuccess
            if (ok) {
                // As soon as the page shows the switch (it used to be a fixed 1.5s). A slow phone may take its time: it's only missing once the page is really there.
                kotlinx.coroutines.delay(400)
                val home = Moments.home(this)
                fun there(s: String) = !s.startsWith("(") && !s.contains("(no readable elements)") && !(home != null && s.lineSequence().first().contains("($home)"))
                var seen = ""; var same = 0
                while (System.currentTimeMillis() - t0 < 9000) {
                    val now = read()
                    if (there(now) && (shownAt >= t0 || System.currentTimeMillis() - t0 > 2500)) {
                        flipOnScreen(rowNames, want)?.let { return it }
                        if (now == seen && ++same >= 2) break // the page is complete, and it isn't in sight
                    }
                    if (now != seen) same = 0
                    seen = now; kotlinx.coroutines.delay(300)
                }
                // Back on the home screen: an old Home press came late and took the page away. Once more.
                if (again && home != null && currentPackage() == home) return quickSwitch(names, want, false)
                // The Wi-Fi page fills in slowly, and its switch is at the top: wait for it instead of scrolling past it.
                if (names.contains("wifi")) repeat(4) { kotlinx.coroutines.delay(600); read(); flipOnScreen(rowNames, want)?.let { return it } }
                // Android has the hotspot's own switch one page further; Samsung right here.
                if (names.contains("hotspot")) { if (listOf("Wi‑Fi hotspot", "Wi-Fi hotspot", "Mobile Hotspot").any { findAndClick(it, searchList = false).startsWith("Done") }) { kotlinx.coroutines.delay(900); read(); flipOnScreen(rowNames, want)?.let { return it } } }
                // Further down the page (airplane mode is below the other network rows).
                if (OwnWindow.want) further(rowNames, want)?.let { return it }
                else if (scroll(null, "down").startsWith("S")) { kotlinx.coroutines.delay(500); flipOnScreen(rowNames, want)?.let { return it } }
            }
        }
        if (names.contains("wifi")) return "I couldn't find that switch."
        // Otherwise: quick settings. It reopens on the last page used: look there first, then back to page 1, then forward, and look at every page.
        // (Found on the test phones: she swiped three times back without looking, a slow phone lost a swipe, and she missed the switch.)
        val before = read()
        // A busy phone sometimes says yes and nothing comes down (seen on the test phones): then she'd be looking for the switch on the screen behind it.
        for (k in 1..3) {
            press("quick_settings"); var down = false
            for (t in 0 until 12) { kotlinx.coroutines.delay(250); read(); if (currentPackage() == "com.android.systemui") { down = true; break } }
            if (down) break else ActivityLog.log("info", "The quick panel didn't come down")
        }
        settledScreen(null, 4000, before)
        val dm = resources.displayMetrics
        fun nr(s: String) = Regex("(?i)page (\\d+) of (\\d+)").find(s)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        /** Turns a page and waits until it has really turned. False when there's no page that way. */
        suspend fun turn(forward: Boolean): Boolean {
            val was = read(); val at = nr(was)
            if (at != null && at.first == (if (forward) at.second else 1)) return false
            val (a, b) = if (forward) 0.85f to 0.15f else 0.15f to 0.85f
            repeat(2) {
                gesture(dm.widthPixels * a, dm.heightPixels * 0.35f, dm.widthPixels * b, dm.heightPixels * 0.35f, 250)
                for (t in 0 until 7) { kotlinx.coroutines.delay(200); val now = read(); if (if (at != null) nr(now)?.let { it != at } == true else !Ways.same(now, was)) { kotlinx.coroutines.delay(250); return true } }
            }
            return false
        }
        var r = flipOnScreen(names, want)
        for (back in 0 until 5) { if (r != null || !turn(forward = false)) break; r = flipOnScreen(names, want) }
        for (on in 0 until 6) { if (r != null || !turn(forward = true)) break; r = flipOnScreen(names, want) }
        press("back"); kotlinx.coroutines.delay(300); if (!OwnWindow.want || OwnWindow.whole.isNotEmpty()) press("back")
        if (turns() == want) return "Turned Auto-rotate $word."
        // The panel came too late or a swipe went missing: once more. (Never after a tap: that could turn it straight back.)
        if (r == null && again) { ActivityLog.log("info", "The ${names.first()} switch wasn't in the quick panel, once more"); kotlinx.coroutines.delay(800); return quickSwitch(names, want, false) }
        return r ?: "I couldn't find that switch."
    }

    /** Power saving (battery saver) is on. On many phones it holds dark mode on. */
    internal fun powerSaving() = getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true

    /** One of several to choose from (a radio button): picking it never turns anything off. */
    fun isChoice(id: Int): Boolean {
        fun radio(x: AccessibilityNodeInfo, d: Int): Boolean = x.className?.contains("RadioButton") == true || (d < 3 && (0 until x.childCount).any { i -> x.getChild(i)?.let { radio(it, d + 1) } == true })
        return node(id)?.let { radio(it, 0) } == true
    }

    internal fun isDark() = applicationContext.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

    /**
     * On a Samsung dark mode isn't a switch: the Display page shows two pictures, "Light" and "Dark", and you pick one.
     * (Her test on a real S23 FE: 100 seconds of looking for a switch.) [dark]: what the phone itself says.
     */
    internal suspend fun lightOrDark(want: Boolean, page: Intent, dark: () -> Boolean): String? {
        val word = if (want) "on" else "off"
        if (dark() == want) return "Dark mode was already $word."
        if (runCatching { startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }.isFailure) return null
        fun pick(w: String): AccessibilityNodeInfo? { val re = Regex("(?i)^$w(?: mode| theme)?(?:,.*)?$"); return nodes.firstOrNull { it.isVisibleToUser && re.matches((it.text ?: it.contentDescription)?.toString()?.trim().orEmpty()) } }
        // Both have to be there, or it's some other page.
        if (waitFor(5000) { pick("light") != null && pick("dark") != null } == null) return null
        settledScreen(maxMs = 1500) // was the page open already? Then this is the old one, about to be swapped for a new one
        for (way in 0..1) {
            waitFor(3000) { pick("light") != null && pick("dark") != null }
            val n = pick(if (want) "dark" else "light") ?: return null
            var c: AccessibilityNodeInfo? = n
            for (up in 0 until 4) { if (c == null || c.isClickable || c.isScrollable) break; c = c.parent }
            val r = Rect().also { n.getBoundsInScreen(it) }
            // First the button itself, then a finger on its name.
            if (way == 1 || c?.isClickable != true || !c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)
            for (t in 0 until 14) { kotlinx.coroutines.delay(250); if (dark() == want) return "Turned dark mode $word." }
        }
        return null
    }

    /** The state of the switch called [text] on this screen, or null if it isn't a switch (or isn't there). */
    fun switchCalled(text: String): Boolean? {
        readScreen()
        val i = nodes.indexOfFirst { n -> (n.text ?: n.contentDescription)?.toString()?.trim().equals(text.trim(), true) }
        if (i < 0) return null
        switchState(i)?.let { return it }
        var p = nodes[i].parent
        var up = 0
        while (p != null && !p.isClickable && !p.isScrollable && up < 3) { p = p.parent; up++ }
        val row = p?.takeIf { it.isClickable && !it.isScrollable } ?: return null
        fun find(x: AccessibilityNodeInfo, d: Int): AccessibilityNodeInfo? {
            if (x.isCheckable) return x
            if (d >= 3) return null
            for (k in 0 until x.childCount) x.getChild(k)?.let { c -> find(c, d + 1)?.let { return it } }
            return null
        }
        return find(row, 0)?.isChecked
    }

    /** A switch somewhere in Settings, by hand: its page, then down the list until it's there. Null when this phone has it elsewhere. */
    suspend fun settingsSwitch(name: String, want: Boolean): String? {
        lastFind = "" // not the note about some earlier switch
        val row = SettingsPages.row(name) ?: return findSetting(name, want)
        // Last time she looked through all the pages in her small window, and had to search for it after all: not twice.
        if (OwnWindow.far(this, name)) OwnWindow.widen(this, "that switch is easier to find on the whole screen")
        val small = OwnWindow.want && OwnWindow.whole.isEmpty()
        for (page in row.pages) {
            val opened = arrive { Skills.run(this, "open_settings", org.json.JSONObject().put("page", page)) }
            if (!opened.startsWith("Opened the") || opened.startsWith("Opened the main")) continue
            settledScreen(maxMs = 1500)
            var unfolded = false
            val folds = row.unfold.split('|').filter { it.isNotEmpty() }.toMutableList()
            // (In her small window a page is three times as long. She stops at its end, or when it takes too long.)
            val until = System.currentTimeMillis() + 18_000
            for (t in 0..(if (small) 20 else 5)) {
                flipOnScreen(row.labels, want, titles = true)?.let { first ->
                    // Some switches (inverted colors) redraw the whole phone: only look again when it has calmed down, no second tap.
                    var r = first
                    if (!first.startsWith("Turned") && !first.contains(" already ")) for (k in 0 until 8) {
                        kotlinx.coroutines.delay(500)
                        // Something else came up in front of it: open the page again and look there.
                        if (k == 2) { arrive { Skills.run(this, "open_settings", org.json.JSONObject().put("page", page)) }; settledScreen(maxMs = 1500) }
                        if (flipOnScreen(row.labels, want, titles = true, look = true) == "yes") { r = "Turned"; break }
                    }
                    if (r === first && !r.startsWith("Turned") && !r.contains(" already ")) ActivityLog.log("warn", "$name: $first")
                    return if (r.startsWith("Turned")) "Turned $name ${if (want) "on" else "off"}." else if (r.contains(" already ")) "${name.replaceFirstChar { it.uppercase() }} ${if (name.endsWith("s") && !name.endsWith("ss")) "were" else "was"} already ${if (want) "on" else "off"}." else null }
                if (Samsung.isSamsung && page == "sound" && !unfolded && findAndClick("System sound", searchList = false).startsWith("Done")) { unfolded = true; settledScreen(maxMs = 1500); continue }
                val hit = folds.indexOfFirst { findAndClick(it, searchList = false).startsWith("Done") }
                if (hit >= 0) { folds.subList(0, hit + 1).clear(); settledScreen(maxMs = 1500); continue }
                if (t > 4 && System.currentTimeMillis() > until) break // (never with a piece in sight that she hasn't looked at)
                val was = read()
                val m = scroll(null, "down", again = false)
                if (!ScrollRules.moved(m)) break
                settledScreen(null, 1200, before = was)
            }
            // Not on its own page, as far as she can see in her small window: no more pages in there, but again from the start on the whole screen.
            if (small) { OwnWindow.far(this, name, true); OwnWindow.widen(this, "I couldn't find it in there"); return settingsSwitch(name, want) }
        }
        if (row.hidden.isNotEmpty()) {
            arrive { Skills.run(this, "open_settings", org.json.JSONObject().put("page", row.pages.first())) }
            return "Android doesn't let assistants touch that switch, so this one is yours: I've opened the page, tap \"${row.hidden}."
        }
        return findSetting(name, want) // this phone keeps it somewhere else
    }

    /** What the last search came up with when she wasn't sure which one was meant: for her AI. */
    @Volatile var lastFind = ""

    /**
     * Any switch in Settings, by hand: search for it, go there, flip it, check it. Only when one result is clearly the one.
     * Null when it isn't: then the results are still open, and [lastFind] has the closest.
     */
    suspend fun findSetting(name: String, want: Boolean): String? {
        lastFind = ""
        if (Finder.CAREFUL.containsMatchIn(name)) return null
        for (q in Finder.queries(name)) {
            val r = searchSettings(q)
            if (!r.startsWith("Searched")) return null
            if ("nothing came up" in r) continue
            settledScreen(maxMs = 1200) // more results can still be coming in
            val page = read(); val hits = Finder.hits(page)
            val h = Finder.best(name, hits)
            if (h == null) { Finder.close(name, hits).let { if (it.isNotEmpty()) lastFind = "You searched the settings for \"$q\"; the results are open now. The closest: $it." }; if (lastFind.isNotEmpty()) return null; continue }
            if (Finder.CAREFUL.containsMatchIn(h.title) || Smarts.sideSwitch(h.title, "", name) != null) return null
            // "Remove animations" on is what "animations off" means.
            val to = if (Smarts.upsideDown(h.title, name)) !want else want
            ActivityLog.log("info", "Found by searching: \"${h.title}\"" + if (h.path.isEmpty()) "" else " (${h.path})")
            lastFind = "You searched the settings for \"$q\" and found \"${h.title}\"${if (h.path.isEmpty()) "" else " (${h.path})"}, but couldn't flip it by hand."
            // Its switch is right there in the results: no need to go anywhere.
            if (h.switch != null) setCheck(h.title, to) { node(h.switch)?.takeIf { it.isCheckable } ?: nodes.firstOrNull { it.isCheckable && rowLabel(it).equals(h.title, true) } }.let { return it }
            click(h.id)
            if (waitFor(4000) { !Ways.still(it, page) && !it.startsWith("(") && !it.contains("(no readable elements)") } == null && shielded())
                return "Android doesn't let assistants touch that switch, so this one is yours: I've opened the page, tap \"${h.title}\"."
            // The page jumps to the right row by itself, a moment after it opens: no scrolling needed.
            waitFor(2500) { "settings.intelligence" !in it && "\"${h.title}\"" in it }
            settledScreen(maxMs = 1200)
            for (t in 0..3) {
                flipOnScreen(listOf(h.title.lowercase()), to, titles = true)?.let { if (it.startsWith("Turned") || it.contains(" already ")) return said(h.title, to, it.startsWith("Turned")); return null }
                // It has a page of its own, with one switch on it: "Use …", or on a Samsung just "On" or "Off".
                val all = nodes.filter { it.isCheckable && it.isVisibleToUser && it.className?.contains("Radio") != true }.distinctBy { x -> Rect().also { x.getBoundsInScreen(it) }.centerY() / 24 }
                if (t == 0 && all.size == 1 && nodes.any { (it.text ?: it.contentDescription)?.toString()?.trim().equals(h.title, true) })
                    setCheck(h.title, to) { read(); nodes.firstOrNull { it.isCheckable && it.isVisibleToUser } }?.let { return it }
                val was = read()
                if (!scroll(null, "down", again = false).startsWith("S") || Ways.still(read(), was)) break
            }
            return null
        }
        return null
    }
    /** A setting with choices ("Touch & hold delay": short, medium, long): search for it, open it, pick [value], look whether it took. Null when it isn't clear. */
    suspend fun findChoice(name: String, value: String): String? {
        lastFind = ""
        if (Finder.CAREFUL.containsMatchIn(name)) return null
        for (q in Finder.queries(name)) {
            val r = searchSettings(q)
            if (!r.startsWith("Searched")) return null
            if ("nothing came up" in r) continue
            settledScreen(maxMs = 1200)
            val page = read(); val hits = Finder.hits(page); val h = Finder.best(name, hits)
            if (h == null) { Finder.close(name, hits).let { if (it.isNotEmpty()) lastFind = "You searched the settings for \"$q\"; the results are open now. The closest: $it." }; if (lastFind.isNotEmpty()) return null; continue }
            if (Finder.CAREFUL.containsMatchIn(h.title)) return null
            ActivityLog.log("info", "Found by searching: \"${h.title}\"" + if (h.path.isEmpty()) "" else " (${h.path})")
            lastFind = "You searched the settings for \"$q\", found \"${h.title}\" and opened it, but its choice \"$value\" wasn't picked yet. Go on from this screen."
            click(h.id)
            waitFor(4000) { "settings.intelligence" !in it && "\"${h.title}\"" in it }
            settledScreen(maxMs = 1200)
            val choices = Regex("\"${Regex.escape(value)}\"", RegexOption.IGNORE_CASE)
            fun option() = nodes.filter { it.isCheckable && it.isVisibleToUser }.firstOrNull { n -> Finder.isChoice((n.text ?: n.contentDescription)?.toString() ?: rowLabel(n).orEmpty(), value) }
            /** In a small window the choice can be further down. */
            suspend fun near(): AccessibilityNodeInfo? { option()?.let { return it }; if (OwnWindow.want) for (i in 0 until 8) { val m = scroll(null, "down"); read(); option()?.let { return it }; if (!ScrollRules.moved(m)) break }; return null }
            for (t in 0..2) {
                read(); val o = near()
                if (o == null) { // its row on the page: that opens the choices
                    if (t > 0 && nodes.any { it.isCheckable && it.isVisibleToUser }) break
                    if (!findAndClick(h.title, searchList = false).startsWith("Done")) break
                    // The list can take a moment: the page before it has switches of its own, so "no such choice" was said too soon.
                    waitFor(4000) { choices.containsMatchIn(it) }; settledScreen(maxMs = 1000); continue
                }
                if (o.isChecked) { press("back"); return "\"${h.title}\" was already on ${value.replaceFirstChar { it.uppercase() }}." }
                val b = Rect().also { o.getBoundsInScreen(it) }
                if (!(o.isClickable && o.performAction(AccessibilityNodeInfo.ACTION_CLICK))) gesture(b.exactCenterX(), b.exactCenterY(), b.exactCenterX(), b.exactCenterY(), 60)
                // Picked: it's marked now, or the list has closed and the row says so.
                for (k in 0 until 10) {
                    kotlinx.coroutines.delay(300); val now = read(); val again = option()
                    if (again?.isChecked == true || again == null && "\"${h.title}\"" in now && Regex("\"([^\"]*)\"").findAll(now).any { Finder.isChoice(it.groupValues[1], value) }) return "Set \"${h.title}\" to ${value.replaceFirstChar { it.uppercase() }}."
                }
                return null
            }
            return null
        }
        return null
    }

    private fun said(title: String, on: Boolean, turned: Boolean) = if (turned) "Turned \"$title\" ${if (on) "on" else "off"}." else "\"$title\" was already ${if (on) "on" else "off"}."

    /** Sets the switch [find] points at, and looks again to be sure. Null when it won't. */
    private suspend fun setCheck(title: String, want: Boolean, find: suspend () -> AccessibilityNodeInfo?): String? {
        val sw = find() ?: return null
        if (sw.isChecked == want) return said(title, want, false)
        val r = Rect().also { sw.getBoundsInScreen(it) }
        if (!(sw.isClickable && sw.performAction(AccessibilityNodeInfo.ACTION_CLICK))) gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)
        for (t in 0 until 10) { kotlinx.coroutines.delay(300); read(); if (runCatching { sw.refresh() && sw.isChecked == want || find()?.isChecked == want }.getOrDefault(false)) return said(title, want, true) }
        return null
    }

    /** Settings' own search: finds what no shortcut goes to. */
    suspend fun searchSettings(query: String): String {
        OwnWindow.widen(this, "the search of the settings wants the whole screen")
        val field: (String) -> Boolean = { s -> Regex("\\{[^}\\n]*\\binput\\b").containsMatchIn(s) }
        // Already on the search page: only other words. (Opened anew, the old page was still there for a moment, she typed into that one, and the new one came up empty.)
        var ok = read().let { it.contains("settings.intelligence") && field(it) } || runCatching { startActivity(Intent("android.settings.APP_SEARCH_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }.isSuccess && waitFor(3500, field) != null
        if (!ok) {
            arrive { Skills.run(this, "open_settings", org.json.JSONObject().put("page", "main")) }
            ok = findAndClick("Search", searchList = false).startsWith("Done") && waitFor(3500, field) != null
        }
        if (!ok) return "Settings has no search I can use here. Open the page with open_settings instead."
        var r = type(null, query, false)
        kotlinx.coroutines.delay(400)
        // The words are gone again: the page wasn't done coming up. Once more.
        if (r.startsWith("Typed") && read().let { field(it) && !it.contains(query.trim(), true) }) { settledScreen(maxMs = 1500); r = type(null, query, false) }
        if (!r.startsWith("Typed")) return r
        // The results take a moment, the first time even a few seconds.
        val q = query.trim().lowercase().split(' ').filter { it.length > 2 }
        val hit: (String) -> Boolean = { t -> t.lines().any { l -> !l.contains("input") && !l.contains("(Clear") && !l.contains("Search Support for") && Smarts.nothingFound(l) == null && q.any { l.lowercase().contains(it) } } }
        // Seen twice: while it's still searching, something can flash by that isn't a result.
        var got = false; var none = 0L
        // The page saying "No results" for a second and a half is an answer too: no need to wait the full six.
        val answered: (String) -> Boolean = { t -> hit(t) || Smarts.nothingFound(t) != null && System.currentTimeMillis().let { now -> if (none == 0L) none = now; now - none > 1500 } }
        for (t in 0 until 2) { val seen = waitFor(6000, answered); if (seen == null || !hit(seen)) break; kotlinx.coroutines.delay(700); if (hit(read())) { got = true; break } }
        if (!got) return "Searched the settings for \"$query\", but nothing came up. Try other words once, or open the page with open_settings."
        return "Searched the settings for \"$query\". Tap the result that fits; if nothing fits, search once more with other words."
    }

    /** The first of [names] that's a switch on this screen, set to [want]. Null if none is. */
    suspend fun setSwitchNamed(names: List<String>, want: Boolean): String? = names.map { it.lowercase() }.let { l -> flipOnScreen(l, want) ?: further(l, want) }
    /** In her own small window only a few rows fit: the one she needs can be just below (or above) them. */
    private suspend fun further(names: List<String>, want: Boolean): String? {
        if (!OwnWindow.want) return null
        for ((dir, tries) in listOf("down" to 8, "up" to 12)) for (i in 0 until tries) { val m = scroll(null, dir); read(); flipOnScreen(names, want)?.let { return it }; if (!ScrollRules.moved(m)) break }
        return null
    }

    /** Sets a switch on this screen to on or off (never a blind tap), and checks it. */
    suspend fun setSwitch(text: String, want: Boolean): String = setSwitchNamed(listOf(text.trim()), want) ?: "Nothing called \"$text\" on screen."

    /** Finds a switch by name on the current screen and sets it. Null if it isn't on screen. */
    private suspend fun flipOnScreen(names: List<String>, want: Boolean, titles: Boolean = false, look: Boolean = false): String? {
        val word = if (want) "on" else "off"
        fun label(n: AccessibilityNodeInfo) = ((n.text ?: n.contentDescription)?.toString() ?: "")
        fun checkable(n: AccessibilityNodeInfo, d: Int = 0): AccessibilityNodeInfo? {
            if (n.isCheckable) return n
            if (d >= 3) return null
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> checkable(c, d + 1)?.let { return it } }
            return null
        }
        fun tileState(n: AccessibilityNodeInfo): Boolean? {
            checkable(n)?.let { return it.isChecked }
            val st = ((if (android.os.Build.VERSION.SDK_INT >= 30) n.stateDescription else null)?.toString() ?: label(n)).lowercase()
            return when { Regex("\\bon\\b").containsMatchIn(st) -> true; Regex("\\boff\\b").containsMatchIn(st) -> false; else -> null }
        }
        /** The first words in a row are its name; what's below ("Automatic time zone is off") only tells about it. */
        fun title(n: AccessibilityNodeInfo): String { label(n).trim().ifEmpty { null }?.let { return it }; for (i in 0 until n.childCount) n.getChild(i)?.let { c -> title(c).ifEmpty { null }?.let { return it } }; return "" }
        fun rowOf(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var r: AccessibilityNodeInfo? = n
            var up = 0
            while (r != null && !r.isClickable && up < 4) { r = r.parent; up++ }
            return r
        }
        /**
         * The switch called that on screen, best match first: a label that STARTS with the name beats one that
         * only mentions it (found on the test phone: "Internet, Airplane mode" was taken for the airplane switch).
         */
        fun locate(): Pair<String, AccessibilityNodeInfo>? {
            readScreen()
            return nodes.mapNotNull { n ->
                if (label(n).isBlank()) return@mapNotNull null
                val row = rowOf(n) ?: return@mapNotNull null
                if (titles && label(n).trim() != title(row)) return@mapNotNull null
                // Judged by the tile/row's own name, not by words inside it ("Internet, Airplane mode" is the Internet tile).
                val own = label(row).ifBlank { label(n) }.lowercase().trim()
                val score = when { names.any { own.startsWith(it) } -> 0; names.any { own.contains(it) } -> 1; else -> return@mapNotNull null }
                tileState(row) ?: return@mapNotNull null
                Triple(score * 2 + if (checkable(row) != null) 0 else 1, label(n).substringBefore(',').trim(), row)
            }.minByOrNull { it.first }?.let { it.second to it.third }
        }
        val (name, row) = locate() ?: return null
        if (look) return if (tileState(row) == want) "yes" else "no"
        val said = name.removePrefix("Use ").removePrefix("use ") // "Use Dark theme" is how the switch is called, not how people talk
        if (tileState(row) == want) return "$said ${if (said.endsWith("s") && !said.endsWith("ss")) "were" else "was"} already $word."
        val r = Rect().also { row.getBoundsInScreen(it) }
        // A row with its own separate switch ("Dark theme" on the Display page) opens a sub-page when you tap the row: tap the switch.
        val own = checkable(row)?.takeIf { it != row && it.isClickable }
        if (own?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true && !row.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)
        // Look again from scratch: some switches (dark theme) rebuild the whole screen.
        var now: Boolean? = null
        for (t in 0 until 10) { kotlinx.coroutines.delay(250); now = locate()?.second?.let { tileState(it) }; if (now == want) break }
        // Tapping the row did nothing (Android 14's "Use Dark theme" bar): tap the switch itself.
        if (now != want) locate()?.second?.let { checkable(it) }?.let { sw ->
            val b = Rect().also { sw.getBoundsInScreen(it) }
            ActivityLog.log("info", "$name didn't change (${now ?: "gone"}), so I tap the switch itself")
            if (!(sw.isClickable && sw.performAction(AccessibilityNodeInfo.ACTION_CLICK))) gesture(b.exactCenterX(), b.exactCenterY(), b.exactCenterX(), b.exactCenterY(), 60)
            for (t in 0 until 6) { kotlinx.coroutines.delay(500); now = locate()?.second?.let { tileState(it) }; if (now == want) break }
        }
        return when (now) {
            want -> "Turned $said $word."
            null -> "Tapped $name (I couldn't confirm it's $word)."
            else -> "I tapped $name but it's still not $word."
        }
    }

    private fun sliderPercent(r: AccessibilityNodeInfo.RangeInfo) = (((r.current - r.min) / (r.max - r.min)) * 100).toInt().coerceIn(0, 100)

    /**
     * Sets a slider (brightness, volume…) to [percent] in one step: no guessing swipe positions.
     * Falls back to tapping the right spot along the slider if the app ignores the direct way.
     */
    private val SLIDER_ROW = Regex("(?i)^\\s*(brightness( level)?|font size( and style)?|text size|display size)\\s*$")

    /** The words in a slider's name that tell it apart ("Display brightness level" → brightness). */
    private fun sliderWords(name: String) = name.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 2 && it !in setOf("the", "display", "screen", "level", "slider", "size", "volume") }

    /** Where the last slider she moved was before, in % (for "undo"). */
    @Volatile var sliderWas: Int? = null
        private set

    suspend fun setSlider(id: Int?, percent: Int, name: String = ""): String {
        sliderWas = null
        val pct = percent.coerceIn(0, 100)
        val words = sliderWords(name)
        fun sliderName(x: AccessibilityNodeInfo) = (x.contentDescription?.toString() ?: x.text?.toString() ?: rowLabel(x)).orEmpty()
        val sliders = nodes.filter { it.rangeInfo?.let { r -> r.max > r.min } == true && it.isVisibleToUser }
        var n = (id?.let { node(it) }?.takeIf { it.rangeInfo != null })
            ?: sliders.firstOrNull { x -> words.any { sliderName(x).contains(it, true) } }
            ?: sliders.singleOrNull()
        // A page full of sliders (sounds): never turn a random one.
        if (n == null && sliders.size > 1) return "There are ${sliders.size} sliders here: ${sliders.joinToString { "\"${sliderName(it)}\"" }}. Say which one, with its id."
        // The slider is often behind a row ("Brightness level" on Android's Display page, found on the test phone:
        // she tried the slider on that page 3 times). Open that row and use the slider it shows.
        if (n == null) {
            // The nearest thing to tap around a label, never past the list it's in ("Brightness" is also a heading there).
            fun tappable(x: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                var c: AccessibilityNodeInfo? = x
                repeat(4) { val y = c ?: return null; if (y.isScrollable) return null; if (y.isClickable) return y; c = y.parent }
                return null
            }
            val rows = nodes.filter { r -> r.isVisibleToUser && SLIDER_ROW.containsMatchIn(r.text ?: r.contentDescription ?: "") }
                .mapNotNull { r -> tappable(r)?.let { (r.text ?: r.contentDescription).toString().trim() to it } }.distinctBy { it.second }
            // Only the row that was meant: by name, or the only one there is. Never guess between brightness and text size.
            val row = rows.firstOrNull { r -> words.any { r.first.contains(it, true) } }
                ?: rows.singleOrNull()?.takeIf { name.isBlank() }
            if (row != null && row.second.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                for (t in 0 until 5) {
                    kotlinx.coroutines.delay(400)
                    readScreen()
                    n = nodes.firstOrNull { it.rangeInfo != null && it.isVisibleToUser }
                    if (n != null) break
                }
            }
        }
        if (n == null) return "There's no slider on this screen. Open the page that has it first."
        val label = sliderName(n).ifBlank { "The slider" }
        val r = n.rangeInfo
        val was = sliderPercent(r)
        sliderWas = was
        // The slider as it is now: some pages (text size) rebuild themselves, and the old one keeps its old value.
        fun current(): Int? {
            if (closeTip()) return null
            val all = nodes.filter { it.rangeInfo?.let { x -> x.max > x.min } == true }
            return (all.firstOrNull { sliderName(it) == label } ?: all.singleOrNull())?.rangeInfo?.let { sliderPercent(it) }
        }
        suspend fun moved(): Int? { var v: Int? = null; for (t in 0 until 5) { kotlinx.coroutines.delay(300); v = current(); if (v != null && (v != was || v == pct)) break }; return v }
        val target = r.min + (r.max - r.min) * pct / 100f
        val args = android.os.Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, target) }
        val b = Rect().also { n.getBoundsInScreen(it) }
        n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)
        var now = moved()
        if (now == null || (now == was && kotlin.math.abs(now - pct) > 3)) {
            val x = (b.left + b.width() * pct / 100f).coerceIn(b.left + 2f, b.right - 2f)
            gesture(x, b.exactCenterY(), x, b.exactCenterY(), 60)
            now = moved() ?: now
        }
        return when {
            now == null -> "I couldn't move $label."
            now == pct -> "$label is now at $now%."
            // Sliders go in steps (found on the test phone: ten tries to make 29% into 30%).
            now != was || kotlin.math.abs(now - pct) <= 3 -> "$label is now at $now%. That's its closest step to $pct%, so it's done: don't try again."
            else -> "I couldn't move $label: it's still at $now%."
        }
    }

    /** The switch's state right now (re-read from the phone, not from the last screen list). */
    fun switchStateNow(id: Int): Boolean? { runCatching { node(id)?.refresh() }; return switchState(id) }

    /** On/off state of a switch (or a row holding one) from the last screen; null if it isn't one. */
    fun switchState(id: Int): Boolean? {
        val n = node(id) ?: return null
        if (n.isCheckable) return n.isChecked
        fun find(x: AccessibilityNodeInfo, d: Int): AccessibilityNodeInfo? {
            if (x.isCheckable) return x
            if (d >= 3) return null
            for (i in 0 until x.childCount) x.getChild(i)?.let { c -> find(c, d + 1)?.let { return it } }
            return null
        }
        return (0 until n.childCount).firstNotNullOfOrNull { i -> n.getChild(i)?.let { find(it, 1) } }?.isChecked
    }

    /** The state of the switch a tap on this would flip: a tap on a name lands on its whole row (see [click]), and the switch can sit deep inside it (Android's Battery Saver page: 4 boxes down). */
    fun tapSwitch(id: Int): Boolean? {
        switchState(id)?.let { return it }
        var row = node(id) ?: return null
        for (up in 0 until 4) { if (row.isClickable) break; row = row.parent ?: return null }
        if (!row.isClickable || row.isScrollable) return null
        fun find(x: AccessibilityNodeInfo, d: Int): AccessibilityNodeInfo? = if (x.isCheckable) x else if (d >= 7) null else (0 until x.childCount).firstNotNullOfOrNull { i -> x.getChild(i)?.let { find(it, d + 1) } }
        return find(row, 0)?.isChecked
    }

    private fun fullLabel(n: AccessibilityNodeInfo) = listOf(n.text, n.contentDescription).firstOrNull { !it.isNullOrBlank() }?.toString()?.trim() ?: rowLabel(n).orEmpty()
    /** What's under a point: the names and ids of everything there that can be pressed, or carries a name. For [AppsTest]. */
    internal suspend fun at(x: Float, y: Float): List<Pair<String, String?>> { read(); val r = Rect(); return nodes.filter { it.getBoundsInScreen(r); r.contains(x.toInt(), y.toInt()) && r.height() < resources.displayMetrics.heightPixels / 4 }.map { fullLabel(it) to it.viewIdResourceName } }
    /** Everything on the screen with a place, and what's written in it. For [Lane]. */
    internal suspend fun itemsOnScreen(): List<Lane.Item> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        readScreen(); val r = Rect()
        fun words(n: AccessibilityNodeInfo, d: Int, out: StringBuilder) { for (x in listOf(n.text, n.contentDescription)) if (!x.isNullOrBlank()) out.append(x).append(' '); if (d < 6 && out.length < 300) for (i in 0 until n.childCount) n.getChild(i)?.let { words(it, d + 1, out) } }
        nodes.mapIndexed { i, n -> n.getBoundsInScreen(r); Lane.Item(i, StringBuilder().also { words(n, 0, it) }.toString().trim(), r.left, r.top, r.right, r.bottom, n.isClickable) }
    }
    /** Presses the button that's called exactly [name] (or starts with it, like "Reels, tab 4 of 5"). Null when there's none. */
    internal suspend fun pressNamed(name: String): Boolean? {
        read(); val l = nodes.map { fullLabel(it) }
        val i = l.indexOfFirst { it.equals(name, true) }.takeIf { it >= 0 } ?: l.indexOfLast { it.startsWith("$name,", true) || it.startsWith("$name tab", true) }
        if (i < 0) return null
        return Regex("(?i)^(couldn't|no element|not tapped)").find(click(i)) == null
    }
    /** What the app itself calls the buttons on this screen ("search_tab"): the makers' own names, nothing of yours. */
    internal suspend fun buttonIds(): String { read(); return nodes.filter { it.isClickable }.mapNotNull { it.viewIdResourceName?.substringAfterLast('/') }.filter { Regex("[a-z][a-z_]{2,40}").matches(it) }.distinct().take(30).joinToString(", ").ifEmpty { "no names" } }
    internal fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }

    /** The visible label of an element from the last screen (used to remember steps). */
    fun label(id: Int): String {
        val n = node(id) ?: return "#$id"
        val t = n.text?.toString()?.trim().orEmpty().ifEmpty { n.contentDescription?.toString()?.trim().orEmpty() }
        // A row without its own text is called after what's in it ("Display"), or she can't remember what she tapped.
        return t.ifEmpty { rowLabel(n).orEmpty() }.take(40).ifEmpty { n.className?.toString()?.substringAfterLast('.') ?: "#$id" }
    }

    /** Finds an element by its text or description (scrolling down if needed) and taps it. */
    /** Taps the button that is called exactly this ("Send", never "Send a photo"). The lowest one, if there are more. */
    suspend fun tapExactly(vararg names: String): Boolean {
        read()
        fun named(n: AccessibilityNodeInfo) = listOf(n.text, n.contentDescription).any { it?.toString()?.trim()?.lowercase() in names }
        val i = nodes.indices.filter { nodes[it].isVisibleToUser && nodes[it].isEnabled && !nodes[it].isEditable && named(nodes[it]) }
            .maxByOrNull { k -> Rect().also { nodes[k].getBoundsInScreen(it) }.bottom } ?: return false
        return click(i).startsWith("Done")
    }

    /**
     * Taps a place by its own name: exactly that, or that with something behind it ("Messages, 2 unread", "Aliza, active now").
     * Never a text box, never a guess. What it was called, or null.
     */
    suspend fun tapPlace(want: Regex): String? {
        val hit = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { findPlace(want) } ?: return null
        return hit.first.takeIf { click(hit.second).startsWith("Done") }
    }
    private fun findPlace(want: Regex): Pair<String, Int>? {
        readScreen()
        val l = nodes.indices.filter { nodes[it].isVisibleToUser && nodes[it].isEnabled && !nodes[it].isEditable }
            .flatMap { i -> listOfNotNull(nodes[i].text, nodes[i].contentDescription).map { it.toString().trim() to i } + (label(i).trim() to i) }
        val more = Regex("(?s)(${want.pattern})\\s*[,.:;(\\n·•\\d].*", RegexOption.IGNORE_CASE)
        return l.firstOrNull { want.matches(it.first) } ?: l.firstNotNullOfOrNull { (t, i) -> more.matchEntire(t)?.let { it.groupValues[1] to i } }
    }

    private fun hasSwitch(n: AccessibilityNodeInfo, deep: Int): Boolean = n.isCheckable || deep < 5 && (0 until n.childCount).any { i -> n.getChild(i)?.let { hasSwitch(it, deep + 1) } == true }

    /**
     * Buttons on this screen that lead to a page, for looking around: the bars at the top and bottom and well-known names
     * ("Library", "Settings"), or every row when [rows]. Never what's in between (posts, people, chats: [chats]).
     */
    suspend fun places(rows: Boolean, chats: Boolean): List<String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { findPlaces(rows, chats) }
    private fun findPlaces(rows: Boolean, chats: Boolean): List<String> {
        readScreen()
        val h = realSize().second; val r = Rect()
        val out = ArrayList<Pair<Int, String>>()
        for (i in nodes.indices) {
            val n = nodes[i]
            if (!n.isVisibleToUser || !n.isEnabled || n.isEditable || n.isCheckable || !(n.isClickable || n.parent?.isClickable == true)) continue
            val name = label(i).substringBefore('\n').replace(Regex("\\s*[,:(].*$"), "").trim()
            if (!Explore.allowed(name)) continue
            // A row with a switch in it ("Airplane mode"): tapping it would change something.
            if (hasSwitch(if (n.isClickable) n else n.parent ?: n, 0)) continue
            n.getBoundsInScreen(r)
            val bottom = r.centerY() > h * 0.86f; val top = r.centerY() < h * 0.11f && !chats
            if (bottom || top || rows || Explore.page(name)) out.add((if (bottom) 0 else if (Explore.page(name)) 1 else 2) to name)
        }
        return out.sortedBy { it.first }.map { it.second }.distinctBy { it.lowercase() }
    }

    /** What stands at the top of the screen: whose chat this is. */
    fun topText(): String = readScreen().lines().filter { l -> (Regex("@\\d+,(\\d+)$").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: return@filter false) < resources.displayMetrics.heightPixels * 0.15f }.joinToString("\n")

    /** What's in the message box on screen ("" when it's empty), or null when there is none. */
    fun composer(): String? {
        val n = focusedInput()?.takeIf { it.isVisibleToUser && !it.isPassword } ?: return null
        n.refresh()
        return if (Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) "" else n.text?.toString().orEmpty()
    }

    suspend fun findAndClick(text: String, searchList: Boolean = true): String {
        val want = text.trim().lowercase()
        if (want.isEmpty()) return "Say what to tap."
        fun lbl(n: AccessibilityNodeInfo) =
            (n.text?.toString() ?: "").trim().lowercase() to (n.contentDescription?.toString() ?: "").trim().lowercase()
        suspend fun find(): Int {
            read()
            val exact = nodes.indexOfFirst { val (t, d) = lbl(it); t == want || d == want }
            return if (exact >= 0) exact else nodes.indexOfFirst { val (t, d) = lbl(it); t.contains(want) || d.contains(want) }
        }
        find().let { if (it >= 0) return click(it) }
        // Everything seen while looking, to suggest close names ("About phone" is "About emulated device" here).
        val seenLabels = LinkedHashSet<String>()
        fun collect() = nodes.forEach { n -> (n.text ?: n.contentDescription)?.toString()?.let { seenLabels.add(it) } }
        fun notFound(where: String): String {
            val close = Smarts.similar(text, seenLabels.toList())
            return "Nothing called \"$text\" $where." + if (close.isEmpty()) "" else " Similar: " + close.joinToString(", ") { "\"$it\"" } + " (tap one of these with find_and_click if it's what you meant)."
        }
        collect()
        if (!searchList || mainScrollable() == null) return notFound("on screen")
        // Look below first, then above (the list may already be scrolled past it).
        // Only up and down: a plain "next" could swipe a sideways pager instead.
        for ((dir, tries) in if (OwnWindow.want) listOf("down" to 9, "up" to 14) else listOf("down" to 4, "up" to 8)) {
            for (i in 0 until tries) {
                val moved = scroll(null, dir)
                val stuck = !moved.startsWith("S") || moved.contains("looks the same")
                find().let { if (it >= 0) return click(it).let { r -> "$r (found after scrolling $dir)" } }
                collect()
                if (stuck) break
            }
        }
        return notFound("here, even after scrolling the whole list")
    }

    /** Top of the on-screen keyboard, if it's open. */
    fun keyboardTop(): Int? = runCatching {
        windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.let { Rect().also { r -> it.getBoundsInScreen(r) }.top }?.takeIf { it > 0 }
    }.getOrNull()

    /** Is this anywhere in the window, also below its edge? */
    fun holds(text: String) = runCatching { screenRoot()?.findAccessibilityNodeInfosByText(text)?.isNotEmpty() }.getOrNull() == true
    /** App windows, the one in front first (not the keyboard or Nova's own overlays). */
    private fun appRoots(): List<AccessibilityNodeInfo> {
        if (OwnWindow.look(this) != OwnWindow.Look.Screen) return listOfNotNull(screenRoot()) // never the box you're typing in
        val ws = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION || it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM }
            .sortedBy { if (it.isActive) 0 else if (it.isFocused) 1 else 2 }
        return (listOfNotNull(screenRoot()) + ws.mapNotNull { it.root } + listOfNotNull(rootInActiveWindow)).distinct()
    }

    /** The text box that has the cursor; else the one that's focused or the only one on screen. */
    private fun focusedInput(): AccessibilityNodeInfo? {
        val roots = appRoots()
        roots.forEach { r -> r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }?.let { return it } }
        val all = roots.flatMap { editables(it) }.distinct()
        return all.firstOrNull { it.isFocused } ?: all.singleOrNull()
    }

    /** Replaces the phone number [old] in the field that holds it. */
    fun swapNumber(old: String, new: String): Boolean {
        val f = appRoots().flatMap { editables(it) }.firstOrNull { Vault.sameNumber(it.text?.toString().orEmpty(), old) } ?: return false
        val a = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, new) }
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a) || (f.performAction(AccessibilityNodeInfo.ACTION_CLICK) && f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a))
    }

    /** Text fields inside [n] (or the whole screen), visible ones only. */
    private fun editables(n: AccessibilityNodeInfo?, out: ArrayList<AccessibilityNodeInfo> = ArrayList(), depth: Int = 0): ArrayList<AccessibilityNodeInfo> {
        if (n == null || depth > 40 || out.size > 5) return out
        if (n.isEditable && n.isVisibleToUser) out.add(n)
        for (i in 0 until n.childCount) editables(n.getChild(i), out, depth + 1)
        return out
    }

    /**
     * Types into the field she meant. If she pointed at a search button or a box around the field,
     * it finds the field inside it or taps it open first; with no id it uses the focused field, or the
     * only field on screen. Then it checks the text really landed.
     */
    suspend fun type(id: Int?, text: String, submit: Boolean): String {
        AppsTest.refuseText(text)?.let { return it }
        var n = id?.let { node(it) }
        if (n != null && !n.isEditable) {
            val inside = editables(n).firstOrNull()
            if (inside != null) n = inside else {
                click(id!!)
                kotlinx.coroutines.delay(600)
                n = focusedInput()
            }
        }
        if (n == null) n = focusedInput()
        // A search screen that's still opening: give the field a moment to appear (found on the test phone).
        var waited = 0
        while (n == null && waited < 2000) { kotlinx.coroutines.delay(250); waited += 250; n = focusedInput() }
        if (n == null) return "No text field found. Tap the search bar or text box first."
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return "This field won't accept text."
        }
        // Did it land? (Not for password fields: their text is hidden.)
        if (!n.isPassword && text.isNotBlank()) {
            kotlinx.coroutines.delay(120)
            n.refresh()
            val now = n.text?.toString().orEmpty()
            // Letters and digits only: apps often add spaces to numbers or format text.
            fun core(x: String) = x.filter { it.isLetterOrDigit() }.lowercase()
            if (!core(now).contains(core(text).take(12))) {
                // Some boxes are only a button until tapped (Chrome's start page): tap it and type into the real field.
                n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                kotlinx.coroutines.delay(700)
                val real = focusedInput()
                val landed = real != null && real.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) && run {
                    kotlinx.coroutines.delay(150); real.refresh(); core(real.text?.toString().orEmpty()).contains(core(text).take(12))
                }
                if (!landed) return "The field didn't take the text (it shows \"${now.take(60)}\"). Tap the field, then type again."
                return if (submit) "Typed. " + pressEnter() else "Typed."
            }
        }
        return if (submit) "Typed. " + pressEnter() else "Typed."
    }

    fun pressEnter(): String {
        if (Build.VERSION.SDK_INT < 30) return "Enter isn't supported on this Android version; tap the send/search button instead."
        val f = focusedInput() ?: return "No focused text field."
        return if (f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) "Pressed enter."
        else "Enter didn't work; tap the send/search button instead."
    }

    /** The biggest scrollable thing on screen (the main list or feed, not a small tab bar). */
    /** Which way a list goes, if we can tell: "vertical", "horizontal" or "unknown". */
    private fun axisOf(n: AccessibilityNodeInfo): String =
        ScrollRules.axis(n.className?.toString().orEmpty(), n.collectionInfo?.rowCount ?: -1, n.collectionInfo?.columnCount ?: -1)

    /** Videos that fill the screen one by one (TikTok, Reels, Shorts), not a list. */
    private fun oneAtATime(): Boolean {
        val r = Rect(); val (vw, vh) = view()
        fun fills(x: AccessibilityNodeInfo) = x.getBoundsInScreen(r).let { r.height() > vh * 0.65f && r.width() > vw * 0.8f }
        // The innermost one: a page of tabs around an ordinary list isn't a feed. A ScrollView is one long page, not a feed either.
        val n = nodes.lastOrNull { it.isScrollable && fills(it) } ?: return false
        val kind = n.className?.toString().orEmpty()
        return ("Pager" in kind || "RecyclerView" in kind) && (0 until minOf(n.childCount, 4)).mapNotNull { n.getChild(it) }.any { fills(it) }
    }

    /** What she works on, in pixels: her own window, or the whole screen. */
    private fun view(): Pair<Int, Int> = OwnWindow.area()?.let { it.width() to it.height() } ?: resources.displayMetrics.let { it.widthPixels to it.heightPixels }

    private fun mainScrollable(): AccessibilityNodeInfo? = nodes.filter { it.isScrollable }.maxByOrNull {
        val r = Rect().also { b -> it.getBoundsInScreen(b) }
        r.width().toLong() * r.height()
    }

    /**
     * Scrolls and checks it really moved. Feeds like TikTok, Reels and Shorts often ignore
     * the accessibility scroll, so then Nova swipes with a "finger" instead.
     */
    /** [again]: swipe once more when nothing moved. Not while reading page after page: every page ends, and that would cost two seconds each time. */
    suspend fun scroll(id: Int?, direction: String, again: Boolean = true): String {
        val dir = direction.lowercase().trim().let { if (it in setOf("up", "left", "right")) it else "down" }
        // Look up the list she meant BEFORE re-reading the screen (re-reading renumbers everything).
        val picked = id?.let { node(it) }
        val before = read()
        val n = picked ?: mainScrollable()
        val next = if (dir == "down" && oneAtATime()) " The next one fills the screen now: this feed moves one at a time." else ""
        if (n != null) {
            // Only use the app's own scroll when it says which way it goes. A plain "next" on a sideways
            // pager (TikTok's tabs, Instagram's stories) would swipe LEFT instead of down.
            val wanted = when (dir) {
                "up" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP
                "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT
                "right" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT
                else -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN
            }
            val r = Rect().also { n.getBoundsInScreen(it) }
            val (vw, vh) = view()
            val fullScreen = r.height() > vh * 0.6f && r.width() > vw * 0.8f && (OwnWindow.area() == null || oneAtATime())
            val ok = when {
                n.actionList.any { it.id == wanted.id } -> n.performAction(wanted.id)
                // Old-style scroll with no direction: only trust it on normal lists, never on full-screen feeds/pagers.
                (dir == "down" || dir == "up") && !fullScreen && axisOf(n) == "vertical" ->
                    n.performAction(if (dir == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                else -> false
            }
            if (ok) {
                kotlinx.coroutines.delay(600)
                if (!Ways.still(read(), before)) return "Scrolled $dir.$next"
            }
        }
        // In her own small window: the big list can be just the page's title bar folding up, with the real list inside it. Its own scroll goes a whole window at a time; a finger only half.
        if (OwnWindow.area() != null && id == null && (dir == "down" || dir == "up") && !oneAtATime()) {
            val way = if (dir == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            for (x in nodes.filter { it != n && it.isScrollable && it.isVisibleToUser && axisOf(it) == "vertical" && it.actionList.any { a -> a.id == way } }.take(3)) {
                if (!x.performAction(way)) continue
                kotlinx.coroutines.delay(450)
                if (!Ways.still(read(), before)) return "Scrolled $dir.$next"
            }
        }
        // Real swipe. "down" = see what's below = finger moves up. Never on the keyboard:
        // a swipe that starts on it types letters (found on a real phone: "battery tttt").
        val dm = resources.displayMetrics
        val own = OwnWindow.area()
        val w = dm.widthPixels.toFloat(); val left = own?.left?.toFloat() ?: 0f; val wide = own?.width()?.toFloat() ?: w; val cx = left + wide / 2
        val area = if (own != null) (own.top + own.height() * 26 / 100) to (own.bottom - own.height() / 9) else ScrollRules.swipeArea(dm.heightPixels, keyboardTop())
        val top = area.first.toFloat(); val bottom = area.second.toFloat()
        val mid = (top + bottom) / 2
        val ok = when (dir) {
            "up" -> gesture(cx, top + (bottom - top) * 0.2f, cx, top + (bottom - top) * 0.8f, 250)
            "left" -> gesture(left + wide * 0.85f, mid, left + wide * 0.15f, mid, 250)
            "right" -> gesture(left + wide * 0.15f, mid, left + wide * 0.85f, mid, 250)
            else -> gesture(cx, top + (bottom - top) * 0.8f, cx, top + (bottom - top) * 0.2f, 250)
        }
        if (!ok) return "Couldn't scroll."
        kotlinx.coroutines.delay(700)
        var moved = !Ways.still(read(), before)
        // An app that has only just come up can miss the first swipe. (Not upwards: twice at the top could refresh the page.)
        if (!moved && again && dir == "down") {
            kotlinx.coroutines.delay(400); moved = !Ways.still(read(), before)
            if (!moved && gesture(cx, top + (bottom - top) * 0.8f, cx, top + (bottom - top) * 0.2f, 250)) { kotlinx.coroutines.delay(700); moved = !Ways.still(read(), before) }
        }
        return if (moved) "Swiped $dir.$next" else "Swiped $dir, but the screen looks the same: there's no more this way."
    }

    /** One screen further down. False: there's no more. (An app that scrolls itself says "Scrolled", a finger says "Swiped": both count.) */
    suspend fun further() = ScrollRules.moved(scroll(null, "down", again = false))

    /** The whole screen in pixels (status and navigation bars included), the same area a screenshot covers. */
    fun realSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val b = (getSystemService(WINDOW_SERVICE) as WindowManager).maximumWindowMetrics.bounds
            if (b.width() > 0 && b.height() > 0) return b.width() to b.height()
        }
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    suspend fun tap(x: Float, y: Float) = if (shielded()) SHIELDED else AppsTest.refuseAt(this, x, y) ?: Wallet.check(this, at(x, y).map { it.first }) ?: if (gesture(x, y, x, y, 60)) "Tapped." else "Couldn't tap."

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) =
        if (gesture(x1, y1, x2, y2, 300)) "Swiped." else "Couldn't swipe."

    /** Slowly, like pulling something along: the bar between two apps. */
    suspend fun drag(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 650) = gesture(x1, y1, x2, y2, ms)

    /** Performs a touch gesture and waits until it has really finished. */
    internal suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        if (!OwnWindow.finger(this, x1, y1, x2, y2)) return false
        OwnWindow.acts()
        if (x1 == x2 && y1 == y2) WorkOverlay.touch(x1, y1) else WorkOverlay.touch(x1, y1, x2, y2)
        WorkOverlay.passThrough(this, true)
        // Android needs a moment to really let touches through. Without it a button right under her own bar never felt
        // her finger (found on a real phone: TikTok's search button).
        if (WorkOverlay.covers(x1, y1)) kotlinx.coroutines.delay(WorkOverlay.settleMs)
        val from = android.os.SystemClock.uptimeMillis()
        WorkOverlay.ownTouch(from, from + ms + 3000)
        try { return dispatch(x1, y1, x2, y2, ms) } finally { WorkOverlay.ownTouch(from, android.os.SystemClock.uptimeMillis() + 400); WorkOverlay.passThrough(this, false) }
    }

    private suspend fun dispatch(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms))
            .build()
        return kotlinx.coroutines.withTimeoutOrNull(ms + 3000) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                val cb = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resumeWith(Result.success(true)) }
                    override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resumeWith(Result.success(false)) }
                }
                if (!dispatchGesture(g, cb, null) && cont.isActive) cont.resumeWith(Result.success(false))
            }
        } ?: false
    }

    fun press(key: String): String = when (key.lowercase()) {
        "back" -> if (OwnWindow.goBack(this) ?: performGlobalAction(GLOBAL_ACTION_BACK)) "Pressed back." else "Failed."
        "home" -> OwnWindow.noHome() ?: run { homeAt = System.currentTimeMillis(); if (performGlobalAction(GLOBAL_ACTION_HOME)) "Went home." else "Failed." }
        "recents" -> OwnWindow.noHome() ?: if (performGlobalAction(GLOBAL_ACTION_RECENTS)) "Opened recent apps." else "Failed."
        "notifications" -> if (performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS).also { if (it) OwnWindow.panel(true) }) "Opened notifications." else "Failed."
        "quick_settings" -> if (performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS).also { if (it) OwnWindow.panel(true) }) "Opened quick settings." else "Failed."
        "enter" -> pressEnter()
        else -> "Unknown key \"$key\"."
    }

    @Volatile private var homeAt = 0L
    /**
     * Android takes a moment to carry out Home. What she opened in that moment was thrown away again by the older Home press
     * (8 of 120 times on the practice phones, only after a few quick presses). So right after Home: look, and open it once more.
     * Only for opening an app or a settings page; anything else (an alarm, a message) is never sent twice.
     */
    override fun startActivity(intent: Intent) {
        if (OwnWindow.launch(this, intent) { i, o -> super.startActivity(i, o) }) return
        plainStart(intent)
        val at = homeAt; if (System.currentTimeMillis() - at > 3000 || intent.action != Intent.ACTION_MAIN && intent.action?.contains("settings", true) != true || intent.hasCategory(Intent.CATEGORY_HOME)) return
        val again = Intent(intent); val open = { i: Intent -> plainStart(i) }
        Agent.background { val home = Moments.home(this); Thread.sleep(1300)
            // Seen on a slow phone: Home came 1.7 seconds late.
            for (i in 0 until 6) { if (homeAt != at) return@background; if (currentPackage() == home && (home != packageName || HomeActivity.inFront)) { runCatching { open(again) }; return@background }; Thread.sleep(400) } }
    }

    /** Opens it on the whole screen, whatever she's doing. */
    internal fun plainStart(i: Intent) { val o = OwnWindow.full(this); if (o == null) super.startActivity(i) else super.startActivity(i, o) }

    // ---------- Apps ----------

    private data class App(val label: String, val pkg: String)

    private fun apps(): List<App> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(intent, 0)
            .map { App(it.loadLabel(packageManager).toString(), it.activityInfo.packageName) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    fun appList(): String = apps().joinToString(", ") { it.label }

    /** Package → name of every app with an icon (cached for a minute). */
    private var launchCache: Pair<Long, Map<String, String>>? = null
    fun launchableApps(): Map<String, String> {
        launchCache?.let { if (System.currentTimeMillis() - it.first < 60_000) return it.second }
        return apps().associate { it.pkg to it.label }.also { launchCache = System.currentTimeMillis() to it }
    }

    internal fun appLabel(pkg: String?): String {
        if (pkg == null) return "unknown"
        return runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() + " ($pkg)"
        }.getOrDefault(pkg)
    }

    /** Set by openApp so the agent can wait for that app to appear. */
    @Volatile var lastOpenedPkg: String? = null

    /** [front]: the settings from their first page, not the page somebody left open. (Only the settings: another app could hold something half written.) */
    fun openApp(name: String, front: Boolean = false): String {
        val q = name.trim().lowercase()
        val all = apps()
        val labels = all.map { it.label }
        val app = all.firstOrNull { it.pkg.lowercase() == q }
            ?: AppMatch.find(name, labels).takeIf { it >= 0 }?.let { all[it] }
            ?: return "No app called \"$name\" is installed. Closest names: ${AppMatch.suggest(name, labels).joinToString(", ")}."
        val launch = packageManager.getLaunchIntentForPackage(app.pkg) ?: return "Can't open ${app.label}."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (front && app.pkg == "com.android.settings") launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        lastOpenedPkg = app.pkg
        return runCatching { startActivity(launch); Agent.background { Vault.usedApp(this, app.label) }; "Opened ${app.label}." }
            .getOrElse { "Couldn't open ${app.label}: ${it.message}" }
    }

    // ---------- "Nova is…" window, screen edge and touch marks (see WorkOverlay) ----------

    fun showOverlay(status: String) = WorkOverlay.show(this, status)

    // ---------- ✓ / ✕ card for things that need the user's OK ----------

    private var confirmView: LinearLayout? = null

    fun showConfirm(question: String) {
        hideConfirm()
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
        fun button(label: String, fill: String, textColor: String, yes: Boolean) = TextView(this).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(textColor))
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(Color.parseColor(fill)) }
            setOnClickListener { Agent.answer(yes) }
        }
        val title = TextView(this).apply {
            text = "✦  Nova asks"
            setTextColor(Color.parseColor("#F0A6CF"))
            textSize = 12f
        }
        val q = TextView(this).apply {
            text = question.take(240)
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(0, dp(6), 0, dp(14))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            addView(button("✕  No", "#33FFFFFF", "#FFFFFF", false))
            addView(android.view.View(this@AgentService), LinearLayout.LayoutParams(dp(10), 1))
            addView(button("✓  Yes", "#F0A6CF", "#2B0F22", true))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#F22A1428"), Color.parseColor("#F2180C19")),
            ).apply { cornerRadius = dp(28).toFloat(); setStroke(dp(1), Color.parseColor("#33FFFFFF")) }
            addView(title); addView(q); addView(row)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
            y = dp(28)
            horizontalMargin = 0.04f
        }
        runCatching {
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(card, lp)
            confirmView = card
        }
    }

    fun hideConfirm() {
        confirmView?.let { v -> runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v) } }
        confirmView = null
    }

    fun hideOverlay() { if (!OwnWindow.closing) WorkOverlay.hide(this) }
}


/** How to tell which way a list scrolls (kept separate so it can be tested). */
object ScrollRules {
    /** What [AgentService.scroll] said: did it go anywhere? */
    fun moved(said: String) = said.startsWith("Scrolled ") || Regex("^Swiped \\w+\\.").containsMatchIn(said)
    /** Where a finger swipe may go (top, bottom): below the status bar and above the keyboard when it's open. */
    fun swipeArea(screenH: Int, keyboardTop: Int?): Pair<Int, Int> {
        val top = (screenH * 0.18f).toInt()
        val bottom = if (keyboardTop != null && keyboardTop > top + 200) keyboardTop - 40 else (screenH * 0.85f).toInt()
        return top to bottom
    }

    fun axis(cls: String, rows: Int, cols: Int): String {
        if (cls.contains("HorizontalScrollView") || (cls.contains("ViewPager") && !cls.contains("Vertical"))) return "horizontal"
        if (cls.endsWith("ScrollView") || cls.endsWith("ListView") || cls.endsWith("GridView")) return "vertical"
        if (rows > 1 && cols in 0..1) return "vertical"
        if (cols > 1 && rows in 0..1) return "horizontal"
        return "unknown"
    }
}
