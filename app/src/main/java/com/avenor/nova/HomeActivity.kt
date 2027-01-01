package com.avenor.nova

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.repeatOnLifecycle
import com.avenor.nova.ui.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** For every place where you type to her: your keyboard may correct as you go. */
val TYPING = KeyboardOptions(KeyboardCapitalization.Sentences, autoCorrectEnabled = true, KeyboardType.Text, ImeAction.Send)

/** Nova as the phone's home screen (see [NovaHome]). */
class HomeActivity : ComponentActivity() {
    companion object {
        /** True while her home is in front. */
        @Volatile var inFront = false
        /** Her home is on the screen, or just about to be. */
        @Volatile var alive = false
        /** Bumped for "listen now" ("Hey Nova") and for "you called?" (two taps on the back). */
        val listenRequests = mutableIntStateOf(0)
        val typeRequests = mutableIntStateOf(0)
        /** You pressed Home, or came back. */
        internal val homes = mutableIntStateOf(0)
        /** You left: everything goes back to its place, unseen. */
        internal var rest: (() -> Unit)? = null
        /** The clock moved on a minute, or you just came back: look at everything again. */
        internal val ticks = mutableIntStateOf(0)
        /** For the pictures and tests. */
        internal var testNow: Long? = null
        internal var testPicks: List<Picks.Pick>? = null
        internal val scene = mutableStateOf(Scene.Home)
        /** What her home costs: nanoseconds of thinking and drawing, and how many frames. */
        internal val cost = LongArray(9)
        internal var lastSwipe = ""
        fun now() = testNow ?: System.currentTimeMillis()
    }
    private val minute = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { ticks.intValue++ } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        alive = true
        val falls = NovaHome.fallen(this)
        NovaHome.guard(this)
        if (falls >= 2) { ActivityLog.log("warn", "Her home fell over twice, so she stepped aside. ${NovaHome.why(this).lineSequence().firstOrNull()}"); NovaHome.forgive(this); alive = false; NovaHome.leave(this); finish()
            runCatching { Nudges.notify(this, "I stepped aside", "My home screen fell over twice, so your old one is back. Tell Claude: ${NovaHome.why(this).lineSequence().firstOrNull()?.take(120)}", 5400, Tab.Overview) }; return }
        if (falls == 1) Glass.broken = true // the simple way of drawing, for this time
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        Agent.init(this); Speaker.init(this); Worlds.init(this); Glass.init(this)
        Apps.load(this); Agent.background { runCatching { Typos.words(this) } }
        Focus.init(this)
        setContent { NovaLook { HomeScreen(this) } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); homes.intValue++ }
    override fun onStart() { super.onStart(); alive = true; registerReceiver(minute, IntentFilter().apply { addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED) }); ticks.intValue++ }
    override fun onStop() { runCatching { unregisterReceiver(minute) }; alive = false; rest?.invoke(); super.onStop() }
    override fun onResume() {
        super.onResume(); inFront = true; ticks.intValue++
        Agent.serviceOn.value = AgentService.instance != null
        WorkOverlay.setHidden(false); AgentService.instance?.hideConfirm(); Moments.left(); Watch.left(); Teach.left()
        runCatching { WakeService.look(this) }
    }
    override fun onPause() {
        inFront = false; WorkOverlay.setHidden(false)
        // Her question goes along with you.
        Agent.pending.value?.let { AgentService.instance?.showConfirm(it.question) }
        super.onPause()
    }
}

/** What the big window shows. */
internal enum class Scene { Home, List, Apps, Message, Talk, Work, Answer, Ask, Menu }

internal val Ink = Color(0xFFF3ECFF); internal val Soft = Color(0xFFC9B8E6); internal val Dark = Color(0xFF160526); private val Film = Color(0x24B88CFF)
internal val Lilac = Brush.verticalGradient(listOf(Color(0xFFE7D0FF), Color(0xFFA566FF)))
internal val Petch = FontFamily(Font(R.font.chakra_petch_500, FontWeight.Medium), Font(R.font.chakra_petch_600, FontWeight.SemiBold), Font(R.font.chakra_petch_700, FontWeight.Bold))

@Composable
internal fun T(s: String, size: Int = 16, color: Color = Ink, w: FontWeight = FontWeight.Medium, m: Modifier = Modifier, lines: Int = 1, high: Float = 1.25f) =
    Text(s, m, color, size.sp, fontFamily = Petch, fontWeight = w, maxLines = lines, overflow = TextOverflow.Ellipsis, lineHeight = (size * high).sp, letterSpacing = 0.sp)

/** Where everything stands and where it's going. All of it on springs, on a wall that's 412 wide. */
internal class Stage(val h: Float, val nav: Float) {
    val wall = Wall().also { it.fit(h) }
    /** The bottom of the lowest buttons. */
    val low = h - maxOf(44f, nav + 14f)
    private val d = low - 848f
    val y = Spring(462f + d); val high = Spring(196f); val round = Spring(26f)
    val edge = Spring(0f); val dock = Spring(0f); val apps = Spring(1f)
    val tiles = Spring(1f, 17f, 0.98f); val shade = Spring(0f, 17f, 0.98f); val stop = Spring(0f, 17f, 0.98f)
    val show = Scene.entries.associateWith { Spring(if (it == Scene.Home) 1f else 0f, 17f, 0.98f) }
    private val all = listOf(y, high, round, edge, dock, apps, tiles, shade, stop) + show.values
    private var s = Scene.Home

    fun spot(s: Scene): Spot { val k = maxOf(0f, d) / Wall.Q * 0.5f; val less = minOf(0f, d) / Wall.Q * 0.8f // a short screen: a smaller Nova, or she'd stand in the date
        return when (s) { Scene.Home -> Spot(0f, 9f + k, 36f); Scene.List -> Spot(4f, 5.5f + k, 28f); Scene.Apps -> Spot(-9f, 19f + k, 24f, lx = 0.09f); Scene.Message, Scene.Answer, Scene.Ask -> Spot(3f, 9.4f + k, 30f, ly = 0.02f); Scene.Menu -> Spot(3f, 9.4f + k, 30f, ly = 0.02f)
            Scene.Talk -> Spot(5f, 10f + k, 26f, ly = 0.03f); Scene.Work -> Spot(2f, 9.4f + k, 32f, ly = 0.05f) }.let { if (less < 0) Spot(it.c - less / 2, it.r, maxOf(20f, it.n + less), it.lx, it.ly) else it } }
    /** [tall]: how high the window wants to be. [keys]: the top of the keyboard, or the bottom of the screen. */
    fun go(to: Scene, tall: Float, keys: Float, talk: Boolean) {
        s = to; val typing = keys < h - 60f
        if (to != Scene.Apps) {
            val floor = when (to) { Scene.Home, Scene.List -> 658f + d; Scene.Talk -> if (typing) keys - 14f else 700f + d; else -> 764f + d }
            high.to = tall; y.to = minOf(floor, keys - 14f) - tall; round.to = if (to == Scene.Talk) 24f else 27f
        }
        val home = to == Scene.Home || to == Scene.List || to == Scene.Apps
        edge.to = if (home) 0f else 1f; tiles.to = if (home) 1f else 0f; dock.to = if (typing || to == Scene.Talk && talk) 1f else 0f; apps.to = if (to == Scene.Apps) 0f else 1f; shade.to = if (to == Scene.Apps) 1f else 0f
        stop.to = if (to == Scene.Work) 1f else 0f
        for ((k, v) in show) v.to = if (k == to || k == Scene.Home && (to == Scene.Apps || to == Scene.List)) 1f else 0f
    }
    fun step(dt: Float): Boolean { var m = false; for (x in all) if (x.step(dt)) m = true; return m }
    fun arrive() { for (x in all) x.snap(x.to) }
}

