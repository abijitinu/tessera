// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

/**
 * Finds the colours that best describe an image, using k-means in OKLab.
 *
 * Each call starts from the previous answer. That keeps a live preview steady, where starting over
 * on every frame would make the colours shimmer.
 */
internal class ScenePalette(private val count: Int) {
    private val centers = FloatArray(count * 3)
    private var ready = false

    fun update(lab: FloatArray, pixels: Int): IntArray {
        val step = maxOf(1, pixels / MAX_SAMPLES)
        if (!ready) {
            seed(lab, pixels, step)
            repeat(FIRST_PASSES) { refine(lab, pixels, step) }
            ready = true
        } else {
            repeat(LATER_PASSES) { refine(lab, pixels, step) }
        }
        return IntArray(count) { OkLab.toArgb(centers[it * 3], centers[it * 3 + 1], centers[it * 3 + 2]) }
    }

    /** Starts from the average colour, then keeps adding whichever pixel is least well covered. */
    private fun seed(lab: FloatArray, pixels: Int, step: Int) {
        var l = 0f
        var a = 0f
        var b = 0f
        var n = 0
        for (i in 0 until pixels step step) {
            l += lab[i * 3]
            a += lab[i * 3 + 1]
            b += lab[i * 3 + 2]
            n++
        }
        set(0, l / n, a / n, b / n)
        for (c in 1 until count) {
            var worst = 0
            var worstDistance = -1f
            for (i in 0 until pixels step step) {
                val d = distance(lab, i, nearest(lab, i, c))
                if (d > worstDistance) {
                    worstDistance = d
                    worst = i
                }
            }
            set(c, lab[worst * 3], lab[worst * 3 + 1], lab[worst * 3 + 2])
        }
    }

    private fun refine(lab: FloatArray, pixels: Int, step: Int) {
        val sums = FloatArray(count * 3)
        val sizes = IntArray(count)
        var worst = 0
        var worstDistance = -1f
        for (i in 0 until pixels step step) {
            val c = nearest(lab, i, count)
            sums[c * 3] += lab[i * 3]
            sums[c * 3 + 1] += lab[i * 3 + 1]
            sums[c * 3 + 2] += lab[i * 3 + 2]
            sizes[c]++
            val d = distance(lab, i, c)
            if (d > worstDistance) {
                worstDistance = d
                worst = i
            }
        }
        var moved = false
        for (c in 0 until count) {
            if (sizes[c] > 0) {
                set(c, sums[c * 3] / sizes[c], sums[c * 3 + 1] / sizes[c], sums[c * 3 + 2] / sizes[c])
            } else if (!moved && worstDistance > REUSE_DISTANCE) {
                // Nothing uses this colour any more, so spend it on the worst-matched pixel.
                set(c, lab[worst * 3], lab[worst * 3 + 1], lab[worst * 3 + 2])
                moved = true
            }
        }
    }

    private fun set(c: Int, l: Float, a: Float, b: Float) {
        centers[c * 3] = l
        centers[c * 3 + 1] = a
        centers[c * 3 + 2] = b
    }

    private fun nearest(lab: FloatArray, i: Int, limit: Int): Int {
        var best = 0
        var bestDistance = Float.MAX_VALUE
        for (c in 0 until limit) {
            val d = distance(lab, i, c)
            if (d < bestDistance) {
                bestDistance = d
                best = c
            }
        }
        return best
    }

    private fun distance(lab: FloatArray, i: Int, c: Int): Float {
        val dl = lab[i * 3] - centers[c * 3]
        val da = lab[i * 3 + 1] - centers[c * 3 + 1]
        val db = lab[i * 3 + 2] - centers[c * 3 + 2]
        return dl * dl + da * da + db * db
    }

    private companion object {
        const val MAX_SAMPLES = 4096
        const val FIRST_PASSES = 8
        const val LATER_PASSES = 1
        const val REUSE_DISTANCE = 0.0025f
    }
}
