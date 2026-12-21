package com.roombuilder.app

import android.graphics.Bitmap
import android.graphics.Canvas
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.CutOptimizer
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.export.HebrewNames
import com.roombuilder.app.export.MaterialsPrint
import com.roombuilder.app.export.PrintLang
import com.roombuilder.app.model.LengthUnit
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.Units
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The printed materials list in English and Hebrew; pages go to build/previews/print for eyeballing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class MaterialsPrintTest {
    @Test fun printsBothLanguages() {
        Units.unit = LengthUnit.CM
        val out = File("build/previews/print").apply { mkdirs() }
        val m = MaterialSettings()
        for ((idea, size) in listOf("wardrobe with 2 doors" to Triple(1800.0, 2200.0, 600.0), "workbench" to Triple(1500.0, 900.0, 600.0))) {
            val plan = Templates.match(idea)!!.build(BuildRequest(idea, size.first, size.second, size.third, emptyList(), m))
            val cut = CutOptimizer.optimize(plan.parts, m)
            val p = Project(name = idea, idea = idea, plan = plan)
            for (lang in PrintLang.entries) {
                var n = 0
                var bmp: Bitmap? = null
                val scale = 2f
                MaterialsPrint.render(p, cut, m, lang, object : MaterialsPrint.Pages {
                    override fun begin(): Canvas {
                        n++
                        bmp = Bitmap.createBitmap((MaterialsPrint.PAGE_W * scale).toInt(), (MaterialsPrint.PAGE_H * scale).toInt(), Bitmap.Config.ARGB_8888)
                        return Canvas(bmp!!).apply { scale(scale, scale) }
                    }
                    override fun end() {
                        File(out, "${idea.substringBefore(' ')}-${lang.name.lowercase()}-$n.png").outputStream()
                            .use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                })
                assertTrue("$idea $lang has pages", n >= 2)
            }
        }
    }

    /** In Hebrew, sizes stay one left-to-right piece, set to the left of the words before them. */
    @Test fun hebrewKeepsSizesInOrder() {
        val p = Paint().apply { textSize = 10f }
        val line = MaterialsPrint.placeWords("מידות כלליות: ${MaterialsPrint.ltrPiece("180 × 220 × 60")} ס״מ", p, 500f).single()
        assertEquals(listOf("מידות", "כלליות:", "180 × 220 × 60", "ס״מ"), line.map { it.text })
        assertEquals(listOf(true, true, false, true), line.map { it.rtl })
        // right to left: each word starts left of the one before it, and the first ends at the right edge
        assertTrue(line.zipWithNext().all { (a, b) -> b.x < a.x })
        assertEquals(500f, line.first().x + p.measureText("מידות"), 0.01f)
        // a piece glued to a Hebrew prefix ("ו־0.5") sits right against it
        val glued = MaterialsPrint.placeWords("ו־${MaterialsPrint.ltrPiece("0.5")}", p, 500f).single()
        assertEquals(glued[0].x, glued[1].x + p.measureText("0.5"), 0.01f)
        // too long for one line: wraps, still right to left
        val wrapped = MaterialsPrint.placeWords("לוח ${MaterialsPrint.ltrPiece("18 mm Plywood")} ניצול", p, 60f)
        assertTrue(wrapped.size > 1)
    }

    /** Every part a template makes has a Hebrew name, in all sizes and with or without doors and backs. */
    @Test fun everyTemplatePartHasAHebrewName() {
        val m = MaterialSettings()
        for (t in Templates.all) for (idea in listOf("", "with 2 doors", "5 shelves", "no back")) {
            val plan = t.build(BuildRequest(idea, 2600.0, 2400.0, 600.0, emptyList(), m))
            plan.parts.forEach { assertNotNull("${t.javaClass.simpleName}: ${it.name}", HebrewNames.part(it.name)) }
        }
    }

    @Test fun hebrewNamesAreMadeFromKnownOnes() {
        assertEquals("גב (2 חלקים)", HebrewNames.part("Back panel (2 pieces)"))
        assertEquals("מדף 3", HebrewNames.part("Shelf 3"))
        assertEquals("דופן שמאל", HebrewNames.part("left side"))
        assertEquals("שלח", HebrewNames.part("  Tread "))
        // unknown, or would need agreement: left in English
        assertNull(HebrewNames.part("Flux capacitor"))
        assertNull(HebrewNames.part("Upper shelf rail"))
    }
}
