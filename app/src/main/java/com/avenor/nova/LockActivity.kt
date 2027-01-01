package com.avenor.nova

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color as C
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.repeatOnLifecycle
import com.avenor.nova.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nova in front of the lock. The lock itself stays the phone's own: swipe up and Samsung's fingerprint or PIN comes, and she
 * never sees any of that. Android has no way for an app to replace it, and that's a good thing.
 * While it's locked she shows who wrote, never what, and only does what can't tell anybody anything about you.
 */
object LockScreen {
    fun on(c: Context) = NovaHome.prefs(c).getBoolean("lock", false)
    fun set(c: Context, on: Boolean) { NovaHome.prefs(c).edit().putBoolean("lock", on).remove("lockfell").apply(); NovaHome.version.intValue++ }

    internal fun locked(c: Context) = c.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    /** When she stays out of the way: a call, or an app that wants to be there itself, like the way home in Maps. */
    private fun busy(c: Context): Boolean {
        if (Agent.running.value || Agent.testing) return true
        if (c.getSystemService(AudioManager::class.java)?.mode != AudioManager.MODE_NORMAL) return true
        val own = setOf(Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_CALL, Notification.CATEGORY_ALARM)
        return runCatching { NovaEars.instance?.activeNotifications?.any { it.notification.category in own && it.isOngoing } == true }.getOrDefault(false)
    }

    /** The screen went dark: she goes and stands there, so she's ready when it lights up. */
    fun dark(svc: AgentService) {
        if (!on(svc) || Build.VERSION.SDK_INT < 27 || busy(svc)) return
        if (svc.getSystemService(KeyguardManager::class.java)?.isDeviceSecure != true) return // no lock, nothing to stand in front of
        runCatching { svc.startActivity(Intent(svc, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_USER_ACTION)) }
    }

    /** It fell over while she stood there. The second time within ten minutes she stays away: nobody may be bothered while unlocking. */
    internal fun fell(c: Context) {
        val p = NovaHome.prefs(c); val t = System.currentTimeMillis()
        if (t - p.getLong("lockfell", 0L) in 0..600_000) p.edit().putBoolean("lock", false).remove("lockfell").commit() else p.edit().putLong("lockfell", t).commit()
    }

    // ---------- What you may see ----------

    class Line(val title: String, val sub: String, val card: Notifications.Card)
    /** Who wrote and in which app, never what. Android's own choices for the lock screen count here too. */
    internal fun lines(c: Context, cards: List<Notifications.Card>): List<Line> {
        fun set(k: String, other: Int) = Settings.Secure.getInt(c.contentResolver, k, other) != 0
        if (!set("lock_screen_show_notifications", 1)) return emptyList()
        val names = set("lock_screen_allow_private_notifications", 1)
        val shut = runCatching { Vault.all(c).filter { it.locked }.map { it.name.lowercase() } }.getOrDefault(emptyList())
        return cards.map { m ->
            val private = Missed.secret(m.app, m.title + " " + m.text)
            // A name only when it's a person: elsewhere the title often is the news itself.
            val who = names && !private && m.canReply && m.title.isNotBlank() && shut.none { it in m.title.lowercase() }
            if (who) Line(m.title, "${m.app}. Unlock to read it.", m) else Line(m.app, if (private) "Private. Unlock to see it." else "Unlock to read it.", m)
        }
    }

    // ---------- What she does while it's locked ----------

    private val TIME = Regex("^(what(?:'?s| is) the time|what time is it|(?:what(?:'?s| is) the |what )?(?:date|day) (?:is it|today)?|what(?:'?s| is) the date)( now| today| right now)?$")
    private val POWER = Regex("^(how much battery (do i have|is)( left)?|how(?:'?s| is) my battery|what(?:'?s| is) my battery( level| percentage)?|battery)( left| now)?$")
    private val LIGHT = Regex("^(?:turn |switch |put )?(?:(on|off) )?(?:the |my )?(?:flash ?light|torch)(?: (on|off))?$")
    internal enum class Free { Time, Battery, LightOn, LightOff }
    /** Only what a stranger may do with your phone as well. Anything else waits for your finger. */
    internal fun free(said: String): Free? {
        val t = said.lowercase().replace(Regex("^(?:hey |hi |ok )?nova,? |[.?!,]|\\bplease\\b"), " ").replace(Regex("\\s+"), " ").trim()
        if (TIME.matches(t)) return Free.Time; if (POWER.matches(t)) return Free.Battery
        val l = LIGHT.find(t) ?: return null; val how = l.groupValues[1].ifEmpty { l.groupValues[2] }
        return if (how == "on") Free.LightOn else if (how == "off") Free.LightOff else null
    }
    internal fun does(c: Context, f: Free): String = when (f) {
        Free.Time -> "It's ${hm(c, System.currentTimeMillis())}, ${DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), System.currentTimeMillis())}."
        Free.Battery -> "${battery(c).first}%" + if (battery(c).second) ", and charging." else "."
        Free.LightOn, Free.LightOff -> runCatching { light(c, f == Free.LightOn) }.getOrElse { "The light doesn't answer." }
    }
    private fun light(c: Context, on: Boolean): String {
        val cm = c.getSystemService(android.hardware.camera2.CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: return "This phone has no flashlight."
        cm.setTorchMode(id, on); return if (on) "Light on." else "Light off."
    }
    internal fun battery(c: Context): Pair<Int, Boolean> {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 100 to false
        return i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) to (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }
    internal fun music(c: Context) = c.getSystemService(AudioManager::class.java)?.isMusicActive == true
    internal fun key(c: Context, k: Int) { val a = c.getSystemService(AudioManager::class.java) ?: return; a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)); a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k)) }
}

