// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Turns a photo or camera frame into pixel art: shrink, adjust, then match to a palette. */
class PixelEngine {
    private var scene: ScenePalette? = null
    private var sceneId: String? = null

    @Synchronized
    fun render(source: PixelBuffer, settings: Settings, mirror: Boolean = false): PixelBuffer {
        val small = shrink(source, settings.shape, settings.size, mirror)
        val palette = Palettes.byId(settings.paletteId)
        val shades = palette is Palette.Fixed && palette.byLightness
        val gray = palette is Palette.Natural && palette.gray
        // Shade palettes set their own brightness range, so light is applied after that instead.
        adjust(small.argb, if (shades || gray) 0 else settings.light)
        when (palette) {
            is Palette.Natural -> if (gray) toGray(small, settings.light)
            is Palette.Scene -> {
                val lab = toLab(small.argb)
                matchColor(small, scenePalette(palette).update(lab, small.argb.size), settings.dither)
            }
            is Palette.Fixed ->
                if (shades) matchLightness(small, palette.colors, settings.dither, settings.light)
                else matchColor(small, palette.colors, settings.dither)
        }
        return small
    }

    private fun scenePalette(palette: Palette.Scene): ScenePalette {
        val current = scene
        if (current != null && sceneId == palette.id) return current
        return ScenePalette(palette.count).also {
            scene = it
            sceneId = palette.id
        }
    }

