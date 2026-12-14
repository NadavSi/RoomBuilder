package com.roombuilder.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.roombuilder.app.data.SettingsStore
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.CutOptimizer
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.WoodUse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WoodTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun defaultsBuildAsBefore() {
        val m = MaterialSettings()
        assertEquals("Plywood", m.carcassMaterial); assertEquals(18.0, m.carcassThicknessMm, 0.0)
        assertEquals("MDF", m.backMaterial); assertEquals(2440.0, m.sheetLengthMm, 0.0)
        assertEquals("45x70", m.timberSection)
    }

    @Test fun doorsAndTopsTakeTheirOwnWood() {
        val m = MaterialSettings().let { it.copy(uses = it.uses + (WoodUse.FRONTS to "oakmdf18") + (WoodUse.TOPS to "oaktop27")) }
        val cab = Templates.match("kitchen base cabinet with doors")!!.build(BuildRequest("kitchen base cabinet with doors", 800.0, 870.0, 580.0, emptyList(), m))
        val door = cab.parts.first { it.name == "Door" }
        assertEquals("Oak-veneered MDF", door.material)
        assertTrue(cab.parts.filter { it.name != "Door" && it.stock == Stock.SHEET && "Back" !in it.name }.all { it.material == "Plywood" })
        val desk = Templates.match("desk")!!.build(BuildRequest("desk", 1200.0, 740.0, 600.0, emptyList(), m))
        val top = desk.parts.first { it.name == "Top layer" }
        assertEquals("Solid oak worktop", top.material); assertEquals(27.0, top.thicknessMm, 0.0)
        // the top's boxes are as thick as the wood, and the legs stop under it
        assertTrue(top.boxes.all { it.h == 27.0 })
        assertEquals(740.0 - 54.0, desk.parts.first { it.name == "Leg panel" }.lengthMm, 1.0)
    }

    @Test fun eachWoodIsCutFromItsOwnSheets() {
        val m = MaterialSettings().let { it.copy(uses = it.uses + (WoodUse.TOPS to "oaktop27")) }
        val desk = Templates.match("desk")!!.build(BuildRequest("desk", 1200.0, 740.0, 600.0, emptyList(), m))
        val cut = CutOptimizer.optimize(desk.parts, m)
        val oak = cut.sheets.filter { it.material == "Solid oak worktop" }
        assertTrue(oak.isNotEmpty())
        assertTrue(oak.all { it.sheetLengthMm == 3000.0 && it.sheetWidthMm == 620.0 })
        assertTrue(cut.sheets.filter { it.material == "Plywood" }.all { it.sheetLengthMm == 2440.0 })
    }

    @Test fun woodsAreSavedAndOldSettingsMoveIntoTheList() {
        val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs.edit().clear().putString("carcM", "Birch plywood").putFloat("carcT", 15f).putString("backM", "Hardboard")
            .putFloat("backT", 3f).putString("timberS", "35x70").commit()
        val st = SettingsStore(ctx)
        val m = st.materials
        assertEquals("Birch plywood", m.carcassMaterial); assertEquals(15.0, m.carcassThicknessMm, 0.0)
        assertEquals("Hardboard", m.backMaterial)
        assertEquals("35x70", m.timberSection)
        assertTrue(m.woods.size > MaterialSettings().woods.size)
        // and what's saved comes back
        st.materials = m.copy(uses = m.uses + (WoodUse.FRONTS to "walnutply18"), kerfMm = 2.0)
        val back = SettingsStore(ctx).materials
        assertEquals("Walnut-veneered plywood", back.wood(WoodUse.FRONTS).name)
        assertEquals(2.0, back.kerfMm, 0.0)
        assertEquals(m.woods, back.woods)
    }
}
