// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

/** Conversions to OKLab, a colour space where distance matches what the eye sees. */
internal object OkLab {
    private val toLinear = FloatArray(256) { i ->
        val c = i / 255.0
        (if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)).toFloat()
    }

    /** Writes L, a, b for an 8-bit sRGB colour into [out] starting at [at]. */
    fun fromRgb(r: Int, g: Int, b: Int, out: FloatArray, at: Int = 0) {
        val lr = toLinear[r]
        val lg = toLinear[g]
        val lb = toLinear[b]
        val l = cbrt(0.41222147f * lr + 0.53633254f * lg + 0.051445995f * lb)
        val m = cbrt(0.2119035f * lr + 0.6806995f * lg + 0.10739696f * lb)
        val s = cbrt(0.08830246f * lr + 0.28171884f * lg + 0.6299787f * lb)
        out[at] = 0.21045426f * l + 0.7936178f * m - 0.004072047f * s
        out[at + 1] = 1.9779985f * l - 2.4285922f * m + 0.4505937f * s
        out[at + 2] = 0.025904037f * l + 0.78277177f * m - 0.80867577f * s
    }

    fun toArgb(lightness: Float, a: Float, b: Float): Int {
        val l = cube(lightness + 0.39633778f * a + 0.21580376f * b)
        val m = cube(lightness - 0.105561346f * a - 0.06385417f * b)
        val s = cube(lightness - 0.08948418f * a - 1.2914855f * b)
        return argb(
            toByte(4.0767417f * l - 3.3077116f * m + 0.23096994f * s),
            toByte(-1.268438f * l + 2.6097574f * m - 0.34131938f * s),
            toByte(-0.0041960863f * l - 0.7034186f * m + 1.7076147f * s),
        )
    }

    private fun cube(v: Float) = v * v * v

    private fun toByte(linear: Float): Int {
        val c = linear.coerceIn(0f, 1f).toDouble()
        val s = if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1 / 2.4) - 0.055
        return (s * 255).roundToInt().coerceIn(0, 255)
    }
}

internal fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
internal fun red(c: Int) = (c shr 16) and 0xFF
internal fun green(c: Int) = (c shr 8) and 0xFF
internal fun blue(c: Int) = c and 0xFF
