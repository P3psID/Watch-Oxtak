package com.oxtak.grokaudit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Account entry points. Credential entry belongs to the official browser flow. */
internal class AccountScreen(
    context: Context,
    createAccount: Boolean,
    onSignIn: () -> Unit,
    onContinue: () -> Unit,
) : FrameLayout(context) {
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
    private val premiumReminder = context.text("", 19f, 0xffd3d5de.toInt()).apply {
        text = emphasizePremium("An X premium account is required to use Grok Bot.")
        gravity = Gravity.CENTER
        breakStrategy = Layout.BREAK_STRATEGY_BALANCED
    }
    private val premiumMark = PremiumMark(context)
    private val premiumLabel = context.text("Premium", 18f, Color.WHITE).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val havePremium = action("I have X Premium") { showLogin() }.apply {
        setTextColor(Color.BLACK)
        background = RippleDrawable(
            ColorStateList.valueOf(0x26000000),
            context.shape(Color.WHITE, 99),
            null,
        )
    }
    private val signIn = action("Log in", primary = true, click = onSignIn)
    private val create = action("Create account") { show(Page.CREATE) }
    private val back = action("←   Back", click = ::goBack)
    private val continueButton = action("Continue", click = onContinue).apply {
        background = RippleDrawable(
            ColorStateList.valueOf(0x35ffffff),
            context.shape(0xff161718.toInt(), 99, 0xff707375.toInt()),
            null,
        )
    }
    private val loginMark = LoginMark(context)
    private val devices = FrameLayout(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(DeviceOutline(context), LayoutParams(MATCH_PARENT, MATCH_PARENT))
        repeat(2) { addView(BotMark(context), LayoutParams(0, 0)) }
    }
    private val status = context.text("", 13f, dim).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private enum class Page { PREMIUM, LOGIN, CREATE, SUCCESS, FAILURE }

    private var page = if (createAccount) Page.CREATE else Page.PREMIUM
    val creating: Boolean get() = page == Page.CREATE
    val showingLogin: Boolean get() = page == Page.LOGIN
    val successful: Boolean get() = page == Page.SUCCESS
    private val failed: Boolean get() = page == Page.FAILURE
    private val showingResult: Boolean get() = successful || failed
    var failureMessage: String? = null
        private set
    var loginNotice: String? = null
        private set

    init {
        listOf(logo, loginMark, title, description, premiumMark, premiumLabel, havePremium, signIn,
            create, devices, premiumReminder, back, continueButton, status).forEach {
            addView(it, LayoutParams(0, 0, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        show(page)
    }

    fun goBack() {
        when {
            creating || (showingLogin && signIn.isEnabled) -> showPremium()
            failed && back.isEnabled -> showLogin()
        }
    }

    fun showPremium() {
        loginNotice = null
        show(Page.PREMIUM)
    }

    fun showLogin(notice: String? = null) {
        loginNotice = notice
        show(Page.LOGIN)
    }

    fun showLoginSuccess() = show(Page.SUCCESS)

    fun showSignInOpening(opening: Boolean) {
        signIn.isEnabled = !opening
        create.isEnabled = !opening
        back.isEnabled = !opening
        if (failed) {
            description.text = if (opening) "Opening login…" else failureMessage
        } else {
            status.text = if (opening) "Opening login…" else if (page == Page.LOGIN) loginNotice else null
        }
    }

    fun showSignInError(message: String) {
        failureMessage = message
        show(Page.FAILURE)
        showSignInOpening(false)
    }

    private fun show(nextPage: Page) {
        page = nextPage
        if (!failed) failureMessage = null
        if (showingResult) background = context.shape(Color.BLACK, 45, 0xff171717.toInt())
        else setBackgroundColor(Color.BLACK)
        title.text = when (page) {
            Page.PREMIUM -> "X Premium Required"
            Page.LOGIN -> "Welcome to Grok Bot"
            Page.CREATE -> "Create Your Account"
            Page.SUCCESS -> "Login successful"
            Page.FAILURE -> "Login unsuccessful"
        }
        description.text = when (page) {
            Page.PREMIUM -> emphasizePremium(
                "You must have an active X Premium subscription to use Grok Bot.", "X Premium",
            )
            Page.LOGIN -> emphasizePremium("Connect your X premium account to start using Grok Bot on your watch.")
            Page.CREATE -> "Please create your account on\nyour phone or computer."
            Page.SUCCESS -> "You’re all set."
            Page.FAILURE -> failureMessage
        }
        description.breakStrategy = if (page == Page.PREMIUM || showingLogin) {
            Layout.BREAK_STRATEGY_BALANCED
        } else {
            Layout.BREAK_STRATEGY_HIGH_QUALITY
        }
        description.setTextColor(if (showingResult) dim else 0xffd3d5de.toInt())
        logo.getChildAt(0).visibility = if (showingResult) GONE else VISIBLE
        signIn.text = if (failed) "Try again" else "Log in"
        signIn.visibility = if (showingLogin || failed) VISIBLE else GONE
        havePremium.visibility = if (page == Page.PREMIUM) VISIBLE else GONE
        create.visibility = havePremium.visibility
        premiumMark.visibility = havePremium.visibility
        premiumLabel.visibility = havePremium.visibility
        devices.visibility = if (creating) VISIBLE else GONE
        premiumReminder.visibility = devices.visibility
        back.visibility = if (creating || failed) VISIBLE else GONE
        back.text = if (failed) "Back" else "←   Back"
        loginMark.visibility = if (showingResult) VISIBLE else GONE
        loginMark.successful = successful
        loginMark.invalidate()
        continueButton.visibility = if (successful) VISIBLE else GONE
        status.text = if (page == Page.LOGIN) loginNotice else null
        requestLayout()
    }

    private fun emphasizePremium(text: String, phrase: String = "premium") = SpannableString(text).apply {
        val start = text.indexOf(phrase)
        setSpan(StyleSpan(Typeface.BOLD), start, start + phrase.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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

        val logoSize = when (page) {
            Page.PREMIUM -> 149
            Page.LOGIN -> 158
            Page.CREATE -> 112
            Page.SUCCESS, Page.FAILURE -> 56
        }
        place(logo, logoSize, logoSize, if (showingResult) 16 else if (creating) 4 else 10)
        (logo.getChildAt(1).layoutParams as LayoutParams).apply {
            this.width = px(when (page) {
                Page.PREMIUM -> 63
                Page.CREATE -> 52
                Page.SUCCESS, Page.FAILURE -> 54
                Page.LOGIN -> 70
            })
            this.height = this.width
        }
        place(loginMark, 90, 90, if (failed) 94 else 107)
        place(title, 350, if (page == Page.PREMIUM) 43 else 53, when (page) {
            Page.PREMIUM -> 137
            Page.LOGIN -> 171
            Page.CREATE -> 111
            Page.SUCCESS -> 218
            Page.FAILURE -> 199
        })
        val descriptionHeight = when (page) {
            Page.PREMIUM -> 54
            Page.LOGIN -> 84
            Page.CREATE -> 58
            Page.SUCCESS -> 48
            Page.FAILURE -> 67
        }
        place(description, if (page == Page.PREMIUM) 324 else 350, descriptionHeight, when (page) {
            Page.PREMIUM -> 175
            Page.LOGIN -> 222
            Page.CREATE -> 160
            Page.SUCCESS -> 259
            Page.FAILURE -> 246
        })
        place(continueButton, 324, 62, 342)
        place(signIn, if (failed) 324 else 304, if (failed) 54 else 64, if (failed) 321 else 364)
        place(premiumMark, 120, 80, 230)
        place(premiumLabel, 150, 29, 276)
        place(havePremium, 304, 54, 314)
        place(create, 304, 54, 382)
        place(devices, 168, 82, 214)
        place(premiumReminder, 338, 56, 298)
        place(back, if (failed) 324 else 292, if (failed) 52 else 60, if (failed) 384 else 360)
        place(status, 340, 44, 309)
        (devices.getChildAt(1).layoutParams as LayoutParams).apply {
            this.width = px(23)
            this.height = this.width
            leftMargin = px(12)
            topMargin = px(29)
        }
        (devices.getChildAt(2).layoutParams as LayoutParams).apply {
            this.width = px(28)
            this.height = this.width
            leftMargin = px(92)
            topMargin = px(24)
        }

        val titleSize = when (page) {
            Page.PREMIUM -> 26f
            Page.SUCCESS, Page.FAILURE -> 30f
            else -> 36f
        }
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, titleSize * scale)
        val descriptionSize = when (page) {
            Page.PREMIUM -> 17.5f
            Page.FAILURE -> 20f
            Page.SUCCESS -> 23f
            else -> 22f
        }
        description.setTextSize(TypedValue.COMPLEX_UNIT_PX, descriptionSize * scale)
        premiumReminder.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f * scale)
        premiumLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f * scale)
        listOf(havePremium, create).forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f * scale) }
        listOf(signIn, back, continueButton).forEach {
            it.setTextSize(TypedValue.COMPLEX_UNIT_PX, (if (showingResult) 26f else 30f) * scale)
        }
        status.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f * scale)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private class PremiumMark(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glow = RadialGradient(
            0f, 0f, 52f, intArrayOf(0xd000abff.toInt(), 0x420078f0, 0x000078f0),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP,
        )
        private val rising = Path().apply {
            moveTo(34f, 48f)
            lineTo(55f, 25f)
            lineTo(59f, 29f)
            lineTo(40f, 48f)
            close()
            moveTo(61f, 21f)
            lineTo(78f, 3f)
            lineTo(84f, 3f)
            lineTo(65f, 25f)
            close()
        }
        private val falling = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            moveTo(32f, 3f)
            lineTo(50f, 3f)
            lineTo(86f, 48f)
            lineTo(68f, 48f)
            close()
            moveTo(41f, 7.5f)
            lineTo(48f, 7.5f)
            lineTo(77f, 43.5f)
            lineTo(70f, 43.5f)
            close()
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            val frame = canvas.save()
            canvas.scale(width / 120f, height / 80f)
            val glowFrame = canvas.save()
            canvas.translate(60f, 71f)
            canvas.scale(1f, 0.17f)
            paint.shader = glow
            canvas.drawCircle(0f, 0f, 52f, paint)
            canvas.restoreToCount(glowFrame)
            paint.shader = null
            paint.color = Color.WHITE
            canvas.drawPath(rising, paint)
            canvas.drawPath(falling, paint)
            canvas.restoreToCount(frame)
        }
    }

    private class LoginMark(context: Context) : View(context) {
        var successful = true
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val check = Path().apply {
            moveTo(29f, 47f)
            lineTo(39f, 57f)
            lineTo(62f, 34f)
        }
        private val cross = Path().apply {
            moveTo(32f, 32f)
            lineTo(58f, 58f)
            moveTo(58f, 32f)
            lineTo(32f, 58f)
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            val saved = canvas.save()
            canvas.scale(width / 90f, height / 90f)
            paint.color = if (successful) 0x244bff89 else 0x24ff6f75
            paint.strokeWidth = 9f
            canvas.drawCircle(45f, 45f, 39f, paint)
            paint.color = if (successful) 0xff76ffad.toInt() else 0xffff797f.toInt()
            paint.strokeWidth = 2.4f
            canvas.drawCircle(45f, 45f, 39f, paint)
            paint.strokeWidth = 4f
            canvas.drawPath(if (successful) check else cross, paint)
            canvas.restoreToCount(saved)
        }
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
