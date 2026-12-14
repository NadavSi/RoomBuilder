package com.roombuilder.app.render

import com.roombuilder.app.engine.CameraPose
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.Surface
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A face drawn into the photo: its corners in photo pixels. */
class PhotoFace(val pts: List<P2>, val color: Int, val part: Int)

/**
 * The build stood in a photo. Its bottom-centre-back sits at ([au], [av]) on the reference's plane
 * (mm). Against a wall, its back is on the wall and its bottom on the floor that meets the wall
 * there. On a floor or table it stands on that surface. Either way it can be turned on all three
 * axes about the middle of its bottom: [turnDeg] about the vertical, [tiltDeg] tips the top toward
 * the camera, [leanDeg] leans the top to the right. That lets the user line it up with the room when
 * the photo's perspective isn't quite what the reference suggests.
 */
class PhotoPlacement(
    val plan: BuildPlan, val pose: CameraPose, val surface: Surface,
    val au: Double, val av: Double, val turnDeg: Double = 0.0,
    val tiltDeg: Double = 0.0, val leanDeg: Double = 0.0,
    /** How far it stands off its surface, mm: out from the wall, or up off the floor. */
    val offsetMm: Double = 0.0,
) {
    private val boxes = plan.placed()
    private val b = boxes.bounds()
    private val midX = b?.let { (it.minX + it.maxX) / 2 } ?: 0.0

    /** Build → turned build, row-major: lean (about z), then tilt (about x), then turn (about y). */
    private val rot: DoubleArray = run {
        val cl = cos(Math.toRadians(leanDeg)); val sl = sin(Math.toRadians(leanDeg))
        val ct = cos(Math.toRadians(tiltDeg)); val st = sin(Math.toRadians(tiltDeg))
        val cy = cos(Math.toRadians(turnDeg)); val sy = sin(Math.toRadians(turnDeg))
        // lean: x' = x cl + y sl, y' = -x sl + y cl
        val lean = doubleArrayOf(cl, sl, 0.0, -sl, cl, 0.0, 0.0, 0.0, 1.0)
        // tilt: y' = y ct - z st, z' = y st + z ct (the top comes forward)
        val tilt = doubleArrayOf(1.0, 0.0, 0.0, 0.0, ct, -st, 0.0, st, ct)
        // turn: x' = x cy + z sy, z' = -x sy + z cy
        val turn = doubleArrayOf(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy)
        mul(turn, mul(tilt, lean))
    }

    /** Front-to-back depth; the build turns about the middle of its footprint. */
    private val depth = b?.let { it.maxZ - it.minZ } ?: 0.0

    /**
     * Build mm (x right, y up, z out from the back) → plane mm (X, Y, Z into the surface).
     * Against a wall the anchor is the middle of the back's bottom edge; on a floor, the middle
     * of the footprint.
     */
    fun toPlane(x: Double, y: Double, z: Double): DoubleArray {
        val bb = b ?: return doubleArrayOf(au, av, 0.0)
        val xr = x - midX; val yr = y - bb.minY; val zr = z - bb.minZ - depth / 2
        val m = rot
        val xt = m[0] * xr + m[1] * yr + m[2] * zr
        val yt = m[3] * xr + m[4] * yr + m[5] * zr
        val zt = m[6] * xr + m[7] * yr + m[8] * zr
        return when (surface) {
            Surface.WALL -> doubleArrayOf(au + xt, av - yt, -(zt + depth / 2) - offsetMm)
            Surface.FLOOR -> doubleArrayOf(au + xt, av + zt, -yt - offsetMm)
        }
    }

    /** Plane mm → build mm. */
    fun fromPlane(p: DoubleArray): DoubleArray {
        val bb = b ?: return doubleArrayOf(0.0, 0.0, 0.0)
        val xt = p[0] - au
        val (yt, zt) = when (surface) {
            Surface.WALL -> (av - p[1]) to (-(p[2] + offsetMm) - depth / 2)
            Surface.FLOOR -> (-(p[2] + offsetMm)) to (p[1] - av)
        }
        // a rotation's inverse is its transpose
        val m = rot
        val xr = m[0] * xt + m[3] * yt + m[6] * zt
        val yr = m[1] * xt + m[4] * yt + m[7] * zt
        val zr = m[2] * xt + m[5] * yt + m[8] * zt
        return doubleArrayOf(xr + midX, yr + bb.minY, zr + depth / 2 + bb.minZ)
    }

    private fun cam(x: Double, y: Double, z: Double): DoubleArray = toPlane(x, y, z).let { pose.toCamera(it[0], it[1], it[2]) }

    /** The footprint on the floor, for a soft shadow under the build. */
    fun footprint(): List<P2>? {
        val bb = b ?: return null
        val pad = 40.0
        val corners = listOf(
            doubleArrayOf(bb.minX - pad, bb.minZ), doubleArrayOf(bb.maxX + pad, bb.minZ),
            doubleArrayOf(bb.maxX + pad, bb.maxZ + pad), doubleArrayOf(bb.minX - pad, bb.maxZ + pad),
        )
        return corners.map { (x, z) -> pose.pixel(cam(x, bb.minY, z)) ?: return null }
    }

    /** Visible faces, back to front, in photo pixels. Boxes reaching behind the camera are left out. */
    fun faces(): List<PhotoFace> {
        if (b == null) return emptyList()
        val n = boxes.size
        val camCorners = Array(n) { i ->
            val q = boxes[i].box
            Array(8) { k ->
                cam(if (k and 1 == 0) q.x else q.x + q.w, if (k and 2 == 0) q.y else q.y + q.h, if (k and 4 == 0) q.z else q.z + q.d)
            }
        }
        val px = Array(n) { i -> camCorners[i].map { pose.pixel(it) } }
        val sb = Array(n) { i ->
            val ps = px[i].filterNotNull()
            if (ps.isEmpty()) floatArrayOf(0f, 0f, 0f, 0f)
            else floatArrayOf(ps.minOf { it.x }, ps.minOf { it.y }, ps.maxOf { it.x }, ps.maxOf { it.y })
        }
        val eye = fromPlane(pose.eye)
        val out = ArrayList<PhotoFace>()
        for (i in Scene.backToFront(boxes, eye, sb)) {
            if (px[i].any { it == null }) continue
            val q = boxes[i].box
            val base = partColor(plan.parts[boxes[i].part])
            for (fi in 0 until 6) {
                // a face shows when the camera is on its outward side
                val n0 = Scene.normals[fi]
                val facing = when (fi) {
                    0 -> eye[0] < q.x; 1 -> eye[0] > q.x + q.w
                    2 -> eye[1] < q.y; 3 -> eye[1] > q.y + q.h
                    4 -> eye[2] < q.z; else -> eye[2] > q.z + q.d
                }
                if (!facing || n0.isEmpty()) continue
                out += PhotoFace(Scene.loops[fi].map { px[i][it]!! }, Scene.shade(base, fi), boxes[i].part)
            }
        }
        return out
    }

    /**
     * The room's three directions at the bottom-middle of the build, as the photo shows them:
     * right, up, and toward the camera (out of the wall, or across the floor toward you). Each is
     * a unit direction in photo pixels and how many photo pixels one mm along it covers there.
     * Null for a direction the photo can't show from here.
     */
    fun axes(): List<Pair<P2, Float>?> {
        val base = when (surface) {
            Surface.WALL -> doubleArrayOf(au, av, -offsetMm)
            Surface.FLOOR -> doubleArrayOf(au, av, -offsetMm)
        }
        val steps = when (surface) {
            Surface.WALL -> listOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, -1.0, 0.0), doubleArrayOf(0.0, 0.0, -1.0))
            Surface.FLOOR -> listOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, 0.0, -1.0), doubleArrayOf(0.0, 1.0, 0.0))
        }
        val p0 = pose.pixel(pose.toCamera(base[0], base[1], base[2])) ?: return listOf(null, null, null)
        return steps.map { d ->
            val k = 100.0
            val p1 = pose.pixel(pose.toCamera(base[0] + d[0] * k, base[1] + d[1] * k, base[2] + d[2] * k)) ?: return@map null
            val dx = p1.x - p0.x; val dy = p1.y - p0.y
            val len = kotlin.math.hypot(dx, dy)
            if (len < 1e-3f) null else P2(dx / len, dy / len) to (len / k.toFloat())
        }
    }

    /** Where the build's outline reaches in the photo, x0, y0, x1, y1; null if nothing shows. */
    fun extent(): FloatArray? {
        val pts = faces().flatMap { it.pts }
        if (pts.isEmpty()) return null
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (p in pts) { x0 = min(x0, p.x); y0 = min(y0, p.y); x1 = max(x1, p.x); y1 = max(y1, p.y) }
        return floatArrayOf(x0, y0, x1, y1)
    }

    companion object {
        private fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i ->
            val r = i / 3; val c = i % 3
            a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        }

        /** A phone is usually held at about this height, which gives a first guess at the floor. */
        const val CAMERA_HEIGHT_MM = 1400.0

        /**
         * Where the build stands before the user moves it, photo pixels: on a floor, the middle of
         * the reference; on a wall, below it where the floor would be if the phone was held at
         * [CAMERA_HEIGHT_MM].
         */
        fun defaultAnchor(sheet: com.roombuilder.app.model.PhotoSheet, toPlane: com.roombuilder.app.engine.Homography,
                          toImage: com.roombuilder.app.engine.Homography, pose: CameraPose): P2 {
            val ref = sheet.ref!!
            val q = com.roombuilder.app.engine.PhotoMath.orderQuad(ref.pts)
            val c = P2(q.sumOf { it.x.toDouble() }.toFloat() / 4, q.sumOf { it.y.toDouble() }.toFloat() / 4)
            if (ref.surface == Surface.FLOOR) return c
            val (u, _) = toPlane.map(c.x.toDouble(), c.y.toDouble())
            val (ix, iy) = toImage.map(u, pose.eye[1] + CAMERA_HEIGHT_MM)
            return if (ix.isFinite() && iy.isFinite() && ix in 0.0..sheet.w.toDouble() && iy in 0.0..sheet.h.toDouble()) P2(ix.toFloat(), iy.toFloat())
            else P2(c.x, sheet.h * 0.92f)
        }
    }
}
