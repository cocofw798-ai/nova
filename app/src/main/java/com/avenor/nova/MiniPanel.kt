package com.avenor.nova

import com.avenor.nova.ui.film
import com.avenor.nova.ui.ink
import com.avenor.nova.ui.veil
import com.avenor.nova.ui.hs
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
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
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { Agent.onMain { stop() }; return }
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}

/**
 * The little Nova window that slides up over any app when you say "Hey Nova".
 * It listens, answers, shrinks away while Nova works, then shows the reply.
 * Called with two taps on the back it's a little chat instead: type or talk, and the app you're in stays where it is.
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
    /** The little chat: where in the messages it began, and whether the keyboard may come up (only then the window takes the keys from your app). */
    private var chat = false
    private var chatFrom = 0
    internal val typed = mutableStateOf("")
    private val typing = mutableStateOf(false)
    private var params: WindowManager.LayoutParams? = null

    val isOpen get() = view != null

    fun show(svc: AgentService, chat: Boolean = false) {
        if (view != null) {
            if (!chat) listen(svc)
            return
        }
        this.chat = chat; chatFrom = Agent.messages.size; startCount = chatFrom; typed.value = ""; typing.value = false
        Visits.leave()
        transcript.value = ""
        hint.value = ""
        reply.value = ""
        closing.value = false

        val o = OverlayOwner().also { it.start() }
        val v = ComposeView(svc).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setContent { com.avenor.nova.ui.NovaLook { if (chat) Chat(svc) else Panel(svc) } }
            // Tapping outside the window closes it (unless Nova is busy).
            setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_OUTSIDE && !Agent.running.value) { if (chat && (typing.value || typed.value.isNotBlank())) Unit else close() } // while you type, the keyboard itself is "outside": ✕ and back close it then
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
                (if (chat) 0 else WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS),
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM; title = "Nova chat"; if (chat) @Suppress("DEPRECATION") { softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE } }
        runCatching {
            svc.getSystemService(WindowManager::class.java).addView(v, lp)
            view = v
            owner = o
            params = lp
            if (!chat) listen(svc)
        }.onFailure { o.stop() }
    }

    /** Takes the keyboard, or gives it back to the app underneath. */
    private fun keys(on: Boolean) {
        val v = view ?: return; val lp = params ?: return
        val f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        lp.flags = if (on) lp.flags and f.inv() else lp.flags or f
        runCatching { AgentService.instance?.getSystemService(WindowManager::class.java)?.updateViewLayout(v, lp) }
        typing.value = on
    }
    internal fun send(svc: AgentService, text: String, byVoice: Boolean = false) {
        val t = (if (byVoice || Messenger.need != null) text else Typos.fix(svc, text)).trim()
        if (t.isEmpty() || Agent.running.value) return
        typed.value = ""; keys(false); reply.value = ""; hint.value = ""; transcript.value = ""
        startCount = Agent.messages.size
        Agent.run(t, Agent.configFrom(svc), byVoice = byVoice)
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
                if (chat) { send(svc, text, byVoice = true); return@VoiceInput }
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
        params = null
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
                        Text("Nova", fontFamily = Nova.Serif, fontSize = 22.hs, color = Nova.Text)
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
                            fontSize = if (t.length > 140) 18.hs else 24.hs, lineHeight = if (t.length > 140) 23.hs else 29.hs,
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

    /** The little chat over your app. */
    @Composable
    internal fun Chat(svc: AgentService) {
        val mood by Agent.mood; val level by Agent.level; val running by Agent.running
        val count = Agent.messages.size
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        LaunchedEffect(closing.value) { if (closing.value) { shown = false; delay(300); remove() } }
        val here = Agent.messages.drop(minOf(chatFrom, count)).takeLast(8)
        // She did what you asked and you're back in your app: the chat goes by itself, unless you're still talking.
        LaunchedEffect(count, running, typing.value, typed.value, mood) {
            if (!running && !typing.value && typed.value.isEmpty() && mood == Mood.Idle && here.lastOrNull()?.fromUser == false) { delay(12_000); close() }
        }
        AnimatedVisibility(visible = shown && !running, enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = 320f)) { it } + fadeIn(), exit = slideOutVertically(tween(260)) { it } + fadeOut(tween(260))) {
            ChatCard(here, mood, level, if (mood == Mood.Listening) transcript.value.ifEmpty { "Listening…" } else hint.value, typed.value, typing.value,
                onType = { typed.value = it }, onKeys = { voice?.cancel(); hint.value = ""; keys(true) }, onSend = { send(svc, it) },
                onMic = { when (mood) { Mood.Listening -> voice?.stop(); Mood.Speaking -> Speaker.stop(); else -> { keys(false); WakeService.pause(); listen(svc) } } },
                onOpen = { close(); svc.startActivity(Intent(svc, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, onClose = { if (typing.value) keys(false); close() })
        }
    }

    private val TRY = listOf("Open a window for YouTube", "What's on my screen?", "Set a timer for 10 minutes")

    @Composable
    internal fun ChatCard(l: List<ChatMsg>, mood: Mood, level: Float, note: String, text: String, keys: Boolean, onType: (String) -> Unit, onKeys: () -> Unit, onSend: (String) -> Unit, onMic: () -> Unit, onOpen: () -> Unit, onClose: () -> Unit) {
        val focus = remember { FocusRequester() }
        val board = LocalSoftwareKeyboardController.current
        LaunchedEffect(keys) { if (keys) { delay(120); runCatching { focus.requestFocus() }; delay(80); board?.show() } }
        Box(
            Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(28.dp)).background(Nova.Sheet).border(1.dp, Nova.Border, RoundedCornerShape(28.dp))
                .onPreviewKeyEvent { if (it.key == Key.Back) { onClose(); true } else false },
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("✦", color = Nova.Pink, fontSize = 14.sp); Spacer(Modifier.width(6.dp))
                    Text("Nova", fontFamily = Nova.Serif, fontSize = 20.hs, color = Nova.Text); Spacer(Modifier.weight(1f))
                    SmallButton("Open", onOpen); Spacer(Modifier.width(8.dp)); SmallButton("✕", onClose)
                }
                val scroll = rememberScrollState()
                LaunchedEffect(l.size, l.lastOrNull()?.text) { delay(60); scroll.animateScrollTo(scroll.maxValue) }
                Column(Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(max = 230.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (l.isEmpty()) Bubble("Hey! What can I do for you?", false)
                    l.forEach { Bubble(it.text.replace("**", ""), it.fromUser) }
                }
                if (note.isNotEmpty()) Text(note, color = Nova.PinkLight, fontSize = 14.sp, fontStyle = FontStyle.Italic, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
                if (l.isEmpty() && text.isEmpty()) Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { TRY.forEach { t -> SmallButton(t) { onSend(t) } } }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(film(0x1FFFFFFF)).border(1.dp, Nova.Border, RoundedCornerShape(22.dp)).padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) Text("Tell me…", color = Nova.Faint, fontSize = 15.sp)
                        BasicTextField(text, onType, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Message to Nova" }, enabled = keys, textStyle = TextStyle(color = Nova.Text, fontSize = 15.sp), cursorBrush = SolidColor(Nova.Pink), maxLines = 3,
                            keyboardOptions = TYPING, keyboardActions = KeyboardActions(onSend = { onSend(text) }))
                        // The first tap asks for the keyboard; until then your app keeps it.
                        if (!keys) Box(Modifier.matchParentSize().clickable(onClick = onKeys).semantics { contentDescription = "Type to Nova" })
                    }
                    Spacer(Modifier.width(10.dp))
                    if (text.isNotBlank()) Box(Modifier.size(46.dp).clip(CircleShape).background(Nova.PinkGradient).clickable { onSend(text) }.semantics { contentDescription = "Send" }, contentAlignment = Alignment.Center) { Text("➤", color = Nova.OnPink, fontSize = 17.sp) }
                    else Box(Modifier.size(46.dp).scale(if (mood == Mood.Listening) 1f + level * 0.2f else 1f).clip(CircleShape).background(if (mood == Mood.Listening) Nova.PinkGradient else Nova.PinkGradient).clickable(onClick = onMic).semantics { contentDescription = "Talk to Nova" }, contentAlignment = Alignment.Center) { Mic() }
                }
            }
        }
    }
    @Composable
    private fun Mic() = Canvas(Modifier.size(20.dp)) {
        val c = Nova.OnPink; val s = size.width; val st = Stroke(s * 0.09f)
        drawRoundRect(c, Offset(s * 0.34f, s * 0.04f), androidx.compose.ui.geometry.Size(s * 0.32f, s * 0.54f), androidx.compose.ui.geometry.CornerRadius(s * 0.16f))
        drawArc(c, 0f, 180f, false, Offset(s * 0.2f, s * 0.2f), androidx.compose.ui.geometry.Size(s * 0.6f, s * 0.56f), style = st)
        drawLine(c, Offset(s * 0.5f, s * 0.76f), Offset(s * 0.5f, s * 0.95f), s * 0.09f)
    }
    @Composable
    private fun Bubble(t: String, yours: Boolean) = Row(Modifier.fillMaxWidth(), horizontalArrangement = if (yours) Arrangement.End else Arrangement.Start) {
        Text(t, color = if (yours) Nova.OnPink else Nova.Text, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 12, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(18.dp)).then(if (yours) Modifier.background(Nova.PinkGradient) else Modifier.background(film(0x1FFFFFFF))).padding(horizontal = 13.dp, vertical = 9.dp))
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
                    .background(Nova.PinkGradient)
                    .clickable(onClick = onClick),
            )
        }
    }
}
