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
 * over the app you're in. The motion sensor is only read while the screen is on and unlocked, and nothing of it is kept.
 */
object BackTap {
    private fun prefs(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
    fun on(c: Context) = prefs(c).getBoolean("back_tap", true)
    fun has(c: Context) = c.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

    private var thread: HandlerThread? = null
    private var sense: TapSense? = null
    private var listener: SensorEventListener? = null
    private var screen: BroadcastReceiver? = null
    @Volatile private var lastCall = 0L

    /** Learning your tap: how many she felt so far (of six), or null when she isn't. */
    val learning = mutableStateOf<Int?>(null)
    val learned = mutableStateOf("")
    private val felt = ArrayList<Pair<Float, Boolean>>()

    fun watch(svc: AgentService) {
        if (screen == null) screen = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = sync(svc) }.also { r ->
            val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }
            runCatching { svc.registerReceiver(r, f) }
        }
        sync(svc)
    }
    fun unwatch(svc: AgentService) { screen?.let { runCatching { svc.unregisterReceiver(it) } }; screen = null; stop(svc) }

    /** Feeling for taps, or not: only when you can use the phone. */
    fun sync(c: Context) {
        val awake = c.getSystemService(android.os.PowerManager::class.java).isInteractive && !c.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        if ((on(c) && awake && AgentService.instance != null) || learning.value != null) start(c) else stop(c)
    }
    @Synchronized private fun start(c: Context) {
        if (listener != null) return
        val sm = c.getSystemService(SensorManager::class.java) ?: return
        val s = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val me = TapSense(prefs(c).getFloat("tap_push", TapSense.NORMAL), prefs(c).getBoolean("tap_turned", false)); sense = me
        // While she learns your tap she feels much softer ones, and from both sides.
        val teach = TapSense(1.0f) { push, behind -> Agent.onMain { learn(c, push, behind) } }
        val l = object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            override fun onSensorChanged(e: SensorEvent) {
                val t = e.timestamp / 1_000_000L
                if (learning.value != null) teach.feel(t, e.values[0], e.values[1], e.values[2])
                else if (me.feel(t, e.values[0], e.values[1], e.values[2])) Agent.onMain { AgentService.instance?.let { called(it) } }
            }
        }
        val h = HandlerThread("nova-taps").also { it.start() }
        // 200 times a second, handed over in small bunches: easier on the battery.
        if (runCatching { sm.registerListener(l, s, 5000, 60_000, Handler(h.looper)) }.getOrDefault(false)) { thread = h; listener = l } else h.quitSafely()
    }
    @Synchronized private fun stop(c: Context) {
        listener?.let { l -> runCatching { c.getSystemService(SensorManager::class.java)?.unregisterListener(l) } }
        listener = null; thread?.quitSafely(); thread = null; sense = null
    }
    internal val feeling get() = listener != null

    /** Two taps. */
    internal fun called(svc: AgentService) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastCall < 1500) return
        lastCall = now
        Visits.called(svc)
    }

    // ---------- Your tap ----------

    fun teach(c: Context) { felt.clear(); learned.value = ""; learning.value = 0; sync(c) }
    fun quit(c: Context) { learning.value = null; restart(c) }
    private fun restart(c: Context) { stop(c); sync(c) }
    private fun learn(c: Context, push: Float, behind: Boolean) {
        val n = learning.value ?: return
        felt.add(push to behind); learning.value = n + 1
        if (felt.size < 6) return
        val (p, turned, words) = judge(felt)
        prefs(c).edit().putFloat("tap_push", p).putBoolean("tap_turned", turned).apply()
        learned.value = words; learning.value = null; restart(c)
    }
    /** From six of your taps: from how hard on she listens, and which way your phone feels them. */
    internal fun judge(l: List<Pair<Float, Boolean>>): Triple<Float, Boolean, String> {
        val mid = l.map { it.first }.sorted()[l.size / 2]
        val push = (mid * 0.5f).coerceIn(TapSense.SOFTEST, TapSense.HARDEST)
        val front = l.count { !it.second }
        return Triple(push, front > l.size / 2, if (mid < 1.7f) "Got it, but you tap very softly. A bit firmer works better." else "Got it! That's your tap. Try it in any app 💜")
    }
}

/** Under the switch in the settings: lets her learn how you tap. */
@Composable
fun TapTeach() {
    val ctx = LocalContext.current
    val n by BackTap.learning; val said by BackTap.learned
    if (!BackTap.has(ctx)) return
    DisposableEffect(Unit) { onDispose { if (BackTap.learning.value != null) BackTap.quit(ctx) } }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val i = n
        if (i == null) {
            Text(said.ifEmpty { "Doesn't she come, or too often? Show her how you tap." }, color = Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
            Box(Modifier.padding(start = 10.dp).clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50)).clickable { BackTap.teach(ctx) }.padding(horizontal = 14.dp, vertical = 7.dp)) { Text("Learn my tap", color = Nova.Pink, fontSize = 13.sp) }
        } else {
            Text("Hold the phone like you always do and tap the back 6 times.", color = Nova.Text, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
            Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(6) { k -> Box(Modifier.size(9.dp).clip(CircleShape).background(if (k < i) Nova.Pink else Nova.Glass).border(1.dp, Nova.Border, CircleShape)) } }
            Text("Stop", color = Nova.Muted, fontSize = 13.sp, modifier = Modifier.clickable { BackTap.quit(ctx) }.padding(6.dp))
        }
    }
}
