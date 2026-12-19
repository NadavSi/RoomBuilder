package com.roombuilder.app.render

import com.roombuilder.app.model.Box3
import com.roombuilder.app.model.Cut
import kotlin.math.abs

/**
 * A piece's shape as drawn: its (tilted) box with its cuts taken off. Each face is a convex polygon,
 * corners in order around it, with its outward normal (unit), in build mm.
 */
class Solid(val faces: List<SolidFace>) {
    val points: List<DoubleArray> get() = faces.flatMap { it.pts }
    val lo: DoubleArray by lazy { DoubleArray(3) { a -> faces.minOf { f -> f.pts.minOf { it[a] } } } }
    val hi: DoubleArray by lazy { DoubleArray(3) { a -> faces.maxOf { f -> f.pts.maxOf { it[a] } } } }
}

class SolidFace(val pts: List<DoubleArray>, val normal: DoubleArray) {
    /** Whether [eye] sees it from outside. */
    fun facing(eye: DoubleArray): Boolean {
        val p = pts[0]
        return (eye[0] - p[0]) * normal[0] + (eye[1] - p[1]) * normal[1] + (eye[2] - p[2]) * normal[2] > 0
    }
}

private fun axisIndex(c: Char) = when (c) { 'x' -> 0; 'y' -> 1; else -> 2 }

/**
 * The tilted box clipped by each cut's plane (keeping [Cut.keepBelow]'s side), and by the floor for a
 * sloped piece: its lower end stands on a level cut at y = 0 rather than dipping under the floor.
 */
internal fun Box3.buildSolid(): Solid {
    val c = corners()
    var faces = (0 until 6).map { f -> SolidFace(Scene.loops[f].map { c[it] }, normal(f)) }
    val all = if (tilted && c.any { it[1] < 0 }) cuts + Cut('y', 0.0, keepBelow = false) else cuts
    for (cut in all) faces = clip(faces, axisIndex(cut.axis), cut.at, cut.keepBelow)
    return Solid(faces)
}

/** Keeps the side of the plane coordinate[a] = [at] given by [below], and closes the cut with a cap face. */
private fun clip(faces: List<SolidFace>, a: Int, at: Double, below: Boolean): List<SolidFace> {
    fun inside(p: DoubleArray) = if (below) p[a] <= at + 1e-9 else p[a] >= at - 1e-9
    val out = ArrayList<SolidFace>()
    val onPlane = ArrayList<DoubleArray>()
    for (f in faces) {
        val res = ArrayList<DoubleArray>()
        val n = f.pts.size
        for (i in 0 until n) {
            val p = f.pts[i]; val q = f.pts[(i + 1) % n]
            val pin = inside(p); val qin = inside(q)
            if (pin) res += p
            if (pin != qin) {
                val t = (at - p[a]) / (q[a] - p[a])
                val x = DoubleArray(3) { k -> p[k] + (q[k] - p[k]) * t }.also { it[a] = at }
                res += x; onPlane += x
            }
        }
        // drop repeats and slivers
        val clean = res.filterIndexed { i, p -> val q = res[(i + 1) % res.size]; dist(p, q) > 1e-6 }
        if (clean.size >= 3) out += SolidFace(clean, f.normal)
        res.filter { abs(it[a] - at) < 1e-9 }.forEach { onPlane += it }
    }
    if (out.size == faces.size && onPlane.isEmpty()) return out
    // the cap: the points on the plane, in order around their middle
    val pts = onPlane.fold(ArrayList<DoubleArray>()) { acc, p -> if (acc.none { dist(it, p) < 1e-6 }) acc += p; acc }
    if (pts.size >= 3) {
        val u = (a + 1) % 3; val v = (a + 2) % 3
        val mu = pts.sumOf { it[u] } / pts.size; val mv = pts.sumOf { it[v] } / pts.size
        val normal = DoubleArray(3).also { it[a] = if (below) 1.0 else -1.0 }
        // anticlockwise seen from outside: from +a that's increasing angle in (u, v)
        val sorted = pts.sortedBy { kotlin.math.atan2(it[v] - mv, it[u] - mu) }
        out += SolidFace(if (below) sorted else sorted.reversed(), normal)
    }
    return out
}

private fun dist(p: DoubleArray, q: DoubleArray) = kotlin.math.sqrt((p[0] - q[0]).let { it * it } + (p[1] - q[1]).let { it * it } + (p[2] - q[2]).let { it * it })

private val solids = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Box3, Solid>())

/** The shape the piece is drawn as, worked out once per box. */
fun Box3.solid(): Solid = solids.getOrPut(this) { buildSolid() }
