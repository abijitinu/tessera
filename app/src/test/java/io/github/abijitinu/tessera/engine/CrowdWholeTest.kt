// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import org.junit.Assert.assertTrue
import org.junit.Test

/** People must come out whole, not speckled, and still scenes must not sprout patches. */
class CrowdWholeTest {
    private val scene = sampleScene(400)
    private val w = 300
    private val h = 400
    private val red = argb(220, 40, 50)

    private fun isRed(c: Int) = red(c) > 170 && green(c) < 110 && blue(c) < 120

    /** A steady camera; [person] says, for a scene point, whether this frame's person covers it and with what. */
    private fun frame(noise: Int = 0, seed: Int = 0, person: (Int, Int) -> Int?): PixelBuffer {
        val rng = Rng(seed)
        return PixelBuffer(w, h, IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            person(x, y) ?: scene[x + 50, y].let { c ->
                if (noise == 0) c else {
                    fun n() = ((rng.next() * 2 - 1) * noise).toInt()
                    argb((red(c) + n()).coerceIn(0, 255), (green(c) + n()).coerceIn(0, 255), (blue(c) + n()).coerceIn(0, 255))
                }
            }
        })
    }

    private fun build(frames: List<PixelBuffer>): PixelBuffer {
        val crowd = CrowdBuilder(w, h)
        frames.forEach { crowd.add(it) }
        return crowd.finish(ghosts = false)
    }

    /** The share of [points] that came out red. */
    private fun redShare(out: PixelBuffer, points: List<Pair<Int, Int>>) =
        points.count { (x, y) -> isRed(out[x, y]) }.toFloat() / points.size

    @Test
    fun `a slow walker comes out whole`() {
        // Moving 6 pixels a frame, so each spot is covered for several frames in a row.
        val left = List(12) { 40 + it * 6 }
        val out = build(left.map { l -> frame { x, y -> if (x in l until l + 30 && y in 250 until 330) red else null } })
        val path = (250 until 330).flatMap { y -> (left.first() + 2 until left.last() + 28).map { it to y } }
        val share = redShare(out, path)
        assertTrue("slow walker only ${share * 100}% whole", share > 0.97f)
    }

    @Test
    fun `clothes that partly match the background come out whole`() {
        // Half the person's pixels are exactly the scene behind, in a fine checker.
        val left = List(6) { 20 + it * 45 }
        val out = build(left.map { l ->
            frame { x, y -> if (x in l until l + 30 && y in 240 until 330 && (x / 2 + y / 2) % 2 == 0) red else null }
        })
        for (l in left) {
            val points = (242 until 328).flatMap { y -> (l + 2 until l + 28).map { it to y } }
                .filter { (x, y) -> (x / 2 + y / 2) % 2 == 0 }
            val share = redShare(out, points)
            assertTrue("person at $l only ${share * 100}% whole", share > 0.97f)
        }
    }

    @Test
    fun `a busy spot keeps everyone who passed`() {
        // Six people cross the same spot one after another, overlapping, in twelve frames. Each
        // point is busy for under half of them: someone there longer becomes part of the scene.
        val out = build(List(12) { i ->
            frame { x, y -> if (i < 6 && x in 100 + i * 8 until 130 + i * 8 && y in 200 until 300) red else null }
        })
        val spot = (205 until 295).flatMap { y -> (105 until 165).map { it to y } }
        val share = redShare(out, spot)
        assertTrue("busy spot only ${share * 100}% red", share > 0.97f)
    }

    @Test
    fun `sensor noise adds nothing`() {
        val crowd = CrowdBuilder(w, h)
        repeat(10) { crowd.add(frame(noise = 12, seed = it) { _, _ -> null }) }
        crowd.finish(ghosts = false)
        assertTrue("noise taken as movement: ${CrowdBuilder.coverage}", CrowdBuilder.coverage.all { it < 0.005f })
    }
}
