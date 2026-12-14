package com.roombuilder.app

import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.CameraPose
import com.roombuilder.app.model.Surface
import com.roombuilder.app.engine.Homography
import com.roombuilder.app.engine.MeasureHow
import com.roombuilder.app.engine.PaperFinder
import com.roombuilder.app.render.PhotoPlacement
import com.roombuilder.app.engine.PhotoMath
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.model.LengthUnit
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoLine
import com.roombuilder.app.model.PhotoRef
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GeometryTest {
    private val ideas = listOf(
        "bookcase", "bookcase with 7 shelves", "bookcase no back", "cabinet", "cabinet with 3 doors",
        "wardrobe", "wardrobe with 3 shelves", "desk", "workbench", "floating shelves", "5 floating shelves",
    )
    private val sizes = listOf(
        Triple<Double?, Double?, Double?>(null, null, null),
        Triple(2400.0, 2300.0, 600.0),   // wide: several bays, split back panel
        Triple(600.0, 900.0, 350.0),
    )

    @Test fun templatePositionsMatchTheCutList() {
        for (idea in ideas) for ((w, h, d) in sizes) {
            val tpl = Templates.match(idea)!!
            val plan = tpl.build(BuildRequest(idea, w, h, d, emptyList(), MaterialSettings()))
            for (p in plan.parts) {
                val where = "$idea ${w}x${h}x$d: ${p.name}"
                assertEquals("$where: one box per piece", p.qty, p.boxes.size)
                val want = listOf(p.lengthMm, p.widthMm, p.thicknessMm).sorted()
                for (b in p.boxes) {
                    val got = listOf(b.w, b.h, b.d).sorted()
                    got.zip(want).forEach { (g, x) -> assertTrue("$where: box $got vs part $want", abs(g - x) <= 1.5) }
                    assertTrue("$where: below the floor", b.y >= -0.01)
                }
            }
            // no two pieces may share space (the bench's lower shelf is notched round the legs)
            val boxes = plan.parts.flatMap { p -> p.boxes.map { p.name to it } }
            for (i in boxes.indices) for (j in i + 1 until boxes.size) {
                val (na, a) = boxes[i]; val (nb, b) = boxes[j]
                if ("Lower shelf" in na || "Lower shelf" in nb) continue
                val ox = minOf(a.x + a.w, b.x + b.w) - maxOf(a.x, b.x)
                val oy = minOf(a.y + a.h, b.y + b.h) - maxOf(a.y, b.y)
                val oz = minOf(a.z + a.d, b.z + b.d) - maxOf(a.z, b.z)
                assertTrue("$idea ${w}x${h}x$d: $na overlaps $nb", ox <= 0.5 || oy <= 0.5 || oz <= 0.5)
            }
        }
    }

    @Test fun homographyRoundTrips() {
        // an A4 sheet photographed at an angle
        val img = listOf(120.0 to 80.0, 520.0 to 140.0, 500.0 to 420.0, 100.0 to 380.0)
        val plane = listOf(0.0 to 0.0, 297.0 to 0.0, 297.0 to 210.0, 0.0 to 210.0)
        val h = Homography.fromQuads(img, plane)!!
        img.zip(plane).forEach { (i, p) ->
            val (u, v) = h.map(i.first, i.second)
            assertEquals(p.first, u, 1e-6); assertEquals(p.second, v, 1e-6)
        }
        val back = h.inverse()!!
        val (x, y) = back.map(297.0, 210.0)
        assertEquals(500.0, x, 1e-6); assertEquals(420.0, y, 1e-6)
        assertNull(Homography.fromQuads(List(4) { 1.0 to 1.0 }, plane))
    }

    @Test fun photoLinesMeasureOnTheReferencePlane() {
        val ref = PhotoRef(RefKind.RECT, listOf(P2(120f, 80f), P2(520f, 140f), P2(500f, 420f), P2(100f, 380f)), 297.0, 210.0, "A4")
        // the sheet's own top edge and diagonal must come out at their true lengths
        val top = PhotoLine(a = P2(120f, 80f), b = P2(520f, 140f))
        val diag = PhotoLine(a = P2(120f, 80f), b = P2(500f, 420f))
        val s = PhotoSheet(file = "x", w = 640, h = 480, lines = listOf(top, diag), ref = ref)
        val m = PhotoMath.measure(s, top)
        assertEquals(MeasureHow.PLANE, m.how); assertEquals(297.0, m.mm!!, 0.01)
        assertEquals(kotlin.math.hypot(297.0, 210.0), PhotoMath.measure(s, diag).mm!!, 0.01)
        // a tape value always wins; no reference means no length
        assertEquals(1000.0, PhotoMath.measure(s, top.copy(typedMm = 1000.0)).mm!!, 0.0)
        assertNull(PhotoMath.measure(s.copy(ref = null), top).mm)
        // a line reference scales
        val lineRef = s.copy(ref = PhotoRef(RefKind.LINE, listOf(P2(0f, 0f), P2(100f, 0f)), 500.0))
        assertEquals(250.0, PhotoMath.measure(lineRef, PhotoLine(a = P2(0f, 10f), b = P2(50f, 10f))).mm!!, 1e-6)
    }

    @Test fun unitsFormatAndParse() {
        assertEquals("180", Units.num(1800.0, LengthUnit.CM))
        assertEquals("1.234", Units.num(1234.0, LengthUnit.M))
        assertEquals("1.8", Units.num(18.0, LengthUnit.CM))
        assertEquals("1235", Units.num(1234.6, LengthUnit.MM))
        assertEquals(1200.0, Units.parse("120", LengthUnit.CM)!!, 1e-9)
        assertEquals(1200.0, Units.parse("1,2 m", LengthUnit.MM)!!, 1e-9)
        assertEquals(1200.0, Units.parse("1200mm", LengthUnit.M)!!, 1e-9)
        assertEquals(1200.0, Units.parse("120cm", LengthUnit.MM)!!, 1e-9)
        assertNull(Units.parse("abc", LengthUnit.MM))
        assertNotNull(Units.parse(".5", LengthUnit.M))
    }

    /** A photo of an A4 sheet on a wall, taken at an angle with a known lens. */
    private fun wallShot(cam: TestCamera, order: List<Int>): PhotoRef {
        // the sheet's corners on the wall z = 0, top-left first, clockwise as seen
        val c = listOf(-105.0 to 1597.0, 105.0 to 1597.0, 105.0 to 1300.0, -105.0 to 1300.0).map { (x, y) -> cam.pixel(x, y, 0.0) }
        return PhotoRef(RefKind.RECT, order.map { c[it] }, 210.0, 297.0, "A4 sheet", Surface.WALL)
    }

    @Test fun cornersDraggedInAnyOrderMeasureTheSame() {
        val cam = TestCamera(1536, 2048, 26.0, doubleArrayOf(250.0, 1400.0, 2300.0), yawDeg = -8.0, pitchDeg = -6.0)
        val across = PhotoLine(a = cam.pixel(-600.0, 150.0, 0.0), b = cam.pixel(600.0, 150.0, 0.0))
        val up = PhotoLine(a = cam.pixel(-350.0, 0.0, 0.0), b = cam.pixel(-350.0, 2400.0, 0.0))
        // every rotation and both directions round the sheet
        val orders = (0 until 4).flatMap { r -> listOf(List(4) { (it + r) % 4 }, List(4) { (r - it + 4) % 4 }) }
        for (o in orders) {
            val sheet = PhotoSheet(file = "x", w = cam.w, h = cam.h, ref = wallShot(cam, o), lines = listOf(across, up))
            assertEquals("width, corners $o", 1200.0, PhotoMath.measure(sheet, across).mm!!, 6.0)
            assertEquals("height, corners $o", 2400.0, PhotoMath.measure(sheet, up).mm!!, 10.0)
        }
    }

    @Test fun cameraIsRecoveredFromTheSheet() {
        val cam = TestCamera(1536, 2048, 26.0, doubleArrayOf(250.0, 1400.0, 2300.0), yawDeg = -8.0, pitchDeg = -6.0)
        val ref = wallShot(cam, listOf(3, 0, 1, 2))
        val toImage = PhotoMath.imageToPlane(ref)!!.inverse()!!
        val pose = CameraPose.from(toImage, cam.w, cam.h, 26.0)!!
        // plane: origin at the sheet's top-left (-105, 1597), X right, Y down, Z into the wall
        fun plane(x: Double, y: Double, z: Double) = pose.project(x + 105.0, 1597.0 - y, -z)!!
        // points off the wall: the front corners of a 300 mm deep bookcase, a point on the floor
        for ((x, y, z) in listOf(Triple(-595.0, 0.0, 300.0), Triple(595.0, 2390.0, 300.0), Triple(0.0, 0.0, 900.0))) {
            val want = cam.pixel(x, y, z); val got = plane(x, y, z)
            assertEquals("x of ($x, $y, $z)", want.x.toDouble(), got.x.toDouble(), 2.0)
            assertEquals("y of ($x, $y, $z)", want.y.toDouble(), got.y.toDouble(), 2.0)
        }
        // the camera itself: 1400 mm up, 2300 mm out from the wall
        assertEquals(1597.0 - 1400.0, pose.eye[1], 5.0)
        assertEquals(-2300.0, pose.eye[2], 10.0)
    }

    @Test fun cameraIsRecoveredFromASheetOnTheFloor() {
        // looking down at a sheet on the floor, 1.2 m in front of the camera
        val cam = TestCamera(1536, 2048, 24.0, doubleArrayOf(0.0, 1400.0, 1200.0), yawDeg = 15.0, pitchDeg = -40.0)
        // far-left, far-right, near-right, near-left, as the photo shows them
        val c = listOf(-105.0 to -148.5, 105.0 to -148.5, 105.0 to 148.5, -105.0 to 148.5).map { (x, z) -> cam.pixel(x, 0.0, z) }
        val ref = PhotoRef(RefKind.RECT, listOf(c[2], c[0], c[3], c[1]), 210.0, 297.0, "A4 sheet", Surface.FLOOR)
        val pose = CameraPose.from(PhotoMath.imageToPlane(ref)!!.inverse()!!, cam.w, cam.h, 24.0)!!
        val q = PhotoMath.orderQuad(ref.pts)
        // corners come back far-left first, so the plane's X runs right and Y toward the camera
        assertEquals(c[0].x.toDouble(), q[0].x.toDouble(), 0.5)
        // a point 700 mm above the sheet's far-left corner
        val want = cam.pixel(-105.0, 700.0, -148.5)
        val got = pose.project(0.0, 0.0, -700.0)!!
        assertEquals(want.x.toDouble(), got.x.toDouble(), 2.0)
        assertEquals(want.y.toDouble(), got.y.toDouble(), 2.0)
    }

    // ---------- finding the paper ----------

    /** A small test photo: a beige wall with soft light and grain, shapes painted on with 4×4 supersampling. */
    private class Canvas(val w: Int, val h: Int) {
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val shade = (-18 * y / h + 10 * x / w + ((x * 7919 + y * 104729) % 9) - 4)
            argb(200 + shade, 190 + shade, 172 + shade)
        }
        fun fill(quad: List<P2>, r: Int, g: Int, b: Int) {
            fun inside(x: Double, y: Double): Boolean {
                var sign = 0
                for (k in 0 until 4) {
                    val a = quad[k]; val c = quad[(k + 1) % 4]
                    val cr = (c.x - a.x) * (y - a.y) - (c.y - a.y) * (x - a.x)
                    val sg = if (cr > 0) 1 else -1
                    if (sign == 0) sign = sg else if (sg != sign) return false
                }
                return true
            }
            for (y in 0 until h) for (x in 0 until w) {
                var hit = 0
                for (sy in 0 until 4) for (sx in 0 until 4) if (inside(x + (sx + 0.5) / 4, y + (sy + 0.5) / 4)) hit++
                if (hit == 0) continue
                val o = px[y * w + x]; val k = hit / 16.0
                fun mix(old: Int, new: Int) = (old * (1 - k) + new * k).toInt()
                px[y * w + x] = argb(mix((o shr 16) and 255, r), mix((o shr 8) and 255, g), mix(o and 255, b))
            }
        }
        companion object { fun argb(r: Int, g: Int, b: Int) = (255 shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255) }
    }

    private fun assertCorners(want: List<P2>, got: List<P2>, tol: Double) {
        val a = PhotoMath.orderQuad(want); val b = PhotoMath.orderQuad(got)
        for (k in 0 until 4) {
            assertEquals("corner $k x", a[k].x.toDouble(), b[k].x.toDouble(), tol)
            assertEquals("corner $k y", a[k].y.toDouble(), b[k].y.toDouble(), tol)
        }
    }

    @Test fun paperIsFoundOnAWall() {
        val cam = TestCamera(480, 640, 26.0, doubleArrayOf(150.0, 1400.0, 1500.0), yawDeg = -10.0, pitchDeg = -4.0)
        val c = Canvas(cam.w, cam.h)
        // a white door reaching the bottom of the photo, a yellow note, then the sheet
        c.fill(listOf(cam.pixel(500.0, 0.0, 0.0), cam.pixel(1300.0, 0.0, 0.0), cam.pixel(1300.0, 2000.0, 0.0), cam.pixel(500.0, 2000.0, 0.0)), 238, 236, 230)
        c.fill(listOf(cam.pixel(-300.0, 1700.0, 0.0), cam.pixel(-230.0, 1700.0, 0.0), cam.pixel(-230.0, 1770.0, 0.0), cam.pixel(-300.0, 1770.0, 0.0)), 240, 214, 90)
        val sheet = listOf(cam.pixel(-105.0, 1300.0, 0.0), cam.pixel(105.0, 1300.0, 0.0), cam.pixel(105.0, 1597.0, 0.0), cam.pixel(-105.0, 1597.0, 0.0))
        c.fill(sheet, 246, 245, 240)
        val f = PaperFinder.find(c.px, c.w, c.h)
        assertNotNull("no sheet found", f)
        f!!
        assertCorners(sheet, f.corners, 1.2)
    }

    @Test fun paperIsFoundOnTheFloor() {
        val cam = TestCamera(480, 640, 24.0, doubleArrayOf(0.0, 1400.0, 1200.0), yawDeg = 15.0, pitchDeg = -40.0)
        val c = Canvas(cam.w, cam.h)
        val sheet = listOf(-105.0 to -148.5, 105.0 to -148.5, 105.0 to 148.5, -105.0 to 148.5).map { (x, z) -> cam.pixel(x, 0.0, z) }
        c.fill(sheet, 244, 244, 238)
        assertCorners(sheet, PaperFinder.find(c.px, c.w, c.h)!!.corners, 1.2)
    }

    @Test fun noPaperNoGuess() {
        val cam = TestCamera(480, 640, 26.0, doubleArrayOf(150.0, 1400.0, 1500.0), yawDeg = -10.0, pitchDeg = -4.0)
        val c = Canvas(cam.w, cam.h)
        c.fill(listOf(cam.pixel(500.0, 0.0, 0.0), cam.pixel(1300.0, 0.0, 0.0), cam.pixel(1300.0, 2000.0, 0.0), cam.pixel(500.0, 2000.0, 0.0)), 238, 236, 230)
        assertNull(PaperFinder.find(c.px, c.w, c.h))
    }

    // ---------- turning the build in the photo ----------

    @Test fun buildTurnsOnAllThreeAxes() {
        val cam = TestCamera(1536, 2048, 26.0, doubleArrayOf(250.0, 1400.0, 2300.0), yawDeg = -8.0, pitchDeg = -6.0)
        val pose = CameraPose.from(PhotoMath.imageToPlane(wallShot(cam, listOf(0, 1, 2, 3)))!!.inverse()!!, cam.w, cam.h, 26.0)!!
        val plan = Templates.match("bookcase")!!.build(BuildRequest("bookcase", 900.0, 2000.0, 300.0, emptyList(), MaterialSettings()))
        val turned = PhotoPlacement(plan, pose, Surface.WALL, 0.0, 1500.0, turnDeg = 20.0, tiltDeg = 10.0, leanDeg = -7.0)
        // what goes in comes back out
        for (p in listOf(doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(900.0, 2000.0, 300.0), doubleArrayOf(123.0, 456.0, 78.0))) {
            val back = turned.fromPlane(turned.toPlane(p[0], p[1], p[2]))
            for (k in 0..2) assertEquals(p[k], back[k], 1e-6)
        }
        // tipped toward the camera, the top stands further off the wall than the bottom
        val tipped = PhotoPlacement(plan, pose, Surface.WALL, 0.0, 1500.0, tiltDeg = 10.0)
        val bottom = tipped.toPlane(450.0, 0.0, 0.0); val top = tipped.toPlane(450.0, 2000.0, 0.0)
        assertTrue("top ${top[2]} vs bottom ${bottom[2]}", top[2] < bottom[2] - 300)
        // leaning right, the top moves right along the wall
        val leaning = PhotoPlacement(plan, pose, Surface.WALL, 0.0, 1500.0, leanDeg = 10.0)
        assertTrue(leaning.toPlane(450.0, 2000.0, 150.0)[0] > leaning.toPlane(450.0, 0.0, 150.0)[0] + 300)
    }

    @Test fun gizmoArrowsPointTheRoomsWays() {
        val cam = TestCamera(1536, 2048, 26.0, doubleArrayOf(250.0, 1400.0, 2300.0), yawDeg = -8.0, pitchDeg = -6.0)
        val pose = CameraPose.from(PhotoMath.imageToPlane(wallShot(cam, listOf(0, 1, 2, 3)))!!.inverse()!!, cam.w, cam.h, 26.0)!!
        val plan = Templates.match("bookcase")!!.build(BuildRequest("bookcase", 900.0, 2000.0, 300.0, emptyList(), MaterialSettings()))
        // plane origin is the sheet's top-left (-105, 1597): the floor under the sheet's middle is (105, 1597)
        val at = PhotoPlacement(plan, pose, Surface.WALL, 105.0, 1597.0)
        val (right, up, out) = at.axes().map { it!! }
        // as the test camera sees them: right goes right, up goes up, out of the wall comes down the photo
        val want = listOf(cam.pixel(100.0, 0.0, 0.0), cam.pixel(0.0, 100.0, 0.0), cam.pixel(0.0, 0.0, 100.0))
        val o = cam.pixel(0.0, 0.0, 0.0)
        for ((k, ax) in listOf(right, up, out).withIndex()) {
            val dx = want[k].x - o.x; val dy = want[k].y - o.y
            val len = kotlin.math.hypot(dx, dy)
            assertEquals("axis $k x", dx / len, ax.first.x, 0.02f)
            assertEquals("axis $k y", dy / len, ax.first.y, 0.02f)
            assertEquals("axis $k scale", len / 100f, ax.second, 0.02f * len / 100f)
        }
        // standing 60 mm off the wall moves every point 60 mm out
        val off = PhotoPlacement(plan, pose, Surface.WALL, 105.0, 1597.0, offsetMm = 60.0)
        val a = at.toPlane(450.0, 500.0, 0.0); val b = off.toPlane(450.0, 500.0, 0.0)
        assertEquals(a[2] - 60.0, b[2], 1e-6)
        val back = off.fromPlane(b)
        assertEquals(500.0, back[1], 1e-6); assertEquals(0.0, back[2], 1e-6)
    }
}
