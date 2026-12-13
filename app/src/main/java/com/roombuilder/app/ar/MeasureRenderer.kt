package com.roombuilder.app.ar

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.ar.core.Anchor
import com.google.ar.core.DepthPoint
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt

data class ScreenPt(val x: Float, val y: Float)

/** Everything the Compose overlay needs, published once per frame. */
data class ArSnapshot(
    val tracking: Boolean = false,
    val message: String = "Starting camera…",
    val reticle: ScreenPt? = null,      // where the centre hit-test landed (null = no surface)
    val reticleOnSurface: Boolean = false,
    val points: List<ScreenPt?> = emptyList(), // projected anchor positions (null = behind camera)
    val segmentLengthsMm: List<Double> = emptyList(), // one per completed pair
    val liveLengthMm: Double? = null,   // from the last unpaired point to the reticle
)

/**
 * GL-thread renderer: draws the camera, hit-tests the screen centre every frame, owns the anchors,
 * and publishes an [ArSnapshot] to the main thread.
 */
class MeasureRenderer(
    private val sessionProvider: () -> Session?,
    private val displayRotation: () -> Int,
    private val onSnapshot: (ArSnapshot) -> Unit,
) : GLSurfaceView.Renderer {

    sealed class Cmd {
        data object AddPoint : Cmd()
        data object Undo : Cmd()
        data object Clear : Cmd()
    }

    private val background = BackgroundRenderer()
    private val main = Handler(Looper.getMainLooper())
    private val commands = ConcurrentLinkedQueue<Cmd>()
    private val anchors = mutableListOf<Anchor>()
    private var width = 1
    private var height = 1
    private var viewportChanged = false
    private var textureSet = false

    private val view = FloatArray(16)
    private val proj = FloatArray(16)
    private val viewProj = FloatArray(16)

    fun send(cmd: Cmd) { commands.add(cmd) }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        background.createOnGlThread()
        textureSet = false
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w; height = h
        GLES20.glViewport(0, 0, w, h)
        viewportChanged = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val session = sessionProvider() ?: return
        try {
            if (!textureSet) { session.setCameraTextureName(background.textureId); textureSet = true }
            if (viewportChanged) { session.setDisplayGeometry(displayRotation(), width, height); viewportChanged = false }

            val frame = session.update()
            background.draw(frame)
            val camera = frame.camera

            if (camera.trackingState != TrackingState.TRACKING) {
                drainCommands(null)
                publish(ArSnapshot(tracking = false, message = failureText(camera.trackingFailureReason)))
                return
            }

            // Hit-test the centre of the screen (the reticle).
            val hits = frame.hitTest(width / 2f, height / 2f)
            val hit = hits.firstOrNull { isGoodHit(it) }
            drainCommands(hit)

            camera.getViewMatrix(view, 0)
            camera.getProjectionMatrix(proj, 0, 0.05f, 100f)
            Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0)

            val live = anchors.filter { it.trackingState != TrackingState.STOPPED }
            val pts = live.map { project(it.pose) }
            val lengths = live.chunked(2).filter { it.size == 2 }.map { distMm(it[0].pose, it[1].pose) }
            val liveLen = if (live.size % 2 == 1 && hit != null) distMm(live.last().pose, hit.hitPose) else null

            val planes = session.getAllTrackables(Plane::class.java).any { it.trackingState == TrackingState.TRACKING }
            val msg = when {
                hit == null && !planes -> "Move your phone slowly to scan the floor and walls…"
                hit == null -> "Point the centre dot at a surface"
                live.size % 2 == 0 -> "Aim at the start point and tap +"
                else -> "Aim at the end point and tap +"
            }
            publish(
                ArSnapshot(
                    tracking = true, message = msg,
                    reticle = ScreenPt(width / 2f, height / 2f), reticleOnSurface = hit != null,
                    points = pts, segmentLengthsMm = lengths, liveLengthMm = liveLen,
                )
            )
        } catch (t: Throwable) {
            Log.e("MeasureRenderer", "frame failed", t)
        }
    }

    private fun drainCommands(hit: HitResult?) {
        while (true) {
            when (commands.poll() ?: break) {
                Cmd.AddPoint -> hit?.let { anchors += it.createAnchor() }
                Cmd.Undo -> anchors.removeLastOrNull()?.detach()
                Cmd.Clear -> { anchors.forEach { it.detach() }; anchors.clear() }
            }
        }
    }

    private fun isGoodHit(h: HitResult): Boolean = when (val t = h.trackable) {
        is Plane -> t.isPoseInPolygon(h.hitPose)
        is DepthPoint -> true
        is Point -> t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL
        else -> false
    }

    private fun project(p: Pose): ScreenPt? {
        val v = floatArrayOf(p.tx(), p.ty(), p.tz(), 1f)
        val out = FloatArray(4)
        Matrix.multiplyMV(out, 0, viewProj, 0, v, 0)
        if (out[3] <= 0f) return null
        val nx = out[0] / out[3]; val ny = out[1] / out[3]
        return ScreenPt((nx + 1f) / 2f * width, (1f - ny) / 2f * height)
    }

    private fun distMm(a: Pose, b: Pose): Double {
        val dx = a.tx() - b.tx(); val dy = a.ty() - b.ty(); val dz = a.tz() - b.tz()
        return sqrt((dx * dx + dy * dy + dz * dz).toDouble()) * 1000.0
    }

    private fun failureText(r: TrackingFailureReason) = when (r) {
        TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark – turn on more lights"
        TrackingFailureReason.EXCESSIVE_MOTION -> "Moving too fast – slow down"
        TrackingFailureReason.INSUFFICIENT_FEATURES -> "Point at a surface with more texture or detail"
        TrackingFailureReason.CAMERA_UNAVAILABLE -> "Camera is busy in another app"
        else -> "Move your phone slowly to start tracking…"
    }

    private fun publish(s: ArSnapshot) { main.post { onSnapshot(s) } }

    /** Call from the GL thread or after the GL view is paused. */
    fun releaseAnchors() { anchors.forEach { runCatching { it.detach() } }; anchors.clear() }
}
