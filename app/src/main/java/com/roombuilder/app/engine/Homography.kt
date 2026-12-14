package com.roombuilder.app.engine

import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoLine
import com.roombuilder.app.model.PhotoRef
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.Surface
import kotlin.math.abs
import kotlin.math.hypot

/** A 3×3 projective transform (h33 = 1), mapping one plane onto another. */
class Homography(val m: DoubleArray) {

    fun map(x: Double, y: Double): Pair<Double, Double> {
        val w = m[6] * x + m[7] * y + m[8]
        return ((m[0] * x + m[1] * y + m[2]) / w) to ((m[3] * x + m[4] * y + m[5]) / w)
    }

    fun inverse(): Homography? {
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]
        val A = e * i - f * h; val B = -(d * i - f * g); val C = d * h - e * g
        val det = a * A + b * B + c * C
        if (abs(det) < 1e-12) return null
        val inv = doubleArrayOf(
            A, -(b * i - c * h), b * f - c * e,
            B, a * i - c * g, -(a * f - c * d),
            C, -(a * h - b * g), a * e - b * d,
        ).map { it / det }
        val k = inv[8]
        if (abs(k) < 1e-12) return null
        return Homography(inv.map { it / k }.toDoubleArray())
    }

    companion object {
        /** The transform taking each src[i] to dst[i]; null if the quad is degenerate. */
        fun fromQuads(src: List<Pair<Double, Double>>, dst: List<Pair<Double, Double>>): Homography? {
            require(src.size == 4 && dst.size == 4)
            val a = Array(8) { DoubleArray(9) }
            for (k in 0 until 4) {
                val (x, y) = src[k]; val (u, v) = dst[k]
                a[2 * k] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * k + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            // Gaussian elimination with partial pivoting on the 8×8 system (last column = rhs).
            for (col in 0 until 8) {
                var piv = col
                for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
                if (abs(a[piv][col]) < 1e-10) return null
                val tmp = a[col]; a[col] = a[piv]; a[piv] = tmp
                for (r in 0 until 8) if (r != col) {
                    val f = a[r][col] / a[col][col]
                    if (f != 0.0) for (c in col until 9) a[r][c] -= f * a[col][c]
                }
            }
            val h = DoubleArray(9) { if (it < 8) a[it][8] / a[it][it] else 1.0 }
            return Homography(h)
        }
    }
}

enum class MeasureHow(val text: String) {
    TYPED("tape"),
    PLANE("perspective-corrected"),
    SCALE("scaled"),
    NONE("no scale yet"),
}

data class Measured(val mm: Double?, val how: MeasureHow)

/** Turns lines drawn on a photo into millimetres, using the photo's reference. */
object PhotoMath {
    private fun P2.d() = x.toDouble() to y.toDouble()

    /** Photo pixels → millimetres on the reference rectangle's plane (origin at its top-left corner). */
    /**
     * The corners as top-left, top-right, bottom-right, bottom-left in the photo, whichever order
     * they were dragged into. Handles dragged onto the wrong corners used to turn the plane sideways,
     * so widths read as heights.
     */
    fun orderQuad(pts: List<P2>): List<P2> {
        val cx = pts.sumOf { it.x.toDouble() } / pts.size; val cy = pts.sumOf { it.y.toDouble() } / pts.size
        // y points down in a photo, so increasing angle runs clockwise on screen
        val round = pts.sortedBy { kotlin.math.atan2(it.y - cy, it.x - cx) }
        val first = round.indices.minBy { round[it].x + round[it].y }
        return List(4) { round[(first + it) % 4] }
    }

    /**
     * The rectangle's known size, across and down as it appears in the photo. On a wall, an
     * A4 sheet picked as upright but taped sideways (or the other way) is turned to match.
     */
    fun orientedSize(ref: PhotoRef, q: List<P2>): Pair<Double, Double> {
        val w = ref.widthMm; val h = ref.heightMm
        if (ref.surface != Surface.WALL || w == h) return w to h
        fun d(a: P2, b: P2) = hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble())
        val across = d(q[0], q[1]) + d(q[3], q[2]); val down = d(q[0], q[3]) + d(q[1], q[2])
        val seen = kotlin.math.ln(across / down)
        val asIs = abs(seen - kotlin.math.ln(w / h)); val turned = abs(seen - kotlin.math.ln(h / w))
        return if (turned + 0.14 < asIs) h to w else w to h
    }

    fun imageToPlane(ref: PhotoRef): Homography? {
        if (ref.kind != RefKind.RECT || ref.pts.size != 4 || ref.widthMm <= 0 || ref.heightMm <= 0) return null
        val q = orderQuad(ref.pts)
        val (w, h) = orientedSize(ref, q)
        return Homography.fromQuads(q.map { it.d() }, listOf(0.0 to 0.0, w to 0.0, w to h, 0.0 to h))
    }


    /** Millimetres per photo pixel for a line reference. */
    fun mmPerPx(ref: PhotoRef): Double? {
        if (ref.kind != RefKind.LINE || ref.pts.size != 2 || ref.widthMm <= 0) return null
        val px = hypot((ref.pts[1].x - ref.pts[0].x).toDouble(), (ref.pts[1].y - ref.pts[0].y).toDouble())
        return if (px < 1) null else ref.widthMm / px
    }

    fun measure(sheet: PhotoSheet, line: PhotoLine): Measured {
        line.typedMm?.let { return Measured(it, MeasureHow.TYPED) }
        val ref = sheet.ref ?: return Measured(null, MeasureHow.NONE)
        imageToPlane(ref)?.let { hm ->
            val (ax, ay) = hm.map(line.a.x.toDouble(), line.a.y.toDouble())
            val (bx, by) = hm.map(line.b.x.toDouble(), line.b.y.toDouble())
            val d = hypot(bx - ax, by - ay)
            return if (d.isFinite()) Measured(d, MeasureHow.PLANE) else Measured(null, MeasureHow.NONE)
        }
        mmPerPx(ref)?.let { k ->
            val px = hypot((line.b.x - line.a.x).toDouble(), (line.b.y - line.a.y).toDouble())
            return Measured(px * k, MeasureHow.SCALE)
        }
        return Measured(null, MeasureHow.NONE)
    }
}
