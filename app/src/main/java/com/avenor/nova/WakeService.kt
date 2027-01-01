package com.avenor.nova

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService

/**
 * Listens for "Hey Nova" completely offline (Vosk). Nothing leaves the phone
 * until the wake word is heard; then the mini window opens and listens properly.
 */
class WakeService : Service() {

    companion object {
        @Volatile var instance: WakeService? = null
        /** "off", "loading", "listening", "paused", "saving", "busy" (another app has the microphone), "muted" (Android gives her only silence), or an error message */
        val state = mutableStateOf("off")
        private const val CHANNEL = "nova_wake"
        private fun now(s: String) { if (state.value != s) android.util.Log.i("NovaEars", s); state.value = s }

        private const val RATE = 16000
        /** Her name, and the words that sound like it, so those don't get mistaken for it. */
        private const val WORDS = "[\"nova\", \"hey nova\", \"hi nova\", \"ok nova\", \"no\", \"now\", \"over\", \"never\", \"november\", \"know\", \"hey\", \"okay\", \"hi\", \"[unk]\"]"
        private var healed = -60_000L; private var gap = 10_000L

        private fun inSight() = HomeActivity.inFront || MainActivity.inFront || LockActivity.inFront
        /** One of her screens just came up: make sure she can hear you. */
        fun look(ctx: Context) {
            if (!enabled(ctx) || ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
            val s = instance; if (s == null) start(ctx) else s.main.post { s.gapShort(); s.heal() }
        }
        /** The switch. Only with permission for the microphone. */
        fun turn(ctx: Context, on: Boolean) { ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("wake_word", on).apply(); if (on) start(ctx) else stop(ctx) }
        /** In a few words, for on her home: is she listening? */
        fun line(ctx: Context): String = if (!enabled(ctx)) "\"Hey Nova\" is off" else when (state.value) {
            "listening" -> "Say \"Hey Nova\""; "paused" -> "Say \"Hey Nova\""; "saving" -> if (instance?.batteryLow == true) "My ears rest: low battery" else "My ears are resting"
            "loading" -> "Waking my ears…"; "busy" -> "Another app has the microphone"; "muted" -> "I can't hear you"; else -> "My ears aren't working"
        }

        fun enabled(ctx: Context) = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("wake_word", false)

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, WakeService::class.java)) }
                .onFailure { now("Couldn't start: ${it.message}") }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, WakeService::class.java))
        }

        /** Pause while Nova itself uses the microphone, speaks or works. */
        fun pause() = instance?.setListening(false)

        /** Old name kept for callers: resumes only when Nova is quiet. */
        fun resume() = resumeWhenQuiet()

        /**
         * Starts listening for "Nova" again, but only once she's not talking, listening
         * or working, so she never wakes herself up with her own voice.
         */
        fun resumeWhenQuiet() {
            val s = instance ?: return
            s.main.removeCallbacks(s.resumeCheck)
            s.main.postDelayed(s.resumeCheck, 1500)
        }
    }

    private var model: Model? = null
    private var ear: Ear? = null
    val main = Handler(Looper.getMainLooper())
    val resumeCheck: Runnable = Runnable {
        val busy = Agent.running.value || MiniPanel.isOpen ||
            Agent.mood.value == Mood.Speaking || Agent.mood.value == Mood.Listening
        if (busy) resumeWhenQuiet() else setListening(true)
    }

    // ---- Battery saver: rest while the screen is off or the battery is low ----

    private var screenOn = true
    private var batteryLow = false

    private fun saving(): Boolean {
        val p = getSharedPreferences("nova", Context.MODE_PRIVATE)
        return (p.getBoolean("wake_screen_only", true) && !screenOn) || (p.getBoolean("wake_low_battery", true) && batteryLow)
    }

    private val powerWatch = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> screenOn = false
                Intent.ACTION_SCREEN_ON -> screenOn = true
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 100) * 100 /
                        i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    val plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0
                    batteryLow = level < 20 && !plugged
                }
            }
            if (saving()) setListening(false) else if (ear == null && state.value != "busy") resumeWhenQuiet()
        }
    }

    /** Settings changed: apply the battery saver right away. */
    fun refreshSaver() = main.post { if (saving()) setListening(false) else resumeWhenQuiet() }
    private var lastTrigger = 0L
    private var wantListening = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        runCatching { startInForeground() }.onFailure { now("Android didn't let her listen: ${it.message}"); stopSelf() }
        screenOn = getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: true
        registerReceiver(powerWatch, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_BATTERY_CHANGED)
        })
        now("loading")
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        StorageService.unpack(
            this, "model-en-us", "model",
            { m ->
                model = m
                setListening(wantListening)
            },
            { e -> now("Wake word unavailable: ${e.message}") },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hey Nova", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Shown while Nova listens for its name"
            setShowBadge(false)
        })
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Listening for \"Hey Nova\"")
            .setContentText("Offline. Nothing is sent until you say its name.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(7, n)
    }

    fun setListening(on: Boolean) {
        main.post {
            wantListening = on
            val m = model ?: return@post
            main.removeCallbacks(again)
            when {
                on && saving() -> { hush(); now("saving") }
                on -> if (ear == null) { ear = Ear(m).also { it.start() } }
                else -> { hush(); now("paused") }
            }
        }
    }

    // ---- Her ear ----

    private val again = Runnable { if (wantListening) setListening(true) }
    private var tries = 0

    /** Takes the microphone away at once. */
    private fun hush(): Ear? { val e = ear; ear = null; e?.close(); return e }

    /**
     * Listens for her name, on its own thread. It also notices when it can't: another app that holds the microphone, or Android
     * giving nothing but silence. That last one can happen when an app is started while you weren't looking at it: everything
     * seems fine, but there isn't a sound.
     */
    private inner class Ear(private val m: Model) : Thread("nova-ear") {
        @Volatile private var on = true
        @Volatile private var mic: AudioRecord? = null
        fun close() { on = false; runCatching { mic?.stop() } }

        @android.annotation.SuppressLint("MissingPermission")
        override fun run() {
            var why = ""
            try {
                val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE * 8) // four seconds: a busy phone may be late, but then it still hears everything
                val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size); mic = r
                if (r.state != AudioRecord.STATE_INITIALIZED) why = "busy"
                else {
                    r.startRecording()
                    if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) why = "busy" else Recognizer(m, RATE.toFloat(), WORDS).use { rec ->
                        main.post { if (ear === this) { tries = 0; now("listening") } }
                        why = listen(r, rec)
                    }
                }
            } catch (e: Throwable) { why = e.message ?: "broken" } finally { runCatching { mic?.release() } }
            if (on) main.post { if (ear === this) { ear = null; lost(why) } }
        }

        private fun listen(r: AudioRecord, rec: Recognizer): String {
            val buf = ShortArray(RATE / 5); val name = Name(); var silent = 0; var deaf = false
            val tell = android.util.Log.isLoggable("NovaEars", android.util.Log.DEBUG); var loud = 0; var chunks = 0 // only in tests: how loud it is, never what's said
            while (on) {
                val n = r.read(buf, 0, buf.size)
                if (n < 0) return "lost"
                if (n == 0) continue
                if (tell) { for (i in 0 until n) loud = maxOf(loud, kotlin.math.abs(buf[i].toInt())); if (++chunks % 10 == 0) { android.util.Log.d("NovaEars", "loud $loud"); loud = 0 } }
                // A real room is never completely silent: nothing but zeros means Android has muted her.
                if ((0 until n).all { buf[it].toInt() == 0 }) silent += n else silent = 0
                if (silent > RATE * 3 != deaf) { deaf = !deaf; val d = deaf; main.post { if (ear === this) muted(d) } }
                if (deaf) continue
                val done = rec.acceptWaveForm(buf, n)
                if (name.heard(word(if (done) rec.result else rec.partialResult, done), done)) main.post { if (ear === this) check() }
            }
            return ""
        }
        private fun word(json: String?, done: Boolean) = runCatching { JSONObject(json ?: "{}").optString(if (done) "text" else "partial") }.getOrDefault("")
    }

    /** The microphone went: another app has it. She tries again, a little later each time. */
    private fun lost(why: String) {
        now("busy"); android.util.Log.i("NovaEars", "microphone gone: $why"); tries++
        main.removeCallbacks(again); main.postDelayed(again, (2_000L shl minOf(tries, 5)).coerceAtMost(60_000L))
    }

    private var deaf = false
    private fun gapShort() { gap = minOf(gap, 10_000L) }
    private fun muted(on: Boolean) { deaf = on; now(if (on) "muted" else "listening"); if (on) heal() }

    /** You're looking at her, so Android lets her have the microphone again. It wants a fresh start for that. */
    private fun heal() {
        val t = android.os.SystemClock.elapsedRealtime()
        if (!deaf || !inSight() || t - healed < gap) return
        healed = t; gap = (gap * 2).coerceAtMost(300_000L)
        android.util.Log.i("NovaEars", "muted, so starting over"); stop(this); start(this)
    }

    /** When she's sure it was her name: it has to stay there for a moment. "No way", "over" and "now" sound a lot like it at first. */
    internal class Name {
        private var run = 0
        fun heard(text: String, done: Boolean): Boolean {
            val has = text.contains("nova"); if (!has) { run = 0; return false }
            run++; val yes = done || run == 3; if (done) run = 0
            return yes
        }
    }

    private fun check() {
        val t = System.currentTimeMillis()
        if (t - lastTrigger < 4000) return
        lastTrigger = t
        wake()
    }

    private fun wake() {
        android.util.Log.i("NovaEars", "heard her name; mood ${Agent.mood.value}, running ${Agent.running.value}, home ${HomeActivity.inFront}, lock ${LockActivity.inFront}, app ${MainActivity.inFront}")
        setListening(false) // free the microphone for the real listening
        // Already busy with you? Then "Nova" was just part of the conversation.
        if (Agent.running.value || MiniPanel.isOpen || Agent.mood.value != Mood.Idle) {
            resumeWhenQuiet()
            return
        }
        // Nova's own app is open: listen right there instead of popping up a window.
        if (MainActivity.inFront) {
            MainActivity.listenRequests.intValue++
            return
        }
        if (LockActivity.inFront) { LockActivity.listenRequests.intValue++; return }
        if (HomeActivity.inFront) { HomeActivity.listenRequests.intValue++; return }
        val km = getSystemService(KeyguardManager::class.java)
        val svc = AgentService.instance
        if (svc != null && !km.isKeyguardLocked) {
            MiniPanel.show(svc)
        } else {
            // Locked or no phone control: open the full app on top of the lock screen.
            runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_LISTEN, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            }
            main.postDelayed({ resumeWhenQuiet() }, 8_000)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(powerWatch) }
        main.removeCallbacks(again); main.removeCallbacks(resumeCheck)
        hush()?.let { runCatching { it.join(1500) } } // the model goes too: not while she's still using it
        model?.close()
        model = null
        instance = null
        now("off")
        super.onDestroy()
    }
}
