package com.roombuilder.app

import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.Inpaint
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.model.EraseStroke
import com.roombuilder.app.model.Json
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoRef
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.RoomSettings
import com.roombuilder.app.render.RoomSetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomTest {
    private val cam = ScreenshotTest.CAM
    private fun px(x: Double, y: Double, z: Double = 0.0) = cam.pixel(x, y, z)

    /** The sample alcove photo's frame, with the build stood on the floor below the A4 sheet. */
    private fun sheet() = PhotoSheet(
        file = "x.jpg", w = cam.w, h = cam.h, focal35 = 26.0,
        ref = PhotoRef(RefKind.RECT, listOf(px(-105.0, 1597.0), px(105.0, 1597.0), px(105.0, 1300.0), px(-105.0, 1300.0)), 210.0, 297.0, "A4 sheet"),
        anchor = px(0.0, 0.0),
    )
    private val plan = Templates.match("bookcase")!!.build(BuildRequest("bookcase", 1000.0, 2000.0, 300.0, emptyList(), MaterialSettings()))

    @Test fun floorLineIsWhereTheWallMeetsTheFloor() {
        val f = RoomSetup.frame(sheet())!!
        // the plane's origin is the sheet's top-left, 1597 mm up; its Y runs down
        assertEquals(1597.0, f.floorV, 8.0)
        assertEquals(105.0, f.au, 8.0)
    }

    @Test fun wallsMapBackToThePhoto() {
        val s = sheet()
        val f = RoomSetup.frame(s)!!
        val room = RoomSettings(s.id, 1200.0, 2400.0, 2000.0, centerMm = 105.0)
        val (scene, sheets) = RoomSetup.scene(Project(photos = listOf(s)), plan, room)!!
        assertEquals(1, sheets.size)
        var checked = 0
        for (wall in scene.walls) for (i in 0..4) for (j in 0..4) {
            val w = wall.point(i / 4.0, j / 4.0)
            val got = scene.photoPoint(0, w) ?: continue
            // world x is along the wall from the sheet's left edge, at -105 in the sample's own coordinates
            val want = px(w[0] - 105.0, w[1], w[2])
            assertTrue("${wall.name} off by", hypot((got.x - want.x).toDouble(), (got.y - want.y).toDouble()) < 12)
            checked++
        }
        assertTrue(checked > 60)
        assertTrue(scene.walls.first { it.name == "Back wall" }.facing(scene.toWorld(f.pose.eye)))
    }

    @Test fun texturesCoverEverySurface() {
        // a striped floor photo: rows of colour along x, as floorboards seen from above
        val s = sheet()
        val room = RoomSettings(s.id, 1200.0, 2400.0, 2000.0, centerMm = 105.0)
        val (scene, _) = RoomSetup.scene(Project(photos = listOf(s)), plan, room)!!
        val w = 384; val h = 512; val k = w.toFloat() / s.w
        val photo = IntArray(w * h) { i -> val x = i % w; if ((x / 6) % 2 == 0) 0xFF8B5A2B.toInt() else 0xFFA0703C.toInt() }
        val tex = scene.buildTextures(listOf(com.roombuilder.app.render.SourcePixels(photo, w, h, k, null)))
        assertEquals(scene.walls.size, tex.size)
        val back = tex[0]
        assertTrue("back wall photographed ${back.photographed}", back.photographed > 0.5f)
        val floor = tex[1]
        assertTrue("floor partly photographed ${floor.photographed}", floor.photographed in 0.02f..0.95f)
        // the floor's unphotographed part is grown from the photo's colours, not left blank or grey
        val bm = floor.bitmap
        val front = bm.getPixel(bm.width / 2, 2) // texture row 0 is the far (front) edge of the floor
        val r = (front shr 16) and 0xFF
        assertTrue("front of floor should be board-coloured, was ${Integer.toHexString(front)}", r in 0x80..0xA8)
    }

    @Test fun growingCarriesTheTextureOn() {
        val w = 160; val h = 160
        // boards: stripes along x; only the top quarter is "photographed"
        val px = IntArray(w * h) { i -> val y = i / w; if ((y / 8) % 2 == 0) 0xFF905A30.toInt() else 0xFFB07A48.toInt() }
        val valid = BooleanArray(w * h) { it / w < 40 }
        val out = com.roombuilder.app.engine.SurfaceSynth.fill(IntArray(w * h) { if (valid[it]) px[it] else 0 }, w, h, valid, 0xFF777777.toInt())
        // lower down it should still be the two board colours, not grey or black
        var boards = 0; var n = 0
        for (y in 60 until h step 3) for (x in 0 until w step 3) {
            val r = (out[y * w + x] shr 16) and 0xFF
            if (r in 0x88..0xB8) boards++; n++
        }
        assertTrue("only $boards / $n board-coloured", boards > n * 0.9)
    }

    @Test fun defaultsFitTheBuildAndReachTheCamera() {
        val s = sheet()
        val r = RoomSetup.defaults(Project(photos = listOf(s)), plan, RoomSetup.frame(s)!!)
        assertTrue(r.widthMm >= plan.widthMm + 800 - 1)
        assertTrue(r.depthMm >= 2300.0) // the camera stood 2.3 m out
        assertEquals(2500.0, r.heightMm, 0.1)
    }

    @Test fun eraseFillsFromTheSurroundings() {
        val w = 120; val h = 80
        // a wall with fine vertical grain, and a dark object on it
        val px = IntArray(w * h) { i ->
            val x = i % w; val v = if (x % 6 < 3) 200 else 180
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        for (y in 30 until 50) for (x in 50 until 70) px[y * w + x] = 0xFF202020.toInt()
        val mask = Inpaint.mask(listOf(EraseStroke(listOf(P2(52f, 40f), P2(68f, 40f)), 12f)), w, h, 1f)
        for (y in 30 until 50) for (x in 50 until 70) assertTrue("object not covered at $x,$y", mask[y * w + x])
        val out = Inpaint.fill(px, w, h, mask)
        var sum = 0.0; var n = 0; val vals = HashSet<Int>()
        for (y in 30 until 50) for (x in 50 until 70) { val v = (out[y * w + x] shr 16) and 0xFF; sum += v; n++; vals += v / 8 }
        val mean = sum / n
        assertTrue("mean $mean should be the wall's ~190", abs(mean - 190) < 8)
        assertTrue("the grain should carry on, got ${vals.size} levels", vals.size >= 2)
        // untouched outside the mask
        for (i in px.indices) if (!mask[i]) assertEquals(px[i], out[i])
    }

    @Test fun eraseAndRoomSurviveSaving() {
        val s = sheet().copy(erase = listOf(EraseStroke(listOf(P2(10f, 20f), P2(30.5f, 40f)), 15f)))
        val p = Project(photos = listOf(s), room = RoomSettings(s.id, 3000.0, 2500.0, 4000.0, 120.0, listOf("b")))
        val back = Json.project(org.json.JSONObject(Json.project(p).toString()))
        assertEquals(p.room, back.room)
        assertEquals(s.erase, back.photos[0].erase)
        assertNotNull(back.photos[0].ref)
    }
}
