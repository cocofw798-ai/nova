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
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * Listens for "Hey Nova" completely offline (Vosk). Nothing leaves the phone
 * until the wake word is heard; then the mini window opens and listens properly.
 */
class WakeService : Service(), RecognitionListener {

    companion object {
        @Volatile var instance: WakeService? = null
        /** "off", "loading", "listening", "paused", or an error message */
        val state = mutableStateOf("off")
        private const val CHANNEL = "nova_wake"

        fun enabled(ctx: Context) = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("wake_word", false)

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, WakeService::class.java)) }
                .onFailure { state.value = "Couldn't start: ${it.message}" }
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
    private var speech: SpeechService? = null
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
            if (saving()) setListening(false) else if (speech == null) resumeWhenQuiet()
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
        startInForeground()
        screenOn = getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: true
        registerReceiver(powerWatch, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_BATTERY_CHANGED)
        })
        state.value = "loading"
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        StorageService.unpack(
            this, "model-en-us", "model",
            { m ->
                model = m
                setListening(wantListening)
            },
            { e -> state.value = "Wake word unavailable: ${e.message}" },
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
            if (on && saving()) {
                speech?.stop(); speech?.shutdown(); speech = null
                state.value = "saving"
                return@post
            }
            if (on) {
                if (speech != null) return@post
                try {
                    val rec = Recognizer(m, 16000f, "[\"nova\", \"hi nova\", \"ok nova\", \"[unk]\"]")
                    speech = SpeechService(rec, 16000f).also { it.startListening(this) }
                    state.value = "listening"
                } catch (e: Exception) {
                    state.value = "Wake word error: ${e.message}"
                }
            } else {
                speech?.stop()
                speech?.shutdown()
                speech = null
                state.value = "paused"
            }
        }
    }

    // ---- Vosk callbacks ----

    override fun onPartialResult(hypothesis: String?) = check(hypothesis, "partial")
    override fun onResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onFinalResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onError(exception: Exception?) {
        state.value = "Wake word error: ${exception?.message}"
    }
    override fun onTimeout() {}

    private fun check(json: String?, key: String) {
        val text = runCatching { JSONObject(json ?: "{}").optString(key) }.getOrDefault("")
        if (!text.contains("nova")) return
        val now = System.currentTimeMillis()
        if (now - lastTrigger < 6000) return
        lastTrigger = now
        main.post { wake() }
    }

    private fun wake() {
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
        speech?.stop()
        speech?.shutdown()
        speech = null
        model?.close()
        model = null
        instance = null
        state.value = "off"
        super.onDestroy()
    }
}
