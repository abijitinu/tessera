// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

/** An opaque ARGB image held in plain memory, so the engine can run and be tested without Android. */
class PixelBuffer(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0) { "Empty image: ${width}x$height" }
        require(argb.size >= width * height) { "Not enough pixels for ${width}x$height" }
    }

    constructor(width: Int, height: Int) : this(width, height, IntArray(width * height))

    fun copy() = PixelBuffer(width, height, argb.copyOf(width * height))

    /** A left-to-right flipped copy, for front camera shots. */
    fun mirrored() = PixelBuffer(width, height, IntArray(width * height) { argb[it - it % width + width - 1 - it % width] })

    operator fun get(x: Int, y: Int) = argb[y * width + x]
}

enum class Dither { NONE, GRID, DIFFUSE }

enum class Shape(val w: Int, val h: Int) { SQUARE(1, 1), TALL(3, 4), WIDE(4, 3) }

/** How a pixel-art grid is drawn at full size. */
enum class Finish {
    /** Hard-edged squares. */
    SHARP,

    /** Soft focus with coloured film grain. */
    FILM,

    /** Ink blocks printed on paper. */
    PRINT,
}

enum class Kind {
    /** Shrinks the picture to a grid of pixels and limits its colours. */
    PIXEL,

    /** Tessera's slicing, glass and graphic effects, worked at full size. */
    TESSERA,
}

/**
 * Every effect the app offers. Tessera effects have a [details] scale (a number of tiles, slices,
 * flutes and so on) and [styles] variants, both picked in the app.
 */
enum class Effect(
    val kind: Kind,
    val finish: Finish = Finish.SHARP,
    val details: List<Int> = emptyList(),
    val defaultDetail: Int = 0,
    val styles: Int = 1,
    /** Has a random arrangement that "New mix" changes. */
    val seeded: Boolean = false,
) {
    PIXEL(Kind.PIXEL),
    MOSAIC(Kind.PIXEL),
    FILM(Kind.PIXEL, Finish.FILM),
    PRINT(Kind.PIXEL, Finish.PRINT),
    /** Two pictures in one. The camera takes them as two shots in a row. */
    DOUBLE(Kind.TESSERA, details = listOf(30, 50, 70), defaultDetail = 50, styles = 3),
    /** Many moments in one: a burst of frames with everyone who moved laid over the empty scene. */
    /** Detail is the timer in seconds; 0 means each moment is taken by hand. */
    CROWD(Kind.TESSERA, details = listOf(0, 3, 5, 8), defaultDetail = 5, styles = 2),
    TILTSHIFT(Kind.TESSERA, details = listOf(8, 14, 20, 30), defaultDetail = 20, styles = 3),
    KALEIDO(Kind.TESSERA, details = listOf(4, 6, 8, 12, 16, 24), defaultDetail = 12, styles = 2),
    SHUFFLE(Kind.TESSERA, details = listOf(6, 8, 12, 16, 24, 32, 48), defaultDetail = 16, styles = 3, seeded = true),
    FOLD(Kind.TESSERA, styles = 3),
    FLUTED(Kind.TESSERA, details = listOf(8, 12, 16, 22, 32, 48), defaultDetail = 22, styles = 2),
    STRETCH(Kind.TESSERA, details = listOf(25, 40, 60, 80), defaultDetail = 60, styles = 4, seeded = true),
    HALFTONE(Kind.TESSERA, details = listOf(3, 4, 5, 7, 10), defaultDetail = 5, styles = 3),
    BITMAP(Kind.TESSERA, details = listOf(2, 3, 4, 6), defaultDetail = 3, styles = 3),
    ASCII(Kind.TESSERA, details = listOf(50, 80, 110, 140), defaultDetail = 80, styles = 3),
    LOWPOLY(Kind.TESSERA, details = listOf(300, 600, 1000, 1600), defaultDetail = 1000, styles = 2),
    GLITCH(Kind.TESSERA, details = listOf(4, 8, 14, 24), defaultDetail = 14, styles = 2, seeded = true),
    DUOTONE(Kind.TESSERA, details = listOf(0, 4, 8, 14), defaultDetail = 8, styles = 3);

    /** Switches to this effect. Pixel effects also set their palette, size and dither. */
    fun select(s: Settings): Settings = when (this) {
        PIXEL -> s.copy(effect = this, paletteId = "scene16", size = 96, dither = Dither.GRID)
        MOSAIC -> s.copy(effect = this, paletteId = "natural", size = 12, dither = Dither.NONE)
        FILM -> s.copy(effect = this, paletteId = "natural", size = 48, dither = Dither.NONE)
        PRINT -> s.copy(effect = this, paletteId = "mono", size = 16, dither = Dither.NONE)
        else -> s.copy(effect = this)
    }
}