internal fun hm(c: Context, t: Long): String = DateFormat.getTimeFormat(c).format(Date(t))
/** How high a message's window is: as high as its words need. */
private fun tall(m: Notifications.Card): Float { val words = (m.text.lines().sumOf { 1 + it.length / 34 } * 23.5f + 24f).coerceIn(48f, if (m.canReply) 96f else 260f); return words + if (m.canReply) 288f else 142f }
internal fun Modifier.press(label: String, onHold: (() -> Unit)? = null, onTap: () -> Unit): Modifier = composed {
    val from = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }; val down by from.collectIsPressedAsState()
    val k by androidx.compose.animation.core.animateFloatAsState(if (down) 0.94f else 1f, androidx.compose.animation.core.spring(0.6f, 900f), label = "press")
    @OptIn(ExperimentalFoundationApi::class)
    semantics { contentDescription = label }.graphicsLayer { scaleX = k; scaleY = k }.combinedClickable(from, null, onLongClick = onHold, onClick = onTap)
}

@Composable
internal fun HomeScreen(act: ComponentActivity) {
    val real = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        // The whole screen is 412 wide, so it looks the same on every phone.
        val u = constraints.maxWidth / 412f; val tall = constraints.maxHeight / u
        val nav = WindowInsets.navigationBars.getBottom(real) / u
        val stage = remember(tall, nav > 30f) { Stage(tall, nav) }
        CompositionLocalProvider(LocalDensity provides Density(u, real.fontScale.coerceIn(0.9f, 1.12f))) { Screen(act, stage, u) }
    }
}

