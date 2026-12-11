// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import io.github.abijitinu.tessera.engine.PixelBuffer
import io.github.abijitinu.tessera.engine.TextLine
import io.github.abijitinu.tessera.engine.TextPainter

/** Draws ASCII art with the device's monospace font. One per thread. */
class AndroidTextPainter : TextPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }

    override fun paint(target: PixelBuffer, lines: List<TextLine>, cellWidth: Float, fontSize: Float, ink: Int) {
        val w = target.width
        val h = target.height
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(target.argb, 0, w, 0, 0, w, h)
        val canvas = Canvas(bitmap)
        paint.textSize = fontSize
        paint.textScaleX = 1f
        // Squeeze or stretch the font so its letters sit exactly one cell apart.
        paint.textScaleX = cellWidth / paint.measureText("M")
        val metrics = paint.fontMetrics
        val centre = -(metrics.ascent + metrics.descent) / 2
        for (line in lines) {
            val colors = line.colors
            if (colors == null) {
                paint.color = ink
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText(line.text, 0f, line.y + centre, paint)
            } else {
                paint.textAlign = Paint.Align.CENTER
                for (i in line.text.indices) {
                    if (line.text[i] == ' ') continue
                    paint.color = colors[i]
                    canvas.drawText(line.text, i, i + 1, (i + 0.5f) * cellWidth, line.y + centre, paint)
                }
            }
        }
        bitmap.getPixels(target.argb, 0, w, 0, 0, w, h)
        bitmap.recycle()
    }
}
