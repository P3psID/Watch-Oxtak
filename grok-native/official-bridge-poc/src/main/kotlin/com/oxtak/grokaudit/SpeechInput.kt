package com.oxtak.grokaudit

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

internal class SpeechInput(
    private val context: Context,
    private val conversation: Conversation,
    private val signal: (Float) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var before = ""
    private var partial = ""
    private var lastSignal = 0L
    private val timeout = Runnable { finish() }
    private val startupTimeout = Runnable { finish(cancel = true, notice = "Grok Bot didn’t open the microphone.") }

    fun start() {
        if (conversation.dictating) return
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            conversation.notice = "Voice input isn’t available right now."
            conversation.changed()
            return
        }
        before = conversation.draft
        partial = ""
        conversation.notice = null
        conversation.dictating = true
        conversation.dictationListening = false
        conversation.changed()
        try {
            val session = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer = session
            session.setRecognitionListener(listener(session))
            handler.postDelayed(startupTimeout, 10_000)
            session.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1))
        } catch (_: RuntimeException) {
            finish(cancel = true, notice = "Couldn’t start dictation.")
        }
    }

    fun accept() {
        if (!conversation.dictating || conversation.finalizingDictation) return
        val session = recognizer
        if (session == null) {
            finish()
        } else {
            conversation.finalizingDictation = true
            conversation.changed()
            handler.postDelayed(timeout, 2500)
            session.stopListening()
        }
    }

    fun cancel() {
        if (conversation.dictating) finish(cancel = true)
    }

    private fun listener(session: SpeechRecognizer) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (recognizer !== session || conversation.finalizingDictation) return
            handler.removeCallbacks(startupTimeout)
            conversation.dictationListening = true
            conversation.changed()
        }
        override fun onBeginningOfSpeech() = Unit
        override fun onEndOfSpeech() = signal(0f)
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onRmsChanged(rmsdB: Float) {
            val now = SystemClock.uptimeMillis()
            if (recognizer === session && now - lastSignal >= 65) {
                lastSignal = now
                signal(((rmsdB + 2f) / 14f).coerceIn(0f, 1f))
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (recognizer === session) update(partialResults)
        }

        override fun onResults(results: Bundle?) {
            if (recognizer !== session) return
            update(results)
            // Keep the review controls visible until the wearer confirms or cancels.
            release()
            signal(0f)
            if (conversation.finalizingDictation) finish()
        }

        override fun onError(error: Int) {
            if (recognizer !== session) return
            if (conversation.finalizingDictation && partial.isNotBlank()) {
                finish()
            } else {
                val message = when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow microphone access to dictate."
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Dictation lost its connection."
                    else -> "Dictation couldn’t finish. Tap the microphone to retry."
                }
                finish(cancel = partial.isBlank(), notice = message)
            }
        }
    }

    private fun update(results: Bundle?) {
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (text.isNullOrBlank()) return
        partial = text
        conversation.draft = listOf(before.trimEnd(), partial).filter { it.isNotEmpty() }.joinToString(" ")
        conversation.changed()
    }

    private fun finish(cancel: Boolean = false, notice: String? = null) {
        release()
        if (cancel) conversation.draft = if (notice == null) "" else before
        conversation.dictating = false
        conversation.dictationListening = false
        conversation.finalizingDictation = false
        conversation.notice = notice
        signal(0f)
        conversation.changed()
    }

    private fun release() {
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(startupTimeout)
        val session = recognizer ?: return
        recognizer = null
        session.cancel()
        session.destroy()
    }

}
