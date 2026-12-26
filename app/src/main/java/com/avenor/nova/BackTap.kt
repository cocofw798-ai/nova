package com.avenor.nova

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova

/**
 * Two taps on the back of the phone call her: she peeks in from the side, "You called?", and a tap on her opens a little chat
 * over the app you're in. The motion sensor is only read while the screen is on and unlocked. Of your taps she keeps nine numbers each (how hard, how
 * fast after each other…), so she can tell your call from a phone that's put down ([TapSchool]). They stay on the phone.
 */
object BackTap {
    private fun prefs(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
    fun on(c: Context) = prefs(c).getBoolean("back_tap", true)
    fun has(c: Context) = c.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

    private var thread: HandlerThread? = null
    @Volatile private var sense: TapSense? = null
    private var listener: SensorEventListener? = null
    private var screen: BroadcastReceiver? = null
    private val main = Handler(android.os.Looper.getMainLooper())
    private fun now() = android.os.SystemClock.elapsedRealtime()
    @Volatile private var lastCall = 0L
    /** The sensor's clock and the phone's own: what to take off. */
    @Volatile private var behind = Long.MAX_VALUE
    @Volatile private var lastReading = 0L
    private var startedAt = 0L; private var checked = 0L
    /** Readings a second, and the last time that was counted outside Nova. */
    @Volatile var rate = 0; private set
    @Volatile var rateAway = 0; private set
    private var counted = 0; private var countFrom = 0L

    /** Learning your tap: how many calls she felt so far (of [TIMES]), or null when she isn't. */
    val learning = mutableStateOf<Int?>(null)
    val learned = mutableStateOf("")
    const val TIMES = 6
    private val felt = ArrayList<FloatArray>()
    /** And then the opposite: until when you just use your phone (0: not now), and what she felt meanwhile. */
    val normalTill = mutableLongStateOf(0L)
    val normalFelt = mutableIntStateOf(0)
    const val NORMAL_MS = 30_000L
    private var school = TapSchool()
    private fun load(c: Context) { val p = prefs(c); school = TapSchool(TapSchool.read(p.getString("tap_calls", "").orEmpty()), TapSchool.read(p.getString("tap_others", "").orEmpty())) }
    private fun keep(c: Context) = prefs(c).edit().putString("tap_calls", TapSchool.write(school.calls)).putString("tap_others", TapSchool.write(school.others)).apply()
    fun knowsYou(c: Context) = TapSchool.read(prefs(c).getString("tap_calls", "").orEmpty()).size >= TapSchool.ENOUGH
    internal fun forget(c: Context) { prefs(c).edit().remove("tap_calls").remove("tap_others").remove("tap_level").remove("tap_way").remove("tap_wrong").commit(); load(c); sense?.let { it.school = school; it.level = TapSense.NORMAL; it.way = 0 } }
    @Volatile private var lastFelt: FloatArray? = null

    /** She came. Was it you? [yes]: you tapped her; no: "That wasn't me"; null: you left her standing there. What she says to a no. */
    internal fun wasCall(c: Context, f: FloatArray?, yes: Boolean?): String {
        if (f == null) return ""
        if (yes == true) school.call(f) else school.other(f, sure = yes == false)
        keep(c); ActivityLog.log("info", "Two taps: " + (if (yes == true) "it was you" else if (yes == false) "it wasn't you" else "nobody answered") + ", she knows ${school.calls.size} calls and ${school.others.size} other things")
        if (yes != false) return ""
        val p = prefs(c); val n = p.getInt("tap_wrong", 0) + 1; p.edit().putInt("tap_wrong", n).apply()
        return if (n % 3 == 0 && !knowsYou(c)) "Oops, again! Shall we practise? ⚙ → Learn my tap." else listOf("Oops, sorry! I'll remember how that felt.", "Oh! Not you. Noted 💜", "Sorry! Next time I'll know.").random()
    }

    // ---------- What she feels, to look at in the settings ----------

    /** The last four seconds in pieces of a hundredth: the strongest in each. Only kept while you look at it. */
    const val PIECES = 400
    internal val open = mutableStateOf(false)
    internal val wave = FloatArray(PIECES); internal val dots = ArrayList<Pair<Long, Boolean>>()
    @Volatile internal var waveAt = 0L
    @Volatile internal var strongest = 0f
    internal val limit get() = sense?.limit ?: TapSense.NORMAL
    internal val said = mutableStateOf("")

    /** Notices that the screen is touched, not where: a window of one dot that is told "somewhere else". So a double tap for a like is never a call. */
    private var dot: android.view.View? = null
    private fun lookOut(yes: Boolean) = Agent.onMain {
        val svc = AgentService.instance ?: return@onMain; val wm = svc.getSystemService(android.view.WindowManager::class.java)
        if (!yes) { dot?.let { runCatching { wm.removeView(it) } }; dot = null; return@onMain }
        if (dot != null) return@onMain
        val v = android.view.View(svc).apply { setOnTouchListener { _, e -> touched(e.eventTime); false } }
        val lp = android.view.WindowManager.LayoutParams(1, 1, android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, android.graphics.PixelFormat.TRANSLUCENT,
        ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.START; title = "Nova feels" }
        runCatching { wm.addView(v, lp); dot = v }.onFailure { ActivityLog.log("warn", "Feeling for taps: ${it.javaClass.simpleName}") }
    }
    @Volatile internal var touches = 0; private set
    /** [at]: when the finger came down, not when she hears about it: a busy phone tells her late. */
    private fun touched(at: Long) { touches++; val late = (android.os.SystemClock.uptimeMillis() - at).coerceIn(0L, 3000L); if (behind != Long.MAX_VALUE) sense?.touched(now() - late - behind) }

    fun watch(svc: AgentService) {
        if (screen == null) screen = object : BroadcastReceiver() {
            // Right after unlocking the phone still says it's locked now and then, so she looks again.
            override fun onReceive(c: Context, i: Intent) { sync(svc); for (ms in listOf(800L, 3000L)) main.postDelayed({ if (AgentService.instance === svc) sync(svc) }, ms) }
        }.also { r ->
            val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }
            runCatching { svc.registerReceiver(r, f) }
        }
        sync(svc)
    }
    fun unwatch(svc: AgentService) { screen?.let { runCatching { svc.unregisterReceiver(it) } }; screen = null; main.removeCallbacksAndMessages(null); dot?.let { runCatching { svc.getSystemService(android.view.WindowManager::class.java).removeView(it) } }; dot = null; stop(svc) }

