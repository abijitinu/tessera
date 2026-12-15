// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One line of ASCII art for a [TextPainter]: [colors] is null when it is all [ink]. */
class TextLine(val y: Float, val text: String, val colors: IntArray?)

/** Draws text into a picture. Fonts live on the device, so the app supplies this. */
fun interface TextPainter {
    /** Draws [lines] with characters [cellWidth] apart, centred on each line's y, in a [fontSize] font. */
    fun paint(target: PixelBuffer, lines: List<TextLine>, cellWidth: Float, fontSize: Float, ink: Int)
}

/**
 * Tessera's effects, each working on a full-size picture. Sizes that Tessera gives in thousandths
 * of the picture's width are kept that way, so a phone picture looks like the website's.
 */
internal object TesseraEffects {

    fun apply(work: PixelBuffer, s: Settings, subject: AreaMask?, text: TextPainter, second: PixelBuffer? = null): PixelBuffer {
        val t = s.tuning
        return when (s.effect) {
            Effect.DOUBLE -> double(work, second, t.detail, t.style)
            // The camera builds a crowd from a burst; on a single photo there is nothing to add.
            Effect.CROWD -> work.copy()
            Effect.TILTSHIFT -> tiltShift(work, t.detail, t.style)
            Effect.KALEIDO -> kaleido(work, t.detail, mono = t.style == 1)
            Effect.SHUFFLE -> shuffle(work, t.detail, t.style, s.seed)
            Effect.FOLD -> fold(work, t.style)
            Effect.FLUTED -> fluted(work, t.detail, vertical = t.style == 0)
            Effect.STRETCH -> stretch(work, t.detail, t.style, s.seed, subject)
            Effect.HALFTONE -> halftone(work, t.detail, t.style)
            Effect.BITMAP -> bitmap(work, t.detail, t.style)
            Effect.ASCII -> ascii(work, t.detail, t.style, text)
            Effect.LOWPOLY -> lowPoly(work, t.detail, wireframe = t.style == 1)
            Effect.GLITCH -> glitch(work, t.detail, mono = t.style == 0, seed = s.seed)
            Effect.DUOTONE -> duotone(work, t.detail, t.style)
            else -> error("${s.effect} is not a Tessera effect")
        }
    }

    /**
     * Two exposures on one frame. [second] is the other shot; without one, the picture is laid over
     * a mirrored, enlarged copy of itself. [amount] is how much of the second shows, in percent.
     * Styles: 0 adds light like film (screen), 1 keeps the darks of both (multiply), 2 mixes evenly.
     */
    fun double(work: PixelBuffer, second: PixelBuffer?, amount: Int, style: Int): PixelBuffer {
        val w = work.width
        val h = work.height
        val other = second ?: selfExposure(work)
        val a = amount / 100f
        val out = PixelBuffer(w, h)
        for (i in 0 until w * h) {
            val p = work.argb[i]
            val q = other.argb[i]
            fun mix(shift: Int): Int {
                var x = ((p shr shift) and 0xFF) / 255f
                var y = ((q shr shift) and 0xFF) / 255f
                // Balance: below half the second shot fades in, above half the first fades out,
                // towards the colour that leaves the other untouched (black to add light, white to darken).
                val neutral = if (style == 1) 1f else 0f
                y = neutral + (y - neutral) * minOf(1f, a * 2)
                x = neutral + (x - neutral) * minOf(1f, (1 - a) * 2)
                val v = when (style) {
                    0 -> 1 - (1 - x) * (1 - y)
                    1 -> x * y
                    else -> ((p shr shift) and 0xFF) / 255f * (1 - a) + ((q shr shift) and 0xFF) / 255f * a
                }
                return byteOf(v.coerceIn(0f, 1f) * 255)
            }
            out.argb[i] = argb(mix(16), mix(8), mix(0))
        }
        return out
    }

