// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

/** A finished picture. [crisp] pictures are pixel grids that should be enlarged without smoothing. */
class Rendered(val image: PixelBuffer, val crisp: Boolean)

/**
 * An effect and the plain photo at the same size, kept apart so a painted area can be redrawn
 * quickly. Pixel effects give their grid size, so the area snaps to whole blocks.
 */
class Layers(val effect: PixelBuffer, val photo: PixelBuffer, val gridW: Int, val gridH: Int, val crisp: Boolean) {
    /** The effect where [area] is painted and the photo everywhere else. */
    fun blend(area: AreaMask): Rendered {
        val w = effect.width
        val h = effect.height
        val out = effect.copy()
        for (y in 0 until h) for (x in 0 until w) {
            val painted = if (gridW > 0) area.coversBlock(x * gridW / w, y * gridH / h, gridW, gridH)
            else area.coversPoint((x + 0.5f) / w, (y + 0.5f) / h)
            if (!painted) out.argb[y * w + x] = photo.argb[y * w + x]
        }
        return Rendered(out, crisp)
    }
}

/** Runs any [Effect] on a photo or camera frame. Not thread safe: use one per thread. */
class Renderer(private val text: TextPainter) {
    private val pixels = PixelEngine()

    /**
     * Renders [source] with its long side about [long] pixels.
     *
     * @param area when not null, only its painted part gets the effect and the rest stays the photo.
     * @param grid return a sharp pixel effect at one pixel per block, for an "actual size" save or
     *   for the preview, which enlarges it on screen.
     * @param grainSeed picks the grain of the Film and Print finishes.
     */
    fun render(
        source: PixelBuffer,
        s: Settings,
        long: Int,
        mirror: Boolean = false,
        area: AreaMask? = null,
        grid: Boolean = false,
        grainSeed: Long = 1,
        second: PixelBuffer? = null,
    ): Rendered {
        if (area != null) return layers(source, s, long, mirror, area, grainSeed, second).blend(area)
        if (s.effect.kind == Kind.PIXEL) {
            val small = pixels.render(source, s, mirror)
            val finish = s.effect.finish
            if (finish == Finish.SHARP && grid) return Rendered(small, crisp = true)
            return Rendered(Finisher.apply(small, finish, long, grainSeed), crisp = finish == Finish.SHARP)
        }
        val (w, h) = sizeFor(s.shape, long)
        val other = second?.let { photo(it, s, w, h, mirror = false) }
        return Rendered(TesseraEffects.apply(photo(source, s, w, h, mirror), s, null, text, other), crisp = false)
    }

    /**
     * The effect and photo separately. [subject] tells Stretch where to start its streaks, and
     * [second] is Double's other exposure, already the right way round.
     */
    fun layers(
        source: PixelBuffer,
        s: Settings,
        long: Int,
        mirror: Boolean,
        subject: AreaMask?,
        grainSeed: Long = 1,
        second: PixelBuffer? = null,
    ): Layers {
        if (s.effect.kind == Kind.PIXEL) {
            val small = pixels.render(source, s, mirror)
            val big = Finisher.apply(small, s.effect.finish, long, grainSeed)
            return Layers(big, photo(source, s, big.width, big.height, mirror), small.width, small.height, s.effect.finish == Finish.SHARP)
        }
        val (w, h) = sizeFor(s.shape, long)
        val work = photo(source, s, w, h, mirror)
        val other = second?.let { photo(it, s, w, h, mirror = false) }
        val effect = TesseraEffects.apply(work, s, subject?.takeUnless { it.isEmpty() }, text, other)
        // Streaks are meant to run out of the painted subject, so they aren't cut off at its edge.
        return if (s.effect == Effect.STRETCH) Layers(effect, effect, 0, 0, false) else Layers(effect, work, 0, 0, false)
    }

    /** The photo cropped to the picture's shape at [w]×[h], with the user's light setting. */
    private fun photo(source: PixelBuffer, s: Settings, w: Int, h: Int, mirror: Boolean): PixelBuffer {
        val out = resample(source, cropTo(source.width, source.height, s.shape), w, h)
        if (s.light != 0) {
            val lift = s.light * 18
            for (i in out.argb.indices) {
                val c = out.argb[i]
                out.argb[i] = argb((red(c) + lift).coerceIn(0, 255), (green(c) + lift).coerceIn(0, 255), (blue(c) + lift).coerceIn(0, 255))
            }
        }
        return if (mirror) out.mirrored() else out
    }
}
