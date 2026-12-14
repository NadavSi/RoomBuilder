package com.roombuilder.app

import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.ClaudePlanner
import com.roombuilder.app.engine.PhotoInput
import com.roombuilder.app.engine.PlanRouter
import com.roombuilder.app.engine.PlanResult
import com.roombuilder.app.model.Inspiration
import com.roombuilder.app.model.Json
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Project
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InspirationTest {
    @Test fun picturesAndNotesSurviveSaving() {
        val p = Project(inspiration = listOf(Inspiration(file = "a.jpg", w = 800, h = 600, note = "Copy the open treads")))
        val back = Json.project(org.json.JSONObject(Json.project(p).toString()))
        assertEquals(p.inspiration, back.inspiration)
    }

    @Test fun picturesGoToClaudeAfterThePhotosWithWhatToTake() {
        val jpeg = byteArrayOf(1, 2, 3)
        val req = BuildRequest("Staircase to the loft", 900.0, 2500.0, null, emptyList(), MaterialSettings(),
            photos = listOf(PhotoInput(jpeg, "Photo 1. The space.")),
            inspiration = listOf(PhotoInput(jpeg, "Inspiration picture 1 (image 2; not the user's space). What the user wants from it: open treads")))
        val pr = ClaudePlanner("k", "m").prompt(req)
        val types = (0 until pr.content.length()).map { pr.content.getJSONObject(it).getString("type") }
        assertEquals(listOf("image", "image", "text"), types)
        val text = pr.content.getJSONObject(2).getString("text")
        assertTrue(text.indexOf("Photo 1.") < text.indexOf("Inspiration picture 1"))
        assertTrue("open treads" in text)
        assertTrue("NOT the user's space" in pr.system)
        // and the woods to build it from
        assertTrue("Oak-veneered MDF" in pr.system)
    }

    @Test fun withoutClaudeTheTemplatePlansWithoutThem() {
        val req = BuildRequest("bookcase", 800.0, 1800.0, 300.0, emptyList(), MaterialSettings(),
            inspiration = listOf(PhotoInput(byteArrayOf(1), "Inspiration picture 1")))
        assertTrue(runBlocking { PlanRouter.generate(req, apiKey = "", model = "m") } is PlanResult.Ok)
    }
}
