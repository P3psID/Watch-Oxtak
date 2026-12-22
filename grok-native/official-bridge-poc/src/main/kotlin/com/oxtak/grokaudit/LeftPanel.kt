package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.TextView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

internal class LeftPanel(
    context: Context,
    private val actions: ScreenActions,
    connect: () -> Unit,
    close: () -> Unit,
    perform: (GrokAction) -> Unit,
) : LinearLayout(context) {
    private val results = LinearLayout(context).apply { orientation = VERTICAL }
    private val resultStatus = context.text("", 12f, dim)
    private lateinit var selected: (SearchHit) -> Unit
    private var displayedHits: List<SearchHit> = emptyList()

    init {
        orientation = VERTICAL
        setBackgroundColor(0xff151515.toInt())
        isClickable = true
        setPadding(context.dp(9), 0, context.dp(9), 0)

        addView(FrameLayout(context).apply {
            addView(context.text("Grok", 22f).apply {
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(Symbol(context, Glyph.PANEL, "Close side panel", glyphSize = 19).apply {
                setOnClickListener { close() }
            }, FrameLayout.LayoutParams(context.dp(43), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))
        }, Params(Params.MATCH_PARENT, context.dp(46)))

        divider()

        addView(ScrollView(context).apply {
            isFillViewport = true
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                resultStatus.visibility = GONE
                resultStatus.setPadding(context.dp(8), context.dp(7), context.dp(8), context.dp(7))
                addView(resultStatus)
                addView(results)
                addView(action(Glyph.PANEL, "Open history in Grok Bot") { perform(GrokAction.HISTORY) },
                    Params(Params.MATCH_PARENT, context.dp(44)))
                addView(action(Glyph.SETTINGS, "Accessibility settings", dim) {
                    close()
                    connect()
                }, Params(Params.MATCH_PARENT, context.dp(42)))
                addView(action(Glyph.WAVE, "Open Grok Bot", dim) { perform(GrokAction.OPEN_APP) },
                    Params(Params.MATCH_PARENT, context.dp(42)))
            })
        }, Params(Params.MATCH_PARENT, 0, 1f))
        divider()

        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(action(Glyph.PROFILE, "My account") { perform(GrokAction.ACCOUNT) },
                Params(0, Params.MATCH_PARENT, 1f))
            addView(Symbol(context, Glyph.SETTINGS, "Grok settings", glyphSize = 21).apply {
                setOnClickListener { perform(GrokAction.SETTINGS) }
            }, Params(context.dp(43), Params.MATCH_PARENT))
        }, Params(Params.MATCH_PARENT, context.dp(49)))
    }

    fun onSelectResult(listener: (SearchHit) -> Unit) {
        selected = listener
    }

    fun bind(hits: List<SearchHit>, notice: String?) {
        resultStatus.text = notice.orEmpty()
        resultStatus.visibility = if (notice.isNullOrBlank()) GONE else VISIBLE
        if (hits == displayedHits) return
        displayedHits = hits
        results.removeAllViews()
        hits.forEach { hit ->
            results.addView(context.text(hit.excerpt, 13f).apply {
                setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
                minHeight = context.dp(43)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setOnClickListener { selected(hit) }
            })
        }
    }

    private fun divider() {
        addView(View(context).apply { setBackgroundColor(0xff343434.toInt()) },
            Params(Params.MATCH_PARENT, context.dp(1)).apply {
                topMargin = context.dp(9)
                bottomMargin = context.dp(7)
            })
    }

    private fun action(glyph: Glyph, label: String, color: Int = ink, fill: Int = Color.TRANSPARENT, click: () -> Unit) =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = context.shape(fill, 9)
            contentDescription = label
            isFocusable = true
            setOnClickListener { click() }
            addView(Symbol(context, glyph, label, color = color, glyphSize = 17).apply {
                isFocusable = false
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, Params(context.dp(34), Params.MATCH_PARENT))
            addView(context.text(label, 13f, color).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO })
        }
}

private typealias Params = LinearLayout.LayoutParams
