package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * The picture of the bot Oxtak talks to: its avatar copied from Grok Bot's bot list (see
 * [BotAvatars]) on a white disc, as Grok Bot shows it; the Grok Bot mark when there is none.
 */
internal class BotPicture(context: Context, avatar: Bitmap?) : FrameLayout(context) {
    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (avatar == null) {
            addView(BotMark(context), LayoutParams(-1, -1))
        } else {
            addView(ImageView(context).apply {
                setImageBitmap(avatar)
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = context.shape(Color.WHITE, 999)
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
            }, LayoutParams(-1, -1))
        }
    }
}
