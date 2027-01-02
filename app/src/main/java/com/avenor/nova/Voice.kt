package com.avenor.nova

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlin.random.Random

object Voice {
    /**
     * A speech recognizer that isn't Nova's own (Nova's only forwards to
     * another one, so the phone's voice typing keeps working when Nova is the assistant).
     */
    fun otherRecognizer(ctx: Context): SpeechRecognizer? {
        val services = ctx.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { it.serviceInfo }
            .filter { it.packageName != ctx.packageName }
        val pick = services.firstOrNull { it.packageName == "com.google.android.googlequicksearchbox" }
            ?: services.firstOrNull { it.packageName.startsWith("com.google") }
            ?: services.firstOrNull()
        if (pick != null) return SpeechRecognizer.createSpeechRecognizer(ctx, ComponentName(pick.packageName, pick.name))
        if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
            return SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        }
        return null
    }

    fun recognizeIntent(ctx: Context): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
}

/** Listens to the user, reporting voice level so the screen can react. */
class VoiceInput(
    private val ctx: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onFail: (String) -> Unit,
) {
    private var rec: SpeechRecognizer? = null
    private val main = Handler(Looper.getMainLooper())
    /** The phone's voice typing sometimes just never answers. Without this she'd wait for it forever, and not hear her name either. */
    private val nothing = Runnable { android.util.Log.i("NovaEars", "voice typing never answered"); rec?.destroy(); rec = null; done(); onFail("Your phone's voice typing didn't answer. Try once more.") }
    private fun patience(ms: Long) { main.removeCallbacks(nothing); main.postDelayed(nothing, ms) }

    /** Returns false if no recognizer is available on this phone. */
    fun start(): Boolean {
        Speaker.stop()
        WakeService.pause()
        rec?.destroy()
        val r = Voice.otherRecognizer(ctx) ?: run { WakeService.resume(); return false }
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { android.util.Log.i("NovaEars", "ready for your words"); patience(20_000) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                patience(20_000)
                Agent.level.floatValue = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                Agent.level.floatValue = 0f
            }
            override fun onError(error: Int) {
                android.util.Log.i("NovaEars", "listening stopped, code $error")
                done()
                onFail(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't catch that."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Nova needs microphone permission."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "No internet for voice."
                        else -> "Voice input failed (code $error)."
                    }
                )
            }
            override fun onResults(results: Bundle?) {
                done()
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                android.util.Log.i("NovaEars", "got ${text.length} letters")
                if (text.isBlank()) onFail("I didn't catch that.") else onFinal(text)
            }
            override fun onPartialResults(partial: Bundle?) {
                partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        Agent.mood.value = Mood.Listening
        MusicBox.stop() // she wants to hear you, not her own music
        r.startListening(Voice.recognizeIntent(ctx)); patience(8_000)
        return true
    }

    fun stop() {
        rec?.stopListening()
    }

    fun cancel() {
        rec?.cancel()
        done()
    }

    fun destroy() {
        main.removeCallbacks(nothing); rec?.destroy()
        rec = null
    }

    private fun done() {
        main.removeCallbacks(nothing)
        Agent.level.floatValue = 0f
        if (!MiniPanel.isOpen) WakeService.resume()
        if (Agent.mood.value == Mood.Listening) Agent.mood.value = if (Agent.running.value) Mood.Thinking else Mood.Idle
    }
}

/** Nova's spoken voice (Android's built-in text-to-speech, free and offline). */
object Speaker {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val main = Handler(Looper.getMainLooper())

    private var prefsCtx: Context? = null

    /** Voices for the phone's language that work offline, female-sounding ones first. */
    fun voices(): List<android.speech.tts.Voice> {
        val t = tts ?: return emptyList()
        val lang = java.util.Locale.getDefault().language
        val all = runCatching { t.voices?.toList() }.getOrNull().orEmpty()
            .filter { it.locale.language == lang && !it.isNetworkConnectionRequired && !it.features.contains("notInstalled") }
        return all.sortedWith(compareByDescending<android.speech.tts.Voice> { looksFemale(it.name) }.thenBy { it.name }).take(8)
    }

    private fun looksFemale(name: String): Boolean {
        val n = name.lowercase()
        return n.contains("female") || n.contains("smtf") || n.contains("-x-sfg") || n.contains("-x-tpf") ||
            n.contains("-x-iog") || n.contains("-x-iob") || n.contains("-x-gba") || n.contains("-x-fis")
    }

    fun setVoice(name: String) {
        val v = voices().firstOrNull { it.name == name } ?: return
        tts?.voice = v
        prefsCtx?.getSharedPreferences("nova", Context.MODE_PRIVATE)?.edit()?.putString("voice", name)?.apply()
    }

    fun currentVoice(): String? = tts?.voice?.name

    private fun applySavedVoice() {
        val saved = prefsCtx?.getSharedPreferences("nova", Context.MODE_PRIVATE)?.getString("voice", null)
        val list = voices()
        val pick = list.firstOrNull { it.name == saved } ?: list.firstOrNull { looksFemale(it.name) }
        if (pick != null) runCatching { tts?.voice = pick }
    }

    fun init(ctx: Context) {
        if (tts != null) return
        prefsCtx = ctx.applicationContext
        tts = TextToSpeech(ctx.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) applySavedVoice()
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    WakeService.pause() // don't hear her own name in her own voice
                    main.post { Agent.mood.value = Mood.Speaking }
                }
                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    // Pulse on every word so the screen "speaks" along.
                    main.post { Agent.level.floatValue = 0.55f + Random.nextFloat() * 0.45f }
                    main.postDelayed({ if (Agent.mood.value == Mood.Speaking) Agent.level.floatValue = 0.2f }, 140)
                }
                override fun onDone(utteranceId: String?) = finished()
                /** Cut off halfway. Without this she could think she's still talking, and stay deaf. */
                override fun onStop(utteranceId: String?, interrupted: Boolean) { main.postDelayed({ if (tts?.isSpeaking != true && Agent.mood.value == Mood.Speaking) finished() }, 300) }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finished()
            })
        }
    }

    private fun finished() {
        main.post {
            Agent.level.floatValue = 0f
            if (Agent.mood.value == Mood.Speaking) Agent.mood.value = Mood.Idle
            if (Agent.listenAfterSpeaking && !(tts?.isSpeaking ?: false)) {
                Agent.listenAfterSpeaking = false
                // Conversation mode: listen for the next thing straight away.
                main.postDelayed({ listenAgain() }, 250)
            } else WakeService.resumeWhenQuiet()
        }
    }

    private fun listenAgain() {
        if (Agent.running.value) return
        when {
            MainActivity.inFront -> MainActivity.listenRequests.intValue++
            HomeActivity.inFront -> HomeActivity.listenRequests.intValue++
            AgentService.instance != null -> MiniPanel.show(AgentService.instance!!)
            else -> WakeService.resumeWhenQuiet()
        }
    }

    fun say(text: String) {
        if (!ready) return
        val clean = text.replace(Regex("[⚡⚠✦]"), "").replace(Regex("[\\p{So}\\p{Cn}]"), "").trim()
        if (clean.isEmpty()) return
        MusicBox.stop()
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "nova-${System.currentTimeMillis()}")
    }

    fun stop() {
        Agent.listenAfterSpeaking = false
        tts?.stop()
        finished()
    }
}
