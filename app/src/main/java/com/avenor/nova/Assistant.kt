package com.avenor.nova

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/*
 * These let Nova be chosen as the phone's "Digital assistant app", so holding
 * the side button (or swiping up from a corner) opens Nova listening.
 */

private fun listenIntent(ctx: Context) = Intent(ctx, MainActivity::class.java)
    .putExtra(MainActivity.EXTRA_LISTEN, true)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

class NovaVoiceService : VoiceInteractionService() {
    override fun onLaunchVoiceAssistFromKeyguard() {
        runCatching { startActivity(listenIntent(this)) }
    }
}

class NovaSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = NovaSession(this)
}

class NovaSession(ctx: Context) : VoiceInteractionSession(ctx) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val locked = context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        val svc = AgentService.instance
        if (svc != null && !locked && WakeService.instance != null) {
            // Microphone is available to Nova in the background: use the mini window.
            WakeService.pause()
            MiniPanel.show(svc)
        } else {
            runCatching { context.startActivity(listenIntent(context)) }
        }
        hide()
    }
}

/**
 * Android requires an assistant to come with a speech recognizer. Nova's simply
 * forwards to the phone's real one (usually Google's), so voice typing keeps working.
 */
class NovaRecognitionService : RecognitionService() {
    private var rec: SpeechRecognizer? = null

    override fun onStartListening(intent: Intent, cb: Callback) {
        rec?.destroy()
        val r = Voice.otherRecognizer(this)
        if (r == null) {
            runCatching { cb.error(SpeechRecognizer.ERROR_CLIENT) }
            return
        }
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { runCatching { cb.readyForSpeech(params ?: Bundle()) } }
            override fun onBeginningOfSpeech() { runCatching { cb.beginningOfSpeech() } }
            override fun onRmsChanged(rmsdB: Float) { runCatching { cb.rmsChanged(rmsdB) } }
            override fun onBufferReceived(buffer: ByteArray?) { runCatching { cb.bufferReceived(buffer ?: ByteArray(0)) } }
            override fun onEndOfSpeech() { runCatching { cb.endOfSpeech() } }
            override fun onError(error: Int) { runCatching { cb.error(error) } }
            override fun onResults(results: Bundle?) { runCatching { cb.results(results ?: Bundle()) } }
            override fun onPartialResults(partialResults: Bundle?) { runCatching { cb.partialResults(partialResults ?: Bundle()) } }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(intent)
    }

    override fun onStopListening(cb: Callback) {
        rec?.stopListening()
    }

    override fun onCancel(cb: Callback) {
        rec?.cancel()
    }

    override fun onDestroy() {
        rec?.destroy()
        rec = null
        super.onDestroy()
    }
}