    /** Another app came up: is she still feeling anything? Some phones quietly stop the sensor. */
    fun check(svc: AgentService) {
        val n = now(); if (n - checked < 2000) return
        checked = n
        if (listener != null && n - startedAt > 4000 && n - lastReading > 3000) { ActivityLog.log("info", "The motion sensor went quiet: started it again"); stop(svc) }
        if (listener == null) sync(svc)
    }

    /** Feeling for taps, or not: only when you can use the phone. */
    fun sync(c: Context) {
        val awake = c.getSystemService(android.os.PowerManager::class.java).isInteractive && !c.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        if (awake && ((on(c) && AgentService.instance != null) || open.value)) start(c) else stop(c)
    }
    @Synchronized private fun start(c: Context) {
        if (listener != null) { lookOut(true); return }
        val sm = c.getSystemService(SensorManager::class.java) ?: return
        val s = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        load(c)
        sense = TapSense(prefs(c).getFloat("tap_level", TapSense.NORMAL), prefs(c).getInt("tap_way", 0), { at, top, _ -> main.postDelayed({ knock(at, top) }, 200) }, school) { f, why -> main.post { pair(c, f, why) } }
        behind = Long.MAX_VALUE; lastReading = 0; counted = 0; countFrom = 0; rate = 0; startedAt = now()
        val l = object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            override fun onSensorChanged(e: SensorEvent) { if (!fake) reading(e.timestamp / 1_000_000L, e.values[0], e.values[1], e.values[2]) }
        }
        val h = HandlerThread("nova-taps").also { it.start() }
        // 400 times a second, because a tap is over so quickly; handed over in small bunches, easier on the battery.
        val ok = listOf(2500, 5000).any { us -> runCatching { sm.registerListener(l, s, us, 60_000, Handler(h.looper)) }.getOrDefault(false) }
        if (ok) { thread = h; listener = l; lookOut(true) } else { h.quitSafely(); ActivityLog.log("warn", "The motion sensor doesn't start") }
    }
    @Synchronized private fun stop(c: Context) {
        listener?.let { l -> runCatching { c.getSystemService(SensorManager::class.java)?.unregisterListener(l) } }
        listener = null; thread?.quitSafely(); thread = null; sense = null; lookOut(false)
    }
    internal val feeling get() = listener != null

    /** For the tests: readings that a test makes up. */
    @Volatile internal var fake = false
    internal fun reading(t: Long, x: Float, y: Float, z: Float) {
        val me = sense ?: return; val n = now(); lastReading = n
        if (n - t < behind) behind = n - t
        if (countFrom == 0L) countFrom = n
        counted++
        if (n - countFrom >= 1000) { rate = (counted * 1000L / (n - countFrom)).toInt(); if (!MainActivity.inFront) rateAway = rate; counted = 0; countFrom = n }
        val call = me.feel(t, x, y, z)
        if (open.value) {
            val piece = t / 10; val old = waveAt
            if (piece != old) { for (k in maxOf(old + 1, piece - PIECES + 1)..piece) wave[(k % PIECES).toInt()] = 0f; waveAt = piece }
            val i = (piece % PIECES).toInt(); if (me.now > wave[i]) wave[i] = me.now
        }
        if (me.said.isNotEmpty() && open.value && me.said != said.value) { val w = me.said; Agent.onMain { said.value = w } }
        if (call) { val f = me.lastCall; main.postDelayed({ if (learning.value == null && normalTill.longValue == 0L && me.still()) AgentService.instance?.let { called(it, f) } }, 120) }
    }

    /** Two taps. */
    internal fun called(svc: AgentService, felt: FloatArray? = null) {
        if (now() - lastCall < 1500) return
        lastCall = now()
        if (MainActivity.inFront) { if (!open.value) runCatching { android.widget.Toast.makeText(svc, "I felt that! I'm right here 💜 Try it in another app.", android.widget.Toast.LENGTH_SHORT).show() }; return }
        Visits.called(svc, felt)
    }

    // ---------- Your tap ----------

    fun look(c: Context) { wave.fill(0f); waveAt = 0; dots.clear(); strongest = 0f; said.value = ""; open.value = true; sync(c); teach() }
    private val normalOver = Runnable { AgentService.instance?.let { normalDone(it) } }
    private fun teach() { main.removeCallbacks(normalOver); normalTill.longValue = 0; normalFelt.intValue = 0; felt.clear(); learned.value = ""; learning.value = 0; sense?.level = TapSense.SOFTEST; sense?.way = 0 }
    fun quit(c: Context) { main.removeCallbacks(normalOver); normalTill.longValue = 0; learning.value = null; open.value = false; stop(c); sync(c) }
    /** One knock, for the picture. */
    private fun knock(at: Long, top: Float) {
        val me = sense ?: return; if (!open.value) return
        val screen = me.byTouch(at)
        dots.add(at / 10 to !screen); if (dots.size > 30) dots.removeAt(0)
        if (!screen) strongest = maxOf(strongest, top)
    }
    /** Two knocks: a call while she learns those, and anything but a call in the half minute after that. */
    private fun pair(c: Context, f: FloatArray, why: String) {
        val me = sense ?: return
        if (normalTill.longValue > 0) { school.other(f); keep(c); normalFelt.intValue++; return }
        val n = learning.value ?: return
        if (why.isNotEmpty() && why != "taps on the side" && why != "taps from the front" || !me.still()) return
        felt.add(f); learning.value = n + 1
        if (felt.size < TIMES) return
        val (level, side) = judge(felt)
        school.learn(felt); keep(c)
        prefs(c).edit().putFloat("tap_level", level).putInt("tap_way", side).putInt("tap_wrong", 0).apply()
        me.level = level; me.way = side; said.value = ""; learning.value = null
        normalFelt.intValue = 0; normalTill.longValue = System.currentTimeMillis() + NORMAL_MS; main.postDelayed(normalOver, NORMAL_MS)
    }
    /** The half minute is over: what does she make of it? */
    internal fun normalDone(c: Context) {
        main.removeCallbacks(normalOver); if (normalTill.longValue == 0L) return
        normalTill.longValue = 0; keep(c); said.value = ""
        learned.value = verdict(normalFelt.intValue, school.others.count { school.isCall(it) })
        if (!MainActivity.inFront) runCatching { android.widget.Toast.makeText(c, "Got it, I know your tap now 💜", android.widget.Toast.LENGTH_LONG).show() }
    }
    internal fun verdict(n: Int, alike: Int) = "Got it! I know your tap now. " + when {
        n == 0 -> "The rest of what you did felt nothing like it."
        alike == 0 -> "I felt $n other things, and none of them was like it."
        else -> "But $alike other thing${if (alike == 1) "" else "s"} felt almost the same. If I come by mistake, tap \"That wasn't me\"."
    } + " Try it: tap twice."
    /** From your calls: from how sharp on she listens, and which way your phone feels them (when they all agree). */
    internal fun judge(l: List<FloatArray>): Pair<Float, Int> {
        fun up(x: Float) = Math.pow(2.0, x.toDouble()).toFloat()
        // The softer one of the two has to be heard as well.
        val mid = l.map { minOf(up(it[0]), up(it[0] + it[1])) }.sorted()[l.size / 2]
        return (mid * 0.4f).coerceIn(TapSense.SOFTEST, TapSense.HARDEST) to (if (l.all { it[5] > 0.4f }) 1 else if (l.all { it[5] < -0.4f }) -1 else 0)
    }

    // ---------- The sure way: a button ----------

    /** An icon of its own that only calls her, for the side button (or Samsung's own back tap). Off until you ask for it. */
    private fun icon(c: Context) = android.content.ComponentName(c.packageName, "com.avenor.nova.CallNova")
    fun hasIcon(c: Context) = runCatching { c.packageManager.getComponentEnabledSetting(icon(c)) == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED }.getOrDefault(false)
    fun icon(c: Context, yes: Boolean) = runCatching { c.packageManager.setComponentEnabledSetting(icon(c), if (yes) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, android.content.pm.PackageManager.DONT_KILL_APP) }
}

