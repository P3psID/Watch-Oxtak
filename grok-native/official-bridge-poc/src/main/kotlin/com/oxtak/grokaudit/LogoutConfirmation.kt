package com.oxtak.grokaudit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.Layout
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Button
import android.widget.FrameLayout
import kotlin.math.roundToInt

internal class LogoutConfirmation(
    context: Context,
    onConfirm: () -> Boolean,
    onCancel: () -> Unit,
) : FrameLayout(context) {
    private val red = 0xffff313c.toInt()
    private val logo = FrameLayout(context).apply {
        addView(CallHalo(context), LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(BotMark(context), LayoutParams(0, 0, Gravity.CENTER))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    private val message = context.text("Are you sure you want to log out of Grok Bot?", 18f, 0xffd3d5de.toInt()).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        breakStrategy = Layout.BREAK_STRATEGY_BALANCED
    }
    private val mark = Symbol(context, Glyph.LOGOUT, "", color = red, glyphSize = 108).apply {
        background = null
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val confirm = button("Log out", red) {
        if (onConfirm()) {
            confirmAvailable(false)
            message.text = "Signing out of Grok Bot…"
        } else {
            showFailure()
        }
    }
    private val cancel = button("Cancel", Color.WHITE, onCancel)

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        listOf(logo, message, mark, confirm, cancel).forEach {
            addView(it, LayoutParams(0, 0, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
    }

    fun showFailure() {
        confirmAvailable(true)
        message.text = "Grok Bot didn’t confirm sign-out. Try again."
    }

    fun canDismiss(): Boolean = cancel.isEnabled

    private fun confirmAvailable(available: Boolean) {
        keepScreenOn = !available
        confirm.isEnabled = available
        cancel.isEnabled = available
        confirm.alpha = if (available) 1f else .5f
        cancel.alpha = confirm.alpha
    }

    private fun button(label: String, color: Int, click: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        letterSpacing = 0f
        includeFontPadding = false
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color)
        setPadding(0, 0, 0, 0)
        stateListAnimator = null
        backgroundTintList = null
        background = RippleDrawable(
            ColorStateList.valueOf(0x28ffffff), context.shape(Color.BLACK, 99, color, borderWidth = 2), null,
        )
        setOnClickListener { click() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val scale = minOf(width / 368f, height / 448f)
        fun px(value: Int) = (value * scale).roundToInt()
        val top = (height - px(448)) / 2
        fun place(view: View, w: Int, h: Int, y: Int) {
            (view.layoutParams as LayoutParams).apply {
                this.width = px(w)
                this.height = px(h)
                topMargin = top + px(y)
            }
        }

        place(logo, 147, 147, 12)
        (logo.getChildAt(1).layoutParams as LayoutParams).apply {
            this.width = px(64)
            this.height = this.width
        }
        place(message, 324, 73, 159)
        place(mark, 68, 62, 245)
        place(confirm, 304, 53, 321)
        place(cancel, 304, 53, 385)
        message.setTextSize(TypedValue.COMPLEX_UNIT_PX, 27f * scale)
        confirm.setTextSize(TypedValue.COMPLEX_UNIT_PX, 25f * scale)
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_PX, 25f * scale)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
