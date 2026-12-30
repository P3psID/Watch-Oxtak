package com.oxtak.grokaudit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Lists the account's bots when there are several, so the user picks the one Oxtak talks to.
 * Shown after each opening from the watch face, before the usual Oxtak screen. The list scrolls
 * when the bots don't fit; a fade at the bottom edge shows that more rows follow.
 */
internal class BotPicker(
    context: Context,
    bots: List<GrokBot>,
    avatar: (String) -> Bitmap?,
    choose: (String) -> Unit,
) : FrameLayout(context) {
    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(28))
            addView(context.text("Choose a bot", 18f, dim).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
            for (bot in bots) addView(row(context, bot, avatar(bot.name)) { choose(bot.name) },
                LinearLayout.LayoutParams(-1, context.dp(84)).apply { bottomMargin = context.dp(10) })
        }
        addView(ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(context.dp(36))
            overScrollMode = OVER_SCROLL_NEVER
            addView(list, LayoutParams(-1, -2))
        }, LayoutParams(-1, -1).apply { topMargin = context.dp(14) })
    }

    private fun row(context: Context, bot: GrokBot, picture: Bitmap?, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(12), 0, context.dp(16), 0)
        background = RippleDrawable(ColorStateList.valueOf(0x28ffffff), context.shape(surface, 26), context.shape(-1, 26))
        contentDescription = if (bot.primary) "${bot.name}, primary bot" else bot.name
        setOnClickListener { onClick() }

        val icon = if (picture != null) {
            BotPicture(context, picture)
        } else {
            TextView(context).apply {
                text = bot.name.trim().take(1).uppercase()
                textSize = 26f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = context.shape(avatarColor(bot.name), 99)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        addView(icon, LinearLayout.LayoutParams(context.dp(58), context.dp(58)))

        addView(context.text(bot.name, 24f).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(14) })

        if (bot.primary) addView(context.text("★", 22f, blue).apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
    }

    /** A stable color per name, so a bot keeps its color from one opening to the next. */
    private fun avatarColor(name: String): Int {
        val palette = intArrayOf(0xff178dff.toInt(), 0xff12a37f.toInt(), 0xffe0730f.toInt(),
            0xff8a5cf6.toInt(), 0xffd6457a.toInt(), 0xff3f9fb5.toInt())
        return palette[Math.floorMod(name.lowercase().hashCode(), palette.size)]
    }
}
