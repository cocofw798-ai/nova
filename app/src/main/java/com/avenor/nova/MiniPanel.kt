package com.avenor.nova

import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.ReactiveBackground
import kotlinx.coroutines.delay

/** Gives a window outside an Activity what Compose needs to run. */
internal class OverlayOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    fun start() {
        saved.performRestore(null)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun stop() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}

/**
 * The little Nova window that slides up over any app when you say "Hey Nova".
 * It listens, answers, shrinks away while Nova works, then shows the reply.
 */
object MiniPanel {
    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private var voice: VoiceInput? = null

    private val transcript = mutableStateOf("")
    private val hint = mutableStateOf("")
    private val reply = mutableStateOf("")
    private val closing = mutableStateOf(false)
    private var startCount = 0

    val isOpen get() = view != null

    fun show(svc: AgentService) {
        if (view != null) {
            listen(svc)
            return
        }
        Visits.leave()
        transcript.value = ""
        hint.value = ""
        reply.value = ""
        closing.value = false

        val o = OverlayOwner().also { it.start() }
        val v = ComposeView(svc).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setContent { Panel(svc) }
            // Tapping outside the window closes it (unless Nova is busy).
            setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_OUTSIDE && !Agent.running.value) close()
                false
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM }
        runCatching {
            svc.getSystemService(WindowManager::class.java).addView(v, lp)
            view = v
            owner = o
            listen(svc)
        }.onFailure { o.stop() }
    }

    private fun listen(svc: AgentService) {
        transcript.value = ""
        hint.value = ""
        reply.value = ""
        voice?.destroy()
        voice = VoiceInput(
            svc,
            onPartial = { transcript.value = it },
            onFinal = { text ->
                transcript.value = text
                startCount = Agent.messages.size
                Agent.run(text, Agent.configFrom(svc), byVoice = true)
            },
            onFail = { hint.value = it },
        )
        if (voice?.start() != true) hint.value = "No speech recognizer on this phone."
    }

    /** Animates out, then removes the window. */
    fun close() {
        if (view == null || closing.value) return
        closing.value = true
        voice?.cancel()
        Speaker.stop()
    }

    private fun remove() {
        val v = view ?: return
        val svc = AgentService.instance
        runCatching { svc?.getSystemService(WindowManager::class.java)?.removeView(v) }
        owner?.stop()
        voice?.destroy()
        voice = null
        view = null
        owner = null
        WakeService.resume()
    }

    @Composable
    private fun Panel(svc: AgentService) {
        val mood by Agent.mood
        val level by Agent.level
        val running by Agent.running
        val msgCount = Agent.messages.size
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }

        // New reply from Nova → show it.
        LaunchedEffect(msgCount) {
            val last = Agent.messages.lastOrNull()
            if (last != null && !last.fromUser && msgCount > startCount) reply.value = last.text
        }
        // Done talking → close by itself after a moment.
        LaunchedEffect(mood, running, reply.value) {
            if (!running && mood == Mood.Idle && (reply.value.isNotEmpty() || hint.value.isNotEmpty())) {
                delay(if (reply.value.isNotEmpty()) 6000 else 3000)
                close()
            }
        }
        // Slide out, then remove the window.
        LaunchedEffect(closing.value) {
            if (closing.value) {
                shown = false
                delay(350)
                remove()
            }
        }

        // While Nova taps around in apps, the window steps aside (the small pill shows progress).
        AnimatedVisibility(
            visible = shown && !running,
            enter = slideInVertically(spring(dampingRatio = 0.75f, stiffness = 280f)) { it } + fadeIn(),
            exit = slideOutVertically(tween(300)) { it } + fadeOut(tween(300)),
        ) {
            Box(
                Modifier.fillMaxWidth().padding(10.dp).navigationBarsPadding()
                    .clip(RoundedCornerShape(32.dp))
                    .border(1.dp, Nova.Border, RoundedCornerShape(32.dp)),
            ) {
                Box(Modifier.matchParentSize()) { com.avenor.nova.ui.AuroraBackground(mood) }
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("✦", color = Nova.Pink, fontSize = 16.sp)
                        Spacer(Modifier.width(6.dp))
                        Text("Nova", fontFamily = Nova.Serif, fontSize = 22.sp, color = Nova.Text)
                        Spacer(Modifier.weight(1f))
                        SmallButton("Open") {
                            close()
                            svc.startActivity(Intent(svc, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        Spacer(Modifier.width(8.dp))
                        SmallButton("✕") { close() }
                    }
                    Spacer(Modifier.height(14.dp))
                    val text = when {
                        reply.value.isNotEmpty() -> reply.value
                        hint.value.isNotEmpty() -> hint.value
                        transcript.value.isNotEmpty() -> transcript.value
                        else -> "I'm listening…"
                    }
                    AnimatedContent(
                        targetState = text,
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                        label = "t",
                    ) { t ->
                        Text(
                            t, fontFamily = Nova.Serif,
                            fontStyle = if (reply.value.isEmpty()) FontStyle.Italic else FontStyle.Normal,
                            fontSize = if (t.length > 140) 18.sp else 24.sp, lineHeight = if (t.length > 140) 23.sp else 29.sp,
                            color = if (reply.value.isEmpty() && transcript.value.isEmpty()) Nova.PinkLight else Nova.Text,
                            maxLines = 8, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        MiniOrb(mood, level) {
                            when (mood) {
                                Mood.Listening -> voice?.stop()
                                Mood.Speaking -> Speaker.stop()
                                else -> listen(svc) // ask a follow-up
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SmallButton(label: String, onClick: () -> Unit) {
        Box(
            Modifier.clip(RoundedCornerShape(50)).background(Nova.GlassStrong).border(1.dp, Nova.Border, RoundedCornerShape(50))
                .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        ) { Text(label, color = Nova.Text, fontSize = 13.sp, textAlign = TextAlign.Center) }
    }

    @Composable
    private fun MiniOrb(mood: Mood, level: Float, onClick: () -> Unit) {
        val active = mood == Mood.Listening || mood == Mood.Speaking
        val scale by animateFloatAsState(if (active) 1f + level * 0.25f else 1f, spring(dampingRatio = 0.5f, stiffness = 400f), label = "s")
        val loop = rememberInfiniteTransition(label = "l")
        val r by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "r")
        val breathe by loop.animateFloat(0.9f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "b")
        Box(Modifier.size(70.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2, size.height / 2)
                val base = size.minDimension / 2 * 0.72f
                if (active) for (k in 0..1) {
                    val f = (r + k * 0.5f) % 1f
                    drawCircle(Nova.Pink.copy(alpha = (1f - f) * (0.3f + level * 0.5f)), base * (1f + f * 0.6f), c, style = Stroke(2.dp.toPx()))
                }
            }
            Box(
                Modifier.size(48.dp).scale(if (active) scale else breathe).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFFFBD9EA), Color(0xFFEE9CC8), Color(0xFFC2418F))))
                    .clickable(onClick = onClick),
            )
        }
    }
}
