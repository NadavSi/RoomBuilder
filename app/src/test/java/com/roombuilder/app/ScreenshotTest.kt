package com.roombuilder.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoLine
import com.roombuilder.app.model.PhotoRef
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.Units
import com.roombuilder.app.ui.AppViewModel
import com.roombuilder.app.ui.ProjectTab
import com.roombuilder.app.ui.RoomBuilderApp
import com.roombuilder.app.ui.Screen
import com.roombuilder.app.ui.ArCheck
import com.google.ar.core.ArCoreApk
import com.roombuilder.app.ui.RoomBuilderTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the app's screens with sample data to build/screenshots (one PNG per screen), for reviewing a change
 * before an APK is built. Run: scripts/screenshots.sh
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ScreenshotTest.PHONE)
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var vm: AppViewModel

    @Before fun setUp() {
        ArCheck.availability = { ArCoreApk.Availability.SUPPORTED_INSTALLED }
        // ARCore's install service isn't here; a bind to it crashes on the looper
        Shadows.shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .declareActionUnbindable("com.google.android.play.core.install.BIND_INSTALL_SERVICE")
        // the 3D room is built as a WorkManager job
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(
            ApplicationProvider.getApplicationContext<Application>(),
            androidx.work.Configuration.Builder().setExecutor(androidx.work.testing.SynchronousExecutor()).build(),
        )
        vm = AppViewModel(ApplicationProvider.getApplicationContext<Application>())
        sampleProject(vm)
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(OUT, "$name.png").path)
    }

    private fun app(screen: Screen, tab: ProjectTab = ProjectTab.SPACE, drawer: Boolean = false) {
        vm.screen = screen
        vm.tab = tab
        compose.setContent { RoomBuilderTheme { RoomBuilderApp(vm, drawerOpen = drawer) } }
    }

    private fun withSecondProject() {
        vm.save()
        val keep = vm.project
        vm.newProject(); vm.update { it.copy(name = "Garage workbench", idea = "Garage workbench with a lower shelf") }; vm.save()
        vm.open(keep)
    }

    @Test fun projects() { withSecondProject(); app(Screen.Home); shot("01-projects") }
    @Test fun menu() { withSecondProject(); app(Screen.Home, drawer = true); shot("02-menu") }
    @Test fun ideas() { app(Screen.Ideas); shot("03-ideas") }
    @Test fun space() { app(Screen.Editor, ProjectTab.SPACE); shot("04-space") }
    @Test fun addMenu() {
        app(Screen.Editor, ProjectTab.SPACE)
        compose.onNodeWithText("Add measurement", useUnmergedTree = true).performClick()
        shot("05-add-measurement")
    }
    @Test fun design() { app(Screen.Editor, ProjectTab.DESIGN); shot("06-design") }
    /** The plan made, scrolled down to fine-tuning it in words, with one change already asked for. */
    @Config(qualifiers = TALL)
    @Test fun designChange() {
        vm.update { it.copy(changes = listOf("The top must reach the bunk ledge at 150 cm")) }
        vm.planNote = "You asked for height 150 cm but the plan's is 100 cm. Use Change the plan to put it right."
        app(Screen.Editor, ProjectTab.DESIGN); shot("06b-design-change")
    }
    @Test fun designIdeas() {
        app(Screen.Editor, ProjectTab.DESIGN)
        compose.onNodeWithText("Your idea").performClick()
        shot("07-design-ideas")
    }
    @Test fun model() { app(Screen.Editor, ProjectTab.MODEL); shot("08-3d") }
    @Test fun inPhoto() { vm.showInPhoto = true; app(Screen.Editor, ProjectTab.MODEL); shot("09-in-photo") }
    private fun roomBuilt() {
        compose.mainClock.advanceTimeBy(600)
        compose.waitUntil(60_000) { compose.onAllNodesWithText("Building the room…").fetchSemanticsNodes().isEmpty() }
    }
    @Test fun room3d() {
        // the sample alcove's own size: 1200 wide, its middle 105 mm right of the sheet's left edge
        vm.setRoom(com.roombuilder.app.model.RoomSettings(vm.project.photos.first().id, 1200.0, 2400.0, 2400.0, 105.0))
        app(Screen.Editor, ProjectTab.MODEL)
        compose.onNodeWithText("3D room").performClick()
        roomBuilt()
        shot("09c-3d-room")
        compose.onNodeWithText("Adjust").performClick()
        shot("09d-3d-room-adjust")
    }
    @Test fun inPhotoAdjust() {
        vm.showInPhoto = true; app(Screen.Editor, ProjectTab.MODEL)
        compose.onNodeWithText("Adjust").performClick()
        shot("09e-in-photo-adjust")
    }
    @Test fun eraseObjects() {
        val ph = vm.project.photos.first()
        // the socket on the right wall, brushed out
        val sock = CAM.pixel(599.0, 335.0, 435.0)
        vm.setErase(ph.id, listOf(com.roombuilder.app.model.EraseStroke(listOf(P2(sock.x - 20, sock.y), P2(sock.x + 20, sock.y)), 45f)))
        vm.showInPhoto = true; app(Screen.Editor, ProjectTab.MODEL)
        compose.onNodeWithText("Erase objects").performClick()
        shot("09f-erase")
    }
    @Test fun blueprint() { app(Screen.Editor, ProjectTab.BLUEPRINT); shot("10-blueprint") }
    @Test fun materials() { vm.buildSection = 0; app(Screen.Editor, ProjectTab.BUILD); shot("11-build-materials") }
    @Test fun cuts() { vm.buildSection = 1; app(Screen.Editor, ProjectTab.BUILD); shot("12-build-cuts") }
    @Test fun steps() { vm.buildSection = 2; app(Screen.Editor, ProjectTab.BUILD); shot("13-build-steps") }
    @Test fun photo() { app(Screen.Photo(vm.project.photos.first().id)); shot("14-photo") }
    /** A freshly added photo: the app has found the A4 sheet by itself. */
    private fun importedSample(): com.roombuilder.app.model.PhotoSheet {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        return vm.photos.import(Uri.fromFile(samplePhoto(ctx.cacheDir)))
    }

    @Test fun paperIsFoundInTheSamplePhoto() {
        val sheet = importedSample()
        val ref = sheet.ref
        org.junit.Assert.assertNotNull("no sheet found", ref)
        org.junit.Assert.assertTrue(sheet.refFound)
        org.junit.Assert.assertEquals(com.roombuilder.app.model.Surface.WALL, ref!!.surface)
        val want = com.roombuilder.app.engine.PhotoMath.orderQuad(
            listOf(-105.0 to 1300.0, 105.0 to 1300.0, 105.0 to 1597.0, -105.0 to 1597.0).map { (x, y) -> CAM.pixel(x, y, 2.0) })
        val got = com.roombuilder.app.engine.PhotoMath.orderQuad(ref.pts)
        for (k in 0 until 4) {
            org.junit.Assert.assertEquals("corner $k x", want[k].x.toDouble(), got[k].x.toDouble(), 6.0)
            org.junit.Assert.assertEquals("corner $k y", want[k].y.toDouble(), got[k].y.toDouble(), 6.0)
        }
    }

    @Test fun photoFound() {
        val sheet = importedSample()
        vm.update { it.copy(photos = it.photos + sheet) }
        app(Screen.Photo(sheet.id)); shot("14c-photo-found")
    }

    @Test fun photoSketch() {
        app(Screen.Photo(vm.project.photos.first().id))
        compose.onNodeWithText("Sketch").performClick()
        shot("14b-photo-sketch")
    }
    @Test fun inPhotoTurned() {
        val ph = vm.project.photos.first()
        vm.update { pr -> pr.copy(photos = pr.photos.map { if (it.id == ph.id) it.copy(turnDeg = 25f, tiltDeg = 4f, leanDeg = -3f, offsetMm = 60f) else it }) }
        vm.showInPhoto = true; app(Screen.Editor, ProjectTab.MODEL); shot("09b-in-photo-turned")
    }
    @Test fun photoScale() {
        app(Screen.Photo(vm.project.photos.first().id))
        compose.onNodeWithText("Change scale").performClick()
        shot("15-photo-set-scale")
    }
    @Test fun settings() { app(Screen.Settings); shot("16-settings") }
    @Test fun designInspiration() {
        // a drawn picture of open stairs, as if from the gallery
        val bm = android.graphics.Bitmap.createBitmap(800, 600, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bm); c.drawColor(android.graphics.Color.rgb(236, 232, 224))
        val wood = android.graphics.Paint().apply { color = android.graphics.Color.rgb(176, 124, 72) }
        for (k in 0 until 8) c.drawRect(120f + k * 70f, 520f - k * 60f, 260f + k * 70f, 538f - k * 60f, wood)
        val f = File(ApplicationProvider.getApplicationContext<Application>().cacheDir, "stairs.png")
        f.outputStream().use { bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val i = vm.photos.importInspiration(Uri.fromFile(f)).copy(note = "Open treads like these, with a side stringer, in oak")
        vm.update { it.copy(inspiration = listOf(i)) }
        app(Screen.Editor, ProjectTab.DESIGN); shot("06b-design-inspiration")
    }
        @Test fun woods() { app(Screen.Woods); shot("17-woods") }
    @Test fun woodsMixed() {
        // walnut shelves in the plywood bookcase: the cut list, cuts and 3D show both
        val walnut = vm.materials.woods.first { it.id == "walnutply18" }
        vm.setPartWood(vm.project.plan!!.parts.indexOfFirst { it.name == "Shelf" }, walnut)
        vm.buildSection = 0; app(Screen.Editor, ProjectTab.BUILD); shot("18-materials-woods")
        vm.tab = ProjectTab.MODEL; shot("19-3d-woods")
    }

    @Test fun samplePhotoMeasuresTheRoom() {
        val m = vm.project.measurements.associate { it.label to it.mm }
        org.junit.Assert.assertEquals(1200.0, m["Alcove width"]!!, 6.0)
        org.junit.Assert.assertEquals(2400.0, m["Ceiling height"]!!, 10.0)
        org.junit.Assert.assertEquals(80.0, m["Skirting height"]!!, 3.0)
        org.junit.Assert.assertEquals(26.0, vm.project.photos.first().focal35!!, 0.01)
    }

    companion object {
        /** Roughly a POCO X7: 1220 px wide at ~2.75 density. */
        const val PHONE = "w411dp-h890dp-xxhdpi"
        /** Same width, tall enough to show a whole scrolling screen at once. */
        const val TALL = "w411dp-h2600dp-xxhdpi"
        val OUT = File("build/screenshots").apply { mkdirs() }

        /** An alcove photographed straight on, 1 px = 1.8 mm, with an A4 sheet taped to the wall. */
        /** The camera that "took" the sample photo: 1.4 m up, 2.3 m from the back wall, turned a little. */
        val CAM = TestCamera(1536, 2048, 26.0, doubleArrayOf(250.0, 1400.0, 2300.0), yawDeg = -8.0, pitchDeg = -6.0)

        /**
         * An alcove 1200 mm wide and 2400 mm high, drawn in true perspective, with an A4 sheet taped
         * to the back wall and the lens in the EXIF, like a phone photo.
         */
        fun samplePhoto(dir: File): File {
            val bmp = Bitmap.createBitmap(CAM.w, CAM.h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            fun poly(color: Int, vararg pts: Triple<Double, Double, Double>) {
                p.color = color; p.style = Paint.Style.FILL
                val path = android.graphics.Path()
                pts.forEachIndexed { n, (x, y, z) -> val q = CAM.pixel(x, y, z); if (n == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
                path.close(); c.drawPath(path, p)
            }
            fun t(x: Double, y: Double, z: Double) = Triple(x, y, z)
            c.drawColor(Color.rgb(200, 192, 178))
            poly(Color.rgb(241, 238, 232), t(-600.0, 2400.0, 0.0), t(600.0, 2400.0, 0.0), t(600.0, 2400.0, 2000.0), t(-600.0, 2400.0, 2000.0)) // ceiling
            poly(Color.rgb(156, 117, 78), t(-600.0, 0.0, 0.0), t(600.0, 0.0, 0.0), t(600.0, 0.0, 2000.0), t(-600.0, 0.0, 2000.0))           // floor
            for (k in 1..9) { // floorboards
                val x = -600.0 + k * 120.0
                p.color = Color.rgb(132, 98, 64); p.strokeWidth = 3f; p.style = Paint.Style.STROKE
                val a = CAM.pixel(x, 0.0, 0.0); val b = CAM.pixel(x, 0.0, 2000.0); c.drawLine(a.x, a.y, b.x, b.y, p)
            }
            poly(Color.rgb(204, 196, 182), t(-600.0, 0.0, 0.0), t(-600.0, 2400.0, 0.0), t(-600.0, 2400.0, 2000.0), t(-600.0, 0.0, 2000.0))   // left wall
            poly(Color.rgb(228, 221, 208), t(600.0, 0.0, 0.0), t(600.0, 2400.0, 0.0), t(600.0, 2400.0, 2000.0), t(600.0, 0.0, 2000.0))      // right wall
            poly(Color.rgb(218, 210, 196), t(-600.0, 0.0, 0.0), t(600.0, 0.0, 0.0), t(600.0, 2400.0, 0.0), t(-600.0, 2400.0, 0.0))          // back wall
            poly(Color.WHITE, t(-600.0, 0.0, 1.0), t(600.0, 0.0, 1.0), t(600.0, 80.0, 1.0), t(-600.0, 80.0, 1.0))                            // skirting
            poly(Color.rgb(246, 246, 246), t(-599.0, 0.0, 0.0), t(-599.0, 80.0, 0.0), t(-599.0, 80.0, 2000.0), t(-599.0, 0.0, 2000.0))
            poly(Color.rgb(250, 250, 250), t(599.0, 0.0, 0.0), t(599.0, 80.0, 0.0), t(599.0, 80.0, 2000.0), t(599.0, 0.0, 2000.0))
            poly(Color.rgb(252, 252, 250), t(-105.0, 1300.0, 2.0), t(105.0, 1300.0, 2.0), t(105.0, 1597.0, 2.0), t(-105.0, 1597.0, 2.0))   // A4
            poly(Color.rgb(250, 228, 120), t(-20.0, 1570.0, 3.0), t(20.0, 1570.0, 3.0), t(20.0, 1610.0, 3.0), t(-20.0, 1610.0, 3.0))       // tape
            poly(Color.rgb(244, 244, 242), t(599.0, 300.0, 400.0), t(599.0, 370.0, 400.0), t(599.0, 370.0, 470.0), t(599.0, 300.0, 470.0)) // socket
            val src = File(dir, "alcove.jpg")
            src.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            androidx.exifinterface.media.ExifInterface(src.path).apply {
                setAttribute(androidx.exifinterface.media.ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, "26")
                saveAttributes()
            }
            return src
        }

        /** A wobbly hand-drawn bookcase on the back wall: outline, shelves and two doors at the bottom. */
        fun sampleSketch(px: (Double, Double) -> P2): List<List<P2>> {
            var seed = 0
            fun wob() = kotlin.math.sin((seed++) * 1.7) * 9.0
            fun stroke(vararg corners: Pair<Double, Double>) = buildList {
                corners.toList().zipWithNext().forEach { (a, b) ->
                    val n = (kotlin.math.hypot(b.first - a.first, b.second - a.second) / 60).toInt().coerceAtLeast(2)
                    for (i in 0..n) {
                        val t = i.toDouble() / n
                        add(px(a.first + (b.first - a.first) * t + wob(), a.second + (b.second - a.second) * t + wob()))
                    }
                }
            }
            return buildList {
                add(stroke(-540.0 to 20.0, -545.0 to 2330.0, 540.0 to 2340.0, 545.0 to 15.0, -540.0 to 20.0))
                listOf(700.0, 1100.0, 1500.0, 1900.0).forEach { y -> add(stroke(-530.0 to y, 530.0 to y + 15)) }
                add(stroke(-530.0 to 700.0, -530.0 to 30.0))
                add(stroke(0.0 to 700.0, 5.0 to 30.0))
                add(stroke(-90.0 to 330.0, -60.0 to 400.0)); add(stroke(90.0 to 330.0, 60.0 to 400.0))
            }
        }

        fun sampleProject(vm: AppViewModel) {
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            val src = samplePhoto(ctx.cacheDir)
            var sheet = vm.photos.import(Uri.fromFile(src))
            fun px(x: Double, y: Double) = CAM.pixel(x, y, 0.0)
            sheet = sheet.copy(
                // corners dragged in a muddled order, as a person might
                ref = PhotoRef(RefKind.RECT, listOf(px(-105.0, 1300.0), px(-105.0, 1597.0), px(105.0, 1597.0), px(105.0, 1300.0)), 210.0, 297.0, "A4 sheet"),
                lines = listOf(
                    PhotoLine(a = px(-600.0, 150.0), b = px(600.0, 150.0), label = "Alcove width"),
                    PhotoLine(a = px(-350.0, 0.0), b = px(-350.0, 2400.0), label = "Ceiling height"),
                    PhotoLine(a = px(450.0, 0.0), b = px(450.0, 80.0), label = "Skirting height"),
                ),
                sketch = sampleSketch(::px),
                refFound = false,
            )
            vm.open(Project(name = "Alcove bookcase", idea = "Floor-to-ceiling bookcase for the alcove with 6 shelves", photos = listOf(sheet)))
            vm.savePhoto(sheet) // turns the lines into measurements and fills the size
            val pr = vm.project
            val plan = Templates.match(pr.idea)!!.build(
                BuildRequest(pr.idea, pr.buildWidthMm, pr.buildHeightMm, 300.0, pr.measurements, vm.materials)
            )
            vm.update { it.copy(plan = plan, buildDepthMm = 300.0) }
            vm.open(vm.project)
        }
    }
}
