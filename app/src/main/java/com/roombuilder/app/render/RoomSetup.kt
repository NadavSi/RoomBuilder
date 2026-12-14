package com.roombuilder.app.render

import com.roombuilder.app.engine.CameraPose
import com.roombuilder.app.engine.Homography
import com.roombuilder.app.engine.PhotoMath
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.RoomSettings
import com.roombuilder.app.model.Surface
import kotlin.math.abs

/** Works out the 3D room from the photos: which photos can make one, its first size, and the scene. */
object RoomSetup {

    /** A photo with a wall rectangle: its plane, its camera, and where the build stands on it. */
    class Frame(val sheet: PhotoSheet, val toPlane: Homography, val toImage: Homography, val pose: CameraPose, val anchor: P2) {
        /** The build's anchor on the wall plane, mm: along the wall, and the floor line's height coordinate. */
        val au: Double; val floorV: Double
        init { val (u, v) = toPlane.map(anchor.x.toDouble(), anchor.y.toDouble()); au = u; floorV = v }
    }

    /** The photo's frame, if it has a rectangle reference on a wall. */
    fun frame(sheet: PhotoSheet): Frame? {
        val ref = sheet.ref ?: return null
        if (ref.kind != RefKind.RECT || ref.surface != Surface.WALL) return null
        val toPlane = PhotoMath.imageToPlane(ref) ?: return null
        val toImage = toPlane.inverse() ?: return null
        val pose = CameraPose.from(toImage, sheet.w, sheet.h, sheet.focal35) ?: return null
        val anchor = sheet.anchor ?: PhotoPlacement.defaultAnchor(sheet, toPlane, toImage, pose)
        return Frame(sheet, toPlane, toImage, pose, anchor)
    }

    /**
     * Whether two photos show the same reference rectangle, so they share its coordinates. That
     * only holds if it stayed put between them; the user confirms that by ticking the photo.
     */
    fun sameReference(a: PhotoSheet, b: PhotoSheet): Boolean {
        val ra = a.ref ?: return false; val rb = b.ref ?: return false
        if (a.id == b.id || ra.kind != RefKind.RECT || rb.kind != RefKind.RECT) return false
        if (ra.surface != Surface.WALL || rb.surface != Surface.WALL) return false
        return ra.name == rb.name && abs(ra.widthMm - rb.widthMm) < 1 && abs(ra.heightMm - rb.heightMm) < 1
    }

    /** A first guess at the room: as wide as the photo shows the wall, deep enough to reach the camera. */
    fun defaults(project: Project, plan: BuildPlan, f: Frame): RoomSettings {
        val y = f.anchor.y.toDouble()
        val (ul, _) = f.toPlane.map(0.0, y); val (ur, _) = f.toPlane.map(f.sheet.w.toDouble(), y)
        val minW = maxOf(plan.widthMm + 800, 2000.0)
        val (width, centre) =
            if (ul.isFinite() && ur.isFinite() && ur > ul) (ur - ul).coerceIn(minW, 8000.0) to (ul + ur) / 2
            else maxOf(minW, 3000.0) to f.au
        val ceiling = project.measurements.firstOrNull { "ceiling" in it.label.lowercase() && it.mm > 1500 }?.mm
        val camOut = -f.pose.eye[2]
        val depth = maxOf(3000.0, plan.depthMm + 1500, camOut + 300).coerceAtMost(8000.0)
        return RoomSettings(
            photoId = f.sheet.id, widthMm = width, heightMm = ceiling ?: 2500.0, depthMm = depth,
            centerMm = centre, extraPhotoIds = emptyList(),
        )
    }

    /** The scene for [room]: the main photo's frame and every ticked photo that shares its reference. */
    fun scene(project: Project, plan: BuildPlan, room: RoomSettings): Pair<RoomScene, List<PhotoSheet>>? {
        val main = project.photos.firstOrNull { it.id == room.photoId } ?: return null
        val f = frame(main) ?: return null
        val extras = room.extraPhotoIds.mapNotNull { id -> project.photos.firstOrNull { it.id == id } }
            .filter { sameReference(main, it) }
            .mapNotNull { frame(it) }
        val frames = listOf(f) + extras
        val placement = PhotoPlacement(
            plan, f.pose, Surface.WALL, f.au, f.floorV,
            main.turnDeg.toDouble(), main.tiltDeg.toDouble(), main.leanDeg.toDouble(), main.offsetMm.toDouble(),
        )
        val scene = RoomScene(plan, placement, room, f.floorV, frames.map { RoomSource(it.pose, it.sheet.w, it.sheet.h) })
        return scene to frames.map { it.sheet }
    }
}