class LockActivity : ComponentActivity() {
    companion object {
        @Volatile var inFront = false
        val listenRequests = mutableIntStateOf(0)
        internal val ticks = mutableIntStateOf(0)
        /** For the tests: what happened last. */
        @Volatile internal var trace = ""
    }
    private val news = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_USER_PRESENT) bye("unlocked") else ticks.intValue++ }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        NovaHome.guard(this)
        enableEdgeToEdge(SystemBarStyle.dark(C.TRANSPARENT), SystemBarStyle.dark(C.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        ContextCompat.registerReceiver(this, news, IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_BATTERY_CHANGED) }, ContextCompat.RECEIVER_EXPORTED)
        Agent.init(this); Speaker.init(this); Worlds.init(this); Glass.init(this)
        setContent { NovaLook { LockPage(this) } }
    }
    private fun bye(why: String) { trace = why; finishAndRemoveTask(); if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0) else @Suppress("DEPRECATION") overridePendingTransition(0, 0) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); ticks.intValue++ }
    override fun onResume() {
        super.onResume(); ticks.intValue++
        // Not locked after all: you were quick, or a watch keeps it open.
        if (!LockScreen.locked(this) && getSystemService(android.os.PowerManager::class.java)?.isInteractive != false) { bye("not locked"); return }
        inFront = true; runCatching { WakeService.look(this) }
    }
    override fun onPause() { inFront = false; super.onPause() }
    override fun onDestroy() { inFront = false; runCatching { unregisterReceiver(news) }; super.onDestroy() }

    /** The phone's own lock comes. [then] only once it's really open. */
    fun unlock(no: () -> Unit, then: (Context) -> Unit) {
        val app = applicationContext
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { bye("unlocked"); android.os.Handler(mainLooper).postDelayed({ then(app) }, 450) }
            override fun onDismissCancelled() { trace = "cancelled"; no() }
            override fun onDismissError() { trace = "error"; no() }
        })
    }
}

@Composable
private fun LockPage(act: LockActivity) {
    val real = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val u = constraints.maxWidth / 412f; val tall = constraints.maxHeight / u; val nav = WindowInsets.navigationBars.getBottom(real) / u
        val st = remember(tall, nav > 30f) { Stage(tall, nav) }
        CompositionLocalProvider(LocalDensity provides Density(u, real.fontScale.coerceIn(0.9f, 1.12f))) { Page(act, st, u) }
    }
}