    companion object {
        private const val CONTRAST = 1.12f
        private const val SATURATION = 1.2f
        private const val LIGHT_STEP = 18f
        private const val SHADE_LIGHT_STEP = 0.07f
        /** Narrowest brightness range that gets stretched, so flat scenes don't turn to noise. */
        private const val MIN_SPAN = 0.25f
        /** Keeps error diffusion from scattering stray colours across smooth areas. */
        private const val COLOR_BLEED = 0.8f

        private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

        /** Ordered-dither threshold for a pixel, spread evenly between -0.5 and 0.5. */
        private fun threshold(x: Int, y: Int) = (BAYER[(y and 3) * 4 + (x and 3)] + 0.5f) / 16f - 0.5f

        fun gridSize(shape: Shape, shortSide: Int): Pair<Int, Int> {
            val short = minOf(shape.w, shape.h)
            return (shortSide * shape.w.toFloat() / short).roundToInt() to
                (shortSide * shape.h.toFloat() / short).roundToInt()
        }

        /** The middle part of [source] that a picture of [shape] uses. */
        fun crop(source: PixelBuffer, shape: Shape, shortSide: Int): Crop {
            val (gridW, gridH) = gridSize(shape, shortSide)
            val scale = minOf(source.width.toFloat() / gridW, source.height.toFloat() / gridH)
            return Crop(
                (source.width - gridW * scale) / 2, (source.height - gridH * scale) / 2,
                gridW * scale, gridH * scale,
            )
        }

        /** Crops the middle of [source] to [shape] and averages it down to one colour per pixel. */
        fun shrink(source: PixelBuffer, shape: Shape, shortSide: Int, mirror: Boolean): PixelBuffer {
            val (gridW, gridH) = gridSize(shape, shortSide)
            val crop = crop(source, shape, shortSide)
            val scale = crop.width / gridW
            val xs = IntArray(gridW + 1) { (crop.left + it * scale).toInt().coerceIn(0, source.width) }
            val ys = IntArray(gridH + 1) { (crop.top + it * scale).toInt().coerceIn(0, source.height) }
            val out = IntArray(gridW * gridH)
            for (gy in 0 until gridH) {
                val y0 = minOf(ys[gy], source.height - 1)
                val y1 = maxOf(ys[gy + 1], y0 + 1)
                for (gx in 0 until gridW) {
                    val x0 = minOf(xs[gx], source.width - 1)
                    val x1 = maxOf(xs[gx + 1], x0 + 1)
                    var r = 0
                    var g = 0
                    var b = 0
                    for (y in y0 until y1) {
                        val row = y * source.width
                        for (x in x0 until x1) {
                            val c = source.argb[row + x]
                            r += red(c)
                            g += green(c)
                            b += blue(c)
                        }
                    }
                    val n = (y1 - y0) * (x1 - x0)
                    out[gy * gridW + if (mirror) gridW - 1 - gx else gx] = argb(r / n, g / n, b / n)
                }
            }
            return PixelBuffer(gridW, gridH, out)
        }

        /** Averaging dulls colours, so put some contrast and saturation back, plus the user's light. */
        private fun adjust(pixels: IntArray, light: Int) {
            val lift = light * LIGHT_STEP
            for (i in pixels.indices) {
                val c = pixels[i]
                val luma = 0.299f * red(c) + 0.587f * green(c) + 0.114f * blue(c)
                fun channel(v: Int) = clamp(
                    (luma + (v - luma) * SATURATION - 128f) * CONTRAST + 128f + lift,
                )
                pixels[i] = argb(channel(red(c)), channel(green(c)), channel(blue(c)))
            }
        }

        private fun clamp(v: Float) = v.roundToInt().coerceIn(0, 255)

        private fun toLab(pixels: IntArray): FloatArray {
            val lab = FloatArray(pixels.size * 3)
            for (i in pixels.indices) {
                OkLab.fromRgb(red(pixels[i]), green(pixels[i]), blue(pixels[i]), lab, i * 3)
            }
            return lab
        }

        private fun toGray(image: PixelBuffer, light: Int) {
            val lightness = stretchedLightness(image.argb, light)
            for (i in image.argb.indices) {
                // Rounding can tint a gray by one step, so copy one channel to all three.
                val v = green(OkLab.toArgb(lightness[i], 0f, 0f))
                image.argb[i] = argb(v, v, v)
            }
        }

        /**
         * Each pixel's lightness from 0 to 1, stretched so the picture's own darkest and lightest
         * parts reach the ends, then moved by the user's light setting.
         */
        private fun stretchedLightness(pixels: IntArray, light: Int): FloatArray {
            val lightness = FloatArray(pixels.size)
            val pixelLab = FloatArray(3)
            for (i in pixels.indices) {
                OkLab.fromRgb(red(pixels[i]), green(pixels[i]), blue(pixels[i]), pixelLab)
                lightness[i] = pixelLab[0]
            }
            val sorted = lightness.sortedArray()
            val low = sorted[sorted.size / 50]
            val high = sorted[sorted.size - 1 - sorted.size / 50]
            val span = maxOf(high - low, MIN_SPAN)
            val start = ((low + high - span) / 2).coerceIn(0f, 1f - span)
            val lift = light * SHADE_LIGHT_STEP
            for (i in lightness.indices) lightness[i] = ((lightness[i] - start) / span + lift).coerceIn(0f, 1f)
            return lightness
        }

        private fun matchColor(image: PixelBuffer, palette: IntArray, dither: Dither) {
            val pixels = image.argb
            val w = image.width
            val paletteLab = toLab(palette)
            val lab = FloatArray(3)
            fun nearest(r: Int, g: Int, b: Int): Int {
                OkLab.fromRgb(r, g, b, lab)
                var best = 0
                var bestDistance = Float.MAX_VALUE
                for (c in palette.indices) {
                    val dl = lab[0] - paletteLab[c * 3]
                    val da = lab[1] - paletteLab[c * 3 + 1]
                    val db = lab[2] - paletteLab[c * 3 + 2]
                    val d = dl * dl + da * da + db * db
                    if (d < bestDistance) {
                        bestDistance = d
                        best = c
                    }
                }
                return palette[best]
            }

            if (dither != Dither.DIFFUSE) {
                val spread = if (dither == Dither.GRID) colorSpread(palette) else 0f
                for (i in pixels.indices) {
                    val c = pixels[i]
                    val t = threshold(i % w, i / w) * spread
                    pixels[i] = nearest(clamp(red(c) + t), clamp(green(c) + t), clamp(blue(c) + t))
                }
                return
            }

            val error = Diffusion(w, channels = 3)
            for (y in 0 until image.height) {
                for (x in 0 until w) {
                    val i = y * w + x
                    val c = pixels[i]
                    val r = clamp(red(c) + error.at(x, 0))
                    val g = clamp(green(c) + error.at(x, 1))
                    val b = clamp(blue(c) + error.at(x, 2))
                    val match = nearest(r, g, b)
                    pixels[i] = match
                    error.spread(x, 0, (r - red(match)) * COLOR_BLEED)
                    error.spread(x, 1, (g - green(match)) * COLOR_BLEED)
                    error.spread(x, 2, (b - blue(match)) * COLOR_BLEED)
                }
                error.nextRow()
            }
        }

        private fun matchLightness(image: PixelBuffer, palette: IntArray, dither: Dither, light: Int) {
            val w = image.width
            val pixels = image.argb
            val lab = toLab(palette)
            val order = palette.indices.sortedBy { lab[it * 3] }
            val levels = FloatArray(palette.size) { lab[order[it] * 3] }
            val colors = IntArray(palette.size) { palette[order[it]] }
            val darkest = levels.first()
            val range = levels.last() - darkest
            fun nearest(v: Float): Int {
                var best = 0
                for (c in levels.indices) if (abs(levels[c] - v) < abs(levels[best] - v)) best = c
                return best
            }
            // Shades are rarely evenly spaced, so compare against the gap this value sits in.
            fun ordered(v: Float, x: Int, y: Int): Int {
                var low = 0
                while (low < levels.size - 2 && levels[low + 1] <= v) low++
                val part = (v - levels[low]) / (levels[low + 1] - levels[low])
                return if (part > threshold(x, y) + 0.5f) low + 1 else low
            }

            // Stretch the picture's own brightness range over every shade, so none go unused.
            val stretched = stretchedLightness(pixels, light)
            val error = if (dither == Dither.DIFFUSE) Diffusion(w, channels = 1) else null
            for (y in 0 until image.height) {
                for (x in 0 until w) {
                    val i = y * w + x
                    var v = darkest + stretched[i] * range
                    if (error != null) v = (v + error.at(x, 0)).coerceIn(darkest, levels.last())
                    val match = if (dither == Dither.GRID) ordered(v, x, y) else nearest(v)
                    error?.spread(x, 0, v - levels[match])
                    pixels[i] = colors[match]
                }
                error?.nextRow()
            }
        }

        /** How hard to dither: about the typical gap between neighbouring palette colours. */
        private fun colorSpread(palette: IntArray): Float {
            var total = 0f
            for (i in palette.indices) {
                var nearest = Float.MAX_VALUE
                for (j in palette.indices) {
                    if (i == j) continue
                    val dr = (red(palette[i]) - red(palette[j])).toFloat()
                    val dg = (green(palette[i]) - green(palette[j])).toFloat()
                    val db = (blue(palette[i]) - blue(palette[j])).toFloat()
                    nearest = minOf(nearest, sqrt((dr * dr + dg * dg + db * db) / 3))
                }
                total += nearest
            }
            return (total / palette.size).coerceIn(10f, 72f)
        }

        /** Enlarges by a whole number so every pixel stays a perfect square. */
        fun enlarge(image: PixelBuffer, factor: Int): PixelBuffer {
            require(factor >= 1)
            if (factor == 1) return image
            val w = image.width * factor
            val out = IntArray(w * image.height * factor)
            for (y in 0 until image.height) {
                val first = y * factor * w
                for (x in 0 until image.width) {
                    val at = first + x * factor
                    out.fill(image.argb[y * image.width + x], at, at + factor)
                }
                for (copy in 1 until factor) out.copyInto(out, first + copy * w, first, first + w)
            }
            return PixelBuffer(w, image.height * factor, out)
        }

        /** The enlargement that brings the long side close to [target] without passing it. */
        fun enlargeFactor(width: Int, height: Int, target: Int = 1920): Int =
            maxOf(1, target / maxOf(width, height))
    }
}

/** Floyd-Steinberg error rows: what each pixel got wrong is handed on to its neighbours. */
private class Diffusion(width: Int, private val channels: Int) {
    // One spare column at each end saves bounds checks.
    private var current = FloatArray((width + 2) * channels)
    private var next = FloatArray((width + 2) * channels)

    fun at(x: Int, channel: Int) = current[(x + 1) * channels + channel]

    fun spread(x: Int, channel: Int, error: Float) {
        val i = (x + 1) * channels + channel
        current[i + channels] += error * 7 / 16
        next[i - channels] += error * 3 / 16
        next[i] += error * 5 / 16
        next[i + channels] += error * 1 / 16
    }

    fun nextRow() {
        val done = current
        current = next
        next = done
        next.fill(0f)
    }
}
