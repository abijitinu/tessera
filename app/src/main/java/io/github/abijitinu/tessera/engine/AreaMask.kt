// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.ceil
import kotlin.math.floor

/**
 * The part of a picture painted for the effect. Positions are fractions of the picture's width and
 * height, and the mask is stored finer than any pixel grid, so it fits every size and effect.
 */
class AreaMask private constructor(val width: Int, val height: Int, private val bits: BooleanArray) {

    fun isEmpty() = bits.none { it }

    /** A copy with a circle painted or, when [on] is false, rubbed out. */
    fun brush(cx: Float, cy: Float, radius: Float, on: Boolean): AreaMask {
        val copy = bits.copyOf()
        val r = radius * width
        val px = cx * width
        val py = cy * height
        for (y in maxOf(0, floor(py - r).toInt())..minOf(height - 1, ceil(py + r).toInt())) {
            for (x in maxOf(0, floor(px - r).toInt())..minOf(width - 1, ceil(px + r).toInt())) {
                val dx = x + 0.5f - px
                val dy = y + 0.5f - py
                if (dx * dx + dy * dy <= r * r) copy[y * width + x] = on
            }
        }
        return AreaMask(width, height, copy)
    }

    /** A copy with circles painted all along the line from ([x0], [y0]) to ([x1], [y1]). */
    fun stroke(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, on: Boolean): AreaMask {
        val dx = (x1 - x0) * width
        val dy = (y1 - y0) * height
        val steps = maxOf(1, ceil(kotlin.math.sqrt(dx * dx + dy * dy) / maxOf(1f, radius * width * 0.5f)).toInt())
        var mask = this
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            mask = mask.brushInPlace(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, radius, on, first = i == 0)
        }
        return mask
    }

    private fun brushInPlace(cx: Float, cy: Float, radius: Float, on: Boolean, first: Boolean): AreaMask {
        if (first) return brush(cx, cy, radius, on)
        val r = radius * width
        val px = cx * width
        val py = cy * height
        for (y in maxOf(0, floor(py - r).toInt())..minOf(height - 1, ceil(py + r).toInt())) {
            for (x in maxOf(0, floor(px - r).toInt())..minOf(width - 1, ceil(px + r).toInt())) {
                val ddx = x + 0.5f - px
                val ddy = y + 0.5f - py
                if (ddx * ddx + ddy * ddy <= r * r) bits[y * width + x] = on
            }
        }
        return this
    }

    fun coversPoint(fx: Float, fy: Float): Boolean {
        val x = (fx * width).toInt().coerceIn(0, width - 1)
        val y = (fy * height).toInt().coerceIn(0, height - 1)
        return bits[y * width + x]
    }

    /** Whether block ([bx], [by]) of a [gridW]×[gridH] grid is painted, judged at its centre. */
    fun coversBlock(bx: Int, by: Int, gridW: Int, gridH: Int) =
        coversPoint((bx + 0.5f) / gridW, (by + 0.5f) / gridH)

    companion object {
        fun empty(shape: Shape): AreaMask {
            val (w, h) = sizeFor(shape, 320)
            return AreaMask(w, h, BooleanArray(w * h))
        }
    }
}
