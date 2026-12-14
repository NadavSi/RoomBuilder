package com.roombuilder.app.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.roombuilder.app.engine.CameraPose
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.RoomSettings
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The orbit camera of the 3D room view. Zooming in far enough takes it inside the room. */
data class RoomView(val yawDeg: Float = 0f, val pitchDeg: Float = 18f, val zoom: Float = 1f)

/** A photo the room is textured from: where its camera stood (in the shared reference's plane) and its size in pixels. */
class RoomSource(val pose: CameraPose, val w: Int, val h: Int)

/**
 * The room as a box (back wall, side walls, floor, ceiling), each surface cut into tiles, each tile
 * textured from the photo that sees it largest, with the build standing in it.
 *
 * World coordinates, mm: x right along the back wall, y up from the floor, z out from the back wall
 * into the room. The main photo's reference plane is the back wall: plane (X, Y, Z) ↔ world
 * (X, floorV − Y, −Z), where [floorV] is the floor line's Y on that plane.
 */
class RoomScene(
    val plan: BuildPlan,
    val placement: PhotoPlacement,
    val room: RoomSettings,
    val floorV: Double,
    val sources: List<RoomSource>,
) {
    /** One tile: corners in world mm, the photo it's taken from (−1 for none), and those corners in that photo's pixels. */
    class Tile(val corners: Array<DoubleArray>, val src: Int, val photoPts: FloatArray)

    /** A face of the room box. It shows when the eye is on its inner side along [axis]. */
    class Wall(val name: String, val axis: Int, val at: Double, val inward: Int, val corners: Array<DoubleArray>, val tiles: List<Tile>, val baseColor: Int) {
        fun facing(eye: DoubleArray) = (eye[axis] - at) * inward > 0
    }

    val x0 = room.centerMm - room.widthMm / 2
    val x1 = room.centerMm + room.widthMm / 2

    fun toWorld(p: DoubleArray) = doubleArrayOf(p[0], floorV - p[1], -p[2])
    fun toPlane(w: DoubleArray) = doubleArrayOf(w[0], floorV - w[1], -w[2])

    val walls: List<Wall> = run {
        val w = room.widthMm; val h = room.heightMm; val d = room.depthMm
        fun v(x: Double, y: Double, z: Double) = doubleArrayOf(x, y, z)
        listOf(
            // name, axis, at, inward, origin, u, v
            Triple("Back wall", Triple(2, 0.0, 1), Triple(v(x0, 0.0, 0.0), v(w, 0.0, 0.0), v(0.0, h, 0.0))) to Color.rgb(236, 231, 222),
            Triple("Floor", Triple(1, 0.0, 1), Triple(v(x0, 0.0, 0.0), v(w, 0.0, 0.0), v(0.0, 0.0, d))) to Color.rgb(196, 178, 150),
            Triple("Ceiling", Triple(1, h, -1), Triple(v(x0, h, 0.0), v(w, 0.0, 0.0), v(0.0, 0.0, d))) to Color.rgb(246, 244, 239),
            Triple("Left wall", Triple(0, x0, 1), Triple(v(x0, 0.0, 0.0), v(0.0, 0.0, d), v(0.0, h, 0.0))) to Color.rgb(228, 223, 214),
            Triple("Right wall", Triple(0, x1, -1), Triple(v(x1, 0.0, 0.0), v(0.0, 0.0, d), v(0.0, h, 0.0))) to Color.rgb(228, 223, 214),
        ).map { (def, color) ->
            val (name, side, geo) = def
            val (o, u, vv) = geo
            fun at(s: Double, t: Double) = DoubleArray(3) { o[it] + u[it] * s + vv[it] * t }
            val nu = ceil(len(u) / TILE_MM).toInt().coerceIn(1, MAX_TILES)
            val nv = ceil(len(vv) / TILE_MM).toInt().coerceIn(1, MAX_TILES)
            val tiles = ArrayList<Tile>(nu * nv)
            for (j in 0 until nv) for (i in 0 until nu) {
                val c = arrayOf(
                    at(i.toDouble() / nu, j.toDouble() / nv), at((i + 1.0) / nu, j.toDouble() / nv),
                    at((i + 1.0) / nu, (j + 1.0) / nv), at(i.toDouble() / nu, (j + 1.0) / nv),
                )
                tiles += pickSource(c, side.first, side.second, side.third)
            }
            Wall(name, side.first, side.second, side.third, arrayOf(at(0.0, 0.0), at(1.0, 0.0), at(1.0, 1.0), at(0.0, 1.0)), tiles, color)
        }
    }

    /** The photo that shows this tile biggest, whole and from the room's side; or none. */
    private fun pickSource(c: Array<DoubleArray>, axis: Int, at: Double, inward: Int): Tile {
        var best = -1; var bestArea = 0.0; var bestPts: FloatArray? = null
        sources.forEachIndexed { si, s ->
            val eye = toWorld(s.pose.eye)
            if ((eye[axis] - at) * inward <= 0) return@forEachIndexed
            val pts = FloatArray(8)
            for (k in 0 until 4) {
                val p = toPlane(c[k])
                val px = s.pose.project(p[0], p[1], p[2]) ?: return@forEachIndexed
                val mx = s.w * 0.01f; val my = s.h * 0.01f
                if (px.x < -mx || px.x > s.w + mx || px.y < -my || px.y > s.h + my) return@forEachIndexed
                pts[k * 2] = px.x; pts[k * 2 + 1] = px.y
            }
            val area = abs(shoelace(pts))
            if (area > bestArea) { best = si; bestArea = area; bestPts = pts }
        }
        return Tile(c, best, bestPts ?: FloatArray(8))
    }

    /** How much of the room the photos cover, 0..1, by tile count. */
    fun coverage(): Float {
        val all = walls.flatMap { it.tiles }
        return if (all.isEmpty()) 0f else all.count { it.src >= 0 }.toFloat() / all.size
    }

    // ---- camera ----

    inner class Cam(v: RoomView, rect: RectF) {
        val tx = room.centerMm; val ty = room.heightMm * 0.4; val tz = room.depthMm * 0.4
        private val diag = sqrt(room.widthMm * room.widthMm + room.heightMm * room.heightMm + room.depthMm * room.depthMm)
        val dist = diag * 1.15 / v.zoom
        val f = min(rect.width(), rect.height()) * 0.95
        val ox = rect.centerX(); val oy = rect.centerY()
        private val cyw = cos(Math.toRadians(v.yawDeg.toDouble())); private val syw = sin(Math.toRadians(v.yawDeg.toDouble()))
        private val cp = cos(Math.toRadians(v.pitchDeg.toDouble())); private val sp = sin(Math.toRadians(v.pitchDeg.toDouble()))
        val eye = doubleArrayOf(tx - dist * cp * syw, ty + dist * sp, tz + dist * cp * cyw)

        /** Screen x, y and distance in front of the eye; null when the point is behind (or too close to) it. */
        fun project(w: DoubleArray): FloatArray? {
            val x = w[0] - tx; val y = w[1] - ty; val z = w[2] - tz
            val x1 = x * cyw + z * syw
            val z1 = -x * syw + z * cyw
            val yc = y * cp - z1 * sp
            val zc = y * sp + z1 * cp
            val depth = dist - zc
            if (depth < NEAR_MM) return null
            return floatArrayOf((ox + x1 * f / depth).toFloat(), (oy - yc * f / depth).toFloat(), depth.toFloat())
        }
    }

    // ---- drawing ----

    private var colorCache: Pair<List<Bitmap?>, IntArray>? = null

    /** Each wall's plain colour where no photo shows it: the average of what the photos show of it. */
    private fun wallColors(tex: List<Bitmap?>): IntArray {
        colorCache?.let { (t, c) -> if (t == tex) return c }
        val out = IntArray(walls.size) { i ->
            var r = 0L; var g = 0L; var b = 0L; var n = 0
            for (t in walls[i].tiles) {
                if (t.src < 0) continue
                val bm = tex.getOrNull(t.src) ?: continue
                val k = bm.width.toFloat() / sources[t.src].w
                val px = ((t.photoPts[0] + t.photoPts[2] + t.photoPts[4] + t.photoPts[6]) / 4 * k).toInt().coerceIn(0, bm.width - 1)
                val py = ((t.photoPts[1] + t.photoPts[3] + t.photoPts[5] + t.photoPts[7]) / 4 * k).toInt().coerceIn(0, bm.height - 1)
                val c = bm.getPixel(px, py)
                r += Color.red(c); g += Color.green(c); b += Color.blue(c); n++
            }
            if (n < 3) walls[i].baseColor else Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        }
        colorCache = tex to out
        return out
    }

    /**
     * Draws the room and the build. [tex] holds each source's photo (already cleaned of erased
     * objects), at any scale; null draws that source's tiles in plain colour.
     */
    fun draw(canvas: Canvas, rect: RectF, v: RoomView, tex: List<Bitmap?>, opacity: Float = 1f, density: Float = 1f) {
        val cam = Cam(v, rect)
        canvas.save()
        canvas.clipRect(rect)
        canvas.drawColor(Color.rgb(247, 244, 238))
        val colors = wallColors(tex)
        val shaders = tex.map { bm -> bm?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) } }
        val texPaint = Paint().apply { isFilterBitmap = true; isAntiAlias = false }
        val flat = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
        val path = Path()
        val m = Matrix()
        val src = FloatArray(8); val dst = FloatArray(8)

        walls.forEachIndexed { wi, wall ->
            if (!wall.facing(cam.eye)) return@forEachIndexed
            for (t in wall.tiles) {
                var ok = true
                for (k in 0 until 4) {
                    val p = cam.project(t.corners[k])
                    if (p == null) { ok = false; break }
                    dst[k * 2] = p[0]; dst[k * 2 + 1] = p[1]
                }
                if (!ok) continue
                path.reset(); path.moveTo(dst[0], dst[1]); path.lineTo(dst[2], dst[3]); path.lineTo(dst[4], dst[5]); path.lineTo(dst[6], dst[7]); path.close()
                val sh = if (t.src >= 0) shaders.getOrNull(t.src) else null
                val bm = if (t.src >= 0) tex.getOrNull(t.src) else null
                if (sh != null && bm != null) {
                    val k = bm.width.toFloat() / sources[t.src].w
                    for (i in 0 until 8) src[i] = t.photoPts[i] * k
                    if (m.setPolyToPoly(src, 0, dst, 0, 4)) {
                        sh.setLocalMatrix(m)
                        texPaint.shader = sh
                        canvas.drawPath(path, texPaint)
                        continue
                    }
                }
                flat.color = colors[wi]
                canvas.drawPath(path, flat)
            }
        }
        // the room's edges, so its shape reads even where the photos are plain
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * density; color = Color.argb(90, 60, 50, 40) }
        for (wall in walls) {
            if (!wall.facing(cam.eye)) continue
            val pts = wall.corners.map { cam.project(it) }
            if (pts.any { it == null }) continue
            path.reset(); path.moveTo(pts[0]!![0], pts[0]!![1]); for (k in 1 until 4) path.lineTo(pts[k]!![0], pts[k]!![1]); path.close()
            canvas.drawPath(path, edge)
        }
        drawBuild(canvas, cam, opacity, density)
        canvas.restore()
    }

    private fun drawBuild(canvas: Canvas, cam: Cam, opacity: Float, density: Float) {
        val boxes = plan.placed()
        if (boxes.isEmpty()) return
        fun scr(x: Double, y: Double, z: Double) = cam.project(toWorld(placement.toPlane(x, y, z)))
        val alpha = (opacity * 255).toInt().coerceIn(0, 255)
        val path = Path()
        // a soft shadow under it
        boxes.bounds()?.let { b ->
            val pad = 40.0
            val sh = listOf(
                scr(b.minX - pad, b.minY, b.minZ), scr(b.maxX + pad, b.minY, b.minZ),
                scr(b.maxX + pad, b.minY, b.maxZ + pad), scr(b.minX - pad, b.minY, b.maxZ + pad),
            )
            if (sh.all { it != null }) {
                path.moveTo(sh[0]!![0], sh[0]!![1]); for (k in 1 until 4) path.lineTo(sh[k]!![0], sh[k]!![1]); path.close()
                canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((alpha * 0.25f).toInt(), 0, 0, 0) })
            }
        }
        val n = boxes.size
        val px = Array(n) { i ->
            val q = boxes[i].box
            Array(8) { k -> scr(if (k and 1 == 0) q.x else q.x + q.w, if (k and 2 == 0) q.y else q.y + q.h, if (k and 4 == 0) q.z else q.z + q.d) }
        }
        val sb = Array(n) { i ->
            val ps = px[i].filterNotNull()
            if (ps.isEmpty()) floatArrayOf(0f, 0f, 0f, 0f)
            else floatArrayOf(ps.minOf { it[0] }, ps.minOf { it[1] }, ps.maxOf { it[0] }, ps.maxOf { it[1] })
        }
        val eye = placement.fromPlane(toPlane(cam.eye))
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.1f * density; color = Color.argb(alpha, 80, 57, 31); strokeJoin = Paint.Join.ROUND
        }
        for (i in Scene.backToFront(boxes, eye, sb)) {
            if (px[i].any { it == null }) continue
            val q = boxes[i].box
            val base = partColor(plan.parts[boxes[i].part])
            for (fi in 0 until 6) {
                val facing = when (fi) {
                    0 -> eye[0] < q.x; 1 -> eye[0] > q.x + q.w
                    2 -> eye[1] < q.y; 3 -> eye[1] > q.y + q.h
                    4 -> eye[2] < q.z; else -> eye[2] > q.z + q.d
                }
                if (!facing) continue
                val loop = Scene.loops[fi]
                path.reset()
                loop.forEachIndexed { j, k -> val p = px[i][k]!!; if (j == 0) path.moveTo(p[0], p[1]) else path.lineTo(p[0], p[1]) }
                path.close()
                fill.color = Scene.shade(base, fi); fill.alpha = alpha
                canvas.drawPath(path, fill)
                canvas.drawPath(path, edge)
            }
        }
    }

    companion object {
        const val TILE_MM = 200.0
        const val MAX_TILES = 30
        const val NEAR_MM = 80.0

        private fun len(v: DoubleArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        private fun shoelace(p: FloatArray): Double {
            var s = 0.0
            for (k in 0 until 4) { val j = (k + 1) % 4; s += p[k * 2].toDouble() * p[j * 2 + 1] - p[j * 2].toDouble() * p[k * 2 + 1] }
            return s / 2
        }
    }
}
