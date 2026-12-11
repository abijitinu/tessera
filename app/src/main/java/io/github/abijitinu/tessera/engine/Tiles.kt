// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import kotlin.math.roundToInt

/**
 * A picture cut into [cols]×[rows] tiles that can be moved, flipped and turned, as in Tessera.
 * Each tile remembers which source tile it shows and how that tile is flipped or turned.
 */
internal class Tiles(val cols: Int, val rows: Int) {
    /** [m] is a flip or quarter turn, as the matrix (a, b, c, d) in canvas order. */
    class Tile(val sr: Int, val sc: Int, val m: IntArray) {
        fun then(o: IntArray) = Tile(sr, sc, mul(o, m))
    }

    private var grid = Array(rows) { r -> Array(cols) { c -> Tile(r, c, intArrayOf(1, 0, 0, 1)) } }

    private fun remap(f: (r: Int, c: Int) -> Tile) {
        val old = grid
        grid = Array(rows) { r -> Array(cols) { c -> f(r, c) } }
        check(old !== grid)
    }

    private fun at(r: Int, c: Int) = grid[r][c]

    fun reverseCols(flip: Boolean) = remap { r, c -> at(r, cols - 1 - c).let { if (flip) it.then(FX) else it } }

    fun reverseRows(flip: Boolean) = remap { r, c -> at(rows - 1 - r, c).let { if (flip) it.then(FY) else it } }

    /** The right half becomes a mirror of the left. */
    fun foldCols(flip: Boolean) = remap { r, c ->
        if (c * 2 <= cols - 1) at(r, c) else at(r, cols - 1 - c).let { if (flip) it.then(FX) else it }
    }

    /** The bottom half becomes a mirror of the top. */
    fun foldRows(flip: Boolean) = remap { r, c ->
        if (r * 2 <= rows - 1) at(r, c) else at(rows - 1 - r, c).let { if (flip) it.then(FY) else it }
    }

    fun shuffleCols(seed: Int) {
        val order = shuffled(cols, seed)
        remap { r, c -> at(r, order[c]) }
    }

    fun shuffleRows(seed: Int) {
        val order = shuffled(rows, seed)
        remap { r, c -> at(order[r], c) }
    }

    /** Turns each 2×2 block of tiles by [quarterTurns], the other way on every other block if [alternate]. */
    fun rotateBlocks(quarterTurns: Int, alternate: Boolean) {
        for (i in 0 until rows / 2) for (j in 0 until cols / 2) {
            val k = Math.floorMod(if (alternate && (i + j) % 2 == 1) -quarterTurns else quarterTurns, 4)
            val pos = arrayOf(intArrayOf(2 * i, 2 * j), intArrayOf(2 * i, 2 * j + 1), intArrayOf(2 * i + 1, 2 * j + 1), intArrayOf(2 * i + 1, 2 * j))
            val old = pos.map { (r, c) -> grid[r][c] }
            pos.forEachIndexed { n, (r, c) -> grid[r][c] = old[Math.floorMod(n - k, 4)].then(ROT[k]) }
        }
    }

    /** Draws the tiles of [layer] in their new places. */
    fun render(layer: PixelBuffer): PixelBuffer {
        val w = layer.width
        val h = layer.height
        val xs = IntArray(cols + 1) { (it.toFloat() * w / cols).roundToInt() }
        val ys = IntArray(rows + 1) { (it.toFloat() * h / rows).roundToInt() }
        val out = PixelBuffer(w, h)
        for (r in 0 until rows) for (c in 0 until cols) {
            val tile = grid[r][c]
            val (a, b, cc, d) = tile.m.toList()
            val dw = (xs[c + 1] - xs[c]).toFloat()
            val dh = (ys[r + 1] - ys[r]).toFloat()
            val sx0 = xs[tile.sc]
            val sy0 = ys[tile.sr]
            val sw = xs[tile.sc + 1] - sx0
            val sh = ys[tile.sr + 1] - sy0
            if (sw <= 0 || sh <= 0) continue
            for (y in ys[r] until ys[r + 1]) {
                val v = (y + 0.5f - ys[r]) / dh - 0.5f
                for (x in xs[c] until xs[c + 1]) {
                    val u = (x + 0.5f - xs[c]) / dw - 0.5f
                    // The tile's matrix turns source into place, so its transpose looks back.
                    val su = a * u + b * v
                    val sv = cc * u + d * v
                    val px = (sx0 + (su + 0.5f) * sw).toInt().coerceIn(sx0, sx0 + sw - 1)
                    val py = (sy0 + (sv + 0.5f) * sh).toInt().coerceIn(sy0, sy0 + sh - 1)
                    out.argb[y * w + x] = layer.argb[py * w + px]
                }
            }
        }
        return out
    }

    companion object {
        val FX = intArrayOf(-1, 0, 0, 1)
        val FY = intArrayOf(1, 0, 0, -1)
        val ROT = arrayOf(intArrayOf(1, 0, 0, 1), intArrayOf(0, 1, -1, 0), intArrayOf(-1, 0, 0, -1), intArrayOf(0, -1, 1, 0))

        fun mul(o: IntArray, m: IntArray) = intArrayOf(
            o[0] * m[0] + o[2] * m[1], o[1] * m[0] + o[3] * m[1],
            o[0] * m[2] + o[2] * m[3], o[1] * m[2] + o[3] * m[3],
        )
    }
}
