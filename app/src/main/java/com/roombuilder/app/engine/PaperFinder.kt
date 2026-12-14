package com.roombuilder.app.engine

import com.roombuilder.app.model.P2
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Looks for a sheet of paper in a photo: a bright, colourless four-sided patch, clearly brighter
 * than what's around it, not cut off by the photo's edge, with a sheet's proportions allowing for
 * perspective. Only a first guess: the user drags the corners if it's off, or removes it.
 */
object PaperFinder {
    class Found(val corners: List<P2>, val score: Double)

    /** [px] is a w×h image as ARGB ints (small: a few hundred pixels across is plenty). Corners in its pixels. */
    fun find(px: IntArray, w: Int, h: Int): Found? {
        val n = w * h
        if (w < 40 || h < 40 || px.size < n) return null
        val lum = IntArray(n)
        val grey = BooleanArray(n)
        val hist = IntArray(256)
        var greyCount = 0
        for (i in 0 until n) {
            val c = px[i]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            lum[i] = (r * 299 + g * 587 + b * 114) / 1000
            // paper under warm or cool light is still nearly colourless
            if (mx > 70 && mx - mn < max(30, (mx * 0.22).toInt())) { grey[i] = true; hist[lum[i]]++; greyCount++ }
        }
        if (greyCount < n * 0.001) return null

        fun percentile(q: Double): Int {
            var acc = 0; val target = q * greyCount
            for (v in 0 until 256) { acc += hist[v]; if (acc >= target) return v }
            return 255
        }
        val levels = listOf(0.6, 0.72, 0.82, 0.88, 0.92, 0.95, 0.97, 0.985, 0.993).map { percentile(it) }.distinct()

        val label = IntArray(n)
        val queue = IntArray(n)
        val rowMin = IntArray(h); val rowMax = IntArray(h)
        val colMin = IntArray(w); val colMax = IntArray(w)
        var best: Found? = null
        var stamp = 0
        for (t in levels) {
            stamp++
            for (start in 0 until n) {
                if (!grey[start] || lum[start] < t || label[start] == stamp) continue
                // flood fill one bright patch
                var head = 0; var tail = 0
                queue[tail++] = start; label[start] = stamp
                var border = false
                var sum = 0L
                while (head < tail) {
                    val i = queue[head++]
                    sum += lum[i]
                    val x = i % w; val y = i / w
                    if (x == 0 || y == 0 || x == w - 1 || y == h - 1) border = true
                    if (x > 0) { val j = i - 1; if (label[j] != stamp && grey[j] && lum[j] >= t) { label[j] = stamp; queue[tail++] = j } }
                    if (x < w - 1) { val j = i + 1; if (label[j] != stamp && grey[j] && lum[j] >= t) { label[j] = stamp; queue[tail++] = j } }
                    if (y > 0) { val j = i - w; if (label[j] != stamp && grey[j] && lum[j] >= t) { label[j] = stamp; queue[tail++] = j } }
                    if (y < h - 1) { val j = i + w; if (label[j] != stamp && grey[j] && lum[j] >= t) { label[j] = stamp; queue[tail++] = j } }
                }
                val count = tail
                if (border || count < n * 0.0012 || count > n * 0.3) continue
                val f = judge(queue, count, sum.toDouble() / count, w, h, lum, rowMin, rowMax, colMin, colMax) ?: continue
                if (best == null || f.score > best.score) best = f
            }
        }
        return best
    }

