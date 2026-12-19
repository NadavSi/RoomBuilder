package com.roombuilder.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.ClaudePlanner
import com.roombuilder.app.model.Box3
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.Json
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.Stock
import com.roombuilder.app.render.Blueprint
import com.roombuilder.app.render.Scene
import com.roombuilder.app.render.View3D
import com.roombuilder.app.render.bounds
import com.roombuilder.app.render.corners
import com.roombuilder.app.render.facing
import com.roombuilder.app.render.placed
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.atan2

/** Sloped parts: stair stringers and the like, tilted about their centre. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TiltTest {
    // a 3000 long, 250 deep, 40 thick stringer, centred at (1500, 1200, 20), sloping up to the right at 40°
    private val stringer = Box3(0.0, 1075.0, 0.0, 3000.0, 250.0, 40.0, tiltDeg = 40.0, tiltAxis = 'z')

    @Test fun tiltAboutZRaisesTheRightEnd() {
        val c = stringer.corners()
        // bottom-left-back and bottom-right-back corners
        val l = c[0]; val r = c[1]
        assertTrue("right end higher", r[1] > l[1])
        assertEquals(40.0, Math.toDegrees(atan2(r[1] - l[1], r[0] - l[0])), 1e-6)
        assertEquals(3000.0, Math.hypot(r[0] - l[0], r[1] - l[1]), 1e-6)
        // the centre stays put, depth untouched
        assertEquals(1500.0, c.sumOf { it[0] } / 8, 1e-6)
        assertEquals(1200.0, c.sumOf { it[1] } / 8, 1e-6)
        assertTrue(c.all { it[2] == 0.0 || it[2] == 40.0 })
    }

    @Test fun tiltAboutXRaisesTheFrontEnd() {
        val b = Box3(0.0, 0.0, 0.0, 40.0, 250.0, 3000.0, tiltDeg = 30.0, tiltAxis = 'x')
        val c = b.corners()
        assertTrue("front higher", c[4][1] > c[0][1])
        assertTrue(c.all { it[0] == 0.0 || it[0] == 40.0 })
    }

    @Test fun boundsCoverTheTiltedPiece() {
        val plan = plan(listOf(stringer))
        val b = plan.placed().bounds()!!
        val c = stringer.corners()
        assertEquals(c.minOf { it[1] }, b.minY, 1e-6)
        assertEquals(c.maxOf { it[1] }, b.maxY, 1e-6)
        assertTrue("about 3000·cos40 wide", b.w in 2400.0..2500.0)
    }

    @Test fun aStringerDippingUnderTheFloorDoesntLowerIt() {
        // a stringer whose lower corner pokes below y = 0, with a tread on the floor
        val low = stringer.copy(y = 300.0)
        assertTrue(low.corners().minOf { it[1] } < 0)
        val b = plan(listOf(low, Box3(0.0, 0.0, 40.0, 250.0, 40.0, 800.0))).placed().bounds()!!
        assertEquals(0.0, b.minY, 0.0)
        // so the overall height is from the floor to the top, not from the dipped corner
        assertEquals(low.corners().maxOf { it[1] }, b.h, 1e-9)
        // an upright part below the floor still sets it
        val down = plan(listOf(low, Box3(0.0, -50.0, 40.0, 250.0, 40.0, 800.0))).placed().bounds()!!
        assertEquals(-50.0, down.minY, 0.0)
    }

    @Test fun facingFollowsTheTilt() {
        // from far up and to the left, the stringer's top (+y face, tilted toward −x) is in view
        val eye = doubleArrayOf(-5000.0, 5000.0, 20.0)
        assertTrue(stringer.facing(3, eye))
        assertFalse(stringer.facing(2, eye))
        // an untilted box keeps the old rule
        val flat = Box3(0.0, 0.0, 0.0, 100.0, 100.0, 100.0)
        assertTrue(flat.facing(1, doubleArrayOf(200.0, 50.0, 50.0)))
        assertFalse(flat.facing(0, doubleArrayOf(200.0, 50.0, 50.0)))
    }

    @Test fun tiltSurvivesSaving() {
        val p = Part("Stringer", 1, 3000.0, 250.0, 40.0, "Pine timber", Stock.TIMBER,
            boxes = listOf(stringer, Box3(1.0, 2.0, 3.0, 4.0, 5.0, 6.0)))
        val back = Json.part(JSONObject(Json.part(p).toString()))
        assertEquals(p.boxes, back.boxes)
        val x = p.copy(boxes = listOf(stringer.copy(tiltAxis = 'x')))
        assertEquals(x.boxes, Json.part(JSONObject(Json.part(x).toString())).boxes)
    }

    @Test fun claudesTiltIsReadAndSentBack() {
        val req = BuildRequest("Staircase", 900.0, 2500.0, null, emptyList(), MaterialSettings())
        val o = JSONObject("""{"title":"Stair","summary":"","overall":{"width_mm":2400,"height_mm":2500,"depth_mm":900},
            "parts":[{"name":"Stringer","qty":1,"length_mm":3000,"width_mm":250,"thickness_mm":40,"material":"Pine timber",
              "stock":"timber","boxes":[{"x_mm":0,"y_mm":1075,"z_mm":0,"w_mm":3000,"h_mm":250,"d_mm":40,"tilt_deg":40,"tilt_axis":"z"}]},
             {"name":"Tread","qty":1,"length_mm":900,"width_mm":250,"thickness_mm":40,"material":"Pine timber",
              "stock":"timber","boxes":[{"x_mm":0,"y_mm":200,"z_mm":0,"w_mm":250,"h_mm":40,"d_mm":900}]}],
            "hardware":[],"steps":[]}""")
        val plan = ClaudePlanner("", "").parse(o, req)
        assertEquals(stringer, plan.parts[0].boxes[0])
        assertFalse(plan.parts[1].boxes[0].tilted)
        // the box keeps the part's own sizes, so it's not flagged as off the cut list
        assertTrue(plan.warnings.none { "cut list" in it })
        val again = ClaudePlanner("", "").parse(ClaudePlanner("", "").toJson(plan), req)
        assertEquals(plan.parts.map { it.boxes }, again.parts.map { it.boxes })
    }

    @Test fun hullIsTheOutline() {
        val h = Blueprint.hull(listOf(0f to 0f, 2f to 0f, 2f to 2f, 0f to 2f, 1f to 1f, 1f to 0f))
        assertEquals(setOf(0f to 0f, 2f to 0f, 2f to 2f, 0f to 2f), h.toSet())
    }

    @Test fun drawsWithoutTrouble() {
        val plan = plan(listOf(stringer, Box3(1200.0, 900.0, 40.0, 250.0, 40.0, 860.0)))
        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val r = RectF(0f, 0f, 400f, 400f)
        Scene.draw(Canvas(bmp), plan, View3D(), r)
        Blueprint.draw(Canvas(bmp), plan, r, Blueprint.PAPER, 1f)
        assertTrue(Scene.faces(plan, View3D(), r).size > 1)
    }

    private fun plan(boxes: List<Box3>) = BuildPlan("t", "", 0.0, 0.0, 0.0,
        boxes.mapIndexed { i, b -> Part("P$i", 1, maxOf(b.w, b.h, b.d), 100.0, 40.0, "Pine timber", Stock.TIMBER, boxes = listOf(b)) },
        emptyList(), emptyList(), source = "claude")
}

/** The Design tab's size check, which reads a stair's width as across its treads. */
class SizeCheckTest {
    private fun stair(w: Double, d: Double, axis: Char?) = com.roombuilder.app.model.BuildPlan("Loft stair", "", w, 2500.0, d,
        listOf(Part("Stringer", 1, 3900.0, 250.0, 40.0, "Pine timber", Stock.TIMBER,
            boxes = if (axis == null) emptyList() else listOf(Box3(0.0, 0.0, 0.0, 3900.0, 250.0, 40.0, tiltDeg = 40.0, tiltAxis = axis)))),
        emptyList(), emptyList(), source = "claude")

