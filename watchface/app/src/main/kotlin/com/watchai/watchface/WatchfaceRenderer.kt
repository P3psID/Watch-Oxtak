package com.watchai.watchface

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.util.Calendar

/**
 * Dessine la watchface : chiffres à 7 segments, lettres en matrice de points,
 * logo et icônes de batterie et de Wi-Fi.
 *
 * On dessine dans un repère fixe de 368 x 448 (l'écran de la montre précédente), puis on le met à
 * l'échelle de l'écran réel en gardant les proportions. Si l'écran a un autre format, des bandes
 * noires apparaissent : on ajustera quand on connaîtra la taille de la nouvelle montre.
 */
class WatchfaceRenderer(context: Context) {

    // mutate() : chaque dessinateur a son propre logo. Le carrousel dessine ses photos sur un autre fil, et
    // Android partage sinon l'état interne du logo vectoriel entre toutes ses copies.
    private val logo = requireNotNull(context.getDrawable(R.drawable.watchface_logo)).mutate().apply {
        setBounds(280, 24, 336, 80)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private var palette = FacePalette.ORIGINAL

    fun draw(canvas: Canvas, width: Int, height: Int, state: WatchfaceState) {
        palette = state.palette
        canvas.drawColor(palette.background)

        val scale = minOf(width / DESIGN_W, height / DESIGN_H)
        canvas.save()
        canvas.translate((width - DESIGN_W * scale) / 2f, (height - DESIGN_H * scale) / 2f)
        canvas.scale(scale, scale)
        drawFace(canvas, state)
        canvas.restore()
    }

    // ---------------------------------------------------------------------------------------
    // Disposition générale (coordonnées du repère 368 x 448)
    // ---------------------------------------------------------------------------------------

    private fun drawFace(canvas: Canvas, state: WatchfaceState) {
        val calendar = Calendar.getInstance(state.zone).apply { timeInMillis = state.timeMillis }
        val hour24 = calendar.get(Calendar.HOUR_OF_DAY)
        val hour12 = if (hour24 % 12 == 0) 12 else hour24 % 12
        val minute = calendar.get(Calendar.MINUTE)
        val dayName = DAYS[calendar.get(Calendar.DAY_OF_WEEK) - 1] // 1 = dimanche
        val monthName = MONTHS[calendar.get(Calendar.MONTH)]
        val dayOfMonth = calendar.get(Calendar.DAY_OF_MONTH)

        // Ligne du haut : jour de la semaine à gauche, logo à droite.
        drawDotText(canvas, dayName, x = 24f, baseline = 86f, pixel = 8.6f)
        logo.draw(canvas)

        // L'heure, en grand, avec la petite lettre A ou P (AM / PM) sur le côté de son coin haut-gauche.
        drawTime(canvas, hour12, minute, marker = if (hour24 < 12) "A" else "P", baseline = 250f)

        // Traits de séparation : un horizontal, puis un vertical qui coupe le bas en deux.
        resetPaint()
        canvas.drawRect(24f, 286f, 344f, 289f, paint)
        canvas.drawRect(197f, 289f, 200f, 424f, paint)

        // Bas gauche : la date. Bas droite : la batterie au-dessus du Wi-Fi.
        drawDate(canvas, dayOfMonth, monthName, left = 24f, right = 197f, baseline = 380f)
        drawBattery(canvas, x = 239f, y = 308f, w = 66f, h = 28f, percent = state.batteryPercent, charging = state.charging)
        drawSignalBars(canvas, centerX = 272f, bottom = 402f, level = state.wifiLevel)
    }

    // ---------------------------------------------------------------------------------------
    // L'heure : H:MM ou HH:MM en chiffres à 7 segments
    // ---------------------------------------------------------------------------------------

    private fun drawTime(canvas: Canvas, hour12: Int, minute: Int, marker: String, baseline: Float) {
        val digitW = 62f
        val digitH = 116f
        val thickness = 10.5f
        val gap = 7f
        val colonW = 24f

        // Pas de zéro devant (9:05, pas 09:05) : une heure à un chiffre n'occupe qu'une case.
        val twoDigitHour = hour12 >= 10
        val cells = (if (twoDigitHour) 2 else 1) + 2 // chiffres de l'heure + deux chiffres des minutes
        val total = cells * digitW + colonW + cells * gap

        // Le « 1 » n'a de l'encre que dans la moitié droite de sa case : on centre l'encre visible,
        // pas les cases, sinon une heure qui commence par 1 paraît décalée à droite.
        val firstDigit = if (twoDigitHour) hour12 / 10 else hour12
        val leadingBlank = if (firstDigit == 1) digitW - thickness else 0f
        // Le penchement décale en plus le haut des chiffres vers la droite.
        val visibleW = total - leadingBlank + SLANT * digitH
        val inkLeft = (DESIGN_W - visibleW) / 2f
        var x = inkLeft - leadingBlank

        slanted(canvas, baseline) {
            if (twoDigitHour) {
                drawDigit(canvas, hour12 / 10, x, digitW, digitH, thickness)
                x += digitW + gap
            }
            drawDigit(canvas, hour12 % 10, x, digitW, digitH, thickness)
            x += digitW + gap

            drawColon(canvas, x, colonW, digitH, thickness)
            x += colonW + gap

            drawDigit(canvas, minute / 10, x, digitW, digitH, thickness)
            x += digitW + gap
            drawDigit(canvas, minute % 10, x, digitW, digitH, thickness)
        }

        // A ou P sur le côté du coin haut-gauche de l'heure, à la hauteur du haut des chiffres.
        val markerPixel = 4.4f
        val markerW = 5 * markerPixel
        // À mi-hauteur du marqueur, le bord gauche des chiffres est décalé par le penchement.
        val edgeAtMarker = inkLeft + SLANT * (digitH - 3.5f * markerPixel)
        drawDotText(
            canvas, marker,
            x = edgeAtMarker - markerW - 12f,
            baseline = baseline - digitH + 7 * markerPixel,
            pixel = markerPixel,
        )
    }

    /**
     * Un chiffre à 7 segments. Le coin bas-gauche de la case est en (x, 0) et on monte en y négatif,
     * parce que [slanted] a posé l'origine sur la ligne de base.
     */
    private fun drawDigit(canvas: Canvas, digit: Int, x: Float, w: Float, h: Float, t: Float) {
        val mask = SEGMENT_MASKS[digit]
        for (segment in 0 until 7) {
            val lit = ((mask shr segment) and 1) == 1
            if (!lit && GHOST_ALPHA <= 0f) continue

            resetPaint()
            if (!lit) paint.alpha = (GHOST_ALPHA * 255).toInt()
            buildSegment(segment, x, w, h, t)
            canvas.drawPath(path, paint)
        }
    }

    /**
     * Construit la forme d'un segment : un hexagone allongé aux deux bouts pointus.
     * Segments : 0 haut, 1 haut-droite, 2 bas-droite, 3 bas, 4 bas-gauche, 5 haut-gauche, 6 milieu.
     */
    private fun buildSegment(segment: Int, x: Float, w: Float, h: Float, t: Float) {
        val half = t / 2f
        val g = SEGMENT_GAP
        val left = x + half
        val right = x + w - half
        val top = -h + half
        val middle = -h / 2f
        val bottom = -half

        path.reset()
        when (segment) {
            0 -> horizontal(left + g, right - g, top, half)       // haut
            3 -> horizontal(left + g, right - g, bottom, half)    // bas
            6 -> horizontal(left + g, right - g, middle, half)    // milieu
            1 -> vertical(right, top + g, middle - g, half)       // haut-droite
            5 -> vertical(left, top + g, middle - g, half)        // haut-gauche
            2 -> vertical(right, middle + g, bottom - g, half)    // bas-droite
            4 -> vertical(left, middle + g, bottom - g, half)     // bas-gauche
        }
        path.close()
    }

    private fun horizontal(x1: Float, x2: Float, y: Float, half: Float) {
        path.moveTo(x1, y)
        path.lineTo(x1 + half, y - half)
        path.lineTo(x2 - half, y - half)
        path.lineTo(x2, y)
        path.lineTo(x2 - half, y + half)
        path.lineTo(x1 + half, y + half)
    }

    private fun vertical(x: Float, y1: Float, y2: Float, half: Float) {
        path.moveTo(x, y1)
        path.lineTo(x + half, y1 + half)
        path.lineTo(x + half, y2 - half)
        path.lineTo(x, y2)
        path.lineTo(x - half, y2 - half)
        path.lineTo(x - half, y1 + half)
    }

    /** Les deux points de séparation entre les heures et les minutes. */
    private fun drawColon(canvas: Canvas, x: Float, w: Float, h: Float, t: Float) {
        resetPaint()
        val cx = x + w / 2f
        val size = t * 1.05f
        for (fraction in floatArrayOf(0.3f, 0.7f)) {
            val cy = -h * (1f - fraction)
            rect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
            canvas.drawRect(rect, paint)
        }
    }

    // ---------------------------------------------------------------------------------------
    // La date : « 13 » en chiffres à segments, « NOV » en matrice de points
    // ---------------------------------------------------------------------------------------

    private fun drawDate(canvas: Canvas, dayOfMonth: Int, monthName: String, left: Float, right: Float, baseline: Float) {
        val digitW = 22f
        val digitH = 42f
        val thickness = 5f
        val gap = 5f
        val pixel = 4.8f
        val space = 20f

        val digits = if (dayOfMonth >= 10) listOf(dayOfMonth / 10, dayOfMonth % 10) else listOf(dayOfMonth)
        val numberW = digits.size * digitW + (digits.size - 1) * gap
        val monthW = monthName.length * 6 * pixel - pixel
        // Format américain : le mois en lettres d'abord, puis le jour. Le « 1 » n'a de l'encre que dans
        // la moitié droite de sa case : on retire ce vide pour que l'espace paraisse régulier.
        val leadingBlank = if (digits[0] == 1) digitW - thickness else 0f
        // On centre l'ensemble dans la case du bas à gauche, en comptant le décalage dû à l'inclinaison.
        val visibleW = monthW + space + numberW - leadingBlank + SLANT * digitH
        var x = left + ((right - left) - visibleW) / 2f

        drawDotText(canvas, monthName, x, baseline, pixel)
        x += monthW + space - leadingBlank

        slanted(canvas, baseline) {
            for (digit in digits) {
                drawDigit(canvas, digit, x, digitW, digitH, thickness)
                x += digitW + gap
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Lettres en matrice de points (5 colonnes x 7 lignes)
    // ---------------------------------------------------------------------------------------

    private fun drawDotText(canvas: Canvas, text: String, x: Float, baseline: Float, pixel: Float) {
        val dot = pixel * 0.82f
        val radius = dot * 0.18f
        var cursor = x

        slanted(canvas, baseline) {
            resetPaint()
            for (char in text) {
                val rows = GLYPHS[char]
                if (rows != null) {
                    for (row in 0 until 7) {
                        for (col in 0 until 5) {
                            if (rows[row][col] != '1') continue
                            val px = cursor + col * pixel
                            val py = -7 * pixel + row * pixel
                            rect.set(px, py, px + dot, py + dot)
                            canvas.drawRoundRect(rect, radius, radius, paint)
                        }
                    }
                }
                cursor += 6 * pixel // 5 colonnes + 1 colonne d'espace
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Icônes
    // ---------------------------------------------------------------------------------------

    private fun drawBattery(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, percent: Int, charging: Boolean) {
        val stroke = 3.5f
        val tip = 7f

        // Contour du boîtier.
        resetPaint()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        rect.set(x + stroke / 2f, y + stroke / 2f, x + w - tip - stroke / 2f, y + h - stroke / 2f)
        canvas.drawRoundRect(rect, 4f, 4f, paint)

        // Borne (le petit plot à droite).
        resetPaint()
        rect.set(x + w - tip, y + h * 0.3f, x + w, y + h * 0.7f)
        canvas.drawRoundRect(rect, 2f, 2f, paint)

        // Niveau de charge : un rectangle plein, de largeur proportionnelle au pourcentage.
        val innerLeft = x + stroke + 3f
        val innerRight = x + w - tip - stroke - 3f
        val innerTop = y + stroke + 3f
        val innerBottom = y + h - stroke - 3f
        if (percent > 0) {
            rect.set(innerLeft, innerTop, innerLeft + (innerRight - innerLeft) * percent / 100f, innerBottom)
            canvas.drawRect(rect, paint)
        }

        // En charge : un éclair, blanc cerclé de noir pour rester lisible sur le remplissage.
        if (charging) {
            val cx = (innerLeft + innerRight) / 2f
            val cy = (innerTop + innerBottom) / 2f
            path.reset()
            path.moveTo(cx + 3.5f, cy - 10f)
            path.lineTo(cx - 6f, cy + 1.5f)
            path.lineTo(cx - 0.5f, cy + 1.5f)
            path.lineTo(cx - 3.5f, cy + 10f)
            path.lineTo(cx + 6f, cy - 2f)
            path.lineTo(cx + 0.5f, cy - 2f)
            path.close()

            paint.color = palette.background
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3.5f
            canvas.drawPath(path, paint)
            paint.color = palette.foreground
            paint.style = Paint.Style.FILL
            canvas.drawPath(path, paint)
        }
    }

    /**
     * Force du signal en 4 barres de hauteur croissante. Les barres éteintes restent à peine visibles :
     * sans Wi-Fi, les quatre sont éteintes.
     */
    private fun drawSignalBars(canvas: Canvas, centerX: Float, bottom: Float, level: Int) {
        val barW = 12f
        val gap = 6f
        val heights = floatArrayOf(14f, 26f, 38f, 50f)
        val total = heights.size * barW + (heights.size - 1) * gap
        var x = centerX - total / 2f

        for (i in heights.indices) {
            resetPaint()
            paint.alpha = if (i < level) 255 else 50
            rect.set(x, bottom - heights[i], x + barW, bottom)
            canvas.drawRoundRect(rect, 2f, 2f, paint)
            x += barW + gap
        }
    }

    // ---------------------------------------------------------------------------------------
    // Outils
    // ---------------------------------------------------------------------------------------

    /**
     * Pose l'origine sur la ligne de base du texte et incline tout vers la droite (effet italique de
     * la photo). Dans le bloc, y négatif = au-dessus de la ligne de base.
     */
    private inline fun slanted(canvas: Canvas, baseline: Float, block: () -> Unit) {
        canvas.save()
        canvas.translate(0f, baseline)
        canvas.skew(-SLANT, 0f)
        block()
        canvas.restore()
    }

    /** Remet le pinceau en « blanc plein », pour ne pas hériter du style de la forme précédente. */
    private fun resetPaint() {
        paint.style = Paint.Style.FILL
        paint.strokeWidth = 0f
        paint.color = palette.foreground
    }

    private companion object {
        const val DESIGN_W = 368f
        const val DESIGN_H = 448f

        /** Inclinaison des chiffres : 0 = droit, 0.12 ≈ 7 degrés vers la droite. */
        const val SLANT = 0.12f

        /** Petit espace entre deux segments voisins. */
        const val SEGMENT_GAP = 1.4f

        /** Visibilité des segments éteints (0 = invisibles, comme sur la photo ; 0.08 = effet LCD). */
        const val GHOST_ALPHA = 0f

        val DAYS = arrayOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")
        val MONTHS = arrayOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

        // Chaque chiffre est un nombre dont les bits disent quels segments sont allumés :
        // bit 0 haut, 1 haut-droite, 2 bas-droite, 3 bas, 4 bas-gauche, 5 haut-gauche, 6 milieu.
        val SEGMENT_MASKS = intArrayOf(
            0b0111111, // 0
            0b0000110, // 1
            0b1011011, // 2
            0b1001111, // 3
            0b1100110, // 4
            0b1101101, // 5
            0b1111101, // 6
            0b0000111, // 7
            0b1111111, // 8
            0b1101111, // 9
        )

        // Lettres en 5 x 7 points : « 1 » = point allumé. Seules les lettres des jours et des mois.
        val GLYPHS: Map<Char, Array<String>> = mapOf(
            'A' to arrayOf("01110", "10001", "10001", "11111", "10001", "10001", "10001"),
            'B' to arrayOf("11110", "10001", "10001", "11110", "10001", "10001", "11110"),
            'C' to arrayOf("01110", "10001", "10000", "10000", "10000", "10001", "01110"),
            'D' to arrayOf("11110", "10001", "10001", "10001", "10001", "10001", "11110"),
            'E' to arrayOf("11111", "10000", "10000", "11110", "10000", "10000", "11111"),
            'F' to arrayOf("11111", "10000", "10000", "11110", "10000", "10000", "10000"),
            'G' to arrayOf("01110", "10001", "10000", "10111", "10001", "10001", "01111"),
            'H' to arrayOf("10001", "10001", "10001", "11111", "10001", "10001", "10001"),
            'I' to arrayOf("01110", "00100", "00100", "00100", "00100", "00100", "01110"),
            'J' to arrayOf("00111", "00010", "00010", "00010", "00010", "10010", "01100"),
            'L' to arrayOf("10000", "10000", "10000", "10000", "10000", "10000", "11111"),
            'M' to arrayOf("10001", "11011", "10101", "10101", "10001", "10001", "10001"),
            'N' to arrayOf("10001", "11001", "10101", "10011", "10001", "10001", "10001"),
            'O' to arrayOf("01110", "10001", "10001", "10001", "10001", "10001", "01110"),
            'P' to arrayOf("11110", "10001", "10001", "11110", "10000", "10000", "10000"),
            'R' to arrayOf("11110", "10001", "10001", "11110", "10100", "10010", "10001"),
            'S' to arrayOf("01111", "10000", "10000", "01110", "00001", "00001", "11110"),
            'T' to arrayOf("11111", "00100", "00100", "00100", "00100", "00100", "00100"),
            'U' to arrayOf("10001", "10001", "10001", "10001", "10001", "10001", "01110"),
            'V' to arrayOf("10001", "10001", "10001", "10001", "10001", "01010", "00100"),
            'W' to arrayOf("10001", "10001", "10001", "10101", "10101", "11011", "10001"),
            'Y' to arrayOf("10001", "10001", "01010", "00100", "00100", "00100", "00100"),
        )
    }
}
