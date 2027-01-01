package com.avenor.nova

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.drawBehind
import com.avenor.nova.ui.World
import com.avenor.nova.ui.Worlds
import com.avenor.nova.ui.ink
import com.avenor.nova.ui.veil
import com.avenor.nova.ui.Nova
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.avenor.nova.ui.MiniMind
import com.avenor.nova.ui.Pal
import com.avenor.nova.ui.rememberTime
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What you see while Nova works inside other apps: a small window at the top with her
 * particle core, what she's doing and her steps, plus a thin flowing edge round the
 * screen and a glowing mark wherever she touches.
 */
object WorkOverlay {
    /** A touch she made: a tap (x2 < 0) or a swipe. Screen pixels. */
    data class Mark(val x: Float, val y: Float, val x2: Float, val y2: Float, val at: Long)

    internal val status = mutableStateOf("")
    private val marks = mutableStateListOf<Mark>()

    private var island: ComposeView? = null
    private var islandLp: WindowManager.LayoutParams? = null
    private var edge: ComposeView? = null
    private var owner: OverlayOwner? = null

    fun show(svc: AgentService, s: String) {
        status.value = s
        if (island != null) return
        val o = OverlayOwner().also { it.start() }
        fun view(content: @Composable () -> Unit) = ComposeView(svc).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setContent { com.avenor.nova.ui.NovaLook(content) }
        }
        val wm = svc.getSystemService(WindowManager::class.java)
        val edgeLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val teaching = Teach.active.value
        val lp = WindowManager.LayoutParams(
            if (teaching) WindowManager.LayoutParams.WRAP_CONTENT else WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (teaching) {
                // While you teach her, stay out of the way: a small pill on the right edge, mid-screen.
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                x = (6 * svc.resources.displayMetrics.density).toInt()
            } else {
                gravity = Gravity.TOP
                y = (30 * svc.resources.displayMetrics.density).toInt()
                horizontalMargin = 0.03f
            }
        }
        runCatching {
            val e = view { Edge() }
            wm.addView(e, edgeLp)
            edge = e
            val i = view { if (teaching) TeachPill() else Island() }
            wm.addView(i, lp)
            island = i; islandLp = lp; owner = o
            if (!teaching) listen(i)
            OwnWindow.frame.value?.let { dock(it) }
            if (HomeActivity.inFront) setHidden(false)
        }.onFailure { hide(svc) }
    }

    /** Her own touches (from, until), so she doesn't mistake them for yours. By when they happened: on a busy phone they arrive late. */
    private val ownTouches = ArrayDeque<LongRange>()
    fun ownTouch(from: Long, until: Long) = synchronized(ownTouches) { ownTouches.removeAll { it.first == from }; ownTouches.addLast(from..until); while (ownTouches.size > 12) ownTouches.removeFirst() }
    internal fun isOwn(at: Long) = synchronized(ownTouches) { ownTouches.any { at in it } }
    /** While she explores by herself: the screen stays on, and your touch anywhere means "stop". */
    fun lend(svc: AgentService, on: Boolean) {
        val v = island ?: return
        val lp = islandLp ?: return
        val f = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        lp.flags = if (on) lp.flags or f else lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        val since = SystemClock.uptimeMillis()
        @Suppress("ClickableViewAccessibility")
        if (!on) listen(v) else v.setOnTouchListener(android.view.View.OnTouchListener { _, e ->
            if (e.action == android.view.MotionEvent.ACTION_OUTSIDE && !Explore.touched) {
                val own = isOwn(e.eventTime) || e.eventTime < since
                ActivityLog.log("ai", "Touch while exploring: ${if (own) "mine" else "yours"} (${SystemClock.uptimeMillis() - e.eventTime} ms ago, device ${e.deviceId})")
                if (!own) Explore.touched = true
            }
            false
        })
        runCatching { svc.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) }
    }

    /** Lets her own taps go through the window (so she never taps herself), then turns it back on. */
    fun passThrough(svc: AgentService, on: Boolean) {
        val v = island ?: return
        val lp = islandLp ?: return
        lp.flags = if (on) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { svc.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) }
    }

    /** For the tests: how long her finger waits before it goes through her own window, and where that window is. */
    internal var settleMs = 140L
    internal fun where(): String = island?.let { v -> val at = IntArray(2).also { v.getLocationOnScreen(it) }; "${at[0]},${at[1]} ${v.width}x${v.height} vis=${v.visibility} attached=${v.isAttachedToWindow} flags=${islandLp?.flags}" } ?: "no window"

    /** Somebody else than her touched the screen while she works (when). */
    @Volatile var felt: ((Long) -> Unit)? = null
    /** She's stuck, and a hand is welcome. */
    val plea = mutableStateOf("")
    /** Asks for a hand, and gets out of its way: the button you'd press for her may be right under this window (TikTok's search button was). */
    fun plead(text: String) { plea.value = text; Agent.onMain { place(if (text.isEmpty()) false else (marks.lastOrNull()?.let { maxOf(it.y, it.y2) } ?: 0f) < (island?.resources?.displayMetrics?.heightPixels ?: 0) / 2) } }
    /** When you last touched the screen yourself. */
    @Volatile var yours = 0L
    /** She works in a window of her own: then her bar is a small pill on top of it, and the light goes around that window. */
    @Volatile private var docked: android.graphics.Rect? = null
    fun dock(r: android.graphics.Rect?) {
        docked = r
        val v = island ?: return; val lp = islandLp ?: return
        if (dragged || Teach.active.value) return
        val d = v.resources.displayMetrics.density
        lp.width = if (r == null) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        lp.gravity = Gravity.TOP; lp.y = if (r == null) (30 * d).toInt() else maxOf((26 * d).toInt(), r.top - (54 * d).toInt())
        runCatching { v.context.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) }
        setHidden(v.visibility != android.view.View.VISIBLE && !HomeActivity.inFront)
    }
    /** You put her window somewhere yourself: there it stays, for this job. */
    private var dragged = false
    private fun place(low: Boolean) {
        val v = island ?: return; val lp = islandLp ?: return
        if (dragged || Teach.active.value || docked != null) return
        val g = if (low) Gravity.BOTTOM else Gravity.TOP
        if (lp.gravity == g) return
        lp.gravity = g; lp.y = ((if (low) 110 else 30) * v.resources.displayMetrics.density).toInt()
        runCatching { v.context.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) }
    }
    private fun drag(dy: Float) {
        val v = island ?: return; val lp = islandLp ?: return
        dragged = true
        val h = v.resources.displayMetrics.heightPixels
        lp.y = (lp.y + (if (lp.gravity == Gravity.BOTTOM) -dy else dy).toInt()).coerceIn(0, maxOf(0, h - v.height))
        runCatching { v.context.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) }
    }
    private fun listen(v: ComposeView) {
        @Suppress("ClickableViewAccessibility")
        v.setOnTouchListener { _, e -> if (e.action == android.view.MotionEvent.ACTION_OUTSIDE) { if (!isOwn(e.eventTime)) yours = SystemClock.uptimeMillis(); felt?.invoke(e.eventTime) }; false }
    }

    /** Is this spot under her own window? */
    fun covers(x: Float, y: Float): Boolean {
        val v = island ?: return false
        if (v.width == 0 || v.visibility != android.view.View.VISIBLE) return false
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        return x >= at[0] - 12 && x <= at[0] + v.width + 12 && y >= at[1] - 12 && y <= at[1] + v.height + 12
    }

    /** Hides her window and edge for a moment, so a screenshot shows only the app. */
    fun setHidden(hidden: Boolean) {
        // On her own home screen the wall itself shows what she's doing.
        val v = if (hidden || HomeActivity.inFront && !Teach.active.value && docked == null) android.view.View.INVISIBLE else android.view.View.VISIBLE
        island?.visibility = v
        edge?.visibility = v
    }

    fun touch(x: Float, y: Float, x2: Float = -1f, y2: Float = -1f) {
        val now = SystemClock.uptimeMillis()
        marks.removeAll { now - it.at > 2500 }
        marks += Mark(x, y, x2, y2, now)
    }

    fun hide(svc: AgentService) {
        val wm = svc.getSystemService(WindowManager::class.java)
        island?.let { runCatching { wm.removeView(it) } }
        edge?.let { runCatching { wm.removeView(it) } }
        owner?.stop()
        island = null; edge = null; owner = null; islandLp = null; dragged = false; docked = null
        marks.clear()
    }

    /** Teach mode: how many steps she's seen, and Done. Small so it never covers what you need to tap. */
    @Composable
    internal fun TeachPill() {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier.clip(shape).background(Nova.Sheet, alpha = 0.95f).border(0.6.dp, veil(0x33FFFFFF), shape).padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MiniMind(Agent.mood.value, Modifier.size(40.dp))
            Text("Watching", color = ink(0xFFA898B6), fontSize = 11.sp, fontFamily = Nova.Sans, letterSpacing = 1.sp)
            Text("${Teach.steps.size} step${if (Teach.steps.size == 1) "" else "s"}", color = ink(0xFFEFE8F7), fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Nova.PinkGradient)
                    .clickable { Teach.finish() }.padding(horizontal = 12.dp, vertical = 8.dp),
            ) { Text("Done", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
        }
    }

    /** Side by side: what she's doing, as small as it can be, on top of her own window. */
    @Composable
    internal fun Pill() {
        val shape = RoundedCornerShape(50)
        Row(
            Modifier.widthIn(max = 300.dp).clip(shape).background(Nova.Sheet, alpha = 0.95f).pointerInput(Unit) { detectVerticalDragGestures { e, dy -> e.consume(); drag(dy) } }
                .border(1.2.dp, Brush.verticalGradient(listOf(Color(0x99FFFFFF), Color(0x26FFFFFF))), shape).padding(start = 6.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiniMind(Agent.mood.value, Modifier.size(32.dp)); Spacer(Modifier.width(6.dp))
            Text(plea.value.ifEmpty { status.value.ifEmpty { "thinking…" } }.replaceFirstChar { it.uppercase() }, color = Nova.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clip(shape).background(Nova.PinkGradient).clickable { Agent.stop() }.padding(horizontal = 14.dp, vertical = 8.dp)) { Text("Stop", color = Nova.OnPink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }
    }

    /** Her window while she works in another app: what she's doing, and it fills up as she gets further. */
    @Composable
    internal fun Island() {
        if (OwnWindow.frame.value != null) { Pill(); return }
        val live = rememberLive()
        val shape = RoundedCornerShape(30.dp)
        val teaching = Teach.active.value
        val part by animateFloatAsState(live?.part ?: 0.08f, tween(900), label = "fill")
        val t = rememberTime()
        val fill = if (Worlds.now == World.Sky && Worlds.look.light) Color(0xFFFFC2AD) else if (Worlds.now == World.Liquid) Color(0xFFD8404F) else if (Worlds.now == World.Sky) Color(0xFF4A63C0) else Color(0xFF9A3E7C)
        Column(
            Modifier.fillMaxWidth().clip(shape).background(Nova.Sheet, alpha = 0.95f)
                .pointerInput(Unit) { detectVerticalDragGestures { e, dy -> e.consume(); drag(dy) } }
                .drawBehind {
                    // The glass fills up from the left, with a wave at its edge.
                    val x = size.width * part; val a = 7.dp.toPx()
                    drawPath(Path().apply { moveTo(0f, 0f); lineTo(x, 0f); for (i in 0..12) lineTo(x + a * sin(i * 0.7f + t.value * 2.2f), size.height * i / 12); lineTo(0f, size.height); close() }, fill.copy(alpha = 0.62f))
                }
                .border(1.2.dp, Brush.verticalGradient(listOf(Color(0x99FFFFFF), Color(0x26FFFFFF))), shape).padding(start = 10.dp, end = 12.dp, top = 9.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiniMind(Agent.mood.value, Modifier.size(52.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(live?.let { "${it.who()}, ${it.time()}" } ?: "Nova", color = Nova.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    AnimatedContent(
                        status.value.ifEmpty { "thinking…" },
                        transitionSpec = { (fadeIn(tween(250)) + slideInVertically { it / 2 }) togetherWith fadeOut(tween(120)) },
                        label = "st",
                    ) { s ->
                        Text(s.replaceFirstChar { it.uppercase() }, color = Nova.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Nova.PinkGradient)
                        .clickable { if (teaching) Teach.finish() else Agent.stop() }
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) { Text(if (teaching) "Done ✓" else "Stop", color = Nova.OnPink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
            // Stuck: a helping hand is welcome, and she says so.
            if (plea.value.isNotEmpty()) Text(plea.value, color = Nova.Text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
            val done = live?.steps?.filter { it.second == 0 }?.takeLast(2).orEmpty()
            if (done.isNotEmpty()) Column(Modifier.padding(start = 6.dp, top = 6.dp)) {
                done.forEach { (s, _) -> Text("✓  $s", color = Nova.Text, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }

    @Composable
    private fun Edge() {
        val t = rememberTime()
        var origin by remember { mutableStateOf(Offset.Zero) }
        Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionOnScreen() }) {
            val s = t.value
            val w = size.width; val h = size.height
            val sw = 2.dp.toPx()
            val shift = (s * 0.25f) % 1f
            fun grad(vertical: Boolean) = if (vertical)
                Brush.verticalGradient(List(6) { Pal.at(it / 5f + shift) }, 0f, h)
            else Brush.horizontalGradient(List(6) { Pal.at(it / 5f + shift) }, 0f, w)
            val own = OwnWindow.frame.value
            if (own != null) {
                val at = Offset(own.left - origin.x, own.top - origin.y); val size = androidx.compose.ui.geometry.Size(own.width().toFloat(), own.height().toFloat())
                val around = Brush.linearGradient(List(6) { Pal.at(it / 5f + shift) }, at, at + Offset(size.width, size.height)); val round = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx())
                drawRoundRect(around, at, size, round, alpha = 0.28f, style = Stroke(9.dp.toPx())); drawRoundRect(around, at, size, round, style = Stroke(2.5.dp.toPx()))
            } else {
            drawRect(grad(false), Offset.Zero, androidx.compose.ui.geometry.Size(w, sw))
            drawRect(grad(false), Offset(0f, h - sw), androidx.compose.ui.geometry.Size(w, sw))
            drawRect(grad(true), Offset.Zero, androidx.compose.ui.geometry.Size(sw, h))
            drawRect(grad(true), Offset(w - sw, 0f), androidx.compose.ui.geometry.Size(sw, h))
            // soft glow inward
            drawRect(Brush.verticalGradient(listOf(Pal.Pink.copy(alpha = 0.18f), Color.Transparent), 0f, 26.dp.toPx()))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Pal.Purple.copy(alpha = 0.18f)), h - 26.dp.toPx(), h))
            }

            val now = SystemClock.uptimeMillis()
            for (m in marks.toList()) {
                val age = (now - m.at) / 1000f
                if (age > 2.2f) continue
                val fade = (1f - age / 2.2f).coerceIn(0f, 1f)
                val p = Offset(m.x - origin.x, m.y - origin.y)
                if (m.x2 >= 0f) {
                    val q = Offset(m.x2 - origin.x, m.y2 - origin.y)
                    drawLine(Pal.Pink.copy(alpha = 0.85f * fade), p, q, 2.dp.toPx(), StrokeCap.Round,
                        PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 8.dp.toPx()), -s * 40f))
                    val len = hypot(q.x - p.x, q.y - p.y).coerceAtLeast(1f)
                    val ux = (q.x - p.x) / len; val uy = (q.y - p.y) / len
                    val head = Path().apply {
                        moveTo(q.x - ux * 12.dp.toPx() - uy * 7.dp.toPx(), q.y - uy * 12.dp.toPx() + ux * 7.dp.toPx())
                        lineTo(q.x, q.y)
                        lineTo(q.x - ux * 12.dp.toPx() + uy * 7.dp.toPx(), q.y - uy * 12.dp.toPx() - ux * 7.dp.toPx())
                    }
                    drawPath(head, Pal.Pink.copy(alpha = fade), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                }
                val ring = (age * 1.4f) % 1f
                drawCircle(Pal.Pink.copy(alpha = fade * (1f - ring)), 12.dp.toPx() + ring * 22.dp.toPx(), p, style = Stroke(2.dp.toPx()))
                drawCircle(Pal.Pink.copy(alpha = 0.35f * fade), 16.dp.toPx(), p)
                drawCircle(Color.White.copy(alpha = fade), 6.dp.toPx(), p)
            }
        }
    }
}
