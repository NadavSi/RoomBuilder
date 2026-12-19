package com.roombuilder.app

import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.ClaudePlanner
import com.roombuilder.app.engine.SizeCheck
import com.roombuilder.app.model.Box3
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.Cut
import com.roombuilder.app.model.Json
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.Stock
import com.roombuilder.app.render.solid
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/** Plumb and level cuts on sloped parts, and a stair's width read from its treads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CutTest {
    // a stringer at 40° whose top end runs past x = 2400, where it meets a post
    private val stringer = Box3(0.0, 1075.0, 0.0, 3000.0, 250.0, 40.0, tiltDeg = 40.0, tiltAxis = 'z')

    @Test fun aPlumbCutEndsThePieceFlush() {
        val cut = stringer.copy(cuts = listOf(Cut('x', 2400.0, keepBelow = true)))
        val sol = cut.solid()
        assertEquals(2400.0, sol.hi[0], 1e-6)
        assertTrue(sol.points.all { it[0] <= 2400.0 + 1e-6 })
        // the cut face is upright, facing +x
        val cap = sol.faces.single { it.normal[0] == 1.0 }
        assertTrue(cap.pts.all { abs(it[0] - 2400.0) < 1e-6 })
        assertTrue(cap.pts.size >= 4)
        // every face is still closed: 6 sides of a box, one more for the cut, or fewer if a side is cut away
        assertTrue(sol.faces.all { it.pts.size >= 3 })
    }

    @Test fun aSlopedPieceStandsOnALevelCutAtTheFloor() {
        val low = stringer.copy(y = 300.0)
        val sol = low.solid()
        assertEquals(0.0, sol.lo[1], 1e-6)
        assertTrue(sol.faces.any { it.normal[1] == -1.0 && it.pts.all { p -> abs(p[1]) < 1e-6 } })
        // an upright piece is left alone
        val post = Box3(0.0, -50.0, 0.0, 70.0, 2500.0, 70.0)
        assertEquals(-50.0, post.solid().lo[1], 0.0)
        assertEquals(6, post.solid().faces.size)
    }

    @Test fun aLevelCutUnderALanding() {
        val sol = stringer.copy(cuts = listOf(Cut('y', 2000.0, keepBelow = true))).solid()
        assertEquals(2000.0, sol.hi[1], 1e-6)
    }

    @Test fun cutsSurviveSaving() {
        val b = stringer.copy(cuts = listOf(Cut('x', 2400.0, true), Cut('y', 120.5, false), Cut('z', 10.0, true)))
        val flat = Box3(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, cuts = listOf(Cut('y', 4.0, true)))
        val p = Part("Stringer", 2, 3000.0, 250.0, 40.0, "Pine timber", Stock.TIMBER, boxes = listOf(b, flat))
        assertEquals(p.boxes, Json.part(JSONObject(Json.part(p).toString())).boxes)
    }

    @Test fun claudesCutsAreReadAndSentBack() {
        val req = BuildRequest("Staircase", 900.0, 2500.0, null, emptyList(), MaterialSettings())
        val o = JSONObject("""{"title":"Stair","summary":"","overall":{"width_mm":2400,"height_mm":2500,"depth_mm":900},
            "parts":[{"name":"Stringer","qty":1,"length_mm":3000,"width_mm":250,"thickness_mm":40,"material":"Pine timber",
              "stock":"timber","boxes":[{"x_mm":0,"y_mm":1075,"z_mm":0,"w_mm":3000,"h_mm":250,"d_mm":40,"tilt_deg":40,"tilt_axis":"z",
              "cuts":[{"axis":"x","at_mm":2400,"keep":"below"},{"axis":"y","at_mm":300,"keep":"above"},{"axis":"q","at_mm":1,"keep":"below"}]}]}],
            "hardware":[],"steps":[]}""")
        val planner = ClaudePlanner("", "")
        val plan = planner.parse(o, req)
        assertEquals(listOf(Cut('x', 2400.0, true), Cut('y', 300.0, false)), plan.parts[0].boxes[0].cuts)
        // the cut list says how to cut it
        assertTrue(plan.parts[0].notes, "plumb cuts are at 50.0°" in plan.parts[0].notes)
        val again = planner.parse(planner.toJson(plan), req)
        assertEquals(plan.parts[0].boxes, again.parts[0].boxes)
    }

    @Test fun claudesOwnAngleNoteIsKept() {
        assertEquals("Cut plumb at 50°.", ClaudePlanner("", "").angleNote("Cut plumb at 50°.", listOf(stringer)))
        assertEquals("", ClaudePlanner("", "").angleNote("", listOf(Box3(0.0, 0.0, 0.0, 1.0, 1.0, 1.0))))
    }

    private fun lStair(upperTread: Double, lowerTread: Double) = BuildPlan("Open L-shaped stair", "", 3086.0, 2627.0, 1359.0, listOf(
        Part("Upper-flight tread", 10, upperTread, 210.0, 36.0, "Plywood", boxes = (0 until 10).map { Box3(1000.0 + it * 200, 1000.0 + it * 150, 0.0, 210.0, 36.0, upperTread) }),
        Part("Lower-flight tread", 3, lowerTread, 200.0, 36.0, "Plywood", boxes = (0 until 3).map { Box3(0.0, it * 180.0, 300.0 + it * 200, lowerTread, 36.0, 200.0) }),
        Part("Stringer", 2, 3000.0, 250.0, 45.0, "Pine timber", Stock.TIMBER, boxes = listOf(stringer)),
    ), emptyList(), emptyList(), source = "claude")

    @Test fun anLShapedStairIsMeasuredByItsTreads() {
        // treads 80 cm between 4.5 cm stringers make an 89 cm stair: no warning, though the overall depth is 136 cm
        assertTrue(SizeCheck.mismatches(lStair(606.0, 800.0), 890.0, null, null, "stair").isEmpty())
        // the run isn't checked on a stair that turns
        assertTrue(SizeCheck.mismatches(lStair(606.0, 800.0), 890.0, null, 3000.0, "stair").isEmpty())
        // treads that really are too narrow are reported as they are
        val off = SizeCheck.mismatches(lStair(606.0, 606.0), 890.0, null, null, "stair")
        assertEquals("width across the treads", off.single().first)
        assertEquals(696.0, off.single().third, 1e-9)
    }
}
