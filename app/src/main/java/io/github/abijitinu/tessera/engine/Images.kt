// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Brightness from 0 to 1. */
internal fun luma(c: Int) = (0.299f * red(c) + 0.587f * green(c) + 0.114f * blue(c)) / 255f

internal fun byteOf(v: Float) = v.roundToInt().coerceIn(0, 255)

internal fun rgb(hex: Int) = hex or (0xFF shl 24)

/** Tessera's random numbers (mulberry32), so the same seed arranges things the same way. */
internal class Rng(seed: Int) {
    private var a = seed

    fun next(): Double {
        a += 0x6D2B79F5
        var t = a
        t = (t xor (t ushr 15)) * (t or 1)
        t = t xor (t + (t xor (t ushr 7)) * (t or 61))
        return ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0
    }
}

/** The numbers 0 until [n] in a random order. */
internal fun shuffled(n: Int, seed: Int): IntArray {
    val r = Rng(seed)
    val a = IntArray(n) { it }
    for (i in n - 1 downTo 1) {
        val j = floor(r.next() * (i + 1)).toInt()
        val t = a[i]
        a[i] = a[j]
        a[j] = t
    }
    return a
}

/** The largest middle part of a [width]×[height] image that has the proportions of [shape]. */
internal fun cropTo(width: Int, height: Int, shape: Shape): Crop {
    val scale = minOf(width.toFloat() / shape.w, height.toFloat() / shape.h)
    val w = shape.w * scale
    val h = shape.h * scale
    return Crop((width - w) / 2, (height - h) / 2, w, h)
}

/** Picture size for [shape] with the long side [long] pixels. */
fun sizeFor(shape: Shape, long: Int): Pair<Int, Int> =
    if (shape.w >= shape.h) long to maxOf(1, (long.toFloat() * shape.h / shape.w).roundToInt())
    else maxOf(1, (long.toFloat() * shape.w / shape.h).roundToInt()) to long

/** Takes the [crop] part of [src] at [w]×[h]: averaged when shrinking a lot, smooth otherwise. */
internal fun resample(src: PixelBuffer, crop: Crop, w: Int, h: Int): PixelBuffer {
    val sx = crop.width / w
    val sy = crop.height / h
    val out = IntArray(w * h)
    if (sx >= 1.5f && sy >= 1.5f) {
        for (y in 0 until h) {
            val y0 = (crop.top + y * sy).toInt().coerceIn(0, src.height - 1)
            val y1 = (crop.top + (y + 1) * sy).toInt().coerceIn(y0 + 1, src.height)
            for (x in 0 until w) {
                val x0 = (crop.left + x * sx).toInt().coerceIn(0, src.width - 1)
                val x1 = (crop.left + (x + 1) * sx).toInt().coerceIn(x0 + 1, src.width)
                var r = 0
                var g = 0
                var b = 0
                for (yy in y0 until y1) for (xx in x0 until x1) {
                    val c = src.argb[yy * src.width + xx]
                    r += red(c)
                    g += green(c)
                    b += blue(c)
                }
                val n = (y1 - y0) * (x1 - x0)
                out[y * w + x] = argb(r / n, g / n, b / n)
            }
        }
    } else {
        for (y in 0 until h) for (x in 0 until w) {
            out[y * w + x] = bilinear(src, crop.left + (x + 0.5f) * sx - 0.5f, crop.top + (y + 0.5f) * sy - 0.5f)
        }
    }
    return PixelBuffer(w, h, out)
}

internal fun bilinear(src: PixelBuffer, fx: Float, fy: Float): Int {
    val x = fx.coerceIn(0f, src.width - 1f)
    val y = fy.coerceIn(0f, src.height - 1f)
    val x0 = x.toInt()
    val y0 = y.toInt()
    val x1 = minOf(x0 + 1, src.width - 1)
    val y1 = minOf(y0 + 1, src.height - 1)
    val ax = x - x0
    val ay = y - y0
    val c00 = src.argb[y0 * src.width + x0]
    val c10 = src.argb[y0 * src.width + x1]
    val c01 = src.argb[y1 * src.width + x0]
    val c11 = src.argb[y1 * src.width + x1]
    fun mix(s: Int): Int {
        val top = ((c00 shr s) and 0xFF) * (1 - ax) + ((c10 shr s) and 0xFF) * ax
        val bottom = ((c01 shr s) and 0xFF) * (1 - ax) + ((c11 shr s) and 0xFF) * ax
        return byteOf(top * (1 - ay) + bottom * ay)
    }
    return argb(mix(16), mix(8), mix(0))
}

