// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

sealed interface Palette {
    val id: String

    /** Picks its colours from whatever the camera is looking at. */
    class Scene(override val id: String, val count: Int) : Palette

    /** No palette: every pixel keeps its own colour, or its own shade of gray. */
    class Natural(override val id: String, val gray: Boolean) : Palette

    /**
     * A fixed list of colours. With [byLightness] a pixel is matched on brightness alone, which is
     * what single-hue palettes need: a red and a blue of equal brightness should look the same.
     */
    class Fixed(
        override val id: String,
        val byLightness: Boolean,
        vararg rgb: Int,
    ) : Palette {
        val colors: IntArray = IntArray(rgb.size) { rgb[it] or (0xFF shl 24) }
    }
}

object Palettes {
    val all: List<Palette> = listOf(
        Palette.Scene("scene16", 16),
        Palette.Scene("scene8", 8),
        Palette.Natural("natural", gray = false),
        Palette.Natural("mono", gray = true),
        Palette.Fixed("pocket", true, 0x0F380F, 0x306230, 0x8BAC0F, 0x9BBC0F),
        Palette.Fixed(
            "arcade", false,
            0x000000, 0x1D2B53, 0x7E2553, 0x008751, 0xAB5236, 0x5F574F, 0xC2C3C7, 0xFFF1E8,
            0xFF004D, 0xFFA300, 0xFFEC27, 0x00E436, 0x29ADFF, 0x83769C, 0xFF77A8, 0xFFCCAA,
        ),
        Palette.Fixed(
            "homecomputer", false,
            0x000000, 0xFFFFFF, 0x68372B, 0x70A4B2, 0x6F3D86, 0x588D43, 0x352879, 0xB8C76F,
            0x6F4F25, 0x433900, 0x9A6759, 0x444444, 0x6C6C6C, 0x9AD284, 0x6C5EB5, 0x959595,
        ),
        Palette.Fixed("neon", true, 0x000000, 0xFF55FF, 0x55FFFF, 0xFFFFFF),
        Palette.Fixed("dusk", true, 0x1B1030, 0x3D1E5C, 0x7A2E72, 0xC2456B, 0xF0805A, 0xFFD08A),
        Palette.Fixed("amber", true, 0x1A0A00, 0x5C2A00, 0xC26A00, 0xFFB000),
        Palette.Fixed("gray", true, 0x101010, 0x585858, 0xA8A8A8, 0xF4F4F4),
        Palette.Fixed("ink", true, 0x14121F, 0xF4EBD0),
    )

    val default: Palette = all.first()

    fun byId(id: String): Palette = all.firstOrNull { it.id == id } ?: default
}
