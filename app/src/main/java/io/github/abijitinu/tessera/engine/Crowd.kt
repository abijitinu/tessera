// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Builds one crowded picture from a burst of frames taken from the same spot: the empty scene
 * comes from the colour each pixel has most often, then everyone who moved is laid back over it,
 * from every frame at once.
 *
 * Frames are lined up with the first one before use, so a hand-held phone works. Only side-to-side
 * and up-and-down shake is corrected, which is most of it; a steady phone still gives the cleanest
 * result. Add frames from one thread at a time.
 */
class CrowdBuilder(val width: Int, val height: Int) {
    private class Layer(val full: IntArray, val half: IntArray)

    private val layers = ArrayList<Layer>()
    private val qw = maxOf(1, width / 4)
    private val qh = maxOf(1, height / 4)
    private val hw = maxOf(1, width / 2)
    private val hh = maxOf(1, height / 2)
    private var referenceQuarter: FloatArray? = null
    private var referenceFull: FloatArray? = null
    private var marginX = 0
    private var marginY = 0

    /** How far each kept frame was moved to line up, in pixels. */
    internal val shifts = ArrayList<Pair<Int, Int>>()

    val count: Int get() = layers.size
    val full: Boolean get() = layers.size >= MAX_FRAMES

    /**
     * Adds a [width]×[height] frame. Returns false if it was skipped because the burst is full or
     * the phone moved too far to line it up.
     */
    fun add(frame: PixelBuffer): Boolean {
        require(frame.width == width && frame.height == height) { "Frame is ${frame.width}x${frame.height}" }
        if (full) return false
        val quarter = quarterLuma(frame)
        val (dx, dy) = if (referenceQuarter == null) {
            referenceQuarter = quarter
            referenceFull = FloatArray(width * height) { luma(frame.argb[it]) * 255 }
            0 to 0
        } else {
            align(quarter, frame) ?: return false
        }
        marginX = maxOf(marginX, abs(dx))
        marginY = maxOf(marginY, abs(dy))
        shifts += dx to dy
        val moved = shifted(frame.argb, dx, dy)
        layers += Layer(moved, halve(moved))
        return true
    }

    /** A quick half-size look at the picture so far, for the viewfinder. */
    fun preview(ghosts: Boolean): PixelBuffer =
        finished(layers.map { it.half }, hw, hh, (marginX + 1) / 2, (marginY + 1) / 2, ghosts)

    /** The full-size picture. */
    fun finish(ghosts: Boolean): PixelBuffer = finished(layers.map { it.full }, width, height, marginX, marginY, ghosts)

    private fun finished(frames: List<IntArray>, w: Int, h: Int, mx: Int, my: Int, ghosts: Boolean): PixelBuffer {
        check(frames.isNotEmpty()) { "No frames yet" }
        val picture = PixelBuffer(w, h, compose(frames, w, h, ghosts))
        // Edges that some frames didn't reach after lining up are cut off, then the rest is enlarged back.
        if (mx == 0 && my == 0) return picture
        val crop = Crop(mx.toFloat(), my.toFloat(), (w - 2 * mx).coerceAtLeast(1).toFloat(), (h - 2 * my).coerceAtLeast(1).toFloat())
        return resample(picture, crop, w, h)
    }

    /** Brightness at quarter size, 0 to 255, used to line frames up quickly. */
    private fun quarterLuma(frame: PixelBuffer): FloatArray {
        val out = FloatArray(qw * qh)
        for (y in 0 until qh) for (x in 0 until qw) {
            var sum = 0f
            for (yy in y * 4 until minOf(height, y * 4 + 4)) for (xx in x * 4 until minOf(width, x * 4 + 4)) {
                sum += luma(frame.argb[yy * width + xx])
            }
            out[y * qw + x] = sum * 255 / 16
        }
        return out
    }

