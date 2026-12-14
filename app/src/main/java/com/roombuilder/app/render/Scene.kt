package com.roombuilder.app.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.roombuilder.app.model.Box3
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.WoodUse
import com.roombuilder.app.model.Stock
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Camera for the 3D view. Yaw turns around the vertical axis, pitch tilts to look down on it. */
data class View3D(
    val yawDeg: Float = 28f,
    val pitchDeg: Float = 16f,
    val zoom: Float = 1f,
    val xray: Boolean = false,
)

/** Every placed box of a plan, tagged with its part index (P-number − 1). */
data class PlacedBox(val part: Int, val box: Box3)

class Bounds(val minX: Double, val minY: Double, val minZ: Double, val maxX: Double, val maxY: Double, val maxZ: Double) {
    val w get() = maxX - minX
    val h get() = maxY - minY
    val d get() = maxZ - minZ
}

fun BuildPlan.placed(): List<PlacedBox> =
    parts.flatMapIndexed { i, p -> p.boxes.filter { it.w > 0 && it.h > 0 && it.d > 0 }.map { PlacedBox(i, it) } }

fun List<PlacedBox>.bounds(): Bounds? {
    if (isEmpty()) return null
    return Bounds(
        minOf { it.box.x }, minOf { it.box.y }, minOf { it.box.z },
        maxOf { it.box.x + it.box.w }, maxOf { it.box.y + it.box.h }, maxOf { it.box.z + it.box.d },
    )
}

/** The woods the 3D views colour parts by; the app keeps it in step with its settings. */
object PartColors {
    @Volatile var materials = MaterialSettings()
}

/** Base colour for a part: its wood's, if it's one of yours, else a guess from the material's name. */
fun partColor(p: Part): Int {
    val m = p.material.lowercase(); val n = p.name.lowercase()
    PartColors.materials.find(p.material, p.thicknessMm, p.stock)?.let { wood ->
        // doors in the same wood as the carcass are a shade lighter, so they read as doors
        val door = ("door" in n || "drawer front" in n) && wood.id == PartColors.materials.wood(WoodUse.BOARDS).id
        return if (door) lighten(wood.color, 0.25f) else wood.color
    }
    return when {
        p.stock == Stock.TIMBER -> Color.rgb(192, 138, 82)
        "door" in n || "drawer front" in n -> Color.rgb(230, 196, 146)
        "mdf" in m || "hardboard" in m || p.thicknessMm <= 8 -> Color.rgb(205, 186, 160)
        "melamine" in m || "white" in m -> Color.rgb(236, 234, 228)
        "oak" in m -> Color.rgb(200, 160, 105)
        "pine" in m -> Color.rgb(228, 196, 140)
        else -> Color.rgb(221, 187, 138) // plywood
    }
}

/** A face projected to the screen, far ones first. */
class Face(val pts: FloatArray, val depth: Float, val color: Int, val part: Int)

object Scene {
    // corner loops for -X, +X, -Y, +Y, -Z, +Z, with their outward normals
    internal val loops = arrayOf(
        intArrayOf(0, 2, 6, 4), intArrayOf(1, 5, 7, 3),
        intArrayOf(0, 4, 5, 1), intArrayOf(2, 3, 7, 6),
        intArrayOf(0, 1, 3, 2), intArrayOf(4, 6, 7, 5),
    )
    internal val normals = arrayOf(
        floatArrayOf(-1f, 0f, 0f), floatArrayOf(1f, 0f, 0f),
        floatArrayOf(0f, -1f, 0f), floatArrayOf(0f, 1f, 0f),
        floatArrayOf(0f, 0f, -1f), floatArrayOf(0f, 0f, 1f),
    )
    private val light = floatArrayOf(-0.35f, 0.82f, 0.55f).let { l ->
        val n = sqrt(l[0] * l[0] + l[1] * l[1] + l[2] * l[2]); floatArrayOf(l[0] / n, l[1] / n, l[2] / n)
    }

