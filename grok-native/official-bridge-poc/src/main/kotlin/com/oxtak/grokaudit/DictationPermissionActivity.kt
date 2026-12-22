package com.oxtak.grokaudit

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.graphics.Color

internal class DictationPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(text("Oxtak", 26f).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
        })
        if (savedInstanceState == null) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE)
    }

    @Deprecated("Uses Android’s native microphone permission dialog.")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == MICROPHONE) {
            finish()
        }
    }

    companion object {
        private const val MICROPHONE = 5
    }
}
