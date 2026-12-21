package com.roombuilder.app

import android.graphics.Bitmap
import android.graphics.Canvas
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.CutOptimizer
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.export.HebrewNames
import com.roombuilder.app.export.HebrewText
import com.roombuilder.app.engine.Translator
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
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

    /** Every note, hardware name and spec a template writes has Hebrew on the phone, in every unit. */
    @Test fun everyTemplateTextHasHebrew() {
        val m = MaterialSettings()
        for (unit in LengthUnit.entries) {
            Units.unit = unit
            for (t in Templates.all) for (idea in listOf("", "with 2 doors", "5 shelves", "no back", "3 bays")) {
                for ((w, h) in listOf(900.0 to 900.0, 2600.0 to 2400.0)) {
                    val plan = t.build(BuildRequest(idea, w, h, 600.0, emptyList(), m))
                    val p = Project(plan = plan)
                    assertEquals("${t.javaClass.simpleName} in $unit", emptyList<String>(),
                        MaterialsPrint.untranslated(p, CutOptimizer.optimize(plan.parts, m)))
                }
            }
        }
        Units.unit = LengthUnit.MM
    }

    @Test fun hebrewSentencesKeepTheirSizes() {
        assertEquals("קבוע 300 מ״מ מתחת לתקרה. קנט בחזית.", HebrewText.text("Fixed 300 mm below the top. Edge band front."))
        assertEquals("לחתוך ל־87.1 ס״מ כל אחד", HebrewText.text("Cut to 87.1 cm each"))
        assertEquals("4×40 מ״מ, ראש שקוע (או קונפירמט 7×50)", HebrewText.text("4×40 mm, countersunk (or 7×50 confirmat)"))
        assertEquals("", HebrewText.text(""))
        // one unknown sentence makes the whole note unknown, for Claude
        assertNull(HebrewText.text("Edge band front edge. Paint it blue."))
    }

    /** Latin words and spaced sizes in a Hebrew sentence keep their own order; brackets and commas stay Hebrew. */
    @Test fun hebrewLinesKeepLatinRunsInOrder() {
        val p = Paint().apply { textSize = 10f }
        val line = MaterialsPrint.placeWords("צירים Blum Clip Top במידה 45 × 70, כל אחד", p, 1000f).single()
        fun x(t: String) = line.single { it.text == t }.x
        assertTrue(x("Blum") < x("Clip") && x("Clip") < x("Top"))   // read left to right
        assertTrue(x("Top") < x("צירים"))                            // and set left of the word before them
        assertTrue(x("45") < x("70") && x("70") < x("במידה"))
        assertTrue(x(",") < x("70"))                                 // the comma follows, to the left
        assertTrue(x("כל") < x(","))
        // a number glued to a Hebrew prefix is its own left-to-right piece, just left of the prefix
        val glued = MaterialsPrint.placeWords("חיתוכים ב־50.2° לשפה", p, 1000f).single()
        assertEquals(listOf("חיתוכים", "ב־", "50.2°", "לשפה"), glued.map { it.text })
        assertEquals(listOf(true, true, false, true), glued.map { it.rtl })
        assertEquals(glued[1].x, glued[2].x + p.measureText("50.2°"), 0.01f)
        val paren = MaterialsPrint.placeWords("חלקים (1 לאורך", p, 1000f).single()
        assertEquals(listOf("חלקים", "(", "1", "לאורך"), paren.map { it.text })
        assertEquals(listOf(true, true, false, true), paren.map { it.rtl })
    }

    @Test fun claudesAnswerMustCoverEveryText() {
        val texts = listOf("Stringer", "Notch for the landing.")
        val ok = Translator.read(texts, JSONObject().put("he", JSONArray(listOf("קורת נשיאה", "חריץ לפודסט."))))
        assertEquals("חריץ לפודסט.", ok["Notch for the landing."])
        try { Translator.read(texts, JSONObject().put("he", JSONArray(listOf("קורת נשיאה")))); throw AssertionError("short answer taken") }
        catch (_: IOException) {}
    }

    /** A Claude-made stair, printed in Hebrew with Claude's translations: rendered for eyeballing. */
    @Test fun printsClaudesWordsInHebrew() {
        Units.unit = LengthUnit.CM
        val m = MaterialSettings()
        val plan = com.roombuilder.app.model.BuildPlan(
            title = "Oak stair", summary = "", widthMm = 900.0, heightMm = 2500.0, depthMm = 3000.0,
            parts = listOf(
                com.roombuilder.app.model.Part("Tread", 12, 900.0, 280.0, 18.0, "Plywood", notes = "Round over the nosing with a 6 mm bit. Glue and screw down."),
                com.roombuilder.app.model.Part("Stringer", 2, 2000.0, 250.0, 18.0, "Plywood", notes = "Slopes at 39.8° from level: plumb cuts are at 50.2° to its edge, level cuts at 39.8°."),
            ),
            hardware = listOf(com.roombuilder.app.model.HardwareItem("Blum Clip Top hinges", 4, "45 × 70 mm, 110°")),
            steps = emptyList(), source = "claude",
        )
        val p = Project(name = "stair", plan = plan)
        val cut = CutOptimizer.optimize(plan.parts, m)
        val need = MaterialsPrint.untranslated(p, cut)
        assertEquals(listOf("Round over the nosing with a 6 mm bit. Glue and screw down.", "Blum Clip Top hinges", "45 × 70 mm, 110°"), need)
        val he = mapOf(need[0] to "לעגל את האף במקדח 6 מ״מ. להדביק ולהבריג.", need[1] to "צירי Blum Clip Top", need[2] to "45 × 70 מ״מ, 110°")
        val out = File("build/previews/print").apply { mkdirs() }
        var bmp: Bitmap? = null
        var n = 0
        MaterialsPrint.render(p, cut, m, PrintLang.HE, object : MaterialsPrint.Pages {
            override fun begin(): Canvas {
                n++
                bmp = Bitmap.createBitmap(1190, 1684, Bitmap.Config.ARGB_8888)
                return Canvas(bmp!!).apply { scale(2f, 2f) }
            }
            override fun end() { File(out, "stair-he-$n.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }, he::get)
    }
}