    private class Cam(b: Bounds, v: View3D, rect: RectF) {
        val cx = ((b.minX + b.maxX) / 2).toFloat()
        val cy = ((b.minY + b.maxY) / 2).toFloat()
        val cz = ((b.minZ + b.maxZ) / 2).toFloat()
        val diag = sqrt((b.w * b.w + b.h * b.h + b.d * b.d).toFloat()).coerceAtLeast(1f)
        val dist = diag * 2.4f
        val f = min(rect.width(), rect.height()) * 0.92f * dist / diag * v.zoom
        val ox = rect.centerX(); val oy = rect.centerY()
        val cyw = cos(Math.toRadians(v.yawDeg.toDouble())).toFloat(); val syw = sin(Math.toRadians(v.yawDeg.toDouble())).toFloat()
        val cp = cos(Math.toRadians(v.pitchDeg.toDouble())).toFloat(); val sp = sin(Math.toRadians(v.pitchDeg.toDouble())).toFloat()
        // declared after the angles: properties initialise in order
        /** The camera's position in world (mm) coordinates. */
        val eye: FloatArray = run {
            val y = dist * sp; val z1 = dist * cp
            floatArrayOf(cx - z1 * syw, cy + y, cz + z1 * cyw)
        }

        /** World → camera space (x right, y up, z toward the viewer). */
        fun rot(x: Float, y: Float, z: Float, out: FloatArray, o: Int) {
            val x1 = x * cyw + z * syw
            val z1 = -x * syw + z * cyw
            out[o] = x1
            out[o + 1] = y * cp - z1 * sp
            out[o + 2] = y * sp + z1 * cp
        }
        fun rotN(n: FloatArray): FloatArray { val r = FloatArray(3); rot(n[0], n[1], n[2], r, 0); return r }
        fun sx(p: FloatArray, o: Int) = ox + p[o] * f / (dist - p[o + 2])
        fun sy(p: FloatArray, o: Int) = oy - p[o + 1] * f / (dist - p[o + 2])
    }

    fun faces(plan: BuildPlan, v: View3D, rect: RectF): List<Face> {
        val boxes = plan.placed()
        val b = boxes.bounds() ?: return emptyList()
        val cam = Cam(b, v, rect)
        val rn = normals.map { cam.rotN(it) }
        val out = ArrayList<Face>(boxes.size * 6 + 1)
        val c = FloatArray(24)

        // floor slab, drawn first
        run {
            val pad = max(b.w, b.d).toFloat() * 0.12f
            val y = b.minY.toFloat() - cam.cy
            val x0 = b.minX.toFloat() - cam.cx - pad; val x1 = b.maxX.toFloat() - cam.cx + pad
            val z0 = b.minZ.toFloat() - cam.cz - pad * 0.3f; val z1 = b.maxZ.toFloat() - cam.cz + pad
            val q = FloatArray(12)
            cam.rot(x0, y, z0, q, 0); cam.rot(x1, y, z0, q, 3); cam.rot(x1, y, z1, q, 6); cam.rot(x0, y, z1, q, 9)
            val pts = FloatArray(8) { i -> if (i % 2 == 0) cam.sx(q, (i / 2) * 3) else cam.sy(q, (i / 2) * 3) }
            out += Face(pts, Float.MAX_VALUE, Color.rgb(233, 228, 218), -1)
        }

        val faceList = ArrayList<Face>()
        for (pb in drawOrder(boxes, cam)) {
            val bx = pb.box
            val xs = floatArrayOf(bx.x.toFloat() - cam.cx, (bx.x + bx.w).toFloat() - cam.cx)
            val ys = floatArrayOf(bx.y.toFloat() - cam.cy, (bx.y + bx.h).toFloat() - cam.cy)
            val zs = floatArrayOf(bx.z.toFloat() - cam.cz, (bx.z + bx.d).toFloat() - cam.cz)
            for (i in 0 until 8) cam.rot(xs[i and 1], ys[(i shr 1) and 1], zs[(i shr 2) and 1], c, i * 3)
            val base = partColor(plan.parts[pb.part])
            for (fi in 0 until 6) {
                val loop = loops[fi]
                var mx = 0f; var my = 0f; var mz = 0f
                for (k in loop) { mx += c[k * 3]; my += c[k * 3 + 1]; mz += c[k * 3 + 2] }
                mx /= 4; my /= 4; mz /= 4
                val n = rn[fi]
                val facing = n[0] * (0 - mx) + n[1] * (0 - my) + n[2] * (cam.dist - mz)
                if (!v.xray && facing <= 0) continue
                val wn = normals[fi]
                val lit = 0.62f + 0.38f * max(0f, wn[0] * light[0] + wn[1] * light[1] + wn[2] * light[2])
                val col = Color.rgb(
                    (Color.red(base) * lit).toInt().coerceIn(0, 255),
                    (Color.green(base) * lit).toInt().coerceIn(0, 255),
                    (Color.blue(base) * lit).toInt().coerceIn(0, 255),
                )
                val pts = FloatArray(8)
                loop.forEachIndexed { j, k -> pts[j * 2] = cam.sx(c, k * 3); pts[j * 2 + 1] = cam.sy(c, k * 3) }
                faceList += Face(pts, cam.dist - mz, col, pb.part)
            }
        }
        out += faceList
        return out
    }

