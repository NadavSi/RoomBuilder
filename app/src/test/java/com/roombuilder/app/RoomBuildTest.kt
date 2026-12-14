package com.roombuilder.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.roombuilder.app.model.EraseStroke
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.RoomSettings
import com.roombuilder.app.ui.AppViewModel
import com.roombuilder.app.work.RoomBuilds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomBuildTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun roomIsBuiltKeptAndAnnounced() {
        val vm = AppViewModel(ctx)
        ScreenshotTest.sampleProject(vm)
        val p = vm.project
        val room = RoomSettings(p.photos.first().id, 1200.0, 2400.0, 2400.0, 105.0)
        vm.setRoom(room); vm.save()
        val sheets = p.photos
        val key = RoomBuilds.key(p.id, room, sheets)
        // the key follows what the textures depend on
        assertNotEquals(key, RoomBuilds.key(p.id, room.copy(depthMm = 3000.0), sheets))
        assertNotEquals(key, RoomBuilds.key(p.id, room, sheets.map { it.copy(erase = listOf(EraseStroke(listOf(P2(5f, 5f)), 9f))) }))

        Shadows.shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        RoomBuilds.appVisible = false
        assertTrue(runBlocking { RoomBuilds.build(ctx, p.id, key, room) })
        RoomBuilds.finished(ctx, p.id, key, true)

        // saved: read back from disk in a fresh process would find all five surfaces
        val back = RoomBuilds.load(ctx, p.id, key)
        assertNotNull(back); assertEquals(5, back!!.size)
        assertTrue(back.any { it.photographed > 0.1f })
        // out of the app, so it says it's ready
        val nm = Shadows.shadowOf(ctx.getSystemService(NotificationManager::class.java))
        assertEquals(1, nm.allNotifications.size)
        assertEquals("Your 3D room is ready", Shadows.shadowOf(nm.allNotifications[0]).contentTitle)
    }

    @Test fun noNotificationWhileTheAppIsOpen() {
        val vm = AppViewModel(ctx)
        ScreenshotTest.sampleProject(vm)
        Shadows.shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        RoomBuilds.appVisible = true
        RoomBuilds.finished(ctx, vm.project.id, "k", true)
        val nm = Shadows.shadowOf(ctx.getSystemService(NotificationManager::class.java))
        assertEquals(0, nm.allNotifications.size)
        RoomBuilds.appVisible = false
    }
}
