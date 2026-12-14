package com.roombuilder.app

import com.roombuilder.app.model.P2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A pinhole camera for making test photos. World: x right, y up, z toward the viewer, mm.
 * [yawDeg] turns it right, [pitchDeg] tilts it up; [focal35] is the 35 mm equivalent lens.
 */
class TestCamera(
    val w: Int, val h: Int, val focal35: Double,
    val pos: DoubleArray, yawDeg: Double, pitchDeg: Double,
) {
    val f = focal35 * hypot(w.toDouble(), h.toDouble()) / 43.27
    private val ps = Math.toRadians(yawDeg); private val th = Math.toRadians(pitchDeg)
    private val fwd = doubleArrayOf(sin(ps) * cos(th), sin(th), -cos(ps) * cos(th))
    private val right = doubleArrayOf(cos(ps), 0.0, sin(ps))
    private val down = doubleArrayOf(
        fwd[1] * right[2] - fwd[2] * right[1], fwd[2] * right[0] - fwd[0] * right[2], fwd[0] * right[1] - fwd[1] * right[0],
    )

    fun pixel(x: Double, y: Double, z: Double): P2 {
        val d = doubleArrayOf(x - pos[0], y - pos[1], z - pos[2])
        fun dot(a: DoubleArray) = a[0] * d[0] + a[1] * d[1] + a[2] * d[2]
        val zc = dot(fwd)
        require(zc > 1.0) { "point behind the camera" }
        return P2((f * dot(right) / zc + w / 2.0).toFloat(), (f * dot(down) / zc + h / 2.0).toFloat())
    }
}
