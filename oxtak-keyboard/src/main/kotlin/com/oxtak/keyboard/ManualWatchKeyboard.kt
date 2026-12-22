package com.oxtak.keyboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.widget.Button
import android.widget.LinearLayout

/** Compact on-watch keyboard for manual entry. */
internal class ManualWatchKeyboard(
    context: Context,
    private val type: (String) -> Unit,
    private val delete: () -> Unit,
    private val options: () -> Unit,
    private val hide: () -> Unit,
    private val switch: () -> Unit,
) : LinearLayout(context) {
    private enum class Page { LETTERS, SYMBOLS, MORE }

    private var page = Page.LETTERS
    private var upper = false
    private var multiline = false

    init {
        orientation = VERTICAL
    }

    fun reset(inputType: Int) {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        page = if (inputClass in numericClasses) Page.SYMBOLS else Page.LETTERS
        multiline = inputClass == InputType.TYPE_CLASS_TEXT && inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        upper = false
        drawKeys()
    }

    private fun drawKeys() {
        removeAllViews()
        val rows = when (page) {
            Page.LETTERS -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            Page.SYMBOLS -> listOf("1234567890", "@#\$%&-+()", "*\"':;!?/_")
            Page.MORE -> listOf("~`|^\\[]{}", "<>=,.", "")
        }
        rows.forEachIndexed { index, characters ->
            addView(LinearLayout(context).apply {
                if (index == 2) {
                    addAction(
                        when (page) {
                            Page.LETTERS -> if (upper) "⬆" else "⇧"
                            Page.SYMBOLS -> "#+="
                            Page.MORE -> "123"
                        },
                        if (page == Page.LETTERS) context.getString(R.string.ime_shift) else null,
                        weight = 1.2f,
                    ) {
                        when (page) {
                            Page.LETTERS -> upper = !upper
                            Page.SYMBOLS -> page = Page.MORE
                            Page.MORE -> page = Page.SYMBOLS
                        }
                        drawKeys()
                    }
                }
                characters.forEach { character ->
                    val value = if (page == Page.LETTERS && upper) character.uppercaseChar() else character
                    addAction(value.toString()) {
                        type(value.toString())
                        if (page == Page.LETTERS && upper) {
                            upper = false
                            drawKeys()
                        }
                    }
                }
                if (index == 2) addAction("⌫", context.getString(R.string.ime_delete), 1.2f, delete)
            })
        }
        addView(LinearLayout(context).apply {
            addAction(if (page == Page.LETTERS) "123" else "ABC", weight = 1.4f) {
                page = if (page == Page.LETTERS) Page.SYMBOLS else Page.LETTERS
                upper = false
                drawKeys()
            }
            addAction("@") { type("@") }
            addAction(context.getString(R.string.ime_space), weight = 2.8f) { type(" ") }
            addAction(".") { type(".") }
            if (multiline) addAction("↵", context.getString(R.string.ime_new_line)) { type("\n") }
        })
        addView(LinearLayout(context).apply {
            addAction(context.getString(R.string.ime_input_options), weight = 2f, action = options)
            addAction(context.getString(R.string.ime_switch), weight = 2f, action = switch)
            addAction(context.getString(R.string.ime_hide), action = hide)
        })
    }

    private fun LinearLayout.addAction(
        label: String,
        description: String? = null,
        weight: Float = 1f,
        action: () -> Unit,
    ) {
        val key = Button(context).apply {
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            textSize = if (label.length > 4) 11f else 14f
            isAllCaps = false
            text = label
            contentDescription = description
            setTextColor(0xfff5f7ff.toInt())
            stateListAnimator = null
            background = RippleDrawable(
                ColorStateList.valueOf(0x45ffffff),
                GradientDrawable().apply {
                    setColor(0xff293140.toInt())
                    cornerRadius = context.dp(5).toFloat()
                },
                null,
            )
            setOnClickListener { action() }
        }
        addView(key, LayoutParams(0, context.dp(33), weight).apply {
            setMargins(context.dp(1), context.dp(1), context.dp(1), context.dp(1))
        })
    }

    private companion object {
        val numericClasses = setOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME)
    }
}

