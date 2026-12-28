package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

internal class LeftPanel(context: Context, close: () -> Unit) : FrameLayout(context) {
    private val email = context.text("", 17f)
    private val usage = context.text("", 27f, blue).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private val status = context.text("", 15f, dim).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val details = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = context.shape(surface, 20)
        setPadding(context.dp(15), context.dp(15), context.dp(15), context.dp(15))
        addView(label("Email"), row(0))
        addView(email, row(3))
        addView(View(context).apply { setBackgroundColor(line) },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, context.dp(1)).apply {
                topMargin = context.dp(14)
            },
        )
        addView(label("Usage"), row(13))
        addView(usage, row(2))
    }

    init {
        setBackgroundColor(nearBlack)
        isClickable = true

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(FrameLayout(context).apply {
                addView(Symbol(context, Glyph.PANEL, "Close account panel", fill = surface, glyphSize = 24).apply {
                    setOnClickListener { close() }
                }, LayoutParams(context.dp(48), context.dp(48), Gravity.START or Gravity.CENTER_VERTICAL))
                addView(context.text("Account", 22f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    isAccessibilityHeading = true
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                    marginStart = context.dp(59)
                })
            }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, context.dp(55)).apply {
                marginStart = context.dp(12)
                marginEnd = context.dp(12)
                topMargin = context.dp(9)
            })

            addView(ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.dp(15), context.dp(12), context.dp(15), context.dp(15))
                    addView(details, row(0))
                    addView(status, row(9))
                }, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun bind(info: GrokAccountInfo?, loading: Boolean) {
        details.visibility = if (info == null) GONE else VISIBLE
        email.text = info?.email ?: "Unavailable"
        usage.text = info?.usage ?: "Unavailable"
        status.text = when {
            loading -> "Loading account…"
            info == null -> "Account details unavailable."
            else -> ""
        }
        status.visibility = if (status.text.isEmpty()) GONE else VISIBLE
    }

    private fun label(text: String) = context.text(text, 14f, dim)

    private fun row(top: Int) = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
        topMargin = context.dp(top)
    }
}
