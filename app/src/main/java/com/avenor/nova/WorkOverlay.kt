package com.avenor.nova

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
            setContent(content)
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
    /** You put her window somewhere yourself: there it stays, for this job. */
    private var dragged = false
    private fun place(low: Boolean) {
        val v = island ?: return; val lp = islandLp ?: return
        if (dragged || Teach.active.value) return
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
        v.setOnTouchListener { _, e -> if (e.action == android.view.MotionEvent.ACTION_OUTSIDE) felt?.invoke(e.eventTime); false }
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
        val v = if (hidden) android.view.View.INVISIBLE else android.view.View.VISIBLE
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
        island = null; edge = null; owner = null; islandLp = null; dragged = false
        marks.clear()
    }

    /** Teach mode: how many steps she's seen, and Done. Small so it never covers what you need to tap. */
    @Composable
    internal fun TeachPill() {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier.clip(shape).background(Color(0xEB0E0812)).border(0.6.dp, Color(0x33FFFFFF), shape).padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MiniMind(Agent.mood.value, Modifier.size(40.dp))
            Text("WATCHING", color = Color(0xFFA898B6), fontSize = 8.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
            Text("${Teach.steps.size} step${if (Teach.steps.size == 1) "" else "s"}", color = Color(0xFFEFE8F7), fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Brush.horizontalGradient(listOf(Pal.Purple, Pal.Pink)))
                    .clickable { Teach.finish() }.padding(horizontal = 12.dp, vertical = 8.dp),
            ) { Text("Done", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
        }
    }

    @Composable
    internal fun Island() {
        val start by Agent.taskLogStart
        val steps = ActivityLog.entries.drop(start).filter { it.kind == "act" }.map { stepName(it.text) }.takeLast(3)
        val latest = ActivityLog.entries.lastOrNull()?.let { if (it.kind == "result" || it.kind == "ai" || it.kind == "warn") it.text else null }
        val shape = RoundedCornerShape(26.dp)
        Column(
            Modifier.fillMaxWidth().clip(shape).background(Color(0xEB0E0812))
                .pointerInput(Unit) { detectVerticalDragGestures { e, dy -> e.consume(); drag(dy) } }
                .border(0.6.dp, Color(0x22FFFFFF), shape).padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiniMind(Agent.mood.value, Modifier.size(50.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("NOVA IS", color = Color(0xFFA898B6), fontSize = 9.sp, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
                    AnimatedContent(
                        status.value.ifEmpty { "thinking…" },
                        transitionSpec = { (fadeIn(tween(250)) + slideInVertically { it / 2 }) togetherWith fadeOut(tween(120)) },
                        label = "st",
                    ) { s ->
                        Text(s.replaceFirstChar { it.uppercase() }, color = Color(0xFFEFE8F7), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(if (Teach.active.value) Brush.horizontalGradient(listOf(Pal.Purple, Pal.Pink)) else SolidColor(Color(0x1AFFFFFF)))
                        .clickable { if (Teach.active.value) Teach.finish() else Agent.stop() }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                ) { Text(if (Teach.active.value) "Done ✓" else "Stop", color = Color(0xFFEFE8F7), fontSize = 13.sp) }
            }
            // One segment per step, the newest one still filling
            val total = maxOf(4, steps.size + 1)
            val t = rememberTime()
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in 0 until total) {
                    val done = i < ActivityLog.entries.drop(start).count { it.kind == "act" }.coerceAtMost(total - 1)
                    val current = !done && i == ActivityLog.entries.drop(start).count { it.kind == "act" }.coerceAtMost(total - 1)
                    Box(
                        Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x26FFFFFF))
                            .then(
                                if (done) Modifier.background(Brush.horizontalGradient(listOf(Pal.at(i * 0.08f), Pal.at(i * 0.08f + 0.1f))))
                                else if (current) Modifier.background(
                                    Brush.horizontalGradient(listOf(Pal.Purple, Pal.Cyan, Color.Transparent), startX = 0f,
                                        endX = 60f + 140f * ((sin(t.value * 3f) + 1f) / 2f)),
                                )
                                else Modifier,
                            ),
                    )
                }
            }
            // Stuck: a helping hand is welcome, and she says so.
            if (plea.value.isNotEmpty()) Text(plea.value, color = Color(0xFFFFD9EC), fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
            if (steps.isNotEmpty()) {
                Column(Modifier.padding(start = 6.dp, top = 8.dp)) {
                    steps.forEachIndexed { i, s ->
                        val last = i == steps.lastIndex
                        Row {
                            Text(if (last) "●" else "✓", color = if (last) Pal.Pink else Pal.Cyan, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                                modifier = Modifier.width(16.dp))
                            Text(s, color = if (last) Color(0xFFEFE8F7) else Color(0xFFA898B6), fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (latest != null) {
                Row(Modifier.padding(start = 6.dp, top = 6.dp)) {
                    Text("›", color = Pal.Pink, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(16.dp))
                    Text(latest.take(80), color = Color(0xFFC8BAD3), fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    /** "find_and_click {"text":"Send"} → Done." becomes "tap Send". */
    private fun stepName(raw: String): String {
        val name = raw.substringBefore(' ')
        val a = runCatching { org.json.JSONObject(raw.substringAfter(' ').substringBefore(" → ")) }.getOrNull()
        return when (name) {
            "open_app" -> "open ${a?.optString("name")}"
            "find_and_click" -> "tap ${a?.optString("text")}"
            "click", "long_click" -> "tap ${a?.optString("label").orEmpty()}".trim()
            "type_text" -> "type"
            "scroll" -> "scroll ${a?.optString("direction")}"
            "press" -> "press ${a?.optString("key")}"
            "look_at_screen" -> "look at the screen"
            else -> name.replace('_', ' ')
        }.take(40)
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
            drawRect(grad(false), Offset.Zero, androidx.compose.ui.geometry.Size(w, sw))
            drawRect(grad(false), Offset(0f, h - sw), androidx.compose.ui.geometry.Size(w, sw))
            drawRect(grad(true), Offset.Zero, androidx.compose.ui.geometry.Size(sw, h))
            drawRect(grad(true), Offset(w - sw, 0f), androidx.compose.ui.geometry.Size(sw, h))
            // soft glow inward
            drawRect(Brush.verticalGradient(listOf(Pal.Pink.copy(alpha = 0.18f), Color.Transparent), 0f, 26.dp.toPx()))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Pal.Purple.copy(alpha = 0.18f)), h - 26.dp.toPx(), h))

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