@Composable
private fun Screen(act: ComponentActivity, st: Stage, u: Float) {
    val c = LocalContext.current; val wall = st.wall; val feel = LocalHapticFeedback.current
    var scene by HomeActivity.scene
    val running by Agent.running; val pending by Agent.pending; val mood by Agent.mood
    val back = remember(st) { Backdrop() }
    val frame = remember { mutableIntStateOf(0) }
    val choices by NovaHome.version; val tick by HomeActivity.ticks; val news by Notifications.version
    val focus = LocalFocusManager.current; val board = LocalSoftwareKeyboardController.current

    // ---------- What there is to show ----------
    var cards by remember { mutableStateOf(emptyList<Notifications.Card>()) }
    var today by remember { mutableStateOf(Today.test ?: Today()) }
    var picks by remember { mutableStateOf(HomeActivity.testPicks ?: emptyList()) }
    var time by remember { mutableLongStateOf(HomeActivity.now()) }
    val apps by Apps.list; val icons by Apps.icons
    LaunchedEffect(news, tick, choices) { cards = withContext(Dispatchers.Default) { runCatching { Board.cards(c, HomeActivity.now()) }.getOrDefault(emptyList()) } }
    LaunchedEffect(tick, apps.isEmpty(), running) {
        time = HomeActivity.now()
        withContext(Dispatchers.IO) { runCatching { Today.load(c, time) }.getOrNull() }?.let { today = it }
        val p = HomeActivity.testPicks ?: withContext(Dispatchers.IO) { runCatching { Picks.now(c, time) }.getOrNull() }
        // Never swapped under your finger: only while you're just looking at the wall, or not looking at all.
        if (p != null && (picks.isEmpty() || p.map { it.name } != picks.map { it.name } || p.map { it.why } != picks.map { it.why })) picks = p
    }
    LaunchedEffect(time) {
        val h = SimpleDateFormat(if (DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm", Locale.US).format(Date(time)); wall.show(h, now = frame.intValue == 0)
    }

    // ---------- Where we are ----------
    var card by remember { mutableStateOf<Notifications.Card?>(null) }
    var typed by remember { mutableStateOf("") }; var talking by remember { mutableStateOf(false) }; var heard by remember { mutableStateOf("") }; var hint by remember { mutableStateOf("") }
    var find by remember { mutableStateOf("") }; var from by remember { mutableIntStateOf(Agent.messages.size) }; var answer by remember { mutableStateOf("") }; var asked by remember { mutableStateOf("") }
    var mine by remember { mutableStateOf(false) }; var petted by remember { mutableLongStateOf(0L) }
    val live = rememberLive(); var last by remember { mutableStateOf<Live?>(null) }; if (live != null) last = live

    fun send(t: String, byVoice: Boolean) {
        val say = (if (byVoice || Messenger.need != null) t else Typos.fix(c, t)).trim(); if (say.isEmpty()) return
        typed = ""; heard = ""; hint = ""; from = Agent.messages.size + 1; asked = say; mine = true; board?.hide(); focus.clearFocus()
        Agent.run(say, Agent.configFrom(c), byVoice)
        if (!Agent.running.value && Agent.messages.size <= from && Agent.pending.value == null) scene = Scene.Home
    }
    val voice = remember { VoiceInput(c, onPartial = { heard = it }, onFinal = { talking = false; Agent.mood.value = Mood.Idle; send(it, true) }, onFail = { talking = false; hint = it; heard = ""; Agent.mood.value = Mood.Idle }) }
    DisposableEffect(Unit) { onDispose { voice.destroy() } }
    fun hear() { heard = ""; hint = ""; board?.hide(); focus.clearFocus(); talking = true; scene = Scene.Talk; Agent.mood.value = Mood.Listening; if (!voice.start()) { talking = false; Agent.mood.value = Mood.Idle; hint = "This phone has no voice input." } }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) hear() else hint = "I need the microphone for that. You can type too." }
    val ears = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) WakeService.turn(c, true); NovaHome.version.intValue++ }
    fun listen() { if (Agent.running.value) return; if (ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) hear() else { scene = Scene.Talk; mic.launch(Manifest.permission.RECORD_AUDIO) } }
    fun calm() { if (talking) { voice.cancel(); talking = false; Agent.mood.value = Mood.Idle }; typed = ""; heard = ""; hint = ""; board?.hide(); focus.clearFocus(); scene = if (Agent.pending.value != null) Scene.Ask else if (Agent.running.value) Scene.Work else Scene.Home }

    LaunchedEffect(HomeActivity.homes.intValue) { if (HomeActivity.homes.intValue > 0) calm() }
    val hey = remember { HomeActivity.listenRequests.intValue }; LaunchedEffect(HomeActivity.listenRequests.intValue) { if (HomeActivity.listenRequests.intValue > hey) listen() }
    val you = remember { HomeActivity.typeRequests.intValue }; LaunchedEffect(HomeActivity.typeRequests.intValue) { if (HomeActivity.typeRequests.intValue > you && !Agent.running.value) { talking = false; scene = Scene.Talk } }
    // A job begins: the light rises. It's done: the light goes over the top and fades, and there's her answer.
    val said = Agent.messages.size
    LaunchedEffect(running, pending, said) {
        if (pending != null) { scene = Scene.Ask; return@LaunchedEffect }
        if (running) { if (scene == Scene.Ask || scene == Scene.Talk || scene == Scene.Home || scene == Scene.Answer) scene = Scene.Work; return@LaunchedEffect }
        val m = Agent.messages.lastOrNull()
        if (scene == Scene.Work || scene == Scene.Talk && !talking && typed.isEmpty() || scene == Scene.Ask || mine) {
            if (scene == Scene.Work) delay(900)
            if (m != null && !m.fromUser && said >= from && (System.nanoTime() - m.id) / 1_000_000_000L in 0..120) { answer = m.text; mine = false; from = said + 1; scene = Scene.Answer }
            else if (scene != Scene.Talk) scene = Scene.Home
        }
    }

    // ---------- Movement ----------
    val ime = WindowInsets.ime.getBottom(LocalDensity.current) / u
    var keysWere by remember { mutableStateOf(false) }
    LaunchedEffect(ime > 60f) { if (keysWere && ime <= 60f && scene == Scene.Talk && !talking && typed.isBlank()) scene = Scene.Home; keysWere = ime > 60f }
    val rows = cards.size
    val lines = remember(answer) { answer.lines().sumOf { 1 + it.length / 40 } }
    val height = when (scene) {
        Scene.Home, Scene.Apps -> if (rows == 0) 92f else if (rows == 1) 132f else 196f
        Scene.List -> (68f + rows * 64f).coerceIn(196f, 420f); Scene.Message -> card?.let { tall(it) } ?: 230f; Scene.Talk -> 70f; Scene.Work -> 244f
        Scene.Answer -> (118f + lines * 25f).coerceIn(150f, 430f); Scene.Ask -> 236f; Scene.Menu -> 520f
    }
    val high by rememberUpdatedState(height)
    DisposableEffect(st) { HomeActivity.rest = { if (scene != Scene.Work) { calm(); find = ""; st.go(scene, if (cards.isEmpty()) 92f else if (cards.size == 1) 132f else 196f, st.h, false); st.arrive(); wall.snapTo(st.spot(scene)); wall.li.snap(0f) } }; onDispose { HomeActivity.rest = null } }
    val face = currentFace().let { if (it == Face.Think && scene == Scene.Talk) Face.Rest else it }
    val away = remember { mutableStateOf(false) }
    LaunchedEffect(st, scene, height, (ime / 8).toInt(), talking) { st.go(scene, height, st.h - ime, talking); wall.li.to = if (scene == Scene.Talk) 1f else 0f }
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life) { life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (true) { away.value = VisitOverlay.isOpen; delay(700) } } }
    LaunchedEffect(st, scene, away.value) { wall.go(if (away.value) st.spot(scene).let { Spot(33f, it.r, 26f, -0.09f) } else st.spot(scene)) }
    LaunchedEffect(scene, running) {
        if (scene == Scene.Work && running) { if (wall.la.x < 0.02f) wall.lvl.snap(0.02f); wall.lvl.to = 0.08f + 0.80f * (live?.part ?: 0f); wall.la.to = 1f }
        else if (wall.la.to > 0f) { wall.lvl.to = 1.08f; delay(850); wall.la.to = 0f }
    }
    LaunchedEffect(live?.part) { if (running) wall.lvl.to = 0.08f + 0.80f * (live?.part ?: 0f) }
    LaunchedEffect(face, petted) { if (System.currentTimeMillis() - petted < 1500) { wall.look(Face.Happy); delay(1500) }; wall.look(face) }
    val still = remember(tick, choices) { !NovaHome.moves(c) || Glass.saving(c) || motionOff(c) }
    val wake = remember { kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED) }
    LaunchedEffect(tick) { Spring.awake = { wake.trySend(Unit) }; wake.trySend(Unit) } // her lock screen has its own
    LaunchedEffect(st, still) {
        var last = 0L; var glass = 0L; var quiet = 0; var slow = 0f; var busy = 0f; var ask = 0L; var woke = System.nanoTime()
        while (true) {
            // On the way somewhere: every frame. Just breathing: about 30 a second, after half a minute 15. Standing still: nothing at all, until something happens.
            if (quiet > 6 && frame.intValue > 2) {
                ask = if (still) 60_000L else (if (System.nanoTime() - woke > 30_000_000_000L) 60L else 26L) + if (scene == Scene.Talk && busy > 40) 900 else 0 // typing on a slow phone: your keyboard goes first
                val called = kotlinx.coroutines.withTimeoutOrNull(ask) { wake.receive() } != null
                if (ask >= 900 && !still) HomeActivity.cost[7]++
                if (called) { HomeActivity.cost[6]++; woke = System.nanoTime(); quiet = 0; if (still) last = 0L; ask = 0 }
            }
            // Always room between two pictures on a slow phone: your keyboard hands over every letter in a dozen little messages, and they only get in between. (While you type: a lot more.)
            else if (slow > 0.040f) delay(12)
            withFrameNanos { now ->
                if (last != 0L && quiet == 0) slow += ((now - last) / 1e9f - slow) * 0.2f
                // How much later than asked: that's how long the phone was busy with the picture before.
                if (last != 0L && ask in 1..2000) busy += ((now - last) / 1_000_000f - ask - busy) * 0.3f
                ask = 0
                val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f); last = now
                val t0 = System.nanoTime()
                wall.loud = if (talking) Agent.level.floatValue else 0f
                val a = st.step(dt); val b = wall.step(dt, still)
                quiet = if (a || b || talking) 0 else quiet + 1
                if (a) HomeActivity.cost[4]++; if (b) HomeActivity.cost[5]++; HomeActivity.cost[8] = busy.toLong()
                if (!still || a || b || frame.intValue < 3) {
                    wall.paint(); frame.intValue++
                    HomeActivity.cost[0] += System.nanoTime() - t0; HomeActivity.cost[1]++
                    if (now - glass > 60_000_000L || frame.intValue < 3) { glass = now; val t1 = System.nanoTime(); wall.soft(back, u); HomeActivity.cost[2] += System.nanoTime() - t1 }
                }
            }
        }
    }

    BackHandler { calm(); find = "" }

    // ---------- The picture ----------
    Box(Modifier.fillMaxSize()) {
        var held by remember { mutableStateOf(false) }; val finger = remember { arrayOf(Offset.Zero, Offset.Zero) }; val hold = androidx.compose.runtime.rememberCoroutineScope()
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Nova's home screen" }
            // Where your finger came down and where it is now. A quick flick does its last stretch while letting go, and that counts too.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); e.changes.firstOrNull()?.let { if (it.pressed && !it.previousPressed) finger[0] = it.position; finger[1] = it.position } } } }
            .pointerInput(st) { detectTapGestures(onLongPress = {
                // On a busy phone a swipe can look like holding still for a moment: two pictures later she knows which it was.
                val from = finger[0]
                hold.launch { repeat(2) { withFrameNanos { } }; if (!held && (finger[1] - from).getDistance() < 24 * u && (scene == Scene.Home || scene == Scene.List)) { feel.performHapticFeedback(HapticFeedbackType.LongPress); scene = Scene.Menu } }
            }) { p ->
                val x = p.x / u; val y = p.y / u
                wall.poke(x, y)
                if (scene != Scene.Home && scene != Scene.Work && scene != Scene.Ask) { calm(); find = "" }
                else if (kotlin.math.hypot(x - wall.nx, y - wall.ny) < wall.radius) { petted = System.currentTimeMillis(); feel.performHapticFeedback(HapticFeedbackType.TextHandleMove) } } }
            .pointerInput(st) {
                var way = 0; var pulled = 1f; var dx = 0f; var dy = 0f; val speed = androidx.compose.ui.input.pointer.util.VelocityTracker()
                detectDragGestures(onDragStart = { HomeActivity.lastSwipe = "started"; way = 0; dx = 0f; dy = 0f; speed.resetTracking() }, onDragCancel = { if (held) { held = false; st.go(scene, high, st.h, talking) } },
                    onDragEnd = {
                        if (way > 0) { dx = finger[1].x - finger[0].x; dy = finger[1].y - finger[0].y }; if (way == 1) pulled = (1f + dx / u / 335f).coerceIn(0f, 1f)
                        HomeActivity.lastSwipe = "way $way, ${dx.toInt()} ${dy.toInt()}, pulled $pulled, speed ${speed.calculateVelocity().x.toInt()}"
                        if (way == 1) { held = false; if (pulled < 0.72f || speed.calculateVelocity().x < -500 * u) scene = Scene.Apps else { scene = Scene.Home; st.go(Scene.Home, high, st.h, false) } }
                        if (way == 2 && dy > 70 * u) { val ok = AgentService.instance?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) == true; if (!ok) scene = Scene.List }
                        if (way == 2 && dy < -70 * u) scene = Scene.Apps
                    }) { p, d ->
                    if (scene != Scene.Home && scene != Scene.List) return@detectDragGestures
                    p.consume(); speed.addPosition(p.uptimeMillis, p.position); dx += d.x; dy += d.y
                    if (way == 0 && kotlin.math.hypot(dx, dy) > 12 * u) way = if (-dx > kotlin.math.abs(dy)) 1 else if (kotlin.math.abs(dy) > kotlin.math.abs(dx)) 2 else 3
                    // The apps come along with your finger.
                    if (way == 1) { held = true; pulled = (1f + dx / u / 335f).coerceIn(0f, 1f); st.apps.hold(pulled); st.shade.hold(1f - st.apps.x) }
                }
            }) { frame.intValue; val t0 = System.nanoTime(); wall.draw(this, u); HomeActivity.cost[3] += System.nanoTime() - t0 }
        var dateTo by remember { mutableFloatStateOf(212f) }
        val date = remember(time) { DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), time).toString() }
        Text(date, Modifier.offset(23.dp, 159.dp), Color(0xFFD9C8F5), 18.sp, fontFamily = Petch, fontWeight = FontWeight.Medium, maxLines = 1, onTextLayout = { dateTo = 23f + it.size.width / u + 8f })
        // Is she listening for her name? If she can't, it says why. A tap brings the switch.
        val wake by WakeService.state; val line = remember(wake, choices, tick) { WakeService.line(c) }; val good = line.startsWith("Say")
        Row(Modifier.offset(0.dp, 159.dp).width(394.dp).height(26.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.press(line) { scene = Scene.Menu }.onGloballyPositioned { val x = it.positionInRoot().x / u; wall.dateTo = if (x < dateTo + 90f) 412f else dateTo; wall.fromTo = x - 8f }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(3.dp)).background(if (good) Color(0xFFC07BFF) else Color(0xFF6B5A86))); Spacer(Modifier.width(7.dp)); T(if (good) "Hey Nova" else line, 14, if (good) Color(0xFFD9C8F5) else Soft)
            }
        }

        CompositionLocalProvider(LocalBackdrop provides back) {
            // ---- the tab for all your apps
            Box(Modifier.spot(u, { 370f }, { 306f + (st.low - 848f) * 0.5f }, { 60f }, { 84f }).graphicsLayer { translationX = st.edge.x * 70 * u }.systemGestureExclusion().press("All apps") { scene = Scene.Apps }.pane(st, u, 24f).padding(start = 11.dp), contentAlignment = Alignment.CenterStart) { Icon24(Ic.grid, Ink, 24.dp) }

            // ---- three small windows she picked
            Row(Modifier.offset(16.dp, (670 + st.low - 848).dp).width(380.dp).graphicsLayer { val o = st.tiles.x.coerceIn(0f, 1f); alpha = o; translationY = (1 - st.tiles.x) * 30 * u; if (o < 0.004f) translationX = 9999f }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                picks.forEach { p ->
                    Column(Modifier.size(120.dp, 96.dp).press("${p.name}, ${p.why}") {
                        if (p.job.isNotEmpty()) send(p.job, false)
                        else if (p.place.isNotEmpty()) runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(p.place))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        else apps.firstOrNull { it.pkg == p.pkg }?.let { Apps.open(c, it) } ?: runCatching { c.startActivity(c.packageManager.getLaunchIntentForPackage(p.pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }.pane(st, u, 24f).padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        AppIcon(icons[p.pkg], 34.dp, p.icon, p.name)
                        Column { T(p.name, 16, w = FontWeight.SemiBold); T(p.why, 14, Soft) }
                    }
                }
            }

            // ---- the big window: one glass that melts from one thing into the next
            Box(Modifier.spot(u, { 16f }, { st.y.x }, { 380f }, { st.high.x }).pane(st, u, 0f, deep = true, x = { 16f }, y = { st.y.x }, r = { st.round.x }).pointerInput(Unit) { detectTapGestures { } }) {
                @Composable fun part(s: Scene, h: Float, up: Boolean = false, body: @Composable () -> Unit) {
                    val a = st.show.getValue(s); val there by remember(a) { derivedStateOf { a.x > 0.004f } }
                    if (there || scene == s) Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(380.dp, h.dp).graphicsLayer { val v = a.x; alpha = (v * 1.7f - 0.7f).coerceIn(0f, 1f); translationY = (1 - v) * (if (up) -14 else 18) * u }) { body() }
                }
                part(Scene.Home, if (scene == Scene.List) height else if (rows == 0) 92f else if (rows == 1) 132f else 196f, up = true) {
                    News(c, cards, today, time, icons, all = scene == Scene.List, onAll = { scene = if (scene == Scene.List) Scene.Home else Scene.List }, onOpen = { card = it; scene = Scene.Message }, onClear = { Board.clear(c); scene = Scene.Home })
                }
                part(Scene.Message, card?.let { tall(it) } ?: 230f) { card?.let { m -> Message(c, m, icons[m.pkg], onDone = { calm() }) } }
                part(Scene.Talk, 70f) { Talk(typed, { typed = it }, talking, heard, hint, scene == Scene.Talk && !talking, { send(it, false) }) { if (talking) { voice.stop() } else listen() } }
                part(Scene.Work, 244f) { last?.let { Work(it) } }
                part(Scene.Answer, height.takeIf { scene == Scene.Answer } ?: 200f) { Answer(asked, answer, { MainActivity.openTab.value = Tab.Chat; Visits.open(c, Tab.Chat) }) { calm() } }
                part(Scene.Ask, 236f) { var q by remember { mutableStateOf("") }; pending?.let { q = it.question }; Ask(q) }
                part(Scene.Menu, 520f) { Menu(c, act, { if (ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { WakeService.turn(c, true); NovaHome.version.intValue++ } else ears.launch(Manifest.permission.RECORD_AUDIO) }) { scene = Scene.Home } }
            }

            // ---- call, talk, camera
            Box(Modifier.offset(0.dp, (st.low - 70).dp).fillMaxWidth().graphicsLayer { translationY = st.dock.x * 150 * u }) {
                Box(Modifier.offset(16.dp).size(70.dp).press("Call") { NovaHome.dialer(c) }.pane(st, u, 24f), contentAlignment = Alignment.Center) { Icon24(CALL, Ink, 26.dp) }
                Box(Modifier.offset(98.dp).size(216.dp, 70.dp).drawBehind { scale(1f, 0.46f) { drawCircle(Brush.radialGradient(0.55f to Color(0x808B3DFF), 1f to Color.Transparent, center = center, radius = size.width * 0.62f), size.width * 0.62f) } }
                    .press(if (running) "Stop" else "Talk to Nova", onHold = { if (!running) { feel.performHapticFeedback(HapticFeedbackType.LongPress); listen() } }) { if (running) Agent.stop() else { talking = false; hint = ""; scene = Scene.Talk } }
                    .clip(RoundedCornerShape(24.dp)).background(Lilac), contentAlignment = Alignment.Center) {
                    Row(Modifier.graphicsLayer { alpha = 1 - st.stop.x.coerceIn(0f, 1f) }, verticalAlignment = Alignment.CenterVertically) { Icon24(Ic.keys, Dark, 25.dp); Spacer(Modifier.width(12.dp)); T("Talk to Nova", 19, Dark, FontWeight.Bold) }
                    Row(Modifier.graphicsLayer { alpha = st.stop.x.coerceIn(0f, 1f) }, verticalAlignment = Alignment.CenterVertically) { Icon24(Ic.stop, Dark, 23.dp); Spacer(Modifier.width(10.dp)); T("Stop", 19, Dark, FontWeight.Bold) }
                }
                Box(Modifier.offset(326.dp).size(70.dp).press("Camera") { NovaHome.camera(c) }.pane(st, u, 24f), contentAlignment = Alignment.Center) { Icon24(Ic.camera, Ink, 27.dp) }
            }

            // ---- all your apps
            val open by remember(st) { derivedStateOf { st.apps.x < 0.995f } }
            if (open) {
                Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.5f * st.shade.x.coerceIn(0f, 1f))) }.then(if (scene == Scene.Apps) Modifier.pointerInput(Unit) { detectTapGestures { find = ""; calm() } } else Modifier))
                val top = 44f; val hh = st.h - top - 28f
                Box(Modifier.spot(u, { 104f + st.apps.x * 335f }, { top }, { 324f }, { hh }).pane(st, u, 34f, deep = true, x = { 104f + st.apps.x * 335f }, y = { top })
                    .pointerInput(st) { var go = 0f; detectHorizontalDragGestures(onDragStart = { go = 0f }, onDragCancel = { st.apps.to = 0f }, onDragEnd = { if (st.apps.x > 0.22f) { find = ""; calm(); st.apps.to = 1f; st.shade.to = 0f } else st.apps.to = 0f }) { p, d -> p.consume(); go += d; st.apps.hold((go / u / 335f).coerceIn(0f, 1f)); st.shade.hold(1f - st.apps.x) } }) {
                    Drawer(apps, find, { find = it }, ime, onOpen = { a, r -> focus.clearFocus(); board?.hide(); Apps.open(c, a, r, android.app.ActivityOptions.makeScaleUpAnimation(act.window.decorView, r.left, r.top, r.width(), r.height()).toBundle()) }, onHold = { feel.performHapticFeedback(HapticFeedbackType.LongPress); Apps.info(c, it) })
                }
            }
        }
    }
}

