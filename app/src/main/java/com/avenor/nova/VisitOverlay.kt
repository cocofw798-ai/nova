package com.avenor.nova

import com.avenor.nova.ui.film
import com.avenor.nova.ui.ink
import com.avenor.nova.ui.veil
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.avenor.nova.ui.Face
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.NovaBlob
import com.avenor.nova.ui.RoomArt
import com.avenor.nova.ui.Signs
import com.avenor.nova.ui.rememberTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sin

/** Nova at the edge of your screen ([Visits]): first half in, holding up a picture; tapped, she comes in and you answer her. */
object VisitOverlay {
    enum class Step { Peek, In, Play, Answered, Gone }
    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private var done: CompletableDeferred<Visits.End>? = null
    internal val step = mutableStateOf(Step.Peek)
    internal val says = mutableStateOf("")
    internal val glad = mutableStateOf(true)
    val isOpen get() = view != null

    /** How long she waits at the edge before she goes back by herself. */
    const val WAIT = 14_000L

    internal fun end(e: Visits.End) { done?.complete(e) }

    /** Lets her come over and returns how it went. [welcome]: may she still be there? */
    suspend fun show(svc: AgentService, v: Visits.Visit, welcome: () -> Boolean): Visits.End {
        if (view != null) return Visits.End.Interrupted
        val d = CompletableDeferred<Visits.End>(); done = d
        step.value = Step.Peek; says.value = ""; glad.value = true
        val o = OverlayOwner().also { it.start() }
        val w = ComposeView(svc).apply { setViewTreeLifecycleOwner(o); setViewTreeSavedStateRegistryOwner(o); setContent { com.avenor.nova.ui.NovaLook { Visitor(v, { answer(svc, v, true) }, { answer(svc, v, false) }, { end(Visits.End.Swiped) }) { won, about -> finish(Visits.End.Yes, won > 0 || v.game != Play.Game.Quiz, Play.played(svc, v.game ?: return@Visitor, won, about)) } } } }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; y = (svc.resources.displayMetrics.heightPixels * 0.24f).toInt(); title = "Nova visiting" }
        val wm = svc.getSystemService(WindowManager::class.java)
        if (runCatching { wm.addView(w, lp) }.isFailure) { o.stop(); done = null; return Visits.End.Interrupted }
        view = w; owner = o; runCatching { Moods.refresh(svc) }
        if (v.kind == Visits.Kind.Called) w.post { runCatching { w.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } } // "I felt that"
        try {
            var quiet = 0L; var was = step.value // how long nobody has touched her
            while (!d.isCompleted) {
                delay(250); quiet += 250
                if (step.value != was) { was = step.value; quiet = 0 }
                if (was == Step.Answered) continue
                if (quiet % 1000 == 0L && !welcome()) end(Visits.End.Interrupted)
                if (quiet > (if (was == Step.In || was == Step.Play) 40_000L else WAIT)) end(Visits.End.Ignored)
            }
            val e = d.await()
            step.value = Step.Gone
            if (e != Visits.End.Interrupted) delay(420) // her way out
            return e
        } finally {
            runCatching { wm.removeView(w) }
            o.stop(); view = null; owner = null; done = null
        }
    }

    private fun answer(svc: AgentService, v: Visits.Visit, yes: Boolean) {
        if (step.value == Step.Answered || done?.isCompleted != false) return
        if (yes && v.game != null) { step.value = Step.Play; return }
        val s = runCatching { if (yes) v.onYes(svc) else v.onNo(svc) }.onFailure { ActivityLog.log("warn", "Her visit (${v.key}): ${it.message}") }.getOrDefault("")
        val e = if (yes) Visits.End.Yes else Visits.End.No
        finish(e, yes, s)
    }
    /** Her last words, and then she goes. */
    private fun finish(e: Visits.End, happy: Boolean, s: String) {
        if (step.value == Step.Answered || done?.isCompleted != false) return
        if (s.isEmpty()) { end(e); return }
        glad.value = happy; says.value = s; step.value = Step.Answered
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ end(e) }, 1600L + s.length * 35L)
    }

    @Composable
    internal fun Pic(p: RoomArt.Px, box: Dp) {
        val img = remember(p) { android.graphics.Bitmap.createBitmap(p.a, p.w, p.h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }
        val k = box / maxOf(p.w, p.h)
        Canvas(Modifier.size(k * p.w, k * p.h)) { drawImage(img, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None) }
    }

    /** A sheet of paper with her drawing on it, held up a bit crooked. */
    @Composable
    private fun Sheet(p: RoomArt.Px, size: Dp, tilt: Float, modifier: Modifier = Modifier) = Box(
        modifier.rotate(tilt).size(size).clip(RoundedCornerShape(size / 9)).background(Color(0xFFFFF8EC)).border(1.dp, Color(0x55B58AD0), RoundedCornerShape(size / 9)), contentAlignment = Alignment.Center,
    ) { Pic(p, size * 0.72f) }

    @Composable
    internal fun Visitor(v: Visits.Visit, onYes: () -> Unit, onNo: () -> Unit, onSwipe: () -> Unit, onPlayed: (Int, String) -> Unit = { _, _ -> }) {
        val s by step; val say by says; val happy by glad
        val time by rememberTime()
        val far = with(androidx.compose.ui.platform.LocalDensity.current) { 150.dp.toPx() }
        val x = remember { Animatable(-far) }
        var drag by remember { mutableFloatStateOf(0f) }; val finger = remember { FloatArray(2) }
        LaunchedEffect(s) {
            when (s) {
                Step.Peek -> x.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 220f))
                Step.Gone -> x.animateTo(-far * 2.2f, tween(380, easing = FastOutSlowInEasing))
                else -> x.animateTo(0f, tween(200))
            }
        }
        val inside = s == Step.In || s == Step.Play || s == Step.Answered || (s == Step.Gone && say.isNotEmpty())
        Box(
            Modifier
                // Where your finger came down and where it is now: a quick flick does its last stretch while letting go. (Outside the offset: she moves along with your finger.)
                .pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.firstOrNull()?.let { if (it.pressed && !it.previousPressed) finger[0] = it.position.x; finger[1] = it.position.x } } } }
                .offset { IntOffset((x.value + minOf(0f, drag)).roundToInt(), 0) }
                .pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { if (minOf(drag, finger[1] - finger[0]) < -40.dp.toPx()) onSwipe() else drag = 0f }, onDragCancel = { drag = 0f }) { ch, d -> ch.consume(); drag += d } }
                .semantics { contentDescription = "Nova is here. ${v.line}" },
        ) {
            if (!inside) Box(Modifier.padding(vertical = 8.dp).size(if (v.kind == Visits.Kind.Called) 236.dp else 118.dp, if (v.kind == Visits.Kind.Called && v.no.isNotEmpty()) 136.dp else 100.dp).clickable(remember { MutableInteractionSource() }, null) { if (v.kind == Visits.Kind.Called) onYes() else step.value = Step.In }) {
                // Half of her is still behind the edge.
                NovaBlob(Moods.face(), Modifier.offset((-34).dp, (12 + 2.5f * sin(time * 2.2f)).dp).size(88.dp))
                if (v.kind == Visits.Kind.Called) Text(v.line, color = Color(0xFF5A1F45), fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.offset(58.dp, (26 + 2.5f * sin(time * 2.2f)).dp).widthIn(max = 176.dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)).background(Color(0xFFFFF1F8)).padding(horizontal = 13.dp, vertical = 10.dp))
                if (v.kind == Visits.Kind.Called && v.no.isNotEmpty()) Box(Modifier.offset(58.dp, 88.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(50)).background(Nova.Sheet).border(1.dp, Nova.Border, RoundedCornerShape(50)).clickable(onClick = onNo).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) { Text(v.no, color = Nova.Text, fontSize = 13.sp) }
                if (v.kind != Visits.Kind.Called) Sheet(v.art, 54.dp, 7f + 5f * sin(time * 3.2f), Modifier.offset(52.dp, (10 + 2.5f * sin(time * 2.2f)).dp))
            } else Row(Modifier.padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 10.dp).widthIn(max = 356.dp).clip(RoundedCornerShape(26.dp)).background(Nova.Sheet).border(1.dp, Nova.Border, RoundedCornerShape(26.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                NovaBlob(if (s == Step.Answered || say.isNotEmpty()) (if (happy) Face.Happy else Face.Stuck) else Moods.face(), Modifier.size(76.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    if (say.isNotEmpty()) Text(say, color = Nova.Text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                    else if (s == Step.Play) PlayCard.Table(v, onPlayed)
                    else {
                        Sheet(v.art, 92.dp, -3f, Modifier.padding(4.dp))
                        Text(v.line, color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Answer("heart", v.yes, true, onYes); Answer(if (v.kind == Visits.Kind.Hobby) "star" else "cross", v.no, false, onNo)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Answer(sign: String, label: String, main: Boolean, onClick: () -> Unit) {
        val shape = RoundedCornerShape(50)
        val p = remember(sign) { Signs.of(sign) }
        Row((if (main) Modifier.clip(shape).background(Nova.PinkGradient) else Modifier.clip(shape).background(film(0x1FFFFFFF))).clickable(onClick = onClick).heightIn(min = 42.dp).padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Pic(p, if (main || sign == "star") 16.dp else 11.dp)
            Text(label, color = if (main) Nova.OnPink else Nova.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(start = 7.dp))
        }
    }
}