    @Test fun aStairRunningLeftRightIsMeasuredAcrossItsTreads() {
        val plan = stair(2990.0, 890.0, 'z')
        // the Sahar case: 89 cm wide asked for, 299 cm overall width because it runs along x
        assertTrue(com.roombuilder.app.engine.SizeCheck.mismatches(plan, 890.0, null, null, "staircase to the loft").isEmpty())
        // a run of 3 m asked for as depth matches too
        assertTrue(com.roombuilder.app.engine.SizeCheck.mismatches(plan, 890.0, 2500.0, 3000.0, "staircase").isEmpty())
        // a stair really too wide is still caught, named for what it is
        val off = com.roombuilder.app.engine.SizeCheck.mismatches(stair(2990.0, 1200.0, 'z'), 890.0, null, null, "stairs")
        assertEquals(listOf("width across the treads"), off.map { it.first })
        assertEquals(1200.0, off[0].third, 0.0)
    }

    @Test fun aStairRunningBackToFrontKeepsTheUsualSides() {
        assertTrue(com.roombuilder.app.engine.SizeCheck.mismatches(stair(890.0, 2990.0, 'x'), 890.0, null, 3000.0, "stair").isEmpty())
        // no sloped parts: the longer side is the run
        assertTrue(com.roombuilder.app.engine.SizeCheck.mismatches(stair(2990.0, 890.0, null), 890.0, null, null, "stair").isEmpty())
    }

    @Test fun otherBuildsAreCheckedAsBefore() {
        val plan = stair(2990.0, 890.0, 'z').copy(title = "Bookcase")
        val off = com.roombuilder.app.engine.SizeCheck.mismatches(plan, 890.0, null, null, "bookcase", "Ladder shelf")
        assertEquals(listOf("width"), off.map { it.first })
        assertEquals(2990.0, off[0].third, 0.0)
    }
}
