package com.oxtak.grokaudit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Account entry points. Credential entry belongs to the official browser flow. */
internal class AccountScreen(context: Context, onSignIn: () -> Unit) : FrameLayout(context) {
    private val logo = FrameLayout(context).apply {
        addView(CallHalo(context), LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(BotMark(context), LayoutParams(0, 0, Gravity.CENTER))
    }
    private val title = context.text("", 24f).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        isAccessibilityHeading = true
    }
    private val description = context.text("", 17f, 0xffd3d5de.toInt()).apply {
        gravity = Gravity.CENTER
    }
    private val signIn = action("Sign in", primary = true, click = onSignIn)
    private val create = action("Create account") { show(createAccount = true) }
    private val back = action("←   Back") { show(createAccount = false) }
    private val devices = FrameLayout(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(DeviceOutline(context), LayoutParams(MATCH_PARENT, MATCH_PARENT))
        repeat(2) { addView(BotMark(context), LayoutParams(0, 0)) }
    }
    private val status = context.text("", 13f, dim).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private var creating = false

    init {
        setBackgroundColor(Color.BLACK)
        listOf(logo, title, description, signIn, create, devices, back, status).forEach {
            addView(it, LayoutParams(0, 0, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        show(createAccount = false)
    }

    fun showSignInError(message: String) {
        show(createAccount = false)
        status.text = message
    }

    private fun show(createAccount: Boolean) {
        creating = createAccount
        title.text = if (creating) "Create Your Account" else "Welcome to Grok Bot"
        description.text = if (creating) "Please create your account on\nyour phone or computer."
            else "Connect your account to start\nusing Grok Bot on your watch."
        signIn.visibility = if (creating) GONE else VISIBLE
        create.visibility = signIn.visibility
        devices.visibility = if (creating) VISIBLE else GONE
        back.visibility = devices.visibility
        status.text = ""
        requestLayout()
    }

    private fun action(label: String, primary: Boolean = false, click: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        letterSpacing = 0f
        includeFontPadding = false
        setTextColor(Color.WHITE)
        minHeight = 0
        minimumHeight = 0
        setPadding(0, 0, 0, 0)
        stateListAnimator = null
        backgroundTintList = null
        background = RippleDrawable(
            ColorStateList.valueOf(0x35ffffff),
            context.shape(if (primary) 0xff0669f5.toInt() else 0xff080808.toInt(), 99,
                if (primary) null else 0xffe1e1e7.toInt()),
            null,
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

        place(logo, if (creating) 154 else 158, if (creating) 154 else 158, if (creating) 6 else 16)
        (logo.getChildAt(1).layoutParams as LayoutParams).apply {
            this.width = px(if (creating) 63 else 67)
            this.height = this.width
        }
        place(title, 346, 42, if (creating) 138 else 155)
        place(description, 346, 51, if (creating) 178 else 200)
        place(signIn, 261, 51, 281)
        place(create, 261, 51, 344)
        place(devices, 205, 100, 244)
        place(back, 275, 49, 369)
        place(status, 329, 42, 400)
        (devices.getChildAt(1).layoutParams as LayoutParams).apply {
            this.width = px(28)
            this.height = this.width
            leftMargin = px(14)
            topMargin = px(35)
        }
        (devices.getChildAt(2).layoutParams as LayoutParams).apply {
            this.width = px(34)
            this.height = this.width
            leftMargin = px(112)
            topMargin = px(29)
        }

        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f * scale)
        description.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16.5f * scale)
        listOf(signIn, create, back).forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, 21f * scale) }
        status.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * scale)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private class DeviceOutline(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val save = canvas.save()
            canvas.scale(width / 205f, height / 100f)
            paint.color = 0xfff5f5fa.toInt()
            paint.strokeWidth = 2.3f
            paint.style = Paint.Style.STROKE
            canvas.drawRoundRect(6f, 6f, 50f, 88f, 8f, 8f, paint)
            canvas.drawRoundRect(78f, 8f, 181f, 79f, 6f, 6f, paint)
            canvas.drawRoundRect(66f, 79f, 193f, 88f, 4f, 4f, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(28f, 11f, 1.8f, paint)
            canvas.restoreToCount(save)
        }
    }
}