@Composable
private fun Page(act: LockActivity, st: Stage, u: Float) {
    val c = LocalContext.current; val wall = st.wall; val feel = LocalHapticFeedback.current
    val back = remember(st) { Backdrop() }; val frame = remember { mutableIntStateOf(0) }
    val tick by LockActivity.ticks; val news by Notifications.version; val icons by Apps.icons
    var lines by remember { mutableStateOf(emptyList<LockScreen.Line>()) }; var time by remember { mutableLongStateOf(HomeActivity.now()) }
    var power by remember { mutableStateOf(100 to false) }; var music by remember { mutableStateOf(false) }; var playing by remember { mutableStateOf(false) }
    var talking by remember { mutableStateOf(false) }; var heard by remember { mutableStateOf("") }; var says by remember { mutableStateOf("") }; var opening by remember { mutableStateOf(false) }
    var touched by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(tick, news) {
        time = HomeActivity.now(); power = LockScreen.battery(c); playing = LockScreen.music(c); if (playing) music = true
        lines = withContext(Dispatchers.Default) { runCatching { LockScreen.lines(c, Board.cards(c, time)) }.getOrDefault(emptyList()) }
    }
    LaunchedEffect(time) { wall.show(SimpleDateFormat(if (DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm", Locale.US).format(Date(time)), now = frame.intValue == 0) }
    LaunchedEffect(Unit) { if (Apps.list.value.isEmpty()) Apps.load(c) }

    fun open(then: (Context) -> Unit = {}) { if (opening) return; opening = true; act.unlock(no = { opening = false; touched = System.currentTimeMillis(); if (says.startsWith("Unlock")) says = "Still locked, so I didn't do it." }, then) }
    fun did(said: String) {
        touched = System.currentTimeMillis(); heard = ""
        val f = LockScreen.free(said)
        if (f != null) { says = LockScreen.does(c, f); if (c.getSharedPreferences("nova", Context.MODE_PRIVATE).getString("speak", "voice") != "never") Speaker.say(says); return }
        says = "Unlock, and I'll do it: “$said”"
        open { app -> Agent.run(said, Agent.configFrom(app), true) }
    }
    val voice = remember { VoiceInput(c, onPartial = { heard = it; touched = System.currentTimeMillis() }, onFinal = { talking = false; Agent.mood.value = Mood.Idle; did(it) }, onFail = { talking = false; says = it; heard = ""; touched = System.currentTimeMillis(); Agent.mood.value = Mood.Idle }) }
    DisposableEffect(Unit) { onDispose { voice.destroy() } }
    fun listen() {
        if (talking || Agent.running.value) return
        touched = System.currentTimeMillis(); says = ""; heard = ""
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { says = "I may not use the microphone yet. Unlock, and talk to me on my home once."; return }
        talking = true; Agent.mood.value = Mood.Listening
        if (!voice.start()) { talking = false; Agent.mood.value = Mood.Idle; says = "This phone has no voice input." }
    }
    val hey = remember { LockActivity.listenRequests.intValue }; LaunchedEffect(LockActivity.listenRequests.intValue) { if (LockActivity.listenRequests.intValue > hey) listen() }
    LaunchedEffect(says) { if (says.isNotEmpty() && !says.startsWith("Unlock")) { delay(9000); says = "" } }

    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life) {
        life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            touched = System.currentTimeMillis(); says = ""; opening = false
            try {
                while (true) {
                    delay(1000); playing = LockScreen.music(c)
                    // The phone's own lock goes dark by itself after a moment. In front of it, she sees to that.
                    if (!talking && !opening && System.currentTimeMillis() - touched > 15_000 && LockScreen.locked(c) && Build.VERSION.SDK_INT >= 28) { touched = System.currentTimeMillis(); AgentService.instance?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }
                }
            } finally { if (talking) { voice.cancel(); talking = false; Agent.mood.value = Mood.Idle } }
        }
    }

    // ---------- Movement ----------
    val rows = minOf(2, lines.size); val words = talking || says.isNotEmpty()
    val high = (if (words) 84f else if (rows == 0) 0f else 54f + rows * 60f) + (if (music && !words) 58f else 0f)
    val low = st.low - 24f
    LaunchedEffect(st, high, low) { st.high.to = maxOf(high, 1f); st.y.to = low - 104f - st.high.to; st.round.to = 26f; if (frame.intValue == 0) st.arrive() }
    LaunchedEffect(talking) { wall.li.to = if (talking) 1f else 0f }
    val spot = st.spot(Scene.Home); LaunchedEffect(st, words) { if (frame.intValue == 0) wall.snapTo(spot) else wall.go(spot) }
    val face = if (talking) Face.Rest else currentFace(); LaunchedEffect(face) { wall.look(face) }
    val still = remember(tick) { !NovaHome.moves(c) || Glass.saving(c) || motionOff(c) }
    val up = remember { mutableFloatStateOf(0f) }; var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(st, still) {
        var last = 0L; var glass = 0L; var quiet = 0
        val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED); Spring.awake = { wake.trySend(Unit) }
        while (true) {
            if (quiet > 6 && frame.intValue > 2) { val called = kotlinx.coroutines.withTimeoutOrNull(if (still) 60_000L else 40L) { wake.receive() } != null; if (called) { quiet = 0; if (still) last = 0L } }
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f); last = now
                wall.loud = if (talking) Agent.level.floatValue else 0f
                if (!pulling && up.floatValue != 0f) { up.floatValue *= 1f - minOf(1f, dt * 12f); if (up.floatValue < 0.5f) up.floatValue = 0f }
                val a = st.step(dt); val b = wall.step(dt, still); quiet = if (a || b || talking || up.floatValue != 0f) 0 else quiet + 1
                if (!still || a || b || frame.intValue < 3) { wall.paint(); frame.intValue++; if (now - glass > 60_000_000L || frame.intValue < 3) { glass = now; wall.soft(back, u) } }
            }
        }
    }
    BackHandler { says = "" }

    // ---------- The picture ----------
    Box(Modifier.fillMaxSize()
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); touched = System.currentTimeMillis() } } }
        .pointerInput(st) {
            val speed = androidx.compose.ui.input.pointer.util.VelocityTracker(); var dy = 0f
            detectVerticalDragGestures(onDragStart = { dy = 0f; speed.resetTracking(); pulling = true }, onDragCancel = { pulling = false; Spring.awake?.invoke() },
                onDragEnd = { pulling = false; Spring.awake?.invoke(); if (dy < -110 * u || speed.calculateVelocity().y < -900 * u && dy < -24 * u) { feel.performHapticFeedback(HapticFeedbackType.TextHandleMove); open() } }) { p, d ->
                p.consume(); speed.addPosition(p.uptimeMillis, p.position); dy += d; up.floatValue = (-dy).coerceAtLeast(0f) / u; Spring.awake?.invoke()
            }
        }
        .semantics { contentDescription = "Nova's lock screen" }) {
        Box(Modifier.fillMaxSize().graphicsLayer { val k = (up.floatValue / 320f).coerceIn(0f, 1f); alpha = 1 - 0.75f * k; translationY = -up.floatValue * 0.5f * u }) {
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { p -> wall.poke(p.x / u, p.y / u) } }) { frame.intValue; wall.draw(this, u) }
            val date = remember(time) { DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), time).toString() } + if (power.second) (if (power.first >= 100) ", full" else ", ${power.first}% and charging") else if (power.first < 20) ", ${power.first}% left" else ""
            androidx.compose.material3.Text(date, Modifier.offset(23.dp, 159.dp), Color(0xFFD9C8F5), androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp), fontFamily = Petch, fontWeight = FontWeight.Medium, maxLines = 1, onTextLayout = { wall.dateTo = 23f + it.size.width / u + 8f })

            CompositionLocalProvider(LocalBackdrop provides back) {
                if (high > 0f) Box(Modifier.spot(u, { 16f }, { st.y.x }, { 380f }, { st.high.x }).pane(st, u, 0f, deep = true, x = { 16f }, y = { st.y.x }, r = { st.round.x })) {
                    if (words) Box(Modifier.fillMaxSize().padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) { T(if (talking) heard.ifEmpty { "I'm listening…" } else says, 18, if (talking && heard.isEmpty()) Soft else Ink, lines = 3) }
                    else Column(Modifier.fillMaxSize().padding(start = 18.dp, end = 18.dp, top = if (rows == 0) 4.dp else 13.dp)) {
                        if (rows > 0) Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) { T("${lines.size} new", 17, w = FontWeight.SemiBold, m = Modifier.weight(1f)) }
                        lines.take(2).forEach { l ->
                            Row(Modifier.fillMaxWidth().height(60.dp).press("${l.title}: ${l.sub}") { open { app -> NovaHome.open(app, l.card) } }, verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(icons[l.card.pkg], 40.dp, name = l.card.app)
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { T(l.title, 17, w = FontWeight.SemiBold); T(l.sub, 14, Soft) }
                                T(hm(c, l.card.time), 14, Soft, m = Modifier.align(Alignment.Top).padding(top = 10.dp))
                            }
                        }
                        if (music) Row(Modifier.fillMaxWidth().height(50.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                            @Composable fun b(label: String, icon: String, key: Int) = Box(Modifier.size(64.dp, 46.dp).press(label) { LockScreen.key(c, key) }, contentAlignment = Alignment.Center) { Icon24(icon, Ink, 26.dp) }
                            b("Previous song", "M7 6v12M18 6.500v11L9.500 12z", KeyEvent.KEYCODE_MEDIA_PREVIOUS); b(if (playing) "Pause" else "Play", if (playing) "M9 6v12M15 6v12" else "M8.500 6l9 6-9 6z", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); b("Next song", "M17 6v12M6 6.500v11l8.500-5.500z", KeyEvent.KEYCODE_MEDIA_NEXT)
                        }
                    }
                }
                Box(Modifier.offset(16.dp, (low - 90).dp).size(380.dp, 64.dp).press(if (talking) "Done talking" else "Talk to Nova") { if (talking) voice.stop() else listen() }.clip(RoundedCornerShape(24.dp)).background(Lilac), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Icon24(if (talking) Ic.stop else Ic.mic, Dark, 24.dp); Spacer(Modifier.width(11.dp)); T(if (talking) "Done" else "Talk to Nova", 19, Dark, FontWeight.Bold) }
                }
                Box(Modifier.offset(0.dp, (low - 14).dp).fillMaxWidth().height(40.dp).press("Unlock") { open() }, contentAlignment = Alignment.Center) { T("Swipe up, then your fingerprint", 16, Color(0xFFD9C8F5)) }
            }
        }
    }
}
