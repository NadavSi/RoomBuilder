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

    private fun off(want: Double, got: Double) = abs(want - got) > maxOf(20.0, want * 0.03)

    /**
     * A stair's possible widths, from its treads: the longest tread, and that with a stringer each side
     * (treads housed between stringers). Empty if the plan has no treads to go by.
     */
    fun treadWidths(plan: BuildPlan): List<Double> {
        val tread = plan.parts.filter { "tread" in it.name.lowercase() }.maxOfOrNull { it.lengthMm } ?: return emptyList()
        val stringer = plan.parts.filter { p -> "stringer" in p.name.lowercase() || p.boxes.any { it.tilted } }
            .minOfOrNull { it.thicknessMm }
        return listOfNotNull(tread, stringer?.let { tread + 2 * it })
    }

    /** The sizes asked for that the plan misses: what, wanted, got (mm). [names] are the idea, project name and so on. */
    fun mismatches(plan: BuildPlan, widthMm: Double?, heightMm: Double?, depthMm: Double?, vararg names: String): List<Triple<String, Double, Double>> {
        val stair = isStair(plan.title, *names)
        val alongX = stair && runsAlongX(plan)
        val run = if (alongX) plan.widthMm else plan.depthMm
        // a stair's width is what its treads span; an L-shaped one's overall sizes include its other flight
        val acrossChoices = if (stair) treadWidths(plan).ifEmpty { listOf(if (alongX) plan.depthMm else plan.widthMm) } else listOf(plan.widthMm)
        val width = widthMm?.let { want ->
            if (acrossChoices.any { !off(want, it) }) null
            else Triple(if (stair) "width across the treads" else "width", want, acrossChoices.minBy { abs(it - want) })
        }
        return listOfNotNull(
            width,
            heightMm?.let { Triple("height", it, plan.heightMm) }?.takeIf { off(it.second, it.third) },
            // an L-shaped stair's run isn't one length, so a stair's run is only checked when it's straight
            depthMm?.let { Triple(if (stair) "run" else "depth", it, run) }?.takeIf { off(it.second, it.third) && !(stair && lShaped(plan)) },
        )
    }

    /** Whether a stair turns: treads running both ways. */
    private fun lShaped(plan: BuildPlan): Boolean {
        val boxes = plan.parts.filter { "tread" in it.name.lowercase() }.flatMap { it.boxes }.filter { !it.tilted }
        return boxes.any { it.w > it.d } && boxes.any { it.d > it.w }
    }
}