/** The "Call Nova" icon: nothing to see, she just comes, over the app you're in. */
class CallActivity : android.app.Activity() {
    override fun onCreate(b: android.os.Bundle?) {
        super.onCreate(b)
        val c = applicationContext
        if (AgentService.instance == null) startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // A moment later this page is gone, and the app you were in is back in front.
        else Handler(android.os.Looper.getMainLooper()).postDelayed({ AgentService.instance?.let { Visits.called(it) } }, 350)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

/** Under the switch in the settings: shows what she feels, and lets her learn how you tap. */
@Composable
fun TapTeach() {
    val ctx = LocalContext.current
    val open by BackTap.open; val n by BackTap.learning; val words by BackTap.learned; val said by BackTap.said
    DisposableEffect(Unit) { onDispose { if (BackTap.open.value) BackTap.quit(ctx) } }
    if (!open) Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (remember(open) { BackTap.knowsYou(ctx) }) "She knows your tap. Does she still come by mistake, or not at all? Practise again." else "Does she come when you didn't call, or not at all? Teach her the difference: 6 calls, then half a minute of normal use.", color = Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
        TapPill("Learn my tap") { BackTap.look(ctx) }
    } else Column(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(20.dp)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(20.dp)).padding(14.dp)) {
        val i = n; var tick by remember { mutableLongStateOf(0L) }; var since by remember { mutableLongStateOf(0L) }
        LaunchedEffect(Unit) { while (true) { withFrameMillis { if (since == 0L) since = it; tick = it } } }
        val till by BackTap.normalTill
        Text(if (i != null) "1 of 2. Call me: two taps on the back, a little pause, and again. Six times, the way you'd really do it." else if (till > 0) "2 of 2. Now the opposite: use your phone like you always do. Type, scroll, open another app, put it down, pick it up. Don't call me." else if (said == "two taps!") "Yes! That's a call 💜 In another app I'd come now." else words, color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp)
        if (i != null) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { repeat(BackTap.TIMES) { k -> Box(Modifier.size(11.dp).clip(CircleShape).background(if (k < i) Nova.Pink else Nova.Glass).border(1.dp, Nova.Border, CircleShape)) } }
        if (till > 0) { tick; val left = (till - System.currentTimeMillis()).coerceIn(0L, BackTap.NORMAL_MS)
            Box(Modifier.fillMaxWidth().padding(top = 10.dp).height(8.dp).clip(RoundedCornerShape(50)).background(Nova.Glass)) { Box(Modifier.fillMaxWidth(1f - left / BackTap.NORMAL_MS.toFloat()).fillMaxHeight().background(Nova.Pink)) }
            Text("${(left + 999) / 1000} seconds. Felt so far: ${BackTap.normalFelt.intValue}", color = Nova.PinkLight, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().padding(top = 12.dp).height(92.dp)) {
            tick; val at = BackTap.waveAt; val top = maxOf(2f, BackTap.wave.max()) * 1.1f; val w = size.width / BackTap.PIECES
            for (k in 0 until BackTap.PIECES) { val v = BackTap.wave[((at + 1 + k) % BackTap.PIECES).toInt()]; val h = maxOf(1f, size.height * v / top)
                drawRect(if (v >= BackTap.limit) Nova.Pink else Nova.Muted.copy(alpha = 0.6f), androidx.compose.ui.geometry.Offset(k * w, size.height - h), androidx.compose.ui.geometry.Size(maxOf(1.5f, w), h)) }
            val y = size.height * (1 - BackTap.limit / top); drawLine(Nova.PinkLight.copy(alpha = 0.6f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 2f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            for ((t, back) in BackTap.dots.toList()) { val x = (BackTap.PIECES - 1 - (at - t)) * w; if (x >= 0) drawCircle(if (back) Nova.Pink else Nova.Muted, 7f, androidx.compose.ui.geometry.Offset(x, 9f)) }
        }
        tick
        if (said.isNotEmpty()) Text("Last: $said", color = Nova.PinkLight, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        else if (i == 0 && since > 0 && tick - since > 12_000) Text(if (BackTap.rate == 0) "The motion sensor gives me nothing. Please send Claude a picture of this." else "Nothing yet? Please send Claude a picture of this while you tap.", color = Nova.PinkLight, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
        Text("${BackTap.rate} readings a second, ${BackTap.rateAway} in other apps. Strongest %.1f, I need %.1f. Touches seen: ${BackTap.touches}".format(java.util.Locale.US, BackTap.strongest, BackTap.limit), color = Nova.Muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) { if (i == null && till == 0L) TapPill("Again") { BackTap.look(ctx) }; TapPill(if (i == null && till == 0L) "Done" else "Stop") { BackTap.quit(ctx) } }
    }
    var icon by remember { mutableStateOf(BackTap.hasIcon(ctx)) }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (icon) "There's a \"Call Nova\" icon between your apps now. In your phone's own Settings: Advanced features → Side button → Double press → Open app → Call Nova." else "The sure way: call her with two quick presses on the side button. That gives her a \"Call Nova\" icon.", color = Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
        TapPill(if (icon) "Remove" else "Set up") { BackTap.icon(ctx, !icon); icon = !icon }
    }
}
@Composable
private fun TapPill(label: String, onClick: () -> Unit) = Box(Modifier.padding(start = 10.dp).clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp)) { Text(label, color = Nova.Pink, fontSize = 13.sp) }
