package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Masks the initial transition while Grok Bot mounts its chat window. */
internal class StartupCover(context: Context) : FrameLayout(context) {
    private val status = context.text("Connecting to Grok Bot…", 13f, dim).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    init {
        setBackgroundColor(Color.BLACK) // pure #000000, like the watchface
        val brand = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(BotMark(context), LinearLayout.LayoutParams(context.dp(54), context.dp(54)))
            addView(context.text("Grok Bot", 36f, Color.WHITE).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(13) })
        }
        addView(brand, LayoutParams(-1, -2, Gravity.CENTER))
        addView(status, LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            marginStart = context.dp(16)
            marginEnd = context.dp(16)
            bottomMargin = context.dp(40)
        })
    }

    fun showConnecting(message: String = "Connecting to Grok Bot…") {
        status.text = message
        status.setTextColor(dim)
        status.setOnClickListener(null)
        status.isClickable = false
    }

    fun showFailure(message: String, action: String, onClick: () -> Unit) {
        status.text = "$message\n$action"
        status.setTextColor(blue)
        status.setOnClickListener { onClick() }
    }
}