private const val CALL = "M6.500 3.500h2.700l1.500 4.300-2 1.600a12 12 0 0 0 5.900 5.900l1.600-2 4.300 1.500v2.700a2 2 0 0 1-2.200 2A16.500 16.500 0 0 1 4.500 5.700a2 2 0 0 1 2-2.200z"

/** Puts something at a place on the wall; the place may move without anything being made again. */
internal fun Modifier.spot(u: Float, x: () -> Float, y: () -> Float, w: () -> Float, h: () -> Float) = layout { m, _ ->
    val p = m.measure(Constraints.fixed((w() * u).roundToInt().coerceAtLeast(1), (h() * u).roundToInt().coerceAtLeast(1)))
    layout(p.width, p.height) { p.place((x() * u).roundToInt(), (y() * u).roundToInt()) }
}

/** Dark glass over the lights, with a rim that's lit from where she is. */
internal fun Modifier.pane(st: Stage, u: Float, round: Float, deep: Boolean = false, x: (() -> Float)? = null, y: (() -> Float)? = null, r: () -> Float = { round }): Modifier = composed {
    val back = LocalBackdrop.current; val lens = remember { Glass.Lens() }; var at by remember { mutableStateOf(Offset.Zero) }
    val tint = if (deep) Color(0x96180B2C) to Color(0xE4050209) else Color(0x991A0B2E) to Color(0xD007030D)
    (if (x == null) Modifier.onGloballyPositioned { at = it.localToRoot(Offset.Zero) } else Modifier).drawBehind {
        val p = if (x != null && y != null) Offset(x() * u, y() * u) else at; val q = r() * u
        lens.draw(this, back, p, q, minOf(26f * u, size.minDimension / 2), 34f * u, tint)
        val w = 1.4f * u; val c = Offset(st.wall.nx * u - p.x, st.wall.ny * u - p.y)
        drawRoundRect(Brush.radialGradient(0f to Color(0xFFF0DCFF), 0.42f to Color(0xFFB06BFF), 0.62f to Color(0xFF5B2EA0), 1f to Color(0xFF4A3170), center = c, radius = 420f * u), Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(q - w / 2), style = Stroke(w))
    }.clip(androidx.compose.foundation.shape.GenericShape { s, _ -> addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, s.width, s.height, CornerRadius(round.coerceAtLeast(20f) * u))) })
}

