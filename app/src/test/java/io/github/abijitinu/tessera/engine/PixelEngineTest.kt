// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelEngineTest {
    private val white = argb(255, 255, 255)
    private val black = argb(0, 0, 0)

    private fun image(w: Int, h: Int, color: (Int, Int) -> Int) =
        PixelBuffer(w, h, IntArray(w * h) { color(it % w, it / w) })

    private fun gradient(w: Int = 640, h: Int = 480) =
        image(w, h) { x, y -> argb(x * 255 / (w - 1), y * 255 / (h - 1), 255 - x * 255 / (w - 1)) }

    @Test
    fun `every combination gives the right size and only palette colours`() {
        val engine = PixelEngine()
        val source = gradient()
        for (palette in Palettes.all) for (dither in Dither.entries) for (shape in Shape.entries) {
            for (size in GRID_SIZES) {
                val out = engine.render(source, Settings(Effect.PIXEL, palette.id, size, dither, shape))
                val label = "${palette.id} $dither $shape $size"
                assertEquals(label, PixelEngine.gridSize(shape, size), out.width to out.height)
                val used = out.argb.toSet()
                when (palette) {
                    is Palette.Fixed -> assertTrue(label, palette.colors.toSet().containsAll(used))
                    is Palette.Scene -> assertTrue("$label used ${used.size}", used.size <= palette.count)
                    is Palette.Natural -> if (palette.gray) assertTrue(label, used.all { red(it) == green(it) && green(it) == blue(it) })
                }
            }
        }
    }

    @Test
    fun `sources smaller than the grid still work`() {
        for (w in 1..5) for (h in 1..5) {
            val out = PixelEngine().render(image(w, h) { _, _ -> white }, Settings(Effect.PIXEL, "ink", 240))
            assertEquals(240 * 320, out.argb.size)
        }
    }

    @Test
    fun `crop takes the middle of the source`() {
        // White centre square with black bars on both sides.
        val source = image(300, 100) { x, _ -> if (x in 100 until 200) white else black }
        val out = PixelEngine.shrink(source, Shape.SQUARE, 32, mirror = false)
        assertTrue(out.argb.all { it == white })
    }

    @Test
    fun `mirror flips left and right`() {
        val source = image(100, 100) { x, _ -> if (x < 50) black else white }
        val plain = PixelEngine.shrink(source, Shape.SQUARE, 32, mirror = false)
        val flipped = PixelEngine.shrink(source, Shape.SQUARE, 32, mirror = true)
        assertEquals(black, plain.argb[0])
        assertEquals(white, flipped.argb[0])
        assertEquals(black, flipped.argb[31])
    }

    @Test
    fun `black and white map to the ends of a lightness palette`() {
        val pocket = Palettes.byId("pocket") as Palette.Fixed
        for (dither in Dither.entries) {
            val settings = Settings(Effect.PIXEL, "pocket", 32, dither, Shape.SQUARE)
            val dark = PixelEngine().render(image(64, 64) { _, _ -> black }, settings)
            val light = PixelEngine().render(image(64, 64) { _, _ -> white }, settings)
            assertTrue("$dither", dark.argb.all { it == pocket.colors.first() })
            assertTrue("$dither", light.argb.all { it == pocket.colors.last() })
        }
    }

    @Test
    fun `dithering mixes both inks for a mid tone and plain matching does not`() {
        val gray = image(64, 64) { _, _ -> argb(110, 110, 110) }
        fun inks(dither: Dither) =
            PixelEngine().render(gray, Settings(Effect.PIXEL, "ink", 64, dither, Shape.SQUARE)).argb.toSet().size
        assertEquals(1, inks(Dither.NONE))
        assertEquals(2, inks(Dither.GRID))
        assertEquals(2, inks(Dither.DIFFUSE))
    }

    @Test
    fun `light setting brightens the picture`() {
        fun average(light: Int) = PixelEngine()
            .render(gradient(), Settings(Effect.PIXEL, "gray", 64, Dither.GRID, Shape.SQUARE, light))
            .argb.map { red(it) }.average()
        assertTrue(average(-LIGHT_STEPS) < average(0))
        assertTrue(average(0) < average(LIGHT_STEPS))
    }

    @Test
    fun `shade palettes use every shade even in a low contrast scene`() {
        // A dull beige room: everything sits in a narrow band of brightness.
        val source = image(320, 320) { x, y -> val v = 110 + (x + y) * 90 / 640; argb(v, v - 10, v - 30) }
        for (dither in Dither.entries) {
            val out = PixelEngine().render(source, Settings(Effect.PIXEL, "pocket", 64, dither, Shape.SQUARE))
            assertEquals("$dither", 4, out.argb.toSet().size)
        }
    }

    @Test
    fun `scene palette keeps a small bright accent`() {
        val source = image(320, 320) { x, y ->
            if (x in 150 until 180 && y in 150 until 180) argb(230, 20, 20) else argb(90, 110, 130)
        }
        val out = PixelEngine().render(source, Settings(Effect.PIXEL, "scene8", 64, Dither.NONE, Shape.SQUARE))
        assertTrue(out.argb.any { red(it) > 180 && green(it) < 80 })
    }

    @Test
    fun `scene palette is steady on an unchanging view`() {
        val engine = PixelEngine()
        val settings = Settings(Effect.PIXEL, "scene16", 96, Dither.NONE)
        repeat(40) { engine.render(gradient(), settings) }
        val a = engine.render(gradient(), settings).argb
        val b = engine.render(gradient(), settings).argb
        val changed = a.indices.count {
            maxOf(
                kotlin.math.abs(red(a[it]) - red(b[it])),
                kotlin.math.abs(green(a[it]) - green(b[it])),
                kotlin.math.abs(blue(a[it]) - blue(b[it])),
            ) > 12
        }
        assertTrue("$changed of ${a.size} pixels jumped", changed < a.size / 50)
    }

    @Test
    fun `oklab round trip keeps the colour`() {
        val lab = FloatArray(3)
        for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) {
            OkLab.fromRgb(r, g, b, lab)
            val back = OkLab.toArgb(lab[0], lab[1], lab[2])
            assertTrue(kotlin.math.abs(red(back) - r) <= 1)
            assertTrue(kotlin.math.abs(green(back) - g) <= 1)
            assertTrue(kotlin.math.abs(blue(back) - b) <= 1)
        }
    }

    @Test
    fun `enlarging makes perfect squares`() {
        val source = image(3, 2) { x, y -> argb(x * 50, y * 50, 0) }
        val big = PixelEngine.enlarge(source, 4)
        assertEquals(12 to 8, big.width to big.height)
        for (y in 0 until 8) for (x in 0 until 12) {
            assertEquals(source.argb[y / 4 * 3 + x / 4], big.argb[y * 12 + x])
        }
    }
}