    private fun judge(
        pix: IntArray, count: Int, inside: Double, w: Int, h: Int, lum: IntArray,
        rowMin: IntArray, rowMax: IntArray, colMin: IntArray, colMax: IntArray,
    ): Found? {
        var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
        for (k in 0 until count) { val i = pix[k]; val x = i % w; val y = i / w; x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
        for (y in y0..y1) { rowMin[y] = Int.MAX_VALUE; rowMax[y] = -1 }
        for (x in x0..x1) { colMin[x] = Int.MAX_VALUE; colMax[x] = -1 }
        for (k in 0 until count) {
            val i = pix[k]; val x = i % w; val y = i / w
            if (x < rowMin[y]) rowMin[y] = x; if (x > rowMax[y]) rowMax[y] = x
            if (y < colMin[x]) colMin[x] = y; if (y > colMax[x]) colMax[x] = y
        }
        // the patch with any holes (print, a logo) filled in
        var filled = 0.0
        val hullPts = ArrayList<DoubleArray>()
        val edge = ArrayList<DoubleArray>()
        for (y in y0..y1) {
            if (rowMax[y] < 0) continue
            filled += rowMax[y] - rowMin[y] + 1
            hullPts += doubleArrayOf(rowMin[y].toDouble(), y.toDouble()); hullPts += doubleArrayOf(rowMin[y].toDouble(), y + 1.0)
            hullPts += doubleArrayOf(rowMax[y] + 1.0, y.toDouble()); hullPts += doubleArrayOf(rowMax[y] + 1.0, y + 1.0)
            edge += doubleArrayOf(rowMin[y].toDouble(), y + 0.5); edge += doubleArrayOf(rowMax[y] + 1.0, y + 0.5)
        }
        for (x in x0..x1) {
            if (colMax[x] < 0) continue
            edge += doubleArrayOf(x + 0.5, colMin[x].toDouble()); edge += doubleArrayOf(x + 0.5, colMax[x] + 1.0)
        }
        val hull = hull(hullPts)
        if (hull.size < 4) return null
        val quad = bestQuad(hull) ?: return null
        val qa = area(quad)
        if (qa <= 0) return null
        val fill = filled / qa
        if (fill < 0.86 || fill > 1.12) return null
        if (qa / area(hull) < 0.9) return null

        val sides = (0 until 4).map { d(quad[it], quad[(it + 1) % 4]) }
        if (sides.min() < 8) return null
        for (k in 0 until 4) {
            val a = quad[(k + 3) % 4]; val b = quad[k]; val c = quad[(k + 1) % 4]
            val ang = angle(a, b, c)
            if (ang < 40 || ang > 140) return null
        }
        val pairA = (sides[0] + sides[2]) / 2; val pairB = (sides[1] + sides[3]) / 2
        val ratio = max(pairA, pairB) / min(pairA, pairB)
        if (ratio > 2.8) return null

        // brighter than its surroundings: a sheet on a white wall still stands out a little
        val cx = quad.sumOf { it[0] } / 4; val cy = quad.sumOf { it[1] } / 4
        val off = max(3.0, 0.08 * sides.average())
        var outSum = 0.0; var outN = 0
        for (k in 0 until 4) {
            val a = quad[k]; val b = quad[(k + 1) % 4]
            val mx = (a[0] + b[0]) / 2; val my = (a[1] + b[1]) / 2
            var nx = -(b[1] - a[1]); var ny = b[0] - a[0]
            val nl = hypot(nx, ny); nx /= nl; ny /= nl
            if ((mx - cx) * nx + (my - cy) * ny < 0) { nx = -nx; ny = -ny }
            for (s in 1..19) {
                val tt = s / 20.0
                val x = (a[0] + (b[0] - a[0]) * tt + nx * off).toInt(); val y = (a[1] + (b[1] - a[1]) * tt + ny * off).toInt()
                if (x in 0 until w && y in 0 until h) { outSum += lum[y * w + x]; outN++ }
            }
        }
        if (outN < 20) return null
        val contrast = inside - outSum / outN
        if (contrast < 14) return null

        val corners = refine(quad, edge)
        val shape = kotlin.math.exp(-abs(ln(ratio / 1.414)))
        val score = sqrt(qa) * (1 - abs(1 - fill)) * min(contrast, 60.0) / 60 * (0.5 + 0.5 * shape)
        return Found(corners.map { P2(it[0].toFloat(), it[1].toFloat()) }, score)
    }

    /** Straight lines through each side's edge pixels, meeting at sharper corners than the pixel outline. */
    private fun refine(quad: List<DoubleArray>, edge: List<DoubleArray>): List<DoubleArray> {
        val lines = (0 until 4).map { k ->
            val a = quad[k]; val b = quad[(k + 1) % 4]
            val len = d(a, b)
            val ux = (b[0] - a[0]) / len; val uy = (b[1] - a[1]) / len
            val near = edge.filter { p ->
                val px = p[0] - a[0]; val py = p[1] - a[1]
                val t = (px * ux + py * uy) / len
                t in 0.12..0.88 && abs(px * uy - py * ux) < 2.5
            }
            if (near.size < 5) doubleArrayOf(a[0], a[1], ux, uy) else fitLine(near)
        }
        return (0 until 4).map { k ->
            val p = intersect(lines[(k + 3) % 4], lines[k]) ?: return quad
            if (d(p, quad[k]) > 6) return quad
            p
        }
    }

    /** Line through points (total least squares): point and unit direction. */
    private fun fitLine(pts: List<DoubleArray>): DoubleArray {
        val mx = pts.sumOf { it[0] } / pts.size; val my = pts.sumOf { it[1] } / pts.size
        var sxx = 0.0; var sxy = 0.0; var syy = 0.0
        for (p in pts) { val dx = p[0] - mx; val dy = p[1] - my; sxx += dx * dx; sxy += dx * dy; syy += dy * dy }
        val theta = 0.5 * kotlin.math.atan2(2 * sxy, sxx - syy)
        return doubleArrayOf(mx, my, kotlin.math.cos(theta), kotlin.math.sin(theta))
    }

    private fun intersect(l1: DoubleArray, l2: DoubleArray): DoubleArray? {
        val den = l1[2] * l2[3] - l1[3] * l2[2]
        if (abs(den) < 1e-6) return null
        val t = ((l2[0] - l1[0]) * l2[3] - (l2[1] - l1[1]) * l2[2]) / den
        return doubleArrayOf(l1[0] + t * l1[2], l1[1] + t * l1[3])
    }

    /** Convex hull, counter-clockwise (monotone chain). */
    private fun hull(pts: List<DoubleArray>): List<DoubleArray> {
        val p = pts.sortedWith(compareBy({ it[0] }, { it[1] }))
        if (p.size < 3) return p
        fun cross(o: DoubleArray, a: DoubleArray, b: DoubleArray) = (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])
        val lower = ArrayList<DoubleArray>()
        for (q in p) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1); lower += q }
        val upper = ArrayList<DoubleArray>()
        for (q in p.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1); upper += q }
        lower.removeAt(lower.size - 1); upper.removeAt(upper.size - 1)
        return lower + upper
    }

    /** The largest four-cornered shape on the hull: start from the extreme corners, then improve each in turn. */
    private fun bestQuad(hull: List<DoubleArray>): List<DoubleArray>? {
        val m = hull.size
        if (m < 4) return null
        val idx = intArrayOf(
            hull.indices.minBy { hull[it][0] + hull[it][1] }, hull.indices.maxBy { hull[it][0] - hull[it][1] },
            hull.indices.maxBy { hull[it][0] + hull[it][1] }, hull.indices.minBy { hull[it][0] - hull[it][1] },
        ).sorted().toIntArray()
        if (idx.distinct().size < 4) return null
        fun quadArea(ix: IntArray) = area(ix.map { hull[it] })
        var improved = true; var passes = 0
        while (improved && passes++ < 12) {
            improved = false
            for (k in 0 until 4) {
                val prev = idx[(k + 3) % 4]; val next = idx[(k + 1) % 4]
                var bestI = idx[k]; var bestA = quadArea(idx)
                var j = (prev + 1) % m
                while (j != next) {
                    val trial = idx.copyOf().also { it[k] = j }
                    val a = quadArea(trial)
                    if (a > bestA + 1e-9) { bestA = a; bestI = j }
                    j = (j + 1) % m
                }
                if (bestI != idx[k]) { idx[k] = bestI; improved = true }
            }
        }
        return idx.map { hull[it] }
    }

    private fun area(p: List<DoubleArray>): Double {
        var s = 0.0
        for (i in p.indices) { val a = p[i]; val b = p[(i + 1) % p.size]; s += a[0] * b[1] - b[0] * a[1] }
        return abs(s) / 2
    }

    private fun d(a: DoubleArray, b: DoubleArray) = hypot(a[0] - b[0], a[1] - b[1])

    private fun angle(a: DoubleArray, b: DoubleArray, c: DoubleArray): Double {
        val ux = a[0] - b[0]; val uy = a[1] - b[1]; val vx = c[0] - b[0]; val vy = c[1] - b[1]
        val cos = (ux * vx + uy * vy) / (hypot(ux, uy) * hypot(vx, vy))
        return Math.toDegrees(acos(cos.coerceIn(-1.0, 1.0)))
    }
}