@Composable
internal fun AppIcon(b: ImageBitmap?, size: Dp, icon: String = "", name: String = "") {
    val shape = RoundedCornerShape(size * 0.3f)
    Box(Modifier.size(size).clip(shape).background(Color(0xFF0B0514)).border(1.2.dp, Color(0xFF6A3BB0), shape), contentAlignment = Alignment.Center) {
        if (icon.isNotEmpty()) Icon24(icon, Color(0xFFDCC2FF), size * 0.6f)
        else if (b != null) Image(b, null, Modifier.fillMaxSize())
        else T(name.trim().take(1).uppercase(), (size.value * 0.45f).toInt(), Color(0xFFDCC2FF), FontWeight.Bold)
    }
}

@Composable
private fun Small(s: String, strong: Boolean = false, onTap: () -> Unit) = Box(
    Modifier.press(s, onTap = onTap).height(if (strong) 42.dp else 36.dp).clip(RoundedCornerShape(13.dp)).then(if (strong) Modifier.background(Lilac) else Modifier.background(Color(0x2EB88CFF))).padding(horizontal = 16.dp), contentAlignment = Alignment.Center,
) { T(s, if (strong) 16 else 15, if (strong) Dark else Ink, FontWeight.SemiBold) }

/** What's new. */
@Composable
private fun News(c: Context, cards: List<Notifications.Card>, today: Today, now: Long, icons: Map<String, ImageBitmap>, all: Boolean, onAll: () -> Unit, onOpen: (Notifications.Card) -> Unit, onClear: () -> Unit) {
    if (cards.isEmpty()) {
        val ears = Ears.allowed(c); val on by Agent.serviceOn
        Row(Modifier.fillMaxSize().then(if (!on) Modifier.press("Open Nova") { Visits.open(c, Tab.Overview) } else if (!ears) Modifier.press("Allow notifications") { Ears.ask(c) } else Modifier).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(if (!on) "I can't move yet" else if (!ears) "I can't hear them yet" else "All quiet", 18, w = FontWeight.SemiBold)
                T(if (!on) "Tap to switch on phone control in my app." else if (!ears) "Tap and give me your notifications." else today.line(now), 15, Soft, lines = 2, m = Modifier.padding(top = 3.dp))
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(start = 18.dp, end = 16.dp, top = 14.dp)) {
        Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).press(if (all) "Show less" else "Show all") { if (cards.size > 2 || all) onAll() }) { T("${cards.size} new" + if (all) "" else if (cards.size > 2) ", show all" else "", 18, w = FontWeight.SemiBold) }
            Small("Clear", onTap = onClear)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), userScrollEnabled = all) {
            items(if (all) cards else cards.take(2), key = { it.id }) { m ->
                var dx by remember(m.time) { mutableFloatStateOf(0f) }
                Row(Modifier.animateItem().fillMaxWidth().height(64.dp).graphicsLayer { translationX = dx; alpha = 1 - (kotlin.math.abs(dx) / size.width).coerceIn(0f, 1f) }
                    .pointerInput(m.time) { detectHorizontalDragGestures(onDragEnd = { if (kotlin.math.abs(dx) > size.width * 0.35f) Board.close(c, m) else dx = 0f }, onDragCancel = { dx = 0f }) { p, d -> p.consume(); dx += d } }
                    .press("${Board.name(m)}: ${m.app}") { onOpen(m) }, verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(icons[m.pkg], 42.dp, name = m.app)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { T(Board.name(m), 17, w = FontWeight.SemiBold); T(Board.line(c, m), 15, Soft) }
                    T(hm(c, m.time), 14, Soft, m = Modifier.align(Alignment.Top).padding(top = 12.dp))
                }
            }
        }
    }
}

