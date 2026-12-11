// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.roundToInt

/** Draws a small picture at full size in one of the [Finish] styles. */
object Finisher {
    private const val FILM_GRAIN = 34f
    private const val FILM_TINT = 18f
    /** Grain stays about this many specks across, whatever the output size. */
    private const val FILM_DETAIL = 900
    private const val PRINT_DETAIL = 700
    private const val INK_TEXTURE = 0.16f
    private const val PAPER_TEXTURE = 10f
    private val PAPER = intArrayOf(238, 234, 226)
    private val INK = intArrayOf(30, 30, 34)

    /** The output size for [finish] whose long side comes close to [long]. */
    fun outputSize(gridW: Int, gridH: Int, finish: Finish, long: Int): Pair<Int, Int> {
        if (finish == Finish.SHARP) {
            val factor = PixelEngine.enlargeFactor(gridW, gridH, long)
            return gridW * factor to gridH * factor
        }
        val scale = long.toFloat() / maxOf(gridW, gridH)
        return maxOf(1, (gridW * scale).roundToInt()) to maxOf(1, (gridH * scale).roundToInt())
    }

    /** The same [seed] always gives the same grain, so a saved picture matches its preview. */
    fun apply(grid: PixelBuffer, finish: Finish, long: Int, seed: Long): PixelBuffer {
        val (w, h) = outputSize(grid.width, grid.height, finish, long)
        return when (finish) {
            Finish.SHARP -> PixelEngine.enlarge(grid, w / grid.width)
            Finish.FILM -> film(grid, w, h, seed)
            Finish.PRINT -> print(grid, w, h, seed)
        }
    }

    /** Blurs the picture smooth, then adds grain that shifts brightness and colour a little. */
    private fun film(grid: PixelBuffer, w: Int, h: Int, seed: Long): PixelBuffer {
        val soft = blur(grid)
        val gw = grid.width
        val gh = grid.height
        val speck = maxOf(1, maxOf(w, h) / FILM_DETAIL)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val gy = ((y + 0.5f) * gh / h - 0.5f).coerceIn(0f, gh - 1f)
            val y0 = gy.toInt()
            val y1 = minOf(y0 + 1, gh - 1)
            val fy = gy - y0
            for (x in 0 until w) {
                val gx = ((x + 0.5f) * gw / w - 0.5f).coerceIn(0f, gw - 1f)
                val x0 = gx.toInt()
                val x1 = minOf(x0 + 1, gw - 1)
                val fx = gx - x0
                val n = noise(x / speck, y / speck, seed)
                val grain = (byte(n, 0) + byte(n, 1) - 255f) / 255f * FILM_GRAIN
                fun channel(c: Int, shift: Int): Int {
                    val top = soft[(y0 * gw + x0) * 3 + c] * (1 - fx) + soft[(y0 * gw + x1) * 3 + c] * fx
                    val bottom = soft[(y1 * gw + x0) * 3 + c] * (1 - fx) + soft[(y1 * gw + x1) * 3 + c] * fx
                    val tint = (byte(n, shift) / 255f - 0.5f) * FILM_TINT
                    return (top * (1 - fy) + bottom * fy + grain + tint).roundToInt().coerceIn(0, 255)
                }
                out[y * w + x] = argb(channel(0, 2), channel(1, 3), channel(2, 4))
            }
        }
        return PixelBuffer(w, h, out)
    }

    /** Each pixel becomes a block of ink as dark as the pixel, with an uneven, printed texture. */
    private fun print(grid: PixelBuffer, w: Int, h: Int, seed: Long): PixelBuffer {
        val speck = maxOf(1, maxOf(w, h) / PRINT_DETAIL)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val row = minOf(y * grid.height / h, grid.height - 1) * grid.width
            for (x in 0 until w) {
                val c = grid.argb[row + minOf(x * grid.width / w, grid.width - 1)]
                val coverage = 1f - (0.299f * red(c) + 0.587f * green(c) + 0.114f * blue(c)) / 255f
                val n = noise(x / speck, y / speck, seed)
                val unevenness = (byte(n, 0) + byte(n, 1) - 255f) / 255f * INK_TEXTURE
                val ink = (coverage + unevenness * (0.25f + coverage)).coerceIn(0f, 1f)
                val fibre = (byte(n, 2) / 255f - 0.5f) * PAPER_TEXTURE
                fun channel(i: Int) = (PAPER[i] * (1 - ink) + INK[i] * ink + fibre).roundToInt().coerceIn(0, 255)
                out[y * w + x] = argb(channel(0), channel(1), channel(2))
            }
        }
        return PixelBuffer(w, h, out)
    }

    /** A 3×3 average, as floats: three per pixel. */
    private fun blur(grid: PixelBuffer): FloatArray {
        val w = grid.width
        val h = grid.height
        val out = FloatArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0f
            var g = 0f
            var b = 0f
            for (dy in -1..1) for (dx in -1..1) {
                val c = grid.argb[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)]
                r += red(c)
                g += green(c)
                b += blue(c)
            }
            out[(y * w + x) * 3] = r / 9
            out[(y * w + x) * 3 + 1] = g / 9
            out[(y * w + x) * 3 + 2] = b / 9
        }
        return out
    }

    /** Eight random bytes for one speck, always the same for the same place and seed. */
    private fun noise(x: Int, y: Int, seed: Long): Long {
        var z = seed + (x.toLong() shl 32 or (y.toLong() and 0xFFFFFFFFL)) * -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    private fun byte(n: Long, i: Int) = ((n ushr (i * 8)) and 0xFF).toInt()
}
