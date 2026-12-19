package com.roombuilder.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.model.Box3
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.Cut
import com.roombuilder.app.model.LengthUnit
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Units
import com.roombuilder.app.render.Blueprint
import com.roombuilder.app.render.Scene
import com.roombuilder.app.render.View3D
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the 3D view and blueprint of a few templates to PNGs for eyeballing (build/previews). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class RenderPreview {
    @Test fun render() {
        Units.unit = LengthUnit.CM
        val out = File("build/previews").apply { mkdirs() }
        for ((idea, w, h, d) in listOf(
            Quad("bookcase with 6 shelves", 1600.0, 2200.0, 320.0),
            Quad("cabinet with 2 doors", 900.0, 900.0, 450.0),
            Quad("workbench", 1500.0, 900.0, 600.0),
            Quad("desk", 1400.0, 740.0, 650.0),
        )) {
            val plan = Templates.match(idea)!!.build(BuildRequest(idea, w, h, d, emptyList(), MaterialSettings()))
            val bmp = Bitmap.createBitmap(1080, 1900, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Color.rgb(247, 244, 238))
            Scene.draw(c, plan, View3D(), RectF(0f, 0f, 1080f, 800f), stroke = 2.5f)
            Scene.draw(c, plan, View3D(xray = true, yawDeg = -35f), RectF(0f, 800f, 540f, 1100f), stroke = 2f)
            Blueprint.draw(c, plan, RectF(0f, 1100f, 1080f, 1900f), Blueprint.SCREEN, 2.6f)
            File(out, idea.substringBefore(" ") + ".png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    /** A straight stair rising to the right on two tilted stringers, to check sloped parts draw sloped. */
    @Test fun renderStair() {
        Units.unit = LengthUnit.CM
        val rise = 2500.0; val going = 250.0; val n = 12; val wide = 900.0; val t = 40.0
        val run = going * n
        val pitch = Math.toDegrees(kotlin.math.atan2(rise, run))
        val len = kotlin.math.hypot(rise, run)
        // stringer centre a little under the nosing line
        val cx = run / 2; val cy = rise / 2 - 120
        val stringers = listOf(0.0, wide - t).map { z -> Box3(cx - len / 2, cy - 125, z, len, 250.0, t, tiltDeg = pitch, tiltAxis = 'z',
            // plumb cut against the header's face, level cut under the top
            cuts = listOf(Cut('x', run, keepBelow = true), Cut('y', rise, keepBelow = true))) }
        val treads = (0 until n).map { i -> Box3(i * going, (i + 1) * rise / (n + 1) - t, t, going, t, wide - 2 * t) }
        val header = Box3(run, rise - 200, 0.0, 70.0, 200.0, wide)
        val plan = BuildPlan("Stair", "", run, rise, wide, listOf(
            Part("Stringer", 2, len, 250.0, t, "Pine timber", Stock.TIMBER, boxes = stringers),
            Part("Tread", n, wide - 2 * t, going, t, "Pine timber", Stock.TIMBER, boxes = treads),
            Part("Header", 1, wide, 200.0, 70.0, "Pine timber", Stock.TIMBER, boxes = listOf(header)),
        ), emptyList(), emptyList(), source = "claude")
        val bmp = Bitmap.createBitmap(1080, 1900, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(247, 244, 238))
        Scene.draw(c, plan, View3D(), RectF(0f, 0f, 1080f, 800f), stroke = 2.5f)
        Scene.draw(c, plan, View3D(xray = true, yawDeg = -35f), RectF(0f, 800f, 540f, 1100f), stroke = 2f)
        Blueprint.draw(c, plan, RectF(0f, 1100f, 1080f, 1900f), Blueprint.SCREEN, 2.6f)
        File(File("build/previews").apply { mkdirs() }, "stair.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private data class Quad(val a: String, val b: Double, val c: Double, val d: Double)
}