/** One message: read it, answer it, open it. */
@Composable
private fun Message(c: Context, m: Notifications.Card, icon: ImageBitmap?, onDone: () -> Unit) {
    var ideas by remember(m.id, m.time) { mutableStateOf<Board.Ideas?>(null) }; var since by remember(m.id, m.time) { mutableLongStateOf(0L) }
    var own by remember(m.id, m.time) { mutableStateOf("") }; var sent by remember(m.id, m.time) { mutableStateOf("") }
    val private = Missed.secret(m.app, m.title + " " + m.text)
    LaunchedEffect(m.id, m.time) { if (m.canReply && !private) { ideas = withContext(Dispatchers.IO) { runCatching { Board.ideas(c, m) }.getOrElse { Board.plain(m.text) } }; since = System.currentTimeMillis() } }
    LaunchedEffect(sent) { if (sent.isNotEmpty()) { delay(1300); if (sent.startsWith("Sent")) onDone() else sent = "" } }
    fun answer(t: String) { if (t.isBlank() || sent.isNotEmpty()) return; if (Notifications.answer(c, m, t.trim())) { sent = "Sent to ${Board.name(m)}"; ActivityLog.log("info", "You answered ${m.app} from her home"); Board.close(c, m) } else sent = "That didn't work. Open the app and answer there." }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(icon, 42.dp, name = m.app)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { T(Board.name(m), 20, w = FontWeight.SemiBold); T("${m.app}, ${hm(c, m.time)}", 14, Soft) }
            Box(Modifier.size(44.dp).press("Close", onTap = onDone), contentAlignment = Alignment.Center) { Icon24(Ic.close, Ink, 22.dp) }
        }
        Box(Modifier.padding(top = 14.dp).then(if (m.canReply) Modifier.heightIn(max = 96.dp) else Modifier.weight(1f)).clip(RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp)).background(Film).padding(horizontal = 16.dp, vertical = 11.dp).verticalScroll(rememberScrollState())) {
            T(if (private) "This one looks private (a bank or a code), so I keep it closed here." else m.text, 18, lines = 40, high = 1.3f)
        }
        if (m.canReply) {
            Spacer(Modifier.weight(1f))
            T(sent.ifEmpty { ideas?.note ?: "Nova is thinking of an answer…" }, 14, if (sent.isEmpty()) Soft else Ink)
            Row(Modifier.fillMaxWidth().height(58.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ideas?.list?.forEach { t -> Small(t, strong = true) { if (System.currentTimeMillis() - since > 450) answer(t) } }
            }
            Row(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(16.dp)).background(Color(0x1CB88CFF)).padding(start = 16.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (own.isEmpty()) T("Write back to ${Board.name(m)}", 16, Soft)
                    BasicTextField(own, { own = it }, Modifier.fillMaxWidth().semantics { contentDescription = "Write back" }, textStyle = TextStyle(color = Ink, fontSize = 16.sp, fontFamily = Petch, fontWeight = FontWeight.Medium), cursorBrush = SolidColor(Color(0xFFD9B0FF)), maxLines = 2, keyboardOptions = TYPING, keyboardActions = KeyboardActions(onSend = { answer(own) }))
                }
                Box(Modifier.size(40.dp).press("Send your answer") { answer(own) }, contentAlignment = Alignment.Center) { Icon24(Ic.send, if (own.isBlank()) Soft else Ink, 23.dp) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.press("Open ${m.app}") { NovaHome.open(c, m); onDone() }.padding(vertical = 8.dp)) { T("Open ${m.app}", 16, w = FontWeight.SemiBold) }
            Box(Modifier.press("Clear this one") { Board.close(c, m); onDone() }.padding(vertical = 8.dp)) { T("Clear", 16, w = FontWeight.SemiBold) }
        }
    }
}

