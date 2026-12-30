package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import java.io.File
import java.security.MessageDigest

/**
 * Bot avatars copied from Grok Bot's bot list. Accessibility exposes no image, only each avatar's
 * position, so ProbeService hides its window for a moment, takes a screenshot and cuts the avatars
 * out (see ProbeService.captureAvatars). Kept per bot name in the app's files and captured again
 * after [MAX_AGE_MS], in case the bot's picture changed.
 */
internal class BotAvatars(context: Context) {
    private val dir = File(context.filesDir, "bot_avatars").apply { mkdirs() }
    private val memory = HashMap<String, Bitmap?>()

    fun get(name: String): Bitmap? = memory.getOrPut(key(name)) {
        file(name).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    }

    fun needsCapture(name: String): Boolean {
        val saved = file(name)
        return !saved.exists() || System.currentTimeMillis() - saved.lastModified() > MAX_AGE_MS
    }

    /** Cuts [bounds] out of [screen]; keeps it only if it looks like Grok Bot's list (light corners). */
    fun save(name: String, screen: Bitmap, bounds: Rect): Boolean {
        val area = Rect(bounds)
        if (!area.intersect(0, 0, screen.width, screen.height) || area.width() < 16 || area.height() < 16) return false
        val avatar = Bitmap.createBitmap(screen, area.left, area.top, area.width(), area.height())
        if (!hasLightCorners(avatar)) return false
        file(name).outputStream().use { avatar.compress(Bitmap.CompressFormat.PNG, 100, it) }
        memory[key(name)] = avatar
        return true
    }

    /**
     * Grok Bot draws its list on white: dark corners mean Oxtak's own black window was captured.
     * The bottom-right corner is skipped: the primary bot's star badge covers it.
     */
    private fun hasLightCorners(avatar: Bitmap): Boolean {
        val last = avatar.width - 2 to avatar.height - 2
        return listOf(1 to 1, last.first to 1, 1 to last.second).all { (x, y) ->
            val pixel = avatar.getPixel(x, y)
            (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3 > 200
        }
    }

    private fun key(name: String) = name.trim().lowercase()

    private fun file(name: String): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(key(name).toByteArray())
        return File(dir, digest.joinToString("") { "%02x".format(it) } + ".png")
    }

    private companion object {
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    }
}