/** A Tessera effect's chosen [detail] value and [style] index. */
data class Tuning(val detail: Int, val style: Int)

/** Pixels along the short side of the picture. */
val GRID_SIZES = listOf(8, 12, 16, 24, 32, 48, 64, 96, 128, 160, 240)

const val LIGHT_STEPS = 4

data class Settings(
    val effect: Effect = Effect.PIXEL,
    val paletteId: String = Palettes.default.id,
    val size: Int = 96,
    val dither: Dither = Dither.GRID,
    val shape: Shape = Shape.TALL,
    /** Brightness, from -[LIGHT_STEPS] to +[LIGHT_STEPS]. */
    val light: Int = 0,
    /** Each Tessera effect remembers its own detail and style. */
    val tunings: Map<Effect, Tuning> = emptyMap(),
    /** Picks the random arrangement of seeded effects. */
    val seed: Int = 7,
) {
    val tuning: Tuning
        get() = tunings[effect]?.takeIf { it.detail in effect.details || effect.details.isEmpty() }
            ?: Tuning(effect.defaultDetail, 0)

    fun tune(change: (Tuning) -> Tuning) = copy(tunings = tunings + (effect to change(tuning)))

    /** One line of text that [decode] turns back into the same settings. */
    fun encode(): String = listOf(
        "effect=${effect.name}", "palette=$paletteId", "size=$size", "dither=${dither.name}",
        "shape=${shape.name}", "light=$light", "seed=$seed",
        "tunings=" + tunings.entries.joinToString(",") { (e, t) -> "${e.name}:${t.detail}:${t.style}" },
    ).joinToString(";")

    companion object {
        /** Reads [encode]'s text, keeping defaults for anything missing or unknown. */
        fun decode(text: String?): Settings {
            val base = Settings()
            val v = text.orEmpty().split(';').mapNotNull { it.split('=', limit = 2).takeIf { p -> p.size == 2 } }
                .associate { (k, value) -> k to value }
            val tunings = v["tunings"].orEmpty().split(',').mapNotNull { entry ->
                val parts = entry.split(':')
                val effect = Effect.entries.find { it.name == parts.getOrNull(0) } ?: return@mapNotNull null
                val detail = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in effect.details } ?: effect.defaultDetail
                val style = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it in 0 until effect.styles } ?: 0
                effect to Tuning(detail, style)
            }.toMap()
            return Settings(
                effect = Effect.entries.find { it.name == v["effect"] } ?: base.effect,
                paletteId = Palettes.byId(v["palette"] ?: base.paletteId).id,
                size = v["size"]?.toIntOrNull()?.takeIf { it in GRID_SIZES } ?: base.size,
                dither = Dither.entries.find { it.name == v["dither"] } ?: base.dither,
                shape = Shape.entries.find { it.name == v["shape"] } ?: base.shape,
                light = (v["light"]?.toIntOrNull() ?: base.light).coerceIn(-LIGHT_STEPS, LIGHT_STEPS),
                tunings = tunings,
                seed = v["seed"]?.toIntOrNull() ?: base.seed,
            )
        }
    }
}

/** The part of a source image a picture uses, in source pixels. */
data class Crop(val left: Float, val top: Float, val width: Float, val height: Float)
