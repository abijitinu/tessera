// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.engine

/** Bowyer–Watson triangulation, as in Tessera. [p] is x0, y0, x1, y1, … Returns vertex index triples. */
internal fun delaunay(p: DoubleArray): List<IntArray> {
    val n = p.size / 2
    if (n < 3) return emptyList()
    var minX = Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    for (i in 0 until n) {
        minX = minOf(minX, p[2 * i]); maxX = maxOf(maxX, p[2 * i])
        minY = minOf(minY, p[2 * i + 1]); maxY = maxOf(maxY, p[2 * i + 1])
    }
    val dm = maxOf(maxX - minX, maxY - minY) * 20
    val mx = (minX + maxX) / 2
    val my = (minY + maxY) / 2
    val x = p.copyOf(p.size + 6)
    x[2 * n] = mx - dm; x[2 * n + 1] = my - dm
    x[2 * n + 2] = mx; x[2 * n + 3] = my + dm
    x[2 * n + 4] = mx + dm; x[2 * n + 5] = my - dm

    class Tri(val a: Int, val b: Int, val c: Int) {
        val cx: Double
        val cy: Double
        val r2: Double

        init {
            val ax = x[2 * a]; val ay = x[2 * a + 1]
            val bx = x[2 * b]; val by = x[2 * b + 1]
            val qx = x[2 * c]; val qy = x[2 * c + 1]
            val d = (2 * (ax * (by - qy) + bx * (qy - ay) + qx * (ay - by))).let { if (it == 0.0) 1e-9 else it }
            cx = ((ax * ax + ay * ay) * (by - qy) + (bx * bx + by * by) * (qy - ay) + (qx * qx + qy * qy) * (ay - by)) / d
            cy = ((ax * ax + ay * ay) * (qx - bx) + (bx * bx + by * by) * (ax - qx) + (qx * qx + qy * qy) * (bx - ax)) / d
            r2 = (ax - cx) * (ax - cx) + (ay - cy) * (ay - cy)
        }
    }

    var tris = ArrayList<Tri>().apply { add(Tri(n, n + 1, n + 2)) }
    for (i in 0 until n) {
        val px = x[2 * i]
        val py = x[2 * i + 1]
        val keep = ArrayList<Tri>(tris.size + 4)
        // An edge seen twice is inside the hole and goes; an edge seen once is on its rim.
        val edges = LinkedHashMap<Long, IntArray?>()
        for (t in tris) {
            if ((px - t.cx) * (px - t.cx) + (py - t.cy) * (py - t.cy) < t.r2) {
                for ((u, v) in arrayOf(t.a to t.b, t.b to t.c, t.c to t.a)) {
                    val key = minOf(u, v).toLong() shl 32 or maxOf(u, v).toLong()
                    edges[key] = if (edges.containsKey(key)) null else intArrayOf(u, v)
                }
            } else {
                keep.add(t)
            }
        }
        for (e in edges.values) if (e != null) keep.add(Tri(e[0], e[1], i))
        tris = keep
    }
    return tris.filter { it.a < n && it.b < n && it.c < n }.map { intArrayOf(it.a, it.b, it.c) }
}