    /**
     * Back-to-front order of the boxes. Two boxes that don't intersect are split by a plane along
     * some axis; whichever lies on the far side of it from the camera is drawn first. Only pairs that
     * overlap on screen get an ordering edge, then a topological sort; ties and any cycle fall back
     * to distance. Sorting faces by their centre alone draws inner shelves over closed doors.
     */
    private fun drawOrder(boxes: List<PlacedBox>, cam: Cam): List<PlacedBox> {
        val n = boxes.size
        val lo = Array(n) { i -> boxes[i].box.let { doubleArrayOf(it.x, it.y, it.z) } }
        val hi = Array(n) { i -> boxes[i].box.let { doubleArrayOf(it.x + it.w, it.y + it.h, it.z + it.d) } }
        // screen bounding boxes
        val sb = Array(n) { i ->
            val c = FloatArray(24)
            for (k in 0 until 8) cam.rot(
                (if (k and 1 == 0) lo[i][0] else hi[i][0]).toFloat() - cam.cx,
                (if (k and 2 == 0) lo[i][1] else hi[i][1]).toFloat() - cam.cy,
                (if (k and 4 == 0) lo[i][2] else hi[i][2]).toFloat() - cam.cz, c, k * 3,
            )
            var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            for (k in 0 until 8) {
                val x = cam.sx(c, k * 3); val y = cam.sy(c, k * 3)
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
            }
            floatArrayOf(x0, y0, x1, y1)
        }
        return backToFront(boxes, DoubleArray(3) { cam.eye[it].toDouble() }, sb).map { boxes[it] }
    }

    /**
     * The same ordering for any camera: [eye] in the boxes' own coordinates (mm), [sb] each box's
     * bounding rectangle on screen as x0, y0, x1, y1. Returns indexes into [boxes].
     */
    fun backToFront(boxes: List<PlacedBox>, eye: DoubleArray, sb: Array<FloatArray>): List<Int> {
        val n = boxes.size
        val lo = Array(n) { i -> boxes[i].box.let { doubleArrayOf(it.x, it.y, it.z) } }
        val hi = Array(n) { i -> boxes[i].box.let { doubleArrayOf(it.x + it.w, it.y + it.h, it.z + it.d) } }
        val dist = DoubleArray(n) { i ->
            val dx = (lo[i][0] + hi[i][0]) / 2 - eye[0]; val dy = (lo[i][1] + hi[i][1]) / 2 - eye[1]; val dz = (lo[i][2] + hi[i][2]) / 2 - eye[2]
            dx * dx + dy * dy + dz * dz
        }
        val after = Array(n) { ArrayList<Int>() } // after[a] = boxes that must be drawn after a
        val indeg = IntArray(n)
        val eps = 0.5
        for (a in 0 until n) for (b in a + 1 until n) {
            if (sb[a][2] <= sb[b][0] || sb[b][2] <= sb[a][0] || sb[a][3] <= sb[b][1] || sb[b][3] <= sb[a][1]) continue
            // Each separating plane with the eye on one box's side proves the other box can't hide it.
            // Only when the planes all point the same way may one box hide the other; then it goes last.
            var aSafe = false; var bSafe = false
            for (k in 0 until 3) {
                if (hi[a][k] <= lo[b][k] + eps) {           // a on the low side of b along k
                    if (eye[k] > hi[a][k]) bSafe = true      // eye beyond a: a can't hide b
                    if (eye[k] < lo[b][k]) aSafe = true      // eye before b: b can't hide a
                } else if (hi[b][k] <= lo[a][k] + eps) {    // b on the low side of a
                    if (eye[k] > hi[b][k]) aSafe = true
                    if (eye[k] < lo[a][k]) bSafe = true
                }
            }
            // bSafe only: b may hide a, so a is drawn first (and the other way round)
            val first = when {
                bSafe && !aSafe -> a
                aSafe && !bSafe -> b
                else -> continue
            }
            val second = if (first == a) b else a
            after[first] += second; indeg[second]++
        }
        val ready = java.util.PriorityQueue<Int>(compareByDescending { dist[it] })
        for (i in 0 until n) if (indeg[i] == 0) ready += i
        val order = ArrayList<Int>(n)
        val done = BooleanArray(n)
        while (order.size < n) {
            if (ready.isEmpty()) { // a cycle: release the farthest box left
                val i = (0 until n).filter { !done[it] }.maxByOrNull { dist[it] }!!
                indeg[i] = 0; ready += i
            }
            val i = ready.poll()!!
            if (done[i]) continue
            done[i] = true; order += i
            for (j in after[i]) if (!done[j] && --indeg[j] == 0) ready += j
        }
        return order
    }

