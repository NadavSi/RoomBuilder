package com.roombuilder.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.model.LengthUnit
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
    private data class Quad(val a: String, val b: Double, val c: Double, val d: Double)
}