/** The bar above your keyboard. */
@Composable
private fun Talk(text: String, onText: (String) -> Unit, talking: Boolean, heard: String, hint: String, focus: Boolean, onSend: (String) -> Unit, onMic: () -> Unit) {
    val f = remember { FocusRequester() }; val keys = LocalSoftwareKeyboardController.current
    LaunchedEffect(focus) { if (focus) { delay(40); runCatching { f.requestFocus() }; delay(60); keys?.show() } }
    Row(Modifier.fillMaxSize().padding(start = 22.dp, end = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (talking) T(heard.ifEmpty { "I'm listening…" }, 18, if (heard.isEmpty()) Soft else Ink, lines = 2)
            else {
                if (text.isEmpty()) T(hint.ifEmpty { "Tell me anything" }, 18, Soft)
                BasicTextField(text, onText, Modifier.fillMaxWidth().focusRequester(f).semantics { contentDescription = "Message to Nova" }, textStyle = TextStyle(color = Ink, fontSize = 18.sp, fontFamily = Petch, fontWeight = FontWeight.Medium, lineHeight = 22.sp), cursorBrush = SolidColor(Color(0xFFD9B0FF)), maxLines = 2,
                    keyboardOptions = TYPING, keyboardActions = KeyboardActions(onSend = { onSend(text) }))
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(52.dp).press(if (text.isNotBlank() && !talking) "Send" else if (talking) "Done talking" else "Talk out loud") { if (text.isNotBlank() && !talking) onSend(text) else onMic() }.clip(RoundedCornerShape(17.dp)).background(Lilac), contentAlignment = Alignment.Center) { Icon24(if (talking) Ic.stop else if (text.isNotBlank()) Ic.send else Ic.mic, Dark, 24.dp) }
    }
}

/** What she's doing. */
@Composable
private fun Work(l: Live) {
    val read by Typos.last
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp)) {
        T(l.title, 22, w = FontWeight.SemiBold, lines = 1)
        read?.takeIf { it.read.trim().equals(l.title.trim(), true) }?.let { T("You typed: ${it.typed}", 14, Soft) }
        Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val now = l.steps.indexOfFirst { it.second == 1 }.let { if (it < 0) l.steps.lastIndex else it }
            l.steps.subList((now - 2).coerceAtLeast(0), (now + 1).coerceAtMost(l.steps.size)).forEach { (s, how) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon24(if (how == 0) Ic.ok else PLAY, if (how == 0) Soft else Ink, 21.dp, fill = how != 0); Spacer(Modifier.width(12.dp))
                    T(s, if (how == 1) 20 else 17, if (how == 1) Ink else Soft, if (how == 1) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { T(l.who(), 14, Soft); T(l.time(), 14, Soft) }
    }
}
private const val PLAY = "M8.500 6l9 6-9 6z"

@Composable
private fun Answer(asked: String, text: String, onApp: () -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = 22.dp, end = 12.dp, top = 10.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { T(asked.replaceFirstChar { it.uppercase() }, 15, Soft, m = Modifier.weight(1f)); Box(Modifier.size(44.dp).press("Close", onTap = onDone), contentAlignment = Alignment.Center) { Icon24(Ic.close, Ink, 22.dp) } }
        Box(Modifier.weight(1f).fillMaxWidth().padding(end = 10.dp).verticalScroll(rememberScrollState())) { Text(md(text), color = Ink, fontSize = 18.sp, lineHeight = 24.sp, fontFamily = Petch, fontWeight = FontWeight.Medium) }
        Box(Modifier.press("Open our chat", onTap = onApp).padding(top = 8.dp)) { T("Open our chat", 15, w = FontWeight.SemiBold) }
    }
}

@Composable
private fun Ask(q: String) {
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp)) {
        T("Nova asks", 15, Soft)
        Box(Modifier.weight(1f).padding(vertical = 8.dp).verticalScroll(rememberScrollState())) { T(q, 20, lines = 12, high = 1.3f) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) { Small("No") { Agent.answer(false) }; Small("Yes", strong = true) { Agent.answer(true) } }
    }
}

