// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.dotshot.engine

/** An opaque ARGB image held in plain memory, so the engine can run and be tested without Android. */
class PixelBuffer(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0) { "Empty image: ${width}x$height" }
        require(argb.size >= width * height) { "Not enough pixels for ${width}x$height" }
    }

    fun copy() = PixelBuffer(width, height, argb.copyOf(width * height))
}

enum class Dither { NONE, GRID, DIFFUSE }

enum class Shape(val w: Int, val h: Int) { SQUARE(1, 1), TALL(3, 4), WIDE(4, 3) }

/** Pixels along the short side of the picture. */
val GRID_SIZES = listOf(32, 48, 64, 96, 128, 160, 240)

const val LIGHT_STEPS = 4

data class PixelSettings(
    val paletteId: String = Palettes.default.id,
    val size: Int = 96,
    val dither: Dither = Dither.GRID,
    val shape: Shape = Shape.TALL,
    /** Brightness, from -[LIGHT_STEPS] to +[LIGHT_STEPS]. */
    val light: Int = 0,
)
