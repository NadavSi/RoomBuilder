package com.roombuilder.app.engine

import com.roombuilder.app.model.P2
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Where the camera stood, worked out from the reference rectangle (a plane of known size) and the
 * lens. Coordinates are the reference's plane in mm: X along its top edge, Y down its side, Z into
 * the surface. Camera space is x right, y down, z forward, in mm; the photo in pixels.
 */
class CameraPose(
    val f: Double, val cx: Double, val cy: Double,
    /** Columns of the rotation: the plane's X, Y and Z axes in camera space. */
    val r1: DoubleArray, val r2: DoubleArray, val r3: DoubleArray,
    /** The plane's origin in camera space. */
    val t: DoubleArray,
    /** True when the lens came from the photo's EXIF rather than a typical phone's. */
    val lensKnown: Boolean,
) {
    fun toCamera(x: Double, y: Double, z: Double) = DoubleArray(3) { i -> r1[i] * x + r2[i] * y + r3[i] * z + t[i] }

    /** Photo pixel of a point given in camera space; null if it's behind the camera. */
    fun pixel(c: DoubleArray): P2? =
        if (c[2] < 50.0) null else P2((f * c[0] / c[2] + cx).toFloat(), (f * c[1] / c[2] + cy).toFloat())

    fun project(x: Double, y: Double, z: Double): P2? = pixel(toCamera(x, y, z))

    /** The camera's position in plane coordinates. */
    val eye: DoubleArray = DoubleArray(3) { i ->
        val col = when (i) { 0 -> r1; 1 -> r2; else -> r3 }
        -(col[0] * t[0] + col[1] * t[1] + col[2] * t[2])
    }

    /** Degrees between the surface's normal and the line of sight to the given plane point. 0 = seen square on. */
    fun obliquityDeg(x: Double, y: Double): Double {
        val c = toCamera(x, y, 0.0)
        val n = sqrt(c[0] * c[0] + c[1] * c[1] + c[2] * c[2])
        val cos = (c[0] * r3[0] + c[1] * r3[1] + c[2] * r3[2]) / n
        return Math.toDegrees(acos(kotlin.math.abs(cos).coerceAtMost(1.0)))
    }

    companion object {
        /** A typical phone main camera, when the photo doesn't say. */
        const val DEFAULT_FOCAL_35 = 26.0
        /** The diagonal of a 35 mm frame, which "35 mm equivalent" focal lengths are measured against. */
        private const val FRAME_DIAGONAL = 43.27

        /**
         * Decomposes plane→photo = K [r1 r2 t]. The principal point is taken as the photo's centre,
         * which phone cameras are close to.
         */
        fun from(planeToImage: Homography, w: Int, h: Int, focal35: Double?): CameraPose? {
            val f = (focal35 ?: DEFAULT_FOCAL_35) * hypot(w.toDouble(), h.toDouble()) / FRAME_DIAGONAL
            val cx = w / 2.0; val cy = h / 2.0
            val m = planeToImage.m
            fun col(j: Int) = doubleArrayOf((m[j] - cx * m[6 + j]) / f, (m[3 + j] - cy * m[6 + j]) / f, m[6 + j])
            val a = col(0); val b = col(1); val c = col(2)
            val na = norm(a); val nb = norm(b)
            if (na < 1e-12 || nb < 1e-12) return null
            var k = 2.0 / (na + nb)
            if (c[2] * k < 0) k = -k                     // the plane is in front of the camera
            val r1 = unit(a.map { it * k }.toDoubleArray())
            var r2 = b.map { it * k }.toDoubleArray()
            val d = dot(r1, r2)
            r2 = unit(DoubleArray(3) { r2[it] - d * r1[it] })
            val r3 = cross(r1, r2)
            val t = c.map { it * k }.toDoubleArray()
            return CameraPose(f, cx, cy, r1, r2, r3, t, lensKnown = focal35 != null)
        }

        private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        private fun norm(a: DoubleArray) = sqrt(dot(a, a))
        private fun unit(a: DoubleArray): DoubleArray { val n = norm(a); return DoubleArray(3) { a[it] / n } }
        private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
            a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0],
        )
    }
}