    /** The picture mirrored and enlarged a little, as a stand-in second exposure. */
    private fun selfExposure(work: PixelBuffer): PixelBuffer {
        val w = work.width
        val h = work.height
        val scale = 1.3f
        return PixelBuffer(w, h, IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            bilinear(work, (w - 1 - x - w / 2f) / scale + w / 2f + w * 0.08f, (y - h / 2f) / scale + h / 2f - h * 0.05f)
        })
    }

    /**
     * Tilt-shift miniature: one band stays sharp and the blur grows away from it, with colours
     * lifted like a toy model. [blur] is the strongest blur in thousandths of the width.
     * Styles: 0 a level band, 1 an upright band, 2 a round spot.
     */
    fun tiltShift(work: PixelBuffer, blur: Int, style: Int): PixelBuffer {
        val w = work.width
        val h = work.height
        val radius = maxOf(1, (blur.toFloat() * w / 1000).roundToInt())
        val soft = boxBlur(work, maxOf(1, radius / 2))
        val softer = boxBlur(work, radius)
        val out = PixelBuffer(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val v = (y + 0.5f) / h
            val d = when (style) {
                0 -> abs(v - 0.58f)
                1 -> abs(u - 0.5f)
                else -> hypot(u - 0.5f, (v - 0.55f) * h / w)
            }
            // Sharp inside the band, then smoothly fully blurred over the next quarter of the picture.
            val t = ((d - 0.1f) / 0.25f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
            val i = y * w + x
            val c = when {
                t <= 0f -> work.argb[i]
                t < 0.5f -> lerp(work.argb[i], soft.argb[i], t * 2)
                else -> lerp(soft.argb[i], softer.argb[i], t * 2 - 1)
            }
            out.argb[i] = miniature(c)
        }
        return out
    }

    /** Brighter, punchier colour, as in tilt-shift photos of real places. */
    private fun miniature(c: Int): Int {
        val l = luma(c) * 255
        fun ch(v: Int) = byteOf(((l + (v - l) * 1.35f) - 128) * 1.08f + 128 + 6)
        return argb(ch(red(c)), ch(green(c)), ch(blue(c)))
    }

    private fun lerp(a: Int, b: Int, t: Float) = argb(
        byteOf(red(a) + (red(b) - red(a)) * t),
        byteOf(green(a) + (green(b) - green(a)) * t),
        byteOf(blue(a) + (blue(b) - blue(a)) * t),
    )

    /** Three box blurs in each direction, which look close to a true lens blur. Works in place to spare memory. */
    private fun boxBlur(src: PixelBuffer, radius: Int): PixelBuffer {
        val w = src.width
        val h = src.height
        val channels = arrayOf(
            IntArray(w * h) { red(src.argb[it]) },
            IntArray(w * h) { green(src.argb[it]) },
            IntArray(w * h) { blue(src.argb[it]) },
        )
        val line = IntArray(maxOf(w, h))
        for (c in channels) repeat(3) {
            blurPass(c, w, h, radius, rows = true, line)
            blurPass(c, w, h, radius, rows = false, line)
        }
        val (r, g, b) = channels
        return PixelBuffer(w, h, IntArray(w * h) { argb(r[it], g[it], b[it]) })
    }

    /** A running-sum box blur along every row or column of [c], with edges held. [line] is scratch space. */
    private fun blurPass(c: IntArray, w: Int, h: Int, r: Int, rows: Boolean, line: IntArray) {
        val lines = if (rows) h else w
        val len = if (rows) w else h
        val stride = if (rows) 1 else w
        val n = 2 * r + 1
        for (l in 0 until lines) {
            val start = if (rows) l * w else l
            for (k in 0 until len) line[k] = c[start + k * stride]
            var sum = 0
            for (k in -r..r) sum += line[k.coerceIn(0, len - 1)]
            for (k in 0 until len) {
                c[start + k * stride] = sum / n
                sum += line[minOf(k + r + 1, len - 1)] - line[maxOf(k - r, 0)]
            }
        }
    }

    /** Four mirrored copies, cut into tiles that are reversed and turned (Tessera's "Kaleido"). */
    fun kaleido(work: PixelBuffer, tiles: Int, mono: Boolean): PixelBuffer {
        val base = if (mono) mono(work, 1.5f) else work
        val w = work.width
        val h = work.height
        val half = resample(base, Crop(0f, 0f, w.toFloat(), h.toFloat()), maxOf(1, w / 2), maxOf(1, h / 2))
        val quad = PixelBuffer(w, h)
        for (y in 0 until h) {
            val flipY = y >= h / 2
            val hy = (if (flipY) h - 1 - y else y).coerceIn(0, half.height - 1)
            for (x in 0 until w) {
                val hx = (if (x >= w / 2) w - 1 - x else x).coerceIn(0, half.width - 1)
                quad.argb[y * w + x] = half.argb[hy * half.width + hx]
            }
        }
        val grid = Tiles(tiles, tiles)
        grid.reverseCols(flip = true)
        grid.reverseRows(flip = true)
        grid.rotateBlocks(1, alternate = true)
        return grid.render(quad)
    }

    /** Cuts the picture into strips and deals them out in a random order. */
    fun shuffle(work: PixelBuffer, slices: Int, style: Int, seed: Int): PixelBuffer {
        val grid = Tiles(if (style == 1) 1 else slices, if (style == 0) 1 else slices)
        if (style != 1) grid.shuffleCols(seed)
        if (style != 0) grid.shuffleRows(seed * 31 + 5)
        return grid.render(work)
    }

    /** One half mirrored onto the other: left onto right, top onto bottom, or both. */
    fun fold(work: PixelBuffer, style: Int): PixelBuffer {
        val grid = Tiles(2, 2)
        if (style != 1) grid.foldCols(flip = true)
        if (style != 0) grid.foldRows(flip = true)
        return grid.render(work)
    }

    /** Reeded glass: each flute squeezes in a wider strip, like a lens, and is shaded at its edges. */
    fun fluted(work: PixelBuffer, flutes: Int, vertical: Boolean): PixelBuffer {
        val amt = 0.6f
        val w = work.width
        val h = work.height
        val len = if (vertical) w else h
        val out = PixelBuffer(w, h)
        for (i in 0 until flutes) {
            val a = (i.toFloat() * len / flutes).roundToInt()
            val b = ((i + 1).toFloat() * len / flutes).roundToInt()
            val bw = b - a
            if (bw <= 0) continue
            val ws = bw * (1 + amt * 2.5f)
            val s0 = (a + b) / 2f - ws / 2
            for (pos in a until b) {
                val t = (pos - a + 0.5f) / bw
                val from = s0 + t * ws - 0.5f
                // Tessera's gradient: dark at the start, clear, a highlight, then dark again.
                val dark = when {
                    t < 0.55f -> 0.2f * amt * (1 - t / 0.55f)
                    t < 0.85f -> 0f
                    else -> 0.12f * amt * (t - 0.85f) / 0.15f
                }
                val light = when {
                    t < 0.55f -> 0f
                    t < 0.85f -> 0.24f * amt * (t - 0.55f) / 0.3f
                    else -> 0.24f * amt * (1 - (t - 0.85f) / 0.15f)
                }
                for (q in 0 until (if (vertical) h else w)) {
                    val c = if (vertical) bilinear(work, from, q.toFloat()) else bilinear(work, q.toFloat(), from)
                    fun shade(v: Int): Int {
                        val d = v * (1 - dark)
                        return byteOf(d + (255 - d) * light)
                    }
                    val shaded = argb(shade(red(c)), shade(green(c)), shade(blue(c)))
                    if (vertical) out.argb[q * w + pos] = shaded else out.argb[pos * w + q] = shaded
                }
            }
        }
        return out
    }

    /**
     * Pulls one-pixel slices into long streaks. With a painted [subject], streaks start inside it,
     * mostly towards its trailing edge, as Tessera does with a cut-out subject.
     */
    fun stretch(work: PixelBuffer, length: Int, direction: Int, seed: Int, subject: AreaMask?): PixelBuffer {
        val w = work.width
        val h = work.height
        val out = work.copy()
        val rnd = Rng(seed * 131 + 7)
        val horizontal = direction <= 1
        val forward = direction == 0 || direction == 2
        val along = if (horizontal) w else h
        val across = if (horizontal) h else w
        val thick = maxOf(1, (3f * w / 1000).roundToInt())
        val cells = 96
        for (n in 0 until 170) {
            val p = floor(rnd.next() * across).toInt()
            val t = 1 + floor(rnd.next() * thick).toInt()
            val len = (along * length / 100.0 * (0.25 + 0.75 * rnd.next())).roundToInt()
            val u = rnd.next()
            var start = (along * (0.15 + 0.7 * u)).roundToInt()
            if (subject != null) {
                val j = (p.toFloat() / across * cells).toInt().coerceIn(0, cells - 1)
                var first = -1
                var last = -1
                for (i in 0 until cells) {
                    val nx = (if (horizontal) i else j) + 0.5f
                    val ny = (if (horizontal) j else i) + 0.5f
                    if (subject.coversPoint(nx / cells, ny / cells)) {
                        if (first < 0) first = i
                        last = i
                    }
                }
                if (first < 0) continue
                val k = 0.35 + 0.65 * sqrt(u)
                start = (((if (forward) first + (last - first) * k else last - (last - first) * k) + 0.5) / cells * along).roundToInt()
            }
            start = start.coerceIn(0, along - 1)
            for (a in 0 until t) {
                val row = p + a
                if (row >= across) break
                val colour = if (horizontal) work[start, row] else work[row, start]
                for (d in 0 until len) {
                    val q = if (forward) start + d else start - 1 - d
                    if (q !in 0 until along) break
                    if (horizontal) out.argb[row * w + q] = colour else out.argb[q * w + row] = colour
                }
            }
        }
        return out
    }

    private class Inks(val ink: Int, val paper: Int, val fromPicture: Boolean)

    private val HALFTONE_INKS = arrayOf(
        Inks(rgb(0x141414), rgb(0xF4F1EA), false),
        Inks(0, rgb(0xF4F1EA), true),
        Inks(rgb(0x1F3FFF), rgb(0xF2EFE8), false),
    )
    private val BITMAP_INKS = arrayOf(
        Inks(rgb(0x1F3FFF), rgb(0xF2EFE8), false),
        Inks(rgb(0x141414), rgb(0xF4F1EA), false),
        Inks(rgb(0x3DFF7A), rgb(0x07110A), false),
    )

    /** How much ink a spot gets: the darker the picture, the more, or the reverse for light ink. */
    private fun mark(c: Int, inks: Inks): Float {
        val lightInk = !inks.fromPicture && luma(inks.ink) > luma(inks.paper)
        return if (lightInk) luma(c) else 1 - luma(c)
    }

    /** Dots on a grid, bigger where the picture is darker. */
    fun halftone(work: PixelBuffer, size: Int, style: Int): PixelBuffer {
        val inks = HALFTONE_INKS[style]
        val w = work.width
        val h = work.height
        val cell = maxOf(1, (size.toFloat() * w / 1000).roundToInt()) * 3
        val gw = ceil(w.toFloat() / cell).toInt()
        val gh = ceil(h.toFloat() / cell).toInt()
        val small = resample(work, Crop(0f, 0f, w.toFloat(), h.toFloat()), gw, gh)
        val out = PixelBuffer(w, h).also { it.argb.fill(inks.paper) }
        for (y in 0 until gh) for (x in 0 until gw) {
            val c = small[x, y]
            val dark = mark(c, inks)
            if (dark > 0.04f) fillCircle(out, (x + 0.5f) * cell, (y + 0.5f) * cell, sqrt(dark) * cell * 0.62f, if (inks.fromPicture) c else inks.ink)
        }
        return out
    }

    /** One-bit dots by Atkinson error diffusion, which keeps contrast strong. */
    fun bitmap(work: PixelBuffer, size: Int, style: Int): PixelBuffer {
        val inks = BITMAP_INKS[style]
        val w = work.width
        val h = work.height
        val px = maxOf(1, (size.toFloat() * w / 1000).roundToInt())
        val gw = ceil(w.toFloat() / px).toInt()
        val gh = ceil(h.toFloat() / px).toInt()
        val small = resample(work, Crop(0f, 0f, w.toFloat(), h.toFloat()), gw, gh)
        val level = FloatArray(gw * gh) { 1 - mark(small.argb[it], inks) }
        val inked = BooleanArray(gw * gh)
        val spread = arrayOf(1 to 0, 2 to 0, -1 to 1, 0 to 1, 1 to 1, 0 to 2)
        for (y in 0 until gh) for (x in 0 until gw) {
            val i = y * gw + x
            val v = level[i]
            val o = if (v < 0.5f) 0f else 1f
            inked[i] = o == 0f
            val e = (v - o) / 8
            for ((dx, dy) in spread) {
                val xx = x + dx
                val yy = y + dy
                if (xx in 0 until gw && yy < gh) level[yy * gw + xx] += e
            }
        }
        val out = PixelBuffer(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            out.argb[y * w + x] = if (inked[(y / px) * gw + x / px]) inks.ink else inks.paper
        }
        return out
    }

    private const val RAMP_DETAILED = " .'`^\",:;Il!i><~+_-?][}{1)(|\\/tfjrxnuvczXYUJCQLOZmwqpdbkhao*#MW&8%B@$"
    private const val RAMP_STANDARD = " .:-=+*#%@"

    /** Monospace characters as tones, with strokes that follow strong edges on paper. */
    fun ascii(work: PixelBuffer, columns: Int, style: Int, text: TextPainter): PixelBuffer {
        // Tessera's presets: ink on paper, terminal green, and the picture's own colours.
        val ink = when (style) { 1 -> rgb(0x3DFF7A); 2 -> 0; else -> rgb(0x141414) }
        val paper = when (style) { 1 -> rgb(0x07110A); 2 -> rgb(0x050505); else -> rgb(0xF5F3EE) }
        val contrast = when (style) { 1 -> 1.6f; 2 -> 1f; else -> 1.35f }
        val ramp = if (style == 1) RAMP_STANDARD else RAMP_DETAILED
        val edges = style == 0
        val lightInk = style != 0
        val w = work.width
        val h = work.height
        val cols = maxOf(10, columns)
        val cw = w.toFloat() / cols
        val ch = cw / 0.6f
        val rows = maxOf(1, floor(h / ch).toInt())
        val small = resample(work, Crop(0f, 0f, w.toFloat(), h.toFloat()), cols, rows)
        val level = FloatArray(cols * rows) { (luma(small.argb[it]) - 0.5f) * contrast + 0.5f }
        fun at(x: Int, y: Int) = level[y.coerceIn(0, rows - 1) * cols + x.coerceIn(0, cols - 1)]
        val lines = ArrayList<TextLine>(rows)
        val top = (h - rows * ch) / 2
        for (y in 0 until rows) {
            val line = StringBuilder(cols)
            val colors = if (style == 2) IntArray(cols) else null
            for (x in 0 until cols) {
                val l = at(x, y).coerceIn(0f, 1f)
                val markLevel = if (lightInk) l else 1 - l
                var c = ramp[minOf(ramp.length - 1, floor(markLevel * ramp.length).toInt())]
                if (edges) {
                    val gx = at(x + 1, y) - at(x - 1, y)
                    val gy = (at(x, y + 1) - at(x, y - 1)) * 0.6f
                    if (hypot(gx, gy) > 0.22f) {
                        val angle = ((Math.toDegrees(atan2(gx.toDouble(), -gy.toDouble())) + 180) % 180)
                        c = when {
                            angle < 22.5 || angle >= 157.5 -> '-'
                            angle < 67.5 -> '\\'
                            angle < 112.5 -> '|'
                            else -> '/'
                        }
                    }
                }
                line.append(c)
                colors?.set(x, small[x, y])
            }
            lines += TextLine(top + (y + 0.5f) * ch, line.toString(), colors)
        }
        val out = PixelBuffer(w, h).also { it.argb.fill(paper) }
        text.paint(out, lines, cw, ch * 0.98f, ink)
        return out
    }

    /** Triangles coloured from the picture, packed more tightly where there are edges. */
    fun lowPoly(work: PixelBuffer, points: Int, wireframe: Boolean): PixelBuffer {
        val w = work.width
        val h = work.height
        val wf = w.toDouble()
        val hf = h.toDouble()
        val gw = 160
        val gh = maxOf(2, (160.0 * h / w).roundToInt())
        val small = resample(work, Crop(0f, 0f, w.toFloat(), h.toFloat()), gw, gh)
        val l = FloatArray(gw * gh) { luma(small.argb[it]) }
        val grad = FloatArray(gw * gh)
        var gmax = 1e-6f
        for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
            val i = y * gw + x
            grad[i] = abs(l[i + 1] - l[i - 1]) + abs(l[i + gw] - l[i - gw])
            gmax = maxOf(gmax, grad[i])
        }
        val rnd = Rng(7)
        val edgeWeight = 0.75
        val pts = ArrayList<Double>(points * 2 + 200)
        // Frame points sit just outside the picture in a slight zig-zag, since exactly
        // collinear points ruin the triangulation's precision.
        val nx = maxOf(4, (wf / maxOf(wf, hf) * 14).roundToInt())
        val ny = maxOf(4, (hf / maxOf(wf, hf) * 14).roundToInt())
        for (i in 0..nx) {
            val x = i * wf / nx
            val z = 1.0 + (i % 2) * 4
            pts += listOf(x, -z, x, hf + z)
        }
        for (i in 1 until ny) {
            val y = i * hf / ny
            val z = 1.0 + (i % 2) * 4
            pts += listOf(-z, y, wf + z, y)
        }
        pts += listOf(-6.0, -6.0, wf + 6, -6.0, wf + 6, hf + 6, -6.0, hf + 6)
        var tries = 0
        while (pts.size / 2 < points && tries < points * 40) {
            tries++
            val x = rnd.next() * wf
            val y = rnd.next() * hf
            val e = grad[minOf(gh - 1, (y / hf * gh).toInt()) * gw + minOf(gw - 1, (x / wf * gw).toInt())] / gmax
            if (rnd.next() < (1 - edgeWeight) * 0.35 + edgeWeight * minOf(1.0, e * 2.2)) {
                pts += x
                pts += y
            }
        }
        val p = pts.toDoubleArray()
        val cw = 240
        val chh = maxOf(2, (240.0 * h / w).roundToInt())
        val colours = resample(work, Crop(0f, 0f, w.toFloat(), h.toFloat()), cw, chh)
        // Start from the photo, so a sliver the triangles miss at the edge still has its own colour.
        val out = work.copy()
        val tris = delaunay(p)
        for (t in tris) {
            val v = FloatArray(6) { p[t[it / 2] * 2 + it % 2].toFloat() }
            val sx = ((v[0] + v[2] + v[4]) / 3 / w * cw).toInt().coerceIn(0, cw - 1)
            val sy = ((v[1] + v[3] + v[5]) / 3 / h * chh).toInt().coerceIn(0, chh - 1)
            fillTriangle(out, v, colours[sx, sy])
        }
        if (wireframe) {
            val lw = maxOf(1f, w / 900f)
            val white = rgb(0xFFFFFF)
            for (t in tris) for (e in 0 until 3) {
                val a = t[e]
                val b = t[(e + 1) % 3]
                if (a < b) drawLine(out, p[a * 2].toFloat(), p[a * 2 + 1].toFloat(), p[b * 2].toFloat(), p[b * 2 + 1].toFloat(), lw, white, 0.7f)
            }
        }
        return out
    }

    /**
     * Tessera's "Glitch": a green-tinted second exposure multiplied over the picture, red and blue
     * pulled apart by [split] thousandths of the width, and rows slipped sideways at random.
     */
    fun glitch(work: PixelBuffer, split: Int, mono: Boolean, seed: Int): PixelBuffer {
        val base = if (mono) mono(work, 1.25f) else work.copy()
        exposure(base, work, rgb(0x1DFF8E), scale = 1.25f, dx = 0.09f, dy = -0.06f, alpha = 0.9f)
        val split2 = channelSplit(base, (split.toFloat() * work.width / 1000).roundToInt())
        return slipRows(split2, bands = 22, amount = 0.06f, seed = seed)
    }

    private class Pair2(val first: Int, val second: Int, val scale: Float, val sign: Float)

    private val DUOTONES = arrayOf(
        Pair2(rgb(0xFF8A1F), rgb(0xFF3D8B), 1.25f, 1f),
        Pair2(rgb(0xFF3344), rgb(0x2FB6FF), 1.32f, -1f),
        Pair2(rgb(0x14C8B8), rgb(0x5B3DF5), 1.25f, 1f),
    )

    /** The picture tinted one colour, with an offset, mirrored copy tinted another multiplied over it. */
    fun duotone(work: PixelBuffer, offset: Int, style: Int): PixelBuffer {
        val pair = DUOTONES[style]
        val base = PixelBuffer(work.width, work.height, IntArray(work.width * work.height) { tint(work.argb[it], pair.first) })
        exposure(base, work, pair.second, pair.scale, pair.sign * offset / 100f, 0f, alpha = 1f)
        return base
    }

    /**
     * Multiplies a second exposure of [picture] onto [base]: mirrored, as Tessera does when a photo
     * is blended with itself, grown by [scale], moved by [dx], [dy] of the size, and tinted.
     */
    private fun exposure(base: PixelBuffer, picture: PixelBuffer, color: Int, scale: Float, dx: Float, dy: Float, alpha: Float) {
        val w = base.width
        val h = base.height
        val lw = w * scale
        val lh = h * scale
        val left = (w - lw) / 2 + dx * w
        val top = (h - lh) / 2 + dy * h
        for (y in 0 until h) {
            val v = (y + 0.5f - top) / lh
            if (v < 0f || v >= 1f) continue
            for (x in 0 until w) {
                val u = (x + 0.5f - left) / lw
                if (u < 0f || u >= 1f) continue
                val layer = tint(bilinear(picture, (1 - u) * w - 0.5f, v * h - 0.5f), color)
                val c = base.argb[y * w + x]
                fun mul(a: Int, b: Int) = byteOf(a + (a * b / 255f - a) * alpha)
                base.argb[y * w + x] = argb(mul(red(c), red(layer)), mul(green(c), green(layer)), mul(blue(c), blue(layer)))
            }
        }
    }

    private fun channelSplit(src: PixelBuffer, distance: Int): PixelBuffer {
        val w = src.width
        val out = PixelBuffer(w, src.height)
        for (y in 0 until src.height) for (x in 0 until w) {
            val r = red(src[(x + distance).coerceIn(0, w - 1), y])
            val b = blue(src[(x - distance).coerceIn(0, w - 1), y])
            out.argb[y * w + x] = argb(r, green(src[x, y]), b)
        }
        return out
    }

    /** Slides horizontal bands sideways by random amounts, wrapping round, like cut paper strips. */
    private fun slipRows(src: PixelBuffer, bands: Int, amount: Float, seed: Int): PixelBuffer {
        val w = src.width
        val h = src.height
        val rnd = Rng(seed)
        val wave = DoubleArray(bands) { rnd.next() * 2 - 1 }
        val out = PixelBuffer(w, h)
        for (i in 0 until bands) {
            val a = (i.toFloat() * h / bands).roundToInt()
            val b = ((i + 1).toFloat() * h / bands).roundToInt()
            val d = Math.floorMod((wave[i] * amount * w).roundToInt(), w)
            for (y in a until b) for (x in 0 until w) out.argb[y * w + Math.floorMod(x + d, w)] = src.argb[y * w + x]
        }
        return out
    }
}
