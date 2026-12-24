package com.watchai.watchface

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import kotlin.math.roundToInt

/** Menu volontairement limité aux applications utilisées sur la montre. */
internal class WatchAppsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appPackages = listOf(
            "ai.x.grok.bot",
            packageName,
            "com.oxtak.grokaudit",
            "com.android.settings",
            "org.cromite.cromite",
            "com.android.vending",
        )
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        appPackages.mapNotNull(::appButton).chunked(COLUMNS).forEach { buttons ->
            val row = LinearLayout(this).apply { weightSum = COLUMNS.toFloat() }
            buttons.forEach { button ->
                row.addView(button, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            menu.addView(row, MATCH_PARENT, WRAP_CONTENT)
        }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(16, 19, 24))
            isFillViewport = true
            addView(menu, MATCH_PARENT, WRAP_CONTENT)
        })
    }

    private fun appButton(appPackage: String): Button? {
        if (appPackage == packageName) {
            val icon = getDrawable(R.drawable.watchface_logo) ?: return null
            return tile(getString(R.string.app_name), icon, ::finish)
        }

        val launch = packageManager.getLaunchIntentForPackage(appPackage) ?: return null
        val activity = launch.resolveActivityInfo(packageManager, 0) ?: return null
        val label = activity.loadLabel(packageManager)
        return tile(label, activity.loadIcon(packageManager)) {
            try {
                startActivity(launch)
                finish()
            } catch (_: ActivityNotFoundException) {
                showUnavailable(label)
            } catch (_: SecurityException) {
                showUnavailable(label)
            }
        }
    }

    private fun tile(label: CharSequence, icon: Drawable, open: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            maxLines = 2
            minWidth = 0
            minimumWidth = 0
            minimumHeight = dp(90)
            setPadding(dp(4), dp(10), dp(4), dp(10))
            compoundDrawablePadding = dp(6)
            val appIcon = icon.mutate().apply { setBounds(0, 0, dp(36), dp(36)) }
            setCompoundDrawables(null, appIcon, null, null)
            background = RippleDrawable(
                ColorStateList.valueOf(0x38FFFFFF),
                GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(Color.rgb(37, 42, 49))
                },
                null,
            )
            setOnClickListener { open() }
        }

    private fun showUnavailable(label: CharSequence) {
        Toast.makeText(this, getString(R.string.watch_app_unavailable, label), Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val COLUMNS = 3
    }
}
