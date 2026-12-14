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
import com.roombuilder.app.engine.SurfaceSynth
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.RoomSettings
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The orbit camera of the 3D room view. Zooming in far enough takes it inside the room. */
data class RoomView(val yawDeg: Float = 0f, val pitchDeg: Float = 18f, val zoom: Float = 1f)

/** A photo the room is textured from: where its camera stood (in the shared reference's plane) and its size in pixels. */
class RoomSource(val pose: CameraPose, val w: Int, val h: Int)

/** A photo's pixels for texturing: ARGB at [scale] pixels per photo pixel, and what was brushed out (true = erased). */
class SourcePixels(val px: IntArray, val w: Int, val h: Int, val scale: Float, val erased: BooleanArray?)

/** A surface's texture, square-on: [bitmap] spans the whole surface. [photographed] is the share a photo really shows. */
class SurfaceTexture(val bitmap: Bitmap, val photographed: Float, val source: Int)

/**
 * The room as a box (back wall, side walls, floor, ceiling) with the build standing in it. Each
 * surface gets one texture, straightened out of the one photo that shows most of it; whatever that
 * photo doesn't show is grown from what it does (see [SurfaceSynth]).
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
    /**
     * A face of the room box: the points origin + u·s + v·t for s, t in 0..1. It shows when the eye
     * is on its inner side along [axis].
     */
    class Wall(val name: String, val axis: Int, val at: Double, val inward: Int,
               val origin: DoubleArray, val u: DoubleArray, val v: DoubleArray, val baseColor: Int) {
        fun facing(eye: DoubleArray) = (eye[axis] - at) * inward > 0
        fun point(s: Double, t: Double) = DoubleArray(3) { origin[it] + u[it] * s + v[it] * t }
        val corners get() = arrayOf(point(0.0, 0.0), point(1.0, 0.0), point(1.0, 1.0), point(0.0, 1.0))
        val widthMm get() = len(u)
        val heightMm get() = len(v)
    }

    val x0 = room.centerMm - room.widthMm / 2
    val x1 = room.centerMm + room.widthMm / 2

    fun toWorld(p: DoubleArray) = doubleArrayOf(p[0], floorV - p[1], -p[2])
    fun toPlane(w: DoubleArray) = doubleArrayOf(w[0], floorV - w[1], -w[2])

    val walls: List<Wall> = run {
        val w = room.widthMm; val h = room.heightMm; val d = room.depthMm
        fun v(x: Double, y: Double, z: Double) = doubleArrayOf(x, y, z)
        listOf(
            Wall("Back wall", 2, 0.0, 1, v(x0, 0.0, 0.0), v(w, 0.0, 0.0), v(0.0, h, 0.0), Color.rgb(236, 231, 222)),
            Wall("Floor", 1, 0.0, 1, v(x0, 0.0, 0.0), v(w, 0.0, 0.0), v(0.0, 0.0, d), Color.rgb(196, 178, 150)),
            Wall("Ceiling", 1, h, -1, v(x0, h, 0.0), v(w, 0.0, 0.0), v(0.0, 0.0, d), Color.rgb(246, 244, 239)),
            Wall("Left wall", 0, x0, 1, v(x0, 0.0, 0.0), v(0.0, 0.0, d), v(0.0, h, 0.0), Color.rgb(228, 223, 214)),
            Wall("Right wall", 0, x1, -1, v(x1, 0.0, 0.0), v(0.0, 0.0, d), v(0.0, h, 0.0), Color.rgb(228, 223, 214)),
        )
    }

    /** Where a world point shows in source photo [si], photo pixels; null if behind its camera. */
    fun photoPoint(si: Int, world: DoubleArray): P2? {
        val p = toPlane(world)
        return sources[si].pose.project(p[0], p[1], p[2])
    }

    /** Texture size for a wall, texels across and up: about 4 mm a texel, at most [MAX_TEX] on the long side. */
    fun textureSize(wall: Wall): Pair<Int, Int> {
        val mmPer = maxOf(MM_PER_TEXEL, maxOf(wall.widthMm, wall.heightMm) / MAX_TEX)
        return ceil(wall.widthMm / mmPer).toInt().coerceAtLeast(8) to ceil(wall.heightMm / mmPer).toInt().coerceAtLeast(8)
    }

    /**
     * Each wall's texture. Slow (a second or so): call off the main thread. [photos] holds each
     * source's pixels, or null to leave it out.
     */
    fun buildTextures(photos: List<SourcePixels?>): List<SurfaceTexture> = walls.map { wall ->
        val (tw, th) = textureSize(wall)
        fun sample(si: Int, s: Double, t: Double, sp: SourcePixels): Int? {
            val src = sources[si]
            val eye = toWorld(src.pose.eye)
            if ((eye[wall.axis] - wall.at) * wall.inward <= 0) return null
            val q = photoPoint(si, wall.point(s, t)) ?: return null
            val x = q.x * sp.scale; val y = q.y * sp.scale
            if (x < 0f || y < 0f || x > sp.w - 1f || y > sp.h - 1f) return null
            val ix = x.toInt().coerceAtMost(sp.w - 2); val iy = y.toInt().coerceAtMost(sp.h - 2)
            if (sp.erased != null && sp.erased[(y.toInt()) * sp.w + x.toInt()]) return null
            return bilinear(sp.px, sp.w, ix, iy, x - ix, y - iy)
        }
        // the photo that shows most of this wall, judged on a coarse grid
        var best = -1; var bestN = 0
        photos.forEachIndexed { si, sp ->
            sp ?: return@forEachIndexed
            var n = 0
            for (j in 0 until 24) for (i in 0 until 24) if (sample(si, (i + 0.5) / 24, (j + 0.5) / 24, sp) != null) n++
            if (n > bestN) { best = si; bestN = n }
        }
        val px = IntArray(tw * th)
        val valid = BooleanArray(tw * th)
        if (best >= 0) {
            val sp = photos[best]!!
            for (j in 0 until th) for (i in 0 until tw) {
                // texture rows run top-down; t runs up the wall (or out from it on the floor and ceiling)
                val c = sample(best, (i + 0.5) / tw, 1 - (j + 0.5) / th, sp) ?: continue
                px[j * tw + i] = c; valid[j * tw + i] = true
            }
        }
        val nValid = valid.count { it }
        val filled = SurfaceSynth.fill(px, tw, th, valid, wall.baseColor or (0xFF shl 24))
        SurfaceTexture(Bitmap.createBitmap(filled, tw, th, Bitmap.Config.ARGB_8888), nValid.toFloat() / (tw * th), best)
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

    /**
     * Draws the room and the build. [tex] holds each wall's texture (from [buildTextures]); a
     * missing one is drawn in the wall's plain colour.
     */
    fun draw(canvas: Canvas, rect: RectF, v: RoomView, tex: List<SurfaceTexture?>, opacity: Float = 1f, density: Float = 1f) {
        val cam = Cam(v, rect)
        canvas.save()
        canvas.clipRect(rect)
        canvas.drawColor(Color.rgb(247, 244, 238))
        val texPaint = Paint().apply { isFilterBitmap = true; isAntiAlias = false }
        val flat = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
        val path = Path()
        val m = Matrix()
        val src = FloatArray(8); val dst = FloatArray(8)

        walls.forEachIndexed { wi, wall ->
            if (!wall.facing(cam.eye)) return@forEachIndexed
            val t = tex.getOrNull(wi)
            val shader = t?.let { BitmapShader(it.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            val tw = t?.bitmap?.width ?: 1; val th = t?.bitmap?.height ?: 1
            // in pieces, so a wall reaching behind the eye still draws the part in front of it
            val n = DRAW_SPLIT
            for (j in 0 until n) for (i in 0 until n) {
                val s0 = i.toDouble() / n; val s1 = (i + 1.0) / n; val t0 = j.toDouble() / n; val t1 = (j + 1.0) / n
                val st = arrayOf(s0 to t0, s1 to t0, s1 to t1, s0 to t1)
                var ok = true
                for (k in 0 until 4) {
                    val p = cam.project(wall.point(st[k].first, st[k].second))
                    if (p == null) { ok = false; break }
                    dst[k * 2] = p[0]; dst[k * 2 + 1] = p[1]
                    src[k * 2] = (st[k].first * tw).toFloat(); src[k * 2 + 1] = ((1 - st[k].second) * th).toFloat()
                }
                if (!ok) continue
                path.reset(); path.moveTo(dst[0], dst[1]); path.lineTo(dst[2], dst[3]); path.lineTo(dst[4], dst[5]); path.lineTo(dst[6], dst[7]); path.close()
                if (shader != null && m.setPolyToPoly(src, 0, dst, 0, 4)) {
                    shader.setLocalMatrix(m)
                    texPaint.shader = shader
                    canvas.drawPath(path, texPaint)
                } else {
                    flat.color = wall.baseColor
                    canvas.drawPath(path, flat)
                }
            }
        }
        // the room's edges, so its shape reads even where the walls are plain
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
        const val MM_PER_TEXEL = 4.0
        const val MAX_TEX = 1024.0
        const val DRAW_SPLIT = 8
        const val NEAR_MM = 80.0

        fun bilinear(px: IntArray, w: Int, x: Int, y: Int, fx: Float, fy: Float): Int {
            val a = px[y * w + x]; val b = px[y * w + x + 1]; val c = px[(y + 1) * w + x]; val d = px[(y + 1) * w + x + 1]
            fun ch(v: Int, sh: Int) = (v shr sh) and 0xFF
            fun mix(sh: Int): Int {
                val top = ch(a, sh) * (1 - fx) + ch(b, sh) * fx
                val bot = ch(c, sh) * (1 - fx) + ch(d, sh) * fx
                return (top * (1 - fy) + bot * fy).toInt().coerceIn(0, 255)
            }
            return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }

        private fun len(v: DoubleArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
    }
}
