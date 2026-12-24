package com.oxtak.grokaudit

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Opens the official app and hands the UI to the accessibility window. */
internal class ProbeActivity : Activity() {
    private lateinit var notice: TextView
    private lateinit var setup: LinearLayout
    private lateinit var cover: StartupCover
    private var launched = false
    private var opening = false
    private var fromWatchface = false
    private var serviceDeadline = 0L
    private val waitForService = Runnable { openExperience() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notice = text("", 14f, dim)
        setup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(25), dp(20), dp(25), dp(20))
            setBackgroundColor(night)
            addView(text("Oxtak", 32f))
            addView(notice, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(12) })
            addView(Button(context).apply {
                text = "Open Oxtak"
                isAllCaps = false
                setOnClickListener { beginOpening() }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(Button(context).apply {
                text = "Accessibility settings"
                isAllCaps = false
                setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }, LinearLayout.LayoutParams(-1, -2))
            if (android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                addView(Button(context).apply {
                    text = "Allow dictation microphone"
                    isAllCaps = false
                    setOnClickListener {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4)
                        }
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }
        cover = StartupCover(this)
        setup.visibility = View.GONE
        setContentView(FrameLayout(this).apply {
            addView(setup, FrameLayout.LayoutParams(-1, -1))
            addView(cover, FrameLayout.LayoutParams(-1, -1))
        })
        window.decorView.windowInsetsController?.hide(WindowInsets.Type.systemBars())
    }

    override fun onResume() {
        super.onResume()
        opening = false
        val openedFromWatchface = intent.getBooleanExtra("com.oxtak.grokaudit.extra.OPEN_FROM_WATCHFACE", false)
        intent.removeExtra("com.oxtak.grokaudit.extra.OPEN_FROM_WATCHFACE")
        if (openedFromWatchface) fromWatchface = true
        if (!launched || openedFromWatchface) beginOpening()
        else if (fromWatchface) finish()
        else showSetup("Open Oxtak to return to your Grok Bot session.")
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) setIntent(intent)
    }

    override fun onPause() {
        window.decorView.removeCallbacks(waitForService)
        super.onPause()
    }

    private fun beginOpening() {
        setup.visibility = View.GONE
        cover.visibility = View.VISIBLE
        cover.showConnecting()
        serviceDeadline = SystemClock.uptimeMillis() + 4000
        openExperience()
    }

    private fun showSetup(message: String, needsAccessibility: Boolean = false) {
        if (fromWatchface) {
            if (needsAccessibility) {
                cover.showFailure(message, "Accessibility settings") {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            } else {
                cover.showFailure(message, "Try again", ::beginOpening)
            }
            return
        }
        cover.visibility = View.GONE
        setup.visibility = View.VISIBLE
        notice.text = message
    }

    private fun openExperience() {
        if (opening) return
        val service = ProbeService.connected
        if (service == null) {
            val component = ComponentName(this, ProbeService::class.java)
            val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
            if (enabled && SystemClock.uptimeMillis() < serviceDeadline) {
                window.decorView.postDelayed(waitForService, 100)
            } else {
                val message = if (enabled) "Oxtak is waiting for Android’s accessibility service. Try again."
                else "Turn on the Oxtak accessibility service to use your connected Grok Bot."
                showSetup(message, needsAccessibility = !enabled)
            }
            return
        }
        val intent = packageManager.getLaunchIntentForPackage(GROK)
        if (intent == null) {
            showSetup("The official Grok Bot app isn’t available.")
            return
        }
        if (!service.prepare()) {
            showSetup("Android couldn’t show the Oxtak screen.")
            return
        }
        opening = true
        window.decorView.postOnAnimation {
            window.decorView.postOnAnimation {
                if (isFinishing || isDestroyed) {
                    service.launchFailed()
                } else if (openGrok(intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))) {
                    launched = true
                    if (fromWatchface) finish()
                } else {
                    opening = false
                    service.launchFailed()
                    showSetup("Couldn’t open the official Grok Bot app.")
                }
            }
        }
    }
}
