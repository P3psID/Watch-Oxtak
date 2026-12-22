package com.watchai.groknative

import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

internal class VoiceSession(
    private val http: OkHttpClient,
    private val onReady: () -> Unit,
    private val onStatus: (String) -> Unit,
    private val onTurn: (String, String) -> Unit,
    private val onError: (String) -> Unit,
) : WebSocketListener() {
    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var microphone: MicrophoneCapture? = null
    private var speaker: AudioPlayback? = null
    private var closed = false
    private var speaking = false

    fun start(token: String) {
        val request = Request.Builder()
            .url("wss://api.x.ai/v1/realtime")
            .header("Authorization", "Bearer " + token)
            .build()
        socket = http.newWebSocket(request, this)
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        val audio = JSONObject()
            .put("input", JSONObject()
                .put("format", pcmFormat())
                .put("transcription", JSONObject().put("model", "grok-transcribe")))
            .put("output", JSONObject().put("format", pcmFormat()))
        val session = JSONObject()
            .put("voice", "eve")
            .put("instructions", "Réponds brièvement et dans la langue de ton interlocuteur.")
            .put("turn_detection", JSONObject().put("type", "server_vad"))
            .put("audio", audio)
        webSocket.send(JSONObject().put("type", "session.update").put("session", session).toString())
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val event = runCatching { JSONObject(text) }.getOrNull() ?: return
        whileOpen {
            when (event.optString("type")) {
                "session.updated" -> startAudio(webSocket)
                "input_audio_buffer.speech_started" -> {
                    speaker?.clear()
                    speaking = false
                    onStatus("À l’écoute…")
                }
                "input_audio_buffer.speech_stopped" -> onStatus("Grok prépare sa réponse…")
                "conversation.item.input_audio_transcription.completed" ->
                    showTurn("Vous", event.optString("transcript"))
                "response.output_audio.delta" -> {
                    val audio = runCatching { Base64.decode(event.optString("delta"), Base64.DEFAULT) }
                        .getOrNull()
                    if (audio == null) {
                        onError("Grok a renvoyé un paquet audio invalide.")
                    } else if (speaker?.enqueue(audio) == false) {
                        onError("La lecture audio a pris trop de retard.")
                    } else if (!speaking) {
                        speaking = true
                        onStatus("Grok parle…")
                    }
                }
                "response.output_audio_transcript.done" -> showTurn("Grok", event.optString("transcript"))
                "response.done" -> {
                    speaking = false
                    if (event.optJSONObject("response")?.optString("status") == "failed") {
                        onError("Grok n’a pas pu terminer la réponse vocale.")
                    } else {
                        onStatus("À l’écoute…")
                    }
                }
                "error" -> onError("Grok a signalé une erreur pendant la session vocale.")
            }
        }
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        val detail = response?.code?.let { " (HTTP " + it + ")" }.orEmpty()
        whileOpen { onError("Connexion vocale interrompue" + detail + ".") }
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        whileOpen { onError("La session vocale est terminée.") }
    }

    fun close() {
        closed = true
        microphone?.stop()
        speaker?.stop()
        socket?.cancel()
    }

    private fun startAudio(webSocket: WebSocket) {
        if (microphone != null) return
        speaker = AudioPlayback { whileOpen { onError("Haut-parleur indisponible.") } }
            .also { it.start() }
        microphone = MicrophoneCapture(
            source = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            onStarted = { whileOpen(onReady) },
            onAudio = { pcm, size ->
                val audio = Base64.encodeToString(pcm, 0, size, Base64.NO_WRAP)
                val event = JSONObject().put("type", "input_audio_buffer.append").put("audio", audio)
                if (webSocket.queueSize() > 256_000 || !webSocket.send(event.toString())) {
                    whileOpen { onError("Connexion trop lente pour la voix.") }
                }
            },
            onStopped = { error -> if (error != null) whileOpen { onError(error) } },
        ).also { it.start() }
    }

    private fun showTurn(author: String, transcript: String) {
        if (transcript.isNotBlank()) onTurn(author, transcript)
    }

    private fun whileOpen(action: () -> Unit) {
        main.post { if (!closed) action() }
    }

    private fun pcmFormat() = JSONObject().put("type", "audio/pcm").put("rate", SAMPLE_RATE)
}
