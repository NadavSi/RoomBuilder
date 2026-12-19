package com.roombuilder.app.engine

import com.roombuilder.app.model.BuildPlan
import kotlin.math.abs

/**
 * Whether a plan came out the size asked for in the Design tab. For a stair the width asked for is
 * its width across the treads and the depth is the length of its run, whichever way it's turned in
 * the plan: a stair running along a wall has its run along x, so its overall "width" is the run.
 */
object SizeCheck {
    private val STAIR = Regex("""\b(stairs?|staircase|stairway|step ladder|loft ladder|flight of steps)\b""", RegexOption.IGNORE_CASE)

    fun isStair(vararg text: String) = text.any { STAIR.containsMatchIn(it) }

    /** Whether a stair's run goes left-right (along x): from how its sloped parts tilt, else its longer side. */
    fun runsAlongX(plan: BuildPlan): Boolean {
        val tilted = plan.parts.flatMap { it.boxes }.filter { it.tilted }
        if (tilted.isNotEmpty()) return tilted.count { it.tiltAxis == 'z' } * 2 >= tilted.size
        return plan.widthMm >= plan.depthMm
    }

    /** The sizes asked for that the plan misses: what, wanted, got (mm). [names] are the idea, project name and so on. */
    fun mismatches(plan: BuildPlan, widthMm: Double?, heightMm: Double?, depthMm: Double?, vararg names: String): List<Triple<String, Double, Double>> {
        val stair = isStair(plan.title, *names)
        val alongX = stair && runsAlongX(plan)
        val across = if (alongX) plan.depthMm else plan.widthMm
        val run = if (alongX) plan.widthMm else plan.depthMm
        return listOfNotNull(
            widthMm?.let { Triple(if (stair) "width across the treads" else "width", it, across) },
            heightMm?.let { Triple("height", it, plan.heightMm) },
            depthMm?.let { Triple(if (stair) "run" else "depth", it, run) },
        ).filter { (_, want, got) -> abs(want - got) > maxOf(20.0, want * 0.03) }
    }
}