/** Hold the wall: her home's few switches, and the way back. */
@Composable
private fun Menu(c: Context, act: ComponentActivity, onEars: () -> Unit, onDone: () -> Unit) {
    @Composable fun row(title: String, sub: String, key: String, start: Boolean = NovaHome.prefs(c).getBoolean(key, true), set: (Boolean) -> Unit = { NovaHome.set(c, key, it) }) {
        var on by remember(start) { mutableStateOf(start) }
        Row(Modifier.fillMaxWidth().press(title) { on = !on; set(on) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) { T(title, 17, w = FontWeight.SemiBold); T(sub, 14, Soft, lines = 2) }
            Box(Modifier.size(54.dp, 30.dp).clip(RoundedCornerShape(11.dp)).then(if (on) Modifier.background(Lilac) else Modifier.background(Color(0x2EB88CFF))).padding(4.dp), contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) { Box(Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(if (on) Dark else Soft)) }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { T("My home screen", 20, w = FontWeight.SemiBold, m = Modifier.weight(1f)); Box(Modifier.size(44.dp).press("Close", onTap = onDone), contentAlignment = Alignment.Center) { Icon24(Ic.close, Ink, 22.dp) } }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        row("Show what messages say", "Off: only the app and who it's from.", "words")
        row("Apps in my purple", "Off: their own colours.", "purple")
        row("I move while you look", "Off: I stand still. Saves a little battery.", "moves")
        row("Me on your lock screen", "Swipe up, then your own fingerprint or PIN.", "lock", LockScreen.on(c)) { LockScreen.set(c, it) }
        row("Work in my own window", if (OwnWindow.on(c)) "Small jobs happen beside you, your app stays." else "I do my jobs beside you. I try it out first.", "own", OwnWindow.on(c)) { if (it) { onDone(); Agent.run("try your own window", Agent.configFrom(c)) } else OwnWindow.set(c, false) }
        val ears by WakeService.state; val on = remember(ears, NovaHome.version.intValue) { WakeService.enabled(c) }
        row("Listen for \"Hey Nova\"", if (on) WakeService.line(c) else "I only listen for my name, on the phone.", "wake", on) { if (it) onEars() else { WakeService.turn(c, false); NovaHome.version.intValue++ } }
        }
        Row(Modifier.fillMaxWidth().press("Open Nova's app") { onDone(); Visits.open(c, Tab.Overview) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) { Icon24(Ic.home, Ink, 22.dp); Spacer(Modifier.width(12.dp)); T("Open my app: room, chat, settings", 16, w = FontWeight.SemiBold) }
        Row(Modifier.fillMaxWidth().press("Back to the old home") { NovaHome.leave(c); act.finish() }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) { Icon24(Ic.back, Ink, 22.dp); Spacer(Modifier.width(12.dp)); T("Back to ${remember { NovaHome.other(c)?.second ?: "the old home" }}", 16, w = FontWeight.SemiBold) }
        T("Made by Avenor Digital Studios", 13, Soft, m = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun Drawer(apps: List<Apps.App>, find: String, onFind: (String) -> Unit, ime: Float, onOpen: (Apps.App, android.graphics.Rect) -> Unit, onHold: (Apps.App) -> Unit) {
    val list = remember(apps, find) { if (find.isBlank()) apps else { val q = AppMatch.norm(find); val hit = apps.filter { a -> a.label.lowercase().split(' ').any { it.startsWith(find.trim().lowercase()) } || AppMatch.norm(a.label).contains(q) }
        hit.ifEmpty { AppMatch.find(find, apps.map { it.label }).takeIf { it >= 0 }?.let { listOf(apps[it]) } ?: emptyList() } } }
    val grid = rememberLazyGridState(); val view = LocalView.current
    LaunchedEffect(find) { grid.scrollToItem(0) }
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 32.dp, top = 20.dp)) {
        Row(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(18.dp)).background(Film).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon24(LOOK, Ink, 22.dp); Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (find.isEmpty()) T("Find an app", 17, Soft)
                BasicTextField(find, onFind, Modifier.fillMaxWidth().semantics { contentDescription = "Find an app" }, textStyle = TextStyle(color = Ink, fontSize = 17.sp, fontFamily = Petch, fontWeight = FontWeight.Medium), cursorBrush = SolidColor(Color(0xFFD9B0FF)), singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { list.firstOrNull()?.let { onOpen(it, android.graphics.Rect(view.width / 2, view.height / 2, view.width / 2 + 1, view.height / 2 + 1)) } }))
            }
            if (find.isNotEmpty()) Box(Modifier.size(36.dp).press("Empty the search") { onFind("") }, contentAlignment = Alignment.Center) { Icon24(Ic.close, Soft, 18.dp) }
        }
        if (list.isEmpty()) T(if (apps.isEmpty()) "One moment…" else "No app called that.", 16, Soft, m = Modifier.padding(top = 26.dp, start = 6.dp))
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxWidth().weight(1f).padding(top = 14.dp), grid, PaddingValues(top = 12.dp, bottom = (24f + ime).dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            items(list, key = { it.part.flattenToShortString() + it.user.hashCode() }) { a ->
                val r = remember { arrayOf(android.graphics.Rect()) }
                Column(Modifier.animateItem().onGloballyPositioned { val b = it.boundsInWindow(); r[0] = android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()) }.press(a.label, onHold = { onHold(a) }) { onOpen(a, r[0]) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    AppIcon(a.icon, 58.dp, name = a.label); T(a.label, 14, m = Modifier.padding(top = 7.dp, start = 2.dp, end = 2.dp))
                }
            }
        }
    }
}
private const val LOOK = "M10.500 4a6.500 6.500 0 1 0 0 13 6.500 6.500 0 0 0 0-13zM15.300 15.300L20 20"

/** In her settings: make her the home screen, or go back. Android asks you itself; nothing happens without that. */
@Composable
fun HomeAllow() {
    val c = LocalContext.current; val v by NovaHome.version
    var is_ by remember(v) { mutableStateOf(NovaHome.isHome(c)) }; var note by remember { mutableStateOf("") }
    fun check() { is_ = NovaHome.isHome(c); if (!is_) { NovaHome.offer(c, false); note = "Nothing changed. You can try again whenever you like." } else { note = ""; Apps.load(c); runCatching { c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { check() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (NovaHome.isHome(c)) check() else runCatching { page.launch(Intent(android.provider.Settings.ACTION_HOME_SETTINGS)) }.onFailure { check() } }
    var go by remember { mutableStateOf(false) }
    LaunchedEffect(go) { if (go) { NovaHome.forgive(c); NovaHome.offer(c, true); delay(500); val q = NovaHome.question(c); if (q == null || runCatching { ask.launch(q) }.isFailure) runCatching { page.launch(Intent(android.provider.Settings.ACTION_HOME_SETTINGS)) }.onFailure { check() }; go = false } }
    Column(Modifier.fillMaxWidth()) {
        Text(if (is_) "On. Press Home and there I am. Hold the wall for my switches." else "A black wall of little lights with me in the middle, your notifications, your apps and three small windows I pick. Android asks you first, and one tap brings your old home back. Your old home's widgets and folders stay there; they don't come along.", color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(10.dp))
        Box(Modifier.clip(RoundedCornerShape(50)).background(if (is_) SolidColor(Nova.Glass) else Nova.PinkGradient).clickable { if (is_) NovaHome.leave(c) else go = true }.padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text(if (is_) "Back to ${NovaHome.other(c)?.second ?: "the old home"}" else "Make Nova my home screen", color = if (is_) Nova.Text else Nova.OnPink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        if (note.isNotEmpty()) Text(note, color = Nova.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
