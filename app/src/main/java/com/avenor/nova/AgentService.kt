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
        @Volatile
        var instance: AgentService? = null
    }

    /** Elements from the last screen read, indexed by the [id] the AI sees. */
    private val nodes = ArrayList<AccessibilityNodeInfo>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Agent.init(this)
        Agent.serviceOn.value = true
        if (WakeService.enabled(this) && WakeService.instance == null) WakeService.start(this)
        Routines.schedule(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) runCatching { Stats.sampleBattery(this) }
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            if (pkg == packageName || pkg == "android") return
            val n = event.parcelableData as? android.app.Notification
            val title = n?.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
            val body = n?.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
            val text = listOfNotNull(title, body).joinToString(": ").ifBlank { event.text.joinToString(" ") }
            Notifications.add(appLabel(pkg).substringBefore(" ("), text, n)
        }
    }

    /** Screenshot as small JPEG (base64), for Gemini to look at. Android 11+. */
    suspend fun screenshotJpeg(): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val out = runCatching {
                        val hw = android.graphics.Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)!!
                        val bmp = hw.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        result.hardwareBuffer.close()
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
    private fun screenRoot(): AccessibilityNodeInfo? {
        val ws = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
        val pick = ws.firstOrNull { it.isActive } ?: ws.firstOrNull { it.isFocused }
            ?: ws.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
        return pick?.root ?: rootInActiveWindow
    }

    /** Package of the app on screen right now. */
    fun currentPackage(): String? = screenRoot()?.packageName?.toString()

    /**
     * Waits until the screen stops changing (and, after opening an app, until that app
     * is really in front), then reads it. Much more reliable than a fixed pause.
     */
    suspend fun settledScreen(expectPkg: String? = null, maxMs: Long = 4000): String {
        val start = System.currentTimeMillis()
        var last = ""
        var stableCount = 0
        kotlinx.coroutines.delay(250)
        while (true) {
            val now = readScreen()
            val pkgOk = expectPkg == null || currentPackage() == expectPkg
            if (pkgOk && now == last && !now.startsWith("(")) stableCount++ else stableCount = 0
            if (stableCount >= 1 || System.currentTimeMillis() - start > maxMs) return now
            last = now
            kotlinx.coroutines.delay(300)
        }
    }

    fun readScreen(): String {
        nodes.clear()
        val root = screenRoot() ?: return "(The screen can't be read right now. Try waiting or pressing back.)"
        val sb = StringBuilder()
        val pkg = root.packageName?.toString()
        sb.append("Current app: ").append(appLabel(pkg)).append('\n')
        if (pkg == packageName) sb.append("(This is Nova's own app. To work in another app, open it first.)\n")
        walk(root, sb)
        if (nodes.isEmpty()) sb.append("(no readable elements)\n")
        val dm = resources.displayMetrics
        sb.append("Screen size: ${dm.widthPixels}x${dm.heightPixels}")
        return if (sb.length > 14_000) sb.substring(0, 14_000) + "\n…(cut)" else sb.toString()
    }

    private fun walk(n: AccessibilityNodeInfo, sb: StringBuilder) {
        if (!n.isVisibleToUser) return
        val text = n.text?.toString()?.trim()?.replace('\n', ' ')
        val desc = n.contentDescription?.toString()?.trim()?.replace('\n', ' ')
        val hint = n.hintText?.toString()?.trim()
        val useful = n.isClickable || n.isEditable || n.isScrollable || n.isCheckable ||
            !text.isNullOrEmpty() || !desc.isNullOrEmpty()

        if (useful && nodes.size < 350) {
            val id = nodes.size
            nodes.add(n)
            val r = Rect().also { n.getBoundsInScreen(it) }
            sb.append('[').append(id).append("] ")
            sb.append(n.className?.toString()?.substringAfterLast('.') ?: "View")
            if (!text.isNullOrEmpty()) sb.append(" \"").append(text.take(120)).append('"')
            if (!desc.isNullOrEmpty() && desc != text) sb.append(" (").append(desc.take(120)).append(')')
            if (n.isEditable && !hint.isNullOrEmpty() && hint != text) sb.append(" hint:\"").append(hint.take(60)).append('"')
            val flags = buildList {
                if (n.isClickable) add("tap")
                if (n.isLongClickable) add("hold")
                if (n.isEditable) add("input")
                if (n.isScrollable) add("scroll")
                if (n.isCheckable) add(if (n.isChecked) "checked" else "unchecked")
                if (n.isFocused) add("focused")
                if (!n.isEnabled) add("disabled")
            }
            if (flags.isNotEmpty()) sb.append(" {").append(flags.joinToString(",")).append('}')
            sb.append(" @").append(r.centerX()).append(',').append(r.centerY()).append('\n')
        }
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, sb) }
    }

    // ---------- Actions ----------

    private fun node(id: Int): AccessibilityNodeInfo? = nodes.getOrNull(id)

    suspend fun click(id: Int, long: Boolean = false): String {
        val n = node(id) ?: return "No element [$id] on the last screen."
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var c: AccessibilityNodeInfo? = n
        while (c != null && !(if (long) c.isLongClickable else c.isClickable)) c = c.parent
        if (c != null && c.performAction(action)) return "Done."
        val r = Rect().also { n.getBoundsInScreen(it) }
        return if (gesture(r.centerX().toFloat(), r.centerY().toFloat(), r.centerX().toFloat(), r.centerY().toFloat(), if (long) 700 else 60))
            "Done (tapped its position)." else "Couldn't tap it."
    }

    /** The visible label of an element from the last screen (used to remember steps). */
    fun label(id: Int): String {
        val n = node(id) ?: return "#$id"
        val t = n.text?.toString()?.trim().orEmpty().ifEmpty { n.contentDescription?.toString()?.trim().orEmpty() }
        return t.take(40).ifEmpty { n.className?.toString()?.substringAfterLast('.') ?: "#$id" }
    }

    /** Finds an element by its text or description (scrolling down if needed) and taps it. */
    suspend fun findAndClick(text: String): String {
        val want = text.trim().lowercase()
        if (want.isEmpty()) return "Say what to tap."
        repeat(4) { attempt ->
            readScreen()
            fun lbl(n: AccessibilityNodeInfo) =
                (n.text?.toString() ?: "").trim().lowercase() to (n.contentDescription?.toString() ?: "").trim().lowercase()
            val exact = nodes.indexOfFirst { val (t, d) = lbl(it); t == want || d == want }
            val idx = if (exact >= 0) exact else nodes.indexOfFirst { val (t, d) = lbl(it); t.contains(want) || d.contains(want) }
            if (idx >= 0) return click(idx).let { if (attempt > 0) "$it (found after scrolling)" else it }
            if (attempt < 3) {
                val list = mainScrollable() ?: return "Nothing called \"$text\" on screen."
                if (!list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return "Nothing called \"$text\" on screen."
                kotlinx.coroutines.delay(450)
            }
        }
        return "Couldn't find \"$text\", even after scrolling."
    }

    fun type(id: Int?, text: String, submit: Boolean): String {
        var n = id?.let { node(it) }
        if (n == null || !n.isEditable) n = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (n == null) return "No text field found. Tap a text field first."
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return "This field won't accept text."
        }
        return if (submit) "Typed. " + pressEnter() else "Typed."
    }

    fun pressEnter(): String {
        if (Build.VERSION.SDK_INT < 30) return "Enter isn't supported on this Android version; tap the send/search button instead."
        val f = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return "No focused text field."
        return if (f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) "Pressed enter."
        else "Enter didn't work; tap the send/search button instead."
    }

    /** The biggest scrollable thing on screen (the main list or feed, not a small tab bar). */
    private fun mainScrollable(): AccessibilityNodeInfo? = nodes.filter { it.isScrollable }.maxByOrNull {
        val r = Rect().also { b -> it.getBoundsInScreen(b) }
        r.width().toLong() * r.height()
    }

    /**
     * Scrolls and checks it really moved. Feeds like TikTok, Reels and Shorts often ignore
     * the accessibility scroll, so then Nova swipes with a "finger" instead.
     */
    suspend fun scroll(id: Int?, direction: String): String {
        val dir = direction.lowercase().trim()
        val before = readScreen()
        val vertical = dir != "left" && dir != "right"
        val n = id?.let { node(it) } ?: mainScrollable()
        if (vertical && n != null) {
            val action = if (dir == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            if (n.performAction(action)) {
                kotlinx.coroutines.delay(600)
                if (readScreen() != before) return "Scrolled $dir."
            }
        }
        // Real swipe in the middle of the screen. "down" = see what's below = finger moves up.
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
        val ok = when (dir) {
            "up" -> gesture(w / 2, h * 0.3f, w / 2, h * 0.75f, 250)
            "left" -> gesture(w * 0.85f, h / 2, w * 0.15f, h / 2, 250)
            "right" -> gesture(w * 0.15f, h / 2, w * 0.85f, h / 2, 250)
            else -> gesture(w / 2, h * 0.75f, w / 2, h * 0.25f, 250)
        }
        if (!ok) return "Couldn't scroll."
        kotlinx.coroutines.delay(700)
        return if (readScreen() != before) "Swiped $dir." else "Swiped $dir, but the screen looks the same."
    }

    suspend fun tap(x: Float, y: Float) = if (gesture(x, y, x, y, 60)) "Tapped." else "Couldn't tap."

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) =
        if (gesture(x1, y1, x2, y2, 300)) "Swiped." else "Couldn't swipe."

    /** Performs a touch gesture and waits until it has really finished. */
    private suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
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
        "back" -> if (performGlobalAction(GLOBAL_ACTION_BACK)) "Pressed back." else "Failed."
        "home" -> if (performGlobalAction(GLOBAL_ACTION_HOME)) "Went home." else "Failed."
        "recents" -> if (performGlobalAction(GLOBAL_ACTION_RECENTS)) "Opened recent apps." else "Failed."
        "notifications" -> if (performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)) "Opened notifications." else "Failed."
        "quick_settings" -> if (performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)) "Opened quick settings." else "Failed."
        "enter" -> pressEnter()
        else -> "Unknown key \"$key\"."
    }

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

    private fun appLabel(pkg: String?): String {
        if (pkg == null) return "unknown"
        return runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() + " ($pkg)"
        }.getOrDefault(pkg)
    }

    /** Set by openApp so the agent can wait for that app to appear. */
    @Volatile var lastOpenedPkg: String? = null

    fun openApp(name: String): String {
        val q = name.trim().lowercase()
        val all = apps()
        val app = all.firstOrNull { it.label.lowercase() == q || it.pkg.lowercase() == q }
            ?: all.firstOrNull { it.label.lowercase().startsWith(q) }
            ?: all.firstOrNull { it.label.lowercase().contains(q) }
            ?: return "No app called \"$name\" is installed."
        val launch = packageManager.getLaunchIntentForPackage(app.pkg) ?: return "Can't open ${app.label}."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        lastOpenedPkg = app.pkg
        return runCatching { startActivity(launch); "Opened ${app.label}." }
            .getOrElse { "Couldn't open ${app.label}: ${it.message}" }
    }

    // ---------- Floating status pill (shown while Nova works in other apps) ----------

    private var overlay: LinearLayout? = null
    private var overlayText: TextView? = null

    fun showOverlay(status: String) {
        if (overlay == null) {
            val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
            val label = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 13f
                maxLines = 1
                setPadding(dp(14), dp(8), dp(8), dp(8))
            }
            val stop = TextView(this).apply {
                text = "Stop"
                setTextColor(Color.parseColor("#F0A6CF"))
                textSize = 13f
                setPadding(dp(10), dp(8), dp(14), dp(8))
                setOnClickListener { Agent.stop() }
            }
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(Color.parseColor("#EB1C0E1E"))
                }
                addView(label)
                addView(stop)
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(36)
            }
            runCatching {
                (getSystemService(WINDOW_SERVICE) as WindowManager).addView(pill, lp)
                overlay = pill
                overlayText = label
            }
        }
        overlayText?.text = "✦  Nova is ${status.take(40)}"
    }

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

    fun hideOverlay() {
        overlay?.let { v -> runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v) } }
        overlay = null
        overlayText = null
    }
}