    /** A face's colour: the part's colour lit from the upper left, by the face's index in [normals]. */
    fun shade(base: Int, face: Int): Int {
        val wn = normals[face]
        val lit = 0.62f + 0.38f * max(0f, wn[0] * light[0] + wn[1] * light[1] + wn[2] * light[2])
        return Color.rgb(
            (Color.red(base) * lit).toInt().coerceIn(0, 255),
            (Color.green(base) * lit).toInt().coerceIn(0, 255),
            (Color.blue(base) * lit).toInt().coerceIn(0, 255),
        )
    }

    fun draw(canvas: Canvas, plan: BuildPlan, v: View3D, rect: RectF, highlight: Int? = null, stroke: Float = 1.4f) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = Color.argb(200, 80, 58, 34); strokeJoin = Paint.Join.ROUND
        }
        val path = Path()
        canvas.save()
        canvas.clipRect(rect)
        for (f in faces(plan, v, rect)) {
            path.reset()
            path.moveTo(f.pts[0], f.pts[1])
            for (j in 1 until 4) path.lineTo(f.pts[j * 2], f.pts[j * 2 + 1])
            path.close()
            var col = f.color
            if (highlight != null && f.part == highlight) col = blend(col, Color.rgb(70, 140, 220), 0.55f)
            fill.color = col
            if (v.xray && f.part >= 0) fill.alpha = 70
            canvas.drawPath(path, fill)
            if (f.part >= 0) {
                edge.alpha = if (v.xray) 150 else 200
                canvas.drawPath(path, edge)
            }
        }
        canvas.restore()
    }

    /** The part under a screen point, front-most first; null for empty space or the floor. */
    fun hit(plan: BuildPlan, v: View3D, rect: RectF, x: Float, y: Float): Int? {
        val fs = faces(plan, v, rect)
        for (i in fs.indices.reversed()) {
            val f = fs[i]
            if (f.part >= 0 && inside(f.pts, x, y)) return f.part
        }
        return null
    }

    private fun inside(p: FloatArray, x: Float, y: Float): Boolean {
        var c = false
        var j = 3
        for (i in 0 until 4) {
            val xi = p[i * 2]; val yi = p[i * 2 + 1]; val xj = p[j * 2]; val yj = p[j * 2 + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c
            j = i
        }
        return c
    }

    fun blend(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt(),
    )
}

private fun lighten(c: Int, k: Float): Int = Color.rgb(
    (Color.red(c) + (255 - Color.red(c)) * k).toInt(), (Color.green(c) + (255 - Color.green(c)) * k).toInt(),
    (Color.blue(c) + (255 - Color.blue(c)) * k).toInt(),
)
