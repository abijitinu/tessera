// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Icons drawn one square at a time. Every row is 12 wide and '#' is a filled pixel. */
enum class PixelIcon(vararg val rows: String) {
    PHOTO(
        "############",
        "#..........#",
        "#......##..#",
        "#......##..#",
        "#..........#",
        "#..#.......#",
        "#.###...#..#",
        "######.###.#",
        "############",
        "############",
    ),
    FLIP(
        "..######....",
        ".##....##...",
        "##......##..",
        "##....######",
        ".......####.",
        ".####.......",
        "######....##",
        "..##......##",
        "...##....##.",
        "....######..",
    ),
    LIGHT(
        "......##....",
        ".....##.....",
        "....##......",
        "...##.......",
        "..########..",
        "......##....",
        ".....##.....",
        "....##......",
        "...##.......",
        "...#........",
    ),
    SHARE(
        ".....##.....",
        "....####....",
        "...######...",
        ".....##.....",
        ".....##.....",
        ".##..##..##.",
        ".##..##..##.",
        ".##......##.",
        ".##########.",
        ".##########.",
    ),
    TUNE(
        "..##........",
        "############",
        "..##........",
        "............",
        ".......##...",
        "############",
        ".......##...",
        "............",
        "....##......",
        "############",
        "....##......",
    ),
    TRASH(
        "....####....",
        "############",
        "............",
        ".##########.",
        ".##.#..#.##.",
        ".##.#..#.##.",
        ".##.#..#.##.",
        ".##.#..#.##.",
        ".##......##.",
        "..########..",
    ),
    EDIT(
        ".........##.",
        "........####",
        ".......####.",
        "......####..",
        ".....####...",
        "....####....",
        "...####.....",
        "..####......",
        ".###........",
        "###.........",
    ),
    CLOSE(
        "##........##",
        "###......###",
        ".###....###.",
        "..###..###..",
        "...######...",
        "...######...",
        "..###..###..",
        ".###....###.",
        "###......###",
        "##........##",
    ),
}

@Composable
fun PixelIconImage(icon: PixelIcon, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(24.dp)) {
        val unit = (size.width / 12).toInt().coerceAtLeast(1).toFloat()
        val left = ((size.width - unit * 12) / 2).toInt()
        val top = ((size.height - unit * icon.rows.size) / 2).toInt()
        icon.rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, pixel ->
                if (pixel == '#') drawRect(color, Offset(left + x * unit, top + y * unit), Size(unit, unit))
            }
        }
    }
}
