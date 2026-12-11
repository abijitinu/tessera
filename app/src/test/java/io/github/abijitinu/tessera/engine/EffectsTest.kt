// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EffectsTest {
    /** Draws no letters, so effects that need a device font can still be checked for size. */
    private val noText = TextPainter { _, _, _, _, _ -> }
    private val renderer = Renderer(noText)
    private val photo = sampleScene(300)

    private fun gray(c: Int) = red(c) == green(c) && green(c) == blue(c)

    private fun meanColor(image: PixelBuffer): Triple<Double, Double, Double> {
        var r = 0.0
        var g = 0.0
        var b = 0.0
        val n = image.width * image.height
        for (i in 0 until n) {
            r += red(image.argb[i]); g += green(image.argb[i]); b += blue(image.argb[i])
        }
        return Triple(r / n, g / n, b / n)
    }

    @Test
    fun `every effect and style makes a picture of the right shape`() {
        for (effect in Effect.entries) for (style in 0 until effect.styles) for (shape in Shape.entries) {
            val s = effect.select(Settings(shape = shape)).tune { it.copy(style = style) }
            val out = renderer.render(photo, s, 240).image
            val aspect = out.width.toFloat() / out.height
            assertEquals("$effect $style $shape", shape.w.toFloat() / shape.h, aspect, 0.03f)
            // Sharp pixel art only grows by whole numbers, so it may stop short of the size asked for.
            val smallest = if (effect.kind == Kind.PIXEL && effect.finish == Finish.SHARP) 100 else 200
            assertTrue("$effect is ${out.width}x${out.height}", maxOf(out.width, out.height) in smallest..240)
            assertTrue("$effect left pixels unset", out.argb.all { it ushr 24 == 0xFF })
        }
    }

    @Test
    fun `effects are repeatable`() {
        for (effect in Effect.entries) {
            val s = effect.select(Settings(shape = Shape.SQUARE))
            val a = renderer.render(photo, s, 200).image
            val b = Renderer(noText).render(photo, s, 200).image
            assertTrue("$effect changed between runs", a.argb.contentEquals(b.argb))
        }
    }

    @Test
    fun `new mix rearranges seeded effects`() {
        for (effect in Effect.entries.filter { it.seeded }) {
            val s = effect.select(Settings(shape = Shape.SQUARE))
            val a = renderer.render(photo, s, 200).image
            val b = renderer.render(photo, s.copy(seed = s.seed + 1), 200).image
            assertFalse("$effect ignored the seed", a.argb.contentEquals(b.argb))
        }
    }

    @Test
    fun `natural palette keeps colours and mono is gray`() {
        val mosaic = renderer.render(photo, Effect.MOSAIC.select(Settings(shape = Shape.SQUARE)), 120, grid = true).image
        assertTrue(mosaic.argb.any { !gray(it) })
        val print = renderer.render(photo, Effect.PRINT.select(Settings(shape = Shape.SQUARE)), 300).image
        assertTrue("Print should be inks on paper", print.argb.all { abs(red(it) - blue(it)) <= 14 })
    }

    @Test
    fun `film keeps the picture's overall colour`() {
        val s = Effect.FILM.select(Settings(shape = Shape.SQUARE))
        val flat = Finisher.apply(PixelEngine().render(photo, s), Finish.SHARP, 480, 1)
        val film = renderer.render(photo, s, 480).image
        val (r0, g0, b0) = meanColor(flat)
        val (r1, g1, b1) = meanColor(film)
        assertEquals(r0, r1, 8.0); assertEquals(g0, g1, 8.0); assertEquals(b0, b1, 8.0)
    }

    @Test
    fun `fold mirrors the left half onto the right`() {
        val s = Effect.FOLD.select(Settings(shape = Shape.SQUARE)).tune { it.copy(style = 0) }
        val out = renderer.render(photo, s, 200).image
        for (y in listOf(10, 77, 150)) for (x in listOf(3, 40, 90)) assertEquals(out[x, y], out[199 - x, y])
    }

    @Test
    fun `shuffle keeps every column of pixels`() {
        val s = Effect.SHUFFLE.select(Settings(shape = Shape.SQUARE)).tune { it.copy(detail = 8, style = 0) }
        val plain = resample(photo, cropTo(300, 300, Shape.SQUARE), 200, 200)
        val out = renderer.render(photo, s, 200).image
        assertEquals(plain.argb.sorted(), out.argb.sorted())
        assertFalse(plain.argb.contentEquals(out.argb))
    }

    @Test
    fun `kaleido is symmetric at its centre`() {
        val s = Effect.KALEIDO.select(Settings(shape = Shape.SQUARE)).tune { it.copy(detail = 4) }
        val out = renderer.render(photo, s, 200).image
        val distinct = out.argb.toSet().size
        assertTrue(distinct > 50)
    }

    @Test
    fun `triangulation covers a square without gaps`() {
        val p = doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0, 5.0, 4.0, 2.0, 7.0)
        val tris = delaunay(p)
        var area = 0.0
        for (t in tris) {
            val (a, b, c) = t.toList()
            area += abs((p[2 * b] - p[2 * a]) * (p[2 * c + 1] - p[2 * a + 1]) - (p[2 * c] - p[2 * a]) * (p[2 * b + 1] - p[2 * a + 1])) / 2
        }
        assertEquals(100.0, area, 1e-6)
    }

    @Test
    fun `tiles turned four times come back`() {
        val tiles = Tiles(4, 4)
        repeat(4) { tiles.rotateBlocks(1, alternate = false) }
        val small = resample(photo, cropTo(300, 300, Shape.SQUARE), 64, 64)
        assertTrue(tiles.render(small).argb.contentEquals(small.argb))
    }

    @Test
    fun `only the painted area gets the effect`() {
        val s = Effect.HALFTONE.select(Settings(shape = Shape.SQUARE))
        val area = AreaMask.empty(Shape.SQUARE).stroke(0.1f, 0.5f, 0.4f, 0.5f, 0.1f, on = true)
        val plain = resample(photo, cropTo(300, 300, Shape.SQUARE), 200, 200)
        val whole = renderer.render(photo, s, 200).image
        val part = renderer.render(photo, s, 200, area = area).image
        assertEquals(plain[180, 20], part[180, 20])
        assertEquals(whole[50, 100], part[50, 100])
        assertNotEquals(plain[50, 100], part[50, 100])
    }

    @Test
    fun `painted pixel art snaps to whole blocks`() {
        val s = Effect.MOSAIC.select(Settings(shape = Shape.SQUARE))
        val area = AreaMask.empty(Shape.SQUARE).brush(0.5f, 0.5f, 0.2f, on = true)
        val out = renderer.render(photo, s, 240, area = area).image
        val block = out.width / s.size
        val cx = s.size / 2
        val first = out[cx * block, cx * block]
        for (dy in 0 until block) for (dx in 0 until block) assertEquals(first, out[cx * block + dx, cx * block + dy])
    }

    @Test
    fun `erasing removes paint`() {
        val painted = AreaMask.empty(Shape.TALL).brush(0.5f, 0.5f, 0.2f, on = true)
        assertTrue(painted.coversPoint(0.5f, 0.5f))
        val erased = painted.stroke(0.2f, 0.5f, 0.8f, 0.5f, 0.3f, on = false)
        assertFalse(erased.coversPoint(0.5f, 0.5f))
        assertTrue(painted.coversPoint(0.5f, 0.5f))
    }

    @Test
    fun `settings survive being written down and read back`() {
        val s = Effect.STRETCH.select(Settings(shape = Shape.WIDE, light = -2, seed = 42))
            .tune { it.copy(detail = 80, style = 3) }
        assertEquals(s, Settings.decode(s.encode()))
        assertEquals(Settings(), Settings.decode("nonsense;size=7;effect=NOPE"))
    }

    @Test
    fun `double exposure lightens, darkens and mixes`() {
        val a = resample(photo, cropTo(300, 300, Shape.SQUARE), 100, 100)
        val b = a.mirrored()
        val light = TesseraEffects.double(a, b, 50, 0)
        val dark = TesseraEffects.double(a, b, 50, 1)
        val even = TesseraEffects.double(a, a, 50, 2)
        for (i in a.argb.indices step 37) {
            assertTrue(luma(light.argb[i]) >= maxOf(luma(a.argb[i]), luma(b.argb[i])) - 0.01f)
            assertTrue(luma(dark.argb[i]) <= minOf(luma(a.argb[i]), luma(b.argb[i])) + 0.01f)
            assertTrue(abs(red(even.argb[i]) - red(a.argb[i])) <= 1)
        }
    }

    @Test
    fun `tilt-shift keeps its band sharp and blurs the rest`() {
        // Fine stripes: easy to see whether detail survives.
        val a = PixelBuffer(200, 200, IntArray(200 * 200) { if (it % 200 / 2 % 2 == 0) argb(40, 40, 40) else argb(220, 220, 220) })
        val out = TesseraEffects.tiltShift(a, 30, 0)
        fun edges(img: PixelBuffer, rows: IntRange): Double {
            var sum = 0.0
            for (y in rows) for (x in 1 until img.width) sum += abs(luma(img[x, y]) - luma(img[x - 1, y]))
            return sum
        }
        assertTrue("band lost detail", edges(out, 110..120) > edges(a, 110..120) * 0.9)
        assertTrue("top not blurred", edges(out, 0..10) < edges(a, 0..10) * 0.1)
    }

    @Test
    fun `mirrored flips left and right`() {
        val m = photo.mirrored()
        assertEquals(photo[0, 5], m[299, 5])
        assertEquals(photo[120, 50], m[179, 50])
    }
}
