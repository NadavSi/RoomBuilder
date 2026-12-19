package com.roombuilder.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.roombuilder.app.engine.PlanResult
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.ui.AppViewModel
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** A design belongs to the project it was asked for in, even when another one is open by the time it's done. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DesignOwnerTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    /** Runs the main thread until [done] holds (background steps hop off it and back). */
    private fun waitFor(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < until) { "timed out" }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test fun aDesignFinishedElsewhereGoesToItsOwnProject() {
        val vm = AppViewModel(ctx)
        val answer = CompletableDeferred<PlanResult>()
        vm.planner = { answer.await() }

        vm.projectFromIdea("Staircase to the loft")
        vm.rename(vm.project, "Sahar staircase")
        val stairId = vm.project.id
        vm.generate(forceClaude = true)
        waitFor { vm.busy }

        // the user goes to another design while Claude works
        vm.projectFromIdea("bookcase"); vm.save()
        val otherId = vm.project.id
        assertFalse("not shown as designing here", vm.busy)
        assertNull(vm.progress)

        val plan = Templates.match("bookcase")!!.build(com.roombuilder.app.engine.BuildRequest(
            "Staircase", 900.0, 2500.0, 300.0, emptyList(), vm.materials))
        answer.complete(PlanResult.Ok(plan, note = "Designed by Claude."))
        waitFor { vm.designReady != null }

        // still on the other design, which got nothing
        assertEquals(otherId, vm.project.id)
        assertNull(vm.project.plan)
        assertNull(vm.planNote)
        assertEquals(stairId to "Sahar staircase", vm.designReady)
        // the staircase has its plan on disk
        assertNotNull(vm.projects.first { it.id == stairId }.plan)
        assertNull(vm.projects.first { it.id == otherId }.plan)

        // opening it shows the plan and its note
        vm.openReady()
        assertEquals(stairId, vm.project.id)
        assertNotNull(vm.project.plan)
        assertEquals("Designed by Claude.", vm.planNote)
        assertNull(vm.designReady)
    }

    @Test fun aDesignCanBeMovedToTheProjectItBelongsTo() {
        val vm = AppViewModel(ctx)
        vm.projectFromIdea("Staircase to the loft"); vm.rename(vm.project, "Sahar staircase")
        val stairId = vm.project.id
        vm.projectFromIdea("wardrobe"); vm.rename(vm.project, "Wardrobe")
        val wardrobeId = vm.project.id
        // the stair design that landed in the wardrobe
        val stair = Templates.match("bookcase")!!.build(com.roombuilder.app.engine.BuildRequest(
            "stair", 900.0, 2500.0, 300.0, emptyList(), vm.materials)).copy(title = "Open L-shaped stair")
        vm.update { it.copy(plan = stair, changes = listOf("make it L-shaped")) }; vm.save()

        vm.moveDesign(stairId)

        assertEquals(stairId, vm.project.id)
        assertEquals("Open L-shaped stair", vm.project.plan?.title)
        assertEquals(listOf("make it L-shaped"), vm.project.changes)
        val wardrobe = vm.projects.first { it.id == wardrobeId }
        assertNull(wardrobe.plan)
        assertTrue(wardrobe.changes.isEmpty())
        assertEquals("Wardrobe", wardrobe.name)
    }

    @Test fun aTypedChangeIsKeptUntilItIsMade() {
        val vm = AppViewModel(ctx)
        vm.projectFromIdea("bookcase")
        val plan = Templates.match("bookcase")!!.build(com.roombuilder.app.engine.BuildRequest(
            "bookcase", 900.0, 2000.0, 300.0, emptyList(), vm.materials))
        vm.update { it.copy(plan = plan) }; vm.save()

        // it fails: the text stays, on disk too
        vm.planner = { PlanResult.Error("Athena took too long.") }
        vm.refine("Add one more shelf")
        waitFor { vm.error != null && !vm.busy }
        assertEquals("Add one more shelf", vm.project.pendingChange)
        assertEquals("Add one more shelf", vm.projects.first { it.id == vm.project.id }.pendingChange)
        assertTrue(vm.project.changes.isEmpty())

        // tried again, it works: the text is done with and the change is listed
        vm.planner = { PlanResult.Ok(plan) }
        vm.refine(vm.project.pendingChange)
        waitFor { !vm.busy && vm.project.changes.isNotEmpty() }
        assertEquals("", vm.project.pendingChange)
        assertEquals(listOf("Add one more shelf"), vm.project.changes)
    }

    @Test fun aDesignFinishedInTheOpenProjectStaysThere() {
        val vm = AppViewModel(ctx)
        vm.planner = { PlanResult.Error("Claude is busy") }
        vm.projectFromIdea("Staircase")
        vm.generate(forceClaude = true)
        waitFor { vm.error != null }
        assertEquals("Claude is busy", vm.error)
        assertFalse(vm.busy)
        assertNull(vm.designReady)
        assertTrue(vm.projects.any { it.id == vm.project.id })
    }
}
