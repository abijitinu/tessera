// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.sin
import kotlin.math.sqrt

/** A small painted landscape, drawn in code, used for effect previews. */
fun sampleScene(size: Int = 384): PixelBuffer {
    val out = PixelBuffer(size, size)
    val s = size.toFloat()
    for (y in 0 until size) for (x in 0 until size) {
        val u = x / s
        val v = y / s
        // Sky from deep blue to peach, with a sun.
        var r = 40 + 215 * v * 1.4f
        var g = 90 + 120 * v * 1.4f
        var b = 200 - 60 * v
        val sun = sqrt((u - 0.68f) * (u - 0.68f) + (v - 0.38f) * (v - 0.38f))
        if (sun < 0.12f) { r = 255f; g = 214f; b = 120f }
        val far = 0.58f + 0.05f * sin(u * 9f)
        val near = 0.7f + 0.06f * sin(u * 5f + 1.3f)
        when {
            v > near -> { r = 46f + 40 * (v - near); g = 96f + 30 * sin(u * 40f); b = 52f }
            v > far -> { r = 214f; g = 92f; b = 70f }
        }
        // A red flower on a stem in the foreground.
        val petal = sqrt((u - 0.27f) * (u - 0.27f) + (v - 0.62f) * (v - 0.62f))
        if (petal < 0.075f) { r = 235f; g = 70f + 600 * (0.075f - petal); b = 60f }
        if (kotlin.math.abs(u - 0.27f) < 0.012f && v > 0.69f) { r = 40f; g = 130f; b = 50f }
        out.argb[y * size + x] = argb(byteOf(r), byteOf(g), byteOf(b))
    }
    return out
}