    /**
     * The shift (dx, dy) that best lines [frame] up with the first frame: frame(x + dx, y + dy)
     * matches first(x, y). Searched roughly at quarter size, then exactly at full size. Differences
     * are capped so that people walking about don't pull the answer their way.
     */
    private fun align(quarter: FloatArray, frame: PixelBuffer): Pair<Int, Int>? {
        val ref = referenceQuarter ?: return 0 to 0
        val range = ceil(qw * MAX_SHIFT).toInt()
        var best = Float.MAX_VALUE
        var bx = 0
        var by = 0
        for (sy in -range..range) for (sx in -range..range) {
            var sum = 0f
            var n = 0
            for (y in maxOf(0, -sy) until minOf(qh, qh - sy) step 2) for (x in maxOf(0, -sx) until minOf(qw, qw - sx) step 2) {
                sum += minOf(abs(ref[y * qw + x] - quarter[(y + sy) * qw + x + sx]), CAP)
                n++
            }
            if (n > 0 && sum / n < best) {
                best = sum / n
                bx = sx
                by = sy
            }
        }
        val refFull = referenceFull ?: return 0 to 0
        best = Float.MAX_VALUE
        var fx = bx * 4
        var fy = by * 4
        val cx = fx
        val cy = fy
        for (dy in cy - 3..cy + 3) for (dx in cx - 3..cx + 3) {
            var sum = 0f
            var n = 0
            for (y in maxOf(0, -dy) until minOf(height, height - dy) step 4) for (x in maxOf(0, -dx) until minOf(width, width - dx) step 4) {
                sum += minOf(abs(refFull[y * width + x] - luma(frame.argb[(y + dy) * width + x + dx]) * 255), CAP)
                n++
            }
            if (n > 0 && sum / n < best) {
                best = sum / n
                fx = dx
                fy = dy
            }
        }
        if (abs(fx) > width * MAX_SHIFT || abs(fy) > height * MAX_SHIFT) return null
        return fx to fy
    }

