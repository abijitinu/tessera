// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrowdTest {
    private val scene = sampleScene(400)
    private val w = 240
    private val h = 320
    private val red = argb(230, 20, 30)

    /** What a hand-held camera sees: the scene moved by ([sx], [sy]) with a red person at [px] in the scene. */
    private fun frame(sx: Int, sy: Int, px: Int): PixelBuffer {
        val out = PixelBuffer(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val gx = x + 60 + sx
            val gy = y + 40 + sy
            val person = gx in px until px + 24 && gy in 230 until 290
            out.argb[y * w + x] = if (person) red else scene[gx, gy]
        }
        return out
    }

    private fun isRed(c: Int) = red(c) > 180 && green(c) < 90 && blue(c) < 100

    private val shake = listOf(0 to 0, 5 to -3, -6 to 4, 3 to 7, -4 to -6, 7 to 2, -2 to -4, 6 to -7, -7 to 5, 1 to 3)
    private val walk = List(shake.size) { 70 + it * 25 }

    @Test
    fun `lines up a shaky burst`() {
        val crowd = CrowdBuilder(w, h)
        shake.forEachIndexed { i, (sx, sy) -> assertTrue(crowd.add(frame(sx, sy, walk[i]))) }
        shake.forEachIndexed { i, (sx, sy) -> assertEquals("frame $i", -sx to -sy, crowd.shifts[i]) }
    }

    @Test
    fun `everyone who walked through is in the picture and the scene is clean`() {
        val crowd = CrowdBuilder(w, h)
        shake.forEachIndexed { i, (sx, sy) -> crowd.add(frame(sx, sy, walk[i])) }
        val out = crowd.finish(ghosts = false)
        // The output is the shared area enlarged back to full size, so map scene positions into it.
        val mx = 7
        val my = 7
        val scale = w.toFloat() / (w - 2 * mx)
        var found = 0
        for (px in walk) {
            val cx = ((px + 12 - 60 - mx) * scale).toInt()
            val cy = ((260 - 40 - my) * scale).toInt()
            if (cx in 0 until w && cy in 0 until h && isRed(out[cx, cy])) found++
        }
        val inView = walk.count { ((it + 12 - 60 - mx) * scale).toInt() in 0 until w }
        assertEquals("people found", inView, found)
        // Well away from the walkers, the scene shows through unchanged.
        val sky = out[20, 20]
        assertTrue(!isRed(sky))
    }

    @Test
    fun `ghosts are see-through`() {
        val crowd = CrowdBuilder(w, h)
        shake.forEachIndexed { i, (sx, sy) -> crowd.add(frame(sx, sy, walk[i])) }
        val solid = crowd.finish(ghosts = false)
        val ghost = crowd.finish(ghosts = true)
        val scale = w.toFloat() / (w - 14)
        val cx = ((walk[3] + 12 - 60 - 7) * scale).toInt()
        val cy = ((260 - 40 - 7) * scale).toInt()
        assertTrue(isRed(solid[cx, cy]))
        assertTrue("ghost should mix with the scene", red(ghost[cx, cy]) < red(solid[cx, cy]) || green(ghost[cx, cy]) > green(solid[cx, cy]))
    }

    @Test
    fun `a jump too big to line up is skipped`() {
        val crowd = CrowdBuilder(w, h)
        crowd.add(frame(0, 0, 100))
        val far = PixelBuffer(w, h, IntArray(w * h) { argb(10, 200, 240) })
        crowd.add(far)
        assertTrue(crowd.count <= 2)
        assertEquals(1 + 0, crowd.shifts.count { it == (0 to 0) })
    }
}