/** Black and white with Tessera's contrast control: 1 leaves contrast as it is. */
internal fun mono(src: PixelBuffer, contrast: Float): PixelBuffer {
    val out = IntArray(src.width * src.height)
    for (i in out.indices) {
        val v = byteOf((luma(src.argb[i]) * 255 - 128) * contrast + 128)
        out[i] = argb(v, v, v)
    }
    return PixelBuffer(src.width, src.height, out)
}

/** Darks become [color] and lights go to white, so it disappears under a multiply. */
internal fun tint(c: Int, color: Int): Int {
    val l = luma(c)
    return argb(
        byteOf(red(color) + (255 - red(color)) * l),
        byteOf(green(color) + (255 - green(color)) * l),
        byteOf(blue(color) + (255 - blue(color)) * l),
    )
}

/** Fills a smooth-edged circle, mixing its edge with what is underneath. */
internal fun fillCircle(out: PixelBuffer, cx: Float, cy: Float, r: Float, color: Int) {
    if (r <= 0f) return
    val x0 = floor(cx - r - 1).toInt().coerceAtLeast(0)
    val x1 = (cx + r + 1).toInt().coerceAtMost(out.width - 1)
    val y0 = floor(cy - r - 1).toInt().coerceAtLeast(0)
    val y1 = (cy + r + 1).toInt().coerceAtMost(out.height - 1)
    for (y in y0..y1) for (x in x0..x1) {
        val dx = x + 0.5f - cx
        val dy = y + 0.5f - cy
        val cover = (r - sqrt(dx * dx + dy * dy) + 0.5f).coerceIn(0f, 1f)
        if (cover > 0f) blendPixel(out, x, y, color, cover)
    }
}

internal fun blendPixel(out: PixelBuffer, x: Int, y: Int, color: Int, alpha: Float) {
    val i = y * out.width + x
    if (alpha >= 1f) {
        out.argb[i] = color
        return
    }
    val c = out.argb[i]
    out.argb[i] = argb(
        byteOf(red(c) + (red(color) - red(c)) * alpha),
        byteOf(green(c) + (green(color) - green(c)) * alpha),
        byteOf(blue(c) + (blue(color) - blue(c)) * alpha),
    )
}

/** Fills a triangle so that triangles sharing an edge meet without gaps or overlap. */
internal fun fillTriangle(out: PixelBuffer, p: FloatArray, color: Int) {
    val minY = maxOf(0, floor(minOf(p[1], p[3], p[5])).toInt())
    val maxY = minOf(out.height - 1, floor(maxOf(p[1], p[3], p[5])).toInt())
    for (y in minY..maxY) {
        val sy = y + 0.5f
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        for (e in 0 until 3) {
            val ax = p[e * 2]
            val ay = p[e * 2 + 1]
            val bx = p[(e + 1) % 3 * 2]
            val by = p[(e + 1) % 3 * 2 + 1]
            if ((ay <= sy && by > sy) || (by <= sy && ay > sy)) {
                val x = ax + (sy - ay) / (by - ay) * (bx - ax)
                left = minOf(left, x)
                right = maxOf(right, x)
            }
        }
        if (left > right) continue
        val from = maxOf(0, kotlin.math.ceil(left - 0.5f).toInt())
        val to = minOf(out.width, kotlin.math.ceil(right - 0.5f).toInt())
        if (from < to) out.argb.fill(color, y * out.width + from, y * out.width + to)
    }
}

/** Draws a line [width] pixels thick. */
internal fun drawLine(out: PixelBuffer, x0: Float, y0: Float, x1: Float, y1: Float, width: Float, color: Int, alpha: Float) {
    val length = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
    val steps = maxOf(1, (length * 2).toInt())
    val half = width / 2
    for (s in 0..steps) {
        val t = s.toFloat() / steps
        val cx = x0 + (x1 - x0) * t
        val cy = y0 + (y1 - y0) * t
        for (y in floor(cy - half).toInt()..floor(cy + half - 0.001f).toInt()) {
            if (y !in 0 until out.height) continue
            for (x in floor(cx - half).toInt()..floor(cx + half - 0.001f).toInt()) {
                if (x in 0 until out.width) blendPixel(out, x, y, color, alpha)
            }
        }
    }
}