    /** The frame moved by (dx, dy). Pixels it doesn't cover are left see-through. */
    private fun shifted(argb: IntArray, dx: Int, dy: Int): IntArray {
        if (dx == 0 && dy == 0) return argb.copyOf(width * height)
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val sy = y + dy
            if (sy !in 0 until height) continue
            for (x in 0 until width) {
                val sx = x + dx
                if (sx in 0 until width) out[y * width + x] = argb[sy * width + sx]
            }
        }
        return out
    }

    private fun halve(full: IntArray): IntArray {
        val out = IntArray(hw * hh)
        for (y in 0 until hh) for (x in 0 until hw) {
            var r = 0
            var g = 0
            var b = 0
            var ok = true
            for (yy in y * 2..y * 2 + 1) for (xx in x * 2..x * 2 + 1) {
                val c = full[minOf(yy, height - 1) * width + minOf(xx, width - 1)]
                if (c ushr 24 == 0) ok = false
                r += red(c); g += green(c); b += blue(c)
            }
            if (ok) out[y * hw + x] = argb(r / 4, g / 4, b / 4)
        }
        return out
    }

    companion object {
        const val MAX_FRAMES = 16
        /** The longest side a crowd is built at, to keep a whole burst in memory. */
        const val MAX_SIDE = 800
        /** The most a frame may move, as a share of the picture, before it is skipped. */
        const val MAX_SHIFT = 0.08f
        private const val CAP = 40f
        private const val MIN_CHANGE = 45
        private const val GHOST_STRENGTH = 0.5f
        /** A ghost is at full strength where it differs from the scene by this much. */
        private const val GHOST_FULL = 120f
        /** The fewest touching blocks that can be someone. */
        private const val MIN_BLOCKS = 6

        /** The empty scene, then each frame's moving parts laid over it. See-through pixels are gaps. */
        internal fun compose(frames: List<IntArray>, w: Int, h: Int, ghosts: Boolean): IntArray {
            val background = background(frames, w, h)
            if (frames.size < 2) return background
            coverage.clear()
            val out = background.copyOf()
            if (ghosts) {
                // Every moment laid over the scene at half strength, where it truly differs from it.
                for (frame in frames) {
                    val motion = movingParts(frame, background, w, h)
                    coverage += motion.alpha.sum() / motion.alpha.size
                    for (i in out.indices) {
                        val c = frame[i]
                        if (motion.alpha[i] <= 0f || c ushr 24 == 0) continue
                        val a = motion.alpha[i] * GHOST_STRENGTH * (difference(c, background[i]) / GHOST_FULL).coerceAtMost(1f)
                        out[i] = mix(out[i], c, a)
                    }
                }
                return out
            }
            // Solid: each pixel shows the moment where someone stands out most clearly there, so the
            // soft margin round one person never paints the scene back over another.
            val bestScore = FloatArray(w * h)
            val bestAlpha = FloatArray(w * h)
            val bestColour = IntArray(w * h)
            for (frame in frames) {
                val motion = movingParts(frame, background, w, h)
                coverage += motion.alpha.sum() / motion.alpha.size
                for (i in out.indices) {
                    val score = motion.alpha[i] * motion.weight[i]
                    if (score <= bestScore[i] || frame[i] ushr 24 == 0) continue
                    bestScore[i] = score
                    bestAlpha[i] = motion.alpha[i]
                    bestColour[i] = frame[i]
                }
            }
            for (i in out.indices) if (bestAlpha[i] > 0f) out[i] = mix(out[i], bestColour[i], bestAlpha[i])
            return out
        }

        private fun difference(a: Int, b: Int) =
            (abs(red(a) - red(b)) + abs(green(a) - green(b)) + abs(blue(a) - blue(b))).toFloat()

        private fun mix(under: Int, over: Int, a: Float) = argb(
            byteOf(red(under) + (red(over) - red(under)) * a),
            byteOf(green(under) + (green(over) - green(under)) * a),
            byteOf(blue(under) + (blue(over) - blue(under)) * a),
        )

        /**
         * Where a frame has something that moved: [alpha] is how much of each pixel to take, with soft
         * edges; [weight] is how clearly it differs from the scene around there, to pick between
         * moments that overlap.
         */
        private class Motion(val alpha: FloatArray, val weight: FloatArray)

        /** How much of each frame the last [compose] took as moving, for checking. */
        internal val coverage = ArrayList<Float>()

        /** For each pixel, the frame whose brightness is the middle one, so nobody passing by stays. */
        private fun background(frames: List<IntArray>, w: Int, h: Int): IntArray {
            val out = IntArray(w * h)
            val colours = IntArray(frames.size)
            val lumas = FloatArray(frames.size)
            for (i in out.indices) {
                var n = 0
                for (f in frames) {
                    val c = f[i]
                    if (c ushr 24 == 0) continue
                    // Insertion sort by brightness: bursts are small.
                    val l = luma(c)
                    var j = n++
                    while (j > 0 && lumas[j - 1] > l) {
                        lumas[j] = lumas[j - 1]
                        colours[j] = colours[j - 1]
                        j--
                    }
                    lumas[j] = l
                    colours[j] = c
                }
                out[i] = if (n == 0) argb(0, 0, 0) else colours[n / 2]
            }
            return out
        }

        /**
         * How much of each pixel of [frame] is something that moved, from 0 to 1.
         *
         * Changes are judged in small blocks. Blocks that clearly changed start a shape, which then
         * spreads into neighbouring blocks that changed only a little (clothes often match the
         * background in places). Gaps and small holes are closed, specks too small to be someone are
         * dropped, and the edge is softened, so people come out whole.
         */
        private fun movingParts(frame: IntArray, background: IntArray, w: Int, h: Int): Motion {
            val diff = IntArray(w * h) { i ->
                val c = frame[i]
                val b = background[i]
                if (c ushr 24 == 0) -1 else abs(red(c) - red(b)) + abs(green(c) - green(b)) + abs(blue(c) - blue(b))
            }
            // Sensor noise and small light changes set how big a change has to be to count.
            val histogram = IntArray(766)
            var counted = 0
            for (i in diff.indices step 7) if (diff[i] >= 0) { histogram[diff[i]]++; counted++ }
            var noise = 0
            var seen = 0
            while (noise < 765 && seen + histogram[noise] < counted / 2) seen += histogram[noise++]
            val threshold = maxOf(MIN_CHANGE, noise * 3)

            val block = maxOf(2, w / 120)
            val bw = (w + block - 1) / block
            val bh = (h + block - 1) / block
            val strong = BooleanArray(bw * bh)
            val weak = BooleanArray(bw * bh)
            val share = FloatArray(bw * bh)
            for (by in 0 until bh) for (bx in 0 until bw) {
                var changed = 0
                var total = 0
                for (y in by * block until minOf(h, by * block + block)) for (x in bx * block until minOf(w, bx * block + block)) {
                    val d = diff[y * w + x]
                    if (d < 0) continue
                    total++
                    if (d > threshold) changed++
                }
                if (total == 0) continue
                share[by * bw + bx] = changed.toFloat() / total
                strong[by * bw + bx] = changed * 10 >= total * 4
                weak[by * bw + bx] = changed * 10 >= total
            }
            // Strong blocks start shapes, which grow through weak ones.
            var mask = grow(strong, weak, bw, bh)
            mask = close(mask, bw, bh)
            mask = fillHoles(mask, bw, bh, maxOf(4, bw * bh / 400))
            mask = keepLarge(mask, bw, bh, maxOf(MIN_BLOCKS, bw * bh / 2000))
            // One block of margin, then a soft edge.
            val grown = FloatArray(bw * bh) { i ->
                val x = i % bw
                val y = i / bw
                var any = false
                for (yy in y - 1..y + 1) for (xx in x - 1..x + 1) {
                    if (xx in 0 until bw && yy in 0 until bh && mask[yy * bw + xx]) any = true
                }
                if (any) 1f else 0f
            }
            // How clearly each block stands out, judged over its neighbours too, so a person's plain
            // patches still beat the bare margin of someone passing later.
            val clarity = FloatArray(bw * bh) { i ->
                val x = i % bw
                val y = i / bw
                var sum = 0f
                var n = 0
                for (yy in y - 1..y + 1) for (xx in x - 1..x + 1) {
                    if (xx in 0 until bw && yy in 0 until bh) { sum += share[yy * bw + xx]; n++ }
                }
                0.02f + 0.5f * share[i] + 0.5f * sum / n
            }
            val alpha = FloatArray(w * h)
            val weight = FloatArray(w * h)
            for (y in 0 until h) {
                val fy = ((y + 0.5f) / block - 0.5f).coerceIn(0f, bh - 1f)
                val y0 = fy.toInt()
                val y1 = minOf(y0 + 1, bh - 1)
                val ty = fy - y0
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) / block - 0.5f).coerceIn(0f, bw - 1f)
                    val x0 = fx.toInt()
                    val x1 = minOf(x0 + 1, bw - 1)
                    val tx = fx - x0
                    val top = grown[y0 * bw + x0] * (1 - tx) + grown[y0 * bw + x1] * tx
                    val bottom = grown[y1 * bw + x0] * (1 - tx) + grown[y1 * bw + x1] * tx
                    alpha[y * w + x] = top * (1 - ty) + bottom * ty
                    val clearTop = clarity[y0 * bw + x0] * (1 - tx) + clarity[y0 * bw + x1] * tx
                    val clearBottom = clarity[y1 * bw + x0] * (1 - tx) + clarity[y1 * bw + x1] * tx
                    weight[y * w + x] = clearTop * (1 - ty) + clearBottom * ty
                }
            }
            return Motion(alpha, weight)
        }

        /** Every [weak] block joined, through touching weak blocks, to a [strong] one. */
        private fun grow(strong: BooleanArray, weak: BooleanArray, bw: Int, bh: Int): BooleanArray {
            val out = BooleanArray(strong.size)
            val queue = IntArray(strong.size)
            var size = 0
            for (i in strong.indices) if (strong[i]) { out[i] = true; queue[size++] = i }
            var next = 0
            while (next < size) {
                val at = queue[next++]
                val x = at % bw
                val y = at / bw
                for (yy in y - 1..y + 1) for (xx in x - 1..x + 1) {
                    if (xx !in 0 until bw || yy !in 0 until bh) continue
                    val k = yy * bw + xx
                    if (weak[k] && !out[k]) { out[k] = true; queue[size++] = k }
                }
            }
            return out
        }

        /** Swells [on] by a block and shrinks it back, which closes narrow gaps. */
        private fun close(on: BooleanArray, bw: Int, bh: Int): BooleanArray {
            fun pass(src: BooleanArray, want: Boolean) = BooleanArray(src.size) { i ->
                val x = i % bw
                val y = i / bw
                var hit = false
                for (yy in y - 1..y + 1) for (xx in x - 1..x + 1) {
                    if (xx in 0 until bw && yy in 0 until bh && src[yy * bw + xx] == want) hit = true
                }
                if (want) hit else !hit
            }
            val swollen = pass(on, true)
            return pass(swollen, false)
        }

        /** Switches on enclosed holes in [on] smaller than [max] blocks. */
        private fun fillHoles(on: BooleanArray, bw: Int, bh: Int, max: Int): BooleanArray {
            val out = on.copyOf()
            val seen = BooleanArray(on.size)
            val group = IntArray(on.size)
            for (start in on.indices) {
                if (on[start] || seen[start]) continue
                var size = 0
                var next = 0
                var edge = false
                group[size++] = start
                seen[start] = true
                while (next < size) {
                    val at = group[next++]
                    val x = at % bw
                    val y = at / bw
                    if (x == 0 || y == 0 || x == bw - 1 || y == bh - 1) edge = true
                    for ((xx, yy) in arrayOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)) {
                        if (xx !in 0 until bw || yy !in 0 until bh) continue
                        val k = yy * bw + xx
                        if (!on[k] && !seen[k]) { seen[k] = true; group[size++] = k }
                    }
                }
                if (!edge && size <= max) for (i in 0 until size) out[group[i]] = true
            }
            return out
        }

        /** [on] with every group of touching blocks smaller than [min] blocks switched off. */
        private fun keepLarge(on: BooleanArray, bw: Int, bh: Int, min: Int): BooleanArray {
            val kept = BooleanArray(on.size)
            val seen = BooleanArray(on.size)
            val group = IntArray(on.size)
            for (start in on.indices) {
                if (!on[start] || seen[start]) continue
                var size = 0
                var next = 0
                group[size++] = start
                seen[start] = true
                while (next < size) {
                    val at = group[next++]
                    val x = at % bw
                    val y = at / bw
                    for (yy in y - 1..y + 1) for (xx in x - 1..x + 1) {
                        if (xx !in 0 until bw || yy !in 0 until bh) continue
                        val k = yy * bw + xx
                        if (on[k] && !seen[k]) {
                            seen[k] = true
                            group[size++] = k
                        }
                    }
                }
                if (size >= min) for (i in 0 until size) kept[group[i]] = true
            }
            return kept
        }

        /** [crowd] laid faintly over the [live] camera picture, to line up the next moment by hand. */
        fun onionSkin(live: PixelBuffer, crowd: PixelBuffer, strength: Float = 0.5f): PixelBuffer {
            val fitted = resample(crowd, Crop(0f, 0f, crowd.width.toFloat(), crowd.height.toFloat()), live.width, live.height)
            return PixelBuffer(live.width, live.height, IntArray(live.width * live.height) { mix(live.argb[it], fitted.argb[it], strength) })
        }

        /** The size a crowd is built at for [shape], from a camera frame of [frameW]×[frameH]. */
        fun sizeFor(shape: Shape, frameW: Int, frameH: Int): Pair<Int, Int> {
            val crop = cropTo(frameW, frameH, shape)
            val scale = minOf(1f, MAX_SIDE / maxOf(crop.width, crop.height))
            return (crop.width * scale).roundToInt().coerceAtLeast(8) to (crop.height * scale).roundToInt().coerceAtLeast(8)
        }

        /** [frame] cut to [shape] at the crowd's size. */
        fun prepare(frame: PixelBuffer, shape: Shape, w: Int, h: Int): PixelBuffer =
            resample(frame, cropTo(frame.width, frame.height, shape), w, h)
    }
}
