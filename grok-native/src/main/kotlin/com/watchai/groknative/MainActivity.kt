package com.watchai.groknative

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import okhttp3.Call
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private enum class Mode { IDLE, CONNECTING, VOICE, MIC_TEST, DICTATE, TRANSCRIBING, SENDING }
    private enum class MicAction { VOICE, DICTATE }

    private val client by lazy { GrokClient() }
    private var mode = Mode.IDLE
    private var operation = 0
    private var pendingMicAction: MicAction? = null
    private var request: Call? = null
    private var microphone: MicrophoneCapture? = null
    private var voice: VoiceSession? = null

    private lateinit var conversation: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var draft: EditText
    private lateinit var send: Button
    private lateinit var dictate: Button
    private lateinit var voiceMode: Button
    private lateinit var status: TextView
    private lateinit var level: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BACKGROUND
        window.navigationBarColor = BACKGROUND
        setContentView(buildScreen())
        draft.setText(savedInstanceState?.getString("draft").orEmpty())
        setMode(Mode.IDLE)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("draft", draft.text.toString())
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        if (mode != Mode.IDLE) stopInteraction("Session arrêtée.")
        super.onStop()
    }

    private fun buildScreen(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(10))
            setBackgroundColor(BACKGROUND)
            isFocusableInTouchMode = true
        }
        root.addView(label("WatchAI Voice", 19f, WHITE).apply {
            typeface = Typeface.DEFAULT_BOLD
        }, row(bottom = 8))

        conversation = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("Parle à Grok ou dicte un message.", 15f, MUTED), row())
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(conversation, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        status = label("", 13f, MUTED).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(status, row(top = 4, bottom = 4))
        level = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 4_000
            progressTintList = ColorStateList.valueOf(ACCENT)
            contentDescription = "Niveau du microphone"
        }
        root.addView(level, LinearLayout.LayoutParams(MATCH_PARENT, dp(6)).apply { bottomMargin = dp(6) })

        draft = EditText(this).apply {
            hint = "Message…"
            setTextColor(WHITE)
            setHintTextColor(MUTED)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 2
            filters = arrayOf(InputFilter.LengthFilter(2_000))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = rounded(SURFACE, 12)
            minHeight = dp(44)
        }
        send = button("Envoyer", SURFACE, WHITE, 13f) { sendMessage() }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(draft, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(send, LinearLayout.LayoutParams(WRAP_CONTENT, dp(44)).apply { marginStart = dp(7) })
        }, row(top = 4, bottom = 8))

        dictate = button("Dictate", SURFACE, WHITE) {
            when (mode) {
                Mode.IDLE -> withMicrophone(MicAction.DICTATE)
                Mode.DICTATE -> {
                    setMode(Mode.TRANSCRIBING, "Transcription…")
                    microphone?.stop()
                }
                else -> Unit
            }
        }
        voiceMode = button("Voice Mode", ACCENT, BACKGROUND) {
            when (mode) {
                Mode.IDLE -> withMicrophone(MicAction.VOICE)
                Mode.CONNECTING, Mode.VOICE, Mode.MIC_TEST -> stopInteraction("Session arrêtée.")
                else -> Unit
            }
        }
        root.addView(LinearLayout(this).apply {
            addView(dictate, LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginEnd = dp(4) })
            addView(voiceMode, LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginStart = dp(4) })
        }, row())
        root.requestFocus()
        return root
    }

    private fun withMicrophone(action: MicAction) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginMicAction(action)
            return
        }
        pendingMicAction = action
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE_PERMISSION)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != MICROPHONE_PERMISSION) return
        val action = pendingMicAction ?: return
        pendingMicAction = null
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            beginMicAction(action)
        } else {
            setMode(Mode.IDLE, "Autorise le micro pour utiliser les boutons vocaux.")
        }
    }

    private fun beginMicAction(action: MicAction) {
        when (action) {
            MicAction.VOICE -> connectVoice()
            MicAction.DICTATE -> recordDictation()
        }
    }

    private fun connectVoice() {
        val id = ++operation
        setMode(Mode.CONNECTING, "Connexion à Grok…")
        request = client.voiceToken { result ->
            inOperation(id) {
                request = null
                result.fold(
                    onSuccess = { token -> startVoice(token) },
                    onFailure = { error ->
                        if (error is TestServerUnavailable) {
                            startMicTest(id, error.message.orEmpty())
                        } else {
                            setMode(Mode.IDLE, error.message ?: "Connexion vocale impossible.")
                        }
                    },
                )
            }
        }
        status.postDelayed({
            if (id == operation && mode == Mode.CONNECTING) {
                stopInteraction("La connexion vocale n’a pas abouti.")
            }
        }, 18_000)
    }

    private fun startVoice(token: String) {
        voice = VoiceSession(
            http = client.http,
            onReady = { setMode(Mode.VOICE, "À l’écoute…") },
            onStatus = { showStatus(it) },
            onTurn = { author, message -> addTurn(author, message) },
            onError = { stopInteraction(it) },
        ).also { it.start(token) }
    }

    private fun startMicTest(id: Int, reason: String) {
        level.progress = 0
        setMode(Mode.MIC_TEST, "Test micro local. Activation…")
        var lastMeterUpdate = 0L

        microphone = MicrophoneCapture(
            onStarted = { inOperation(id) { showStatus("Micro actif · test local.\n" + reason) } },
            onAudio = { pcm, size ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastMeterUpdate >= 100) {
                    lastMeterUpdate = now
                    var peak = 0
                    for (offset in 0 until size - 1 step 2) {
                        val sample = ((pcm[offset].toInt() and 0xff) or (pcm[offset + 1].toInt() shl 8))
                            .toShort().toInt()
                        peak = maxOf(peak, abs(sample))
                    }
                    inOperation(id) { level.progress = peak }
                }
            },
            onStopped = { error -> if (error != null) inOperation(id) { stopInteraction(error) } },
        ).also { it.start() }
    }

    private fun recordDictation() {
        val id = ++operation
        setMode(Mode.DICTATE, "Dictée en cours · réappuie pour terminer.")
        val audio = ByteArrayOutputStream()
        lateinit var capture: MicrophoneCapture
        capture = MicrophoneCapture(
            onStarted = {},
            onAudio = { pcm, size ->
                audio.write(pcm, 0, minOf(size, MAX_DICTATION_BYTES - audio.size()))
                if (audio.size() == MAX_DICTATION_BYTES) capture.stop()
            },
            onStopped = { error ->
                inOperation(id) {
                    microphone = null
                    if (error != null || audio.size() == 0) {
                        setMode(Mode.IDLE, error ?: "Aucun son enregistré.")
                    } else {
                        submitDictation(id, audio.toByteArray())
                    }
                }
            },
        )
        microphone = capture
        capture.start()
    }

    private fun submitDictation(id: Int, pcm: ByteArray) {
        setMode(Mode.TRANSCRIBING, "Transcription…")
        request = client.transcribe(waveFile(pcm)) { result ->
            inOperation(id) {
                request = null
                result.fold(
                    onSuccess = { text ->
                        if (text.isBlank()) {
                            setMode(Mode.IDLE, "Aucune parole reconnue.")
                        } else {
                            val updated = listOf(draft.text.toString().trim(), text.trim())
                                .filter { it.isNotEmpty() }.joinToString(" ")
                            draft.setText(updated)
                            draft.setSelection(draft.length())
                            setMode(Mode.IDLE)
                        }
                    },
                    onFailure = { setMode(Mode.IDLE, it.message ?: "Transcription impossible.") },
                )
            }
        }
    }

    private fun sendMessage() {
        if (mode != Mode.IDLE) return
        val message = draft.text.toString().trim()
        if (message.isEmpty()) return

        val id = ++operation
        addTurn("Vous", message)
        val answer = addTurn("Grok", "")
        draft.text.clear()
        setMode(Mode.SENDING, "Grok répond…")
        request = client.sendText(message, onDelta = { delta ->
            inOperation(id) {
                answer.append(delta)
                scrollToLatest()
            }
        }) { result ->
            inOperation(id) {
                request = null
                val error = result.exceptionOrNull()
                if (error != null && draft.text.isEmpty()) draft.setText(message)
                if (answer.text.isEmpty()) conversation.removeView(answer.parent as View)
                setMode(Mode.IDLE, error?.message.orEmpty())
            }
        }
    }

    private fun addTurn(author: String, message: String): TextView {
        if (conversation.childCount == 1 && conversation.getChildAt(0) is TextView) {
            conversation.removeAllViews()
        }
        if (conversation.childCount >= 12) conversation.removeViewAt(0)
        val text = label(message, 15f, WHITE)
        conversation.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(SURFACE, 12)
            setPadding(dp(10), dp(7), dp(10), dp(9))
            addView(label(author, 12f, MUTED), row(bottom = 2))
            addView(text, row())
        }, row(bottom = 6))
        scrollToLatest()
        return text
    }

    private fun scrollToLatest() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun stopInteraction(message: String) {
        ++operation
        request?.cancel()
        request = null
        voice?.close()
        voice = null
        microphone?.stop()
        microphone = null
        setMode(Mode.IDLE, message)
    }

    private fun inOperation(id: Int, action: () -> Unit) {
        runOnUiThread { if (operation == id && !isDestroyed) action() }
    }

    private fun setMode(m: Mode, details: String = "") {
        mode = m
        val canStopVoice = m == Mode.CONNECTING || m == Mode.VOICE || m == Mode.MIC_TEST
        voiceMode.text = if (canStopVoice) "Terminer" else "Voice Mode"
        dictate.text = if (m == Mode.DICTATE) "Terminer" else "Dictate"
        voiceMode.isEnabled = m == Mode.IDLE || canStopVoice
        dictate.isEnabled = m == Mode.IDLE || m == Mode.DICTATE
        send.isEnabled = m == Mode.IDLE
        level.visibility = if (m == Mode.MIC_TEST) View.VISIBLE else View.GONE
        showStatus(details)
    }

    private fun showStatus(text: String) {
        status.text = text
        status.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private fun label(value: String, size: Float, color: Int): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun button(value: String, color: Int, ink: Int, size: Float = 15f, tap: () -> Unit): Button =
        Button(this).apply {
            text = value
            isAllCaps = false
            textSize = size
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(MUTED, ink),
            ))
            minimumWidth = 0
            minimumHeight = 0
            setPadding(dp(7), 0, dp(7), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x33000000), rounded(color, 13), null)
            setOnClickListener { tap() }
        }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun row(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = dp(top)
        bottomMargin = dp(bottom)
    }

    private fun dp(size: Int): Int = (size * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val MICROPHONE_PERMISSION = 1
        const val MAX_DICTATION_BYTES = SAMPLE_RATE * 2 * 28
        val BACKGROUND = Color.rgb(17, 20, 25)
        val SURFACE = Color.rgb(37, 43, 52)
        val WHITE = Color.rgb(239, 244, 249)
        val MUTED = Color.rgb(180, 192, 205)
        val ACCENT = Color.rgb(127, 220, 217)
    }
}
