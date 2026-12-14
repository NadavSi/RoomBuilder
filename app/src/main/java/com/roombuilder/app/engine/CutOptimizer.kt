package com.roombuilder.app.engine

import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.mm

/** A single cut piece placed on a sheet. x/y/length/width are in mm from the sheet's top-left corner. */
data class Placement(
    val partIndex: Int,      // index into BuildPlan.parts (shown as P1, P2 …)
    val name: String,
    val x: Double,
    val y: Double,
    val length: Double,      // along the sheet's long side as placed
    val width: Double,
    val rotated: Boolean,
)

data class SheetLayout(
    val material: String,
    val thicknessMm: Double,
    val sheetLengthMm: Double,
    val sheetWidthMm: Double,
    val placements: List<Placement>,
) {
    val usedArea: Double get() = placements.sumOf { it.length * it.width }
    val efficiency: Double get() = usedArea / (sheetLengthMm * sheetWidthMm)
}

data class TimberCut(val partIndex: Int, val name: String, val lengthMm: Double)
data class TimberBar(val material: String, val stockLengthMm: Double, val cuts: List<TimberCut>) {
    val offcutMm: Double get() = stockLengthMm - cuts.sumOf { it.lengthMm }
}

data class CutPlan(
    val sheets: List<SheetLayout>,
    val bars: List<TimberBar>,
    val problems: List<String>,
) {
    /** "18mm Plywood" -> number of sheets */
    val sheetCounts: Map<String, Int>
        get() = sheets.groupingBy { "${it.thicknessMm.mm()}mm ${it.material}" }.eachCount()
    val barCounts: Map<String, Int>
        get() = bars.groupingBy { it.material }.eachCount()
}

object CutOptimizer {

    private data class Piece(val partIndex: Int, val name: String, val l: Double, val w: Double, val locked: Boolean)
    private data class Rect(val x: Double, val y: Double, val w: Double, val h: Double)

    private class OpenSheet(val material: String, val thickness: Double, usableL: Double, usableW: Double, kerf: Double) {
        // Free space starts one kerf larger than the usable area: every piece consumes its size + one kerf,
        // so the piece that ends exactly at the sheet edge doesn't need a cut after it.
        val free = mutableListOf(Rect(0.0, 0.0, usableL + kerf, usableW + kerf))
        val placed = mutableListOf<Placement>()
    }

    fun optimize(parts: List<Part>, s: MaterialSettings): CutPlan {
        val problems = mutableListOf<String>()
        val kerf = s.kerfMm

        // ---- sheets: guillotine packing, one group per material+thickness ----
        val sheetLayouts = mutableListOf<SheetLayout>()
        parts.withIndex()
            .filter { it.value.stock == Stock.SHEET }
            .groupBy { it.value.material to it.value.thicknessMm }
            .forEach { (key, group) ->
                // each wood comes in its own sheet size
                val (sheetL, sheetW) = s.sheetFor(key.first, key.second)
                val usableL = sheetL - 2 * s.edgeTrimMm
                val usableW = sheetW - 2 * s.edgeTrimMm
                val pieces = group.flatMap { (idx, p) ->
                    // normalise so l >= w unless grain-locked (then length must follow sheet length)
                    val l = if (p.grainLocked) p.lengthMm else maxOf(p.lengthMm, p.widthMm)
                    val w = if (p.grainLocked) p.widthMm else minOf(p.lengthMm, p.widthMm)
                    List(p.qty.coerceAtLeast(0)) { Piece(idx, p.name, l, w, p.grainLocked) }
                }
                val fitting = pieces.filter { pc ->
                    val fitsUpright = pc.l <= usableL && pc.w <= usableW
                    val fitsRotated = !pc.locked && pc.w <= usableL && pc.l <= usableW
                    if (!fitsUpright && !fitsRotated) {
                        problems += "P${pc.partIndex + 1} ${pc.name} (${pc.l.mm()}×${pc.w.mm()}) is bigger than a " +
                            "${sheetL.mm()}×${sheetW.mm()} ${key.first} sheet – split it and join, or buy a larger sheet."
                    }
                    fitsUpright || fitsRotated
                }
                // Try several orderings and split rules; keep the one using the fewest sheets
                // (ties: the emptiest last sheet, so the offcut is as big as possible).
                val open = ORDERS.flatMap { order -> SplitRule.entries.map { rule -> order to rule } }
                    .map { (order, rule) -> packGroup(fitting.sortedWith(order), key, usableL, usableW, kerf, rule) }
                    .minWith(compareBy<List<OpenSheet>> { it.size }.thenBy { sh -> sh.lastOrNull()?.placed?.sumOf { it.length * it.width } ?: 0.0 })
                open.forEach { sh ->
                    sheetLayouts += SheetLayout(
                        material = sh.material,
                        thicknessMm = sh.thickness,
                        sheetLengthMm = sheetL,
                        sheetWidthMm = sheetW,
                        // shift by edge trim so drawings show true sheet coordinates
                        placements = sh.placed.map { it.copy(x = it.x + s.edgeTrimMm, y = it.y + s.edgeTrimMm) },
                    )
                }
            }

        // ---- timber: first-fit decreasing on stock lengths ----
        val bars = mutableListOf<TimberBar>()
        parts.withIndex()
            .filter { it.value.stock == Stock.TIMBER }
            .groupBy { "${it.value.material} ${it.value.widthMm.mm()}×${it.value.thicknessMm.mm()}" }
            .forEach { (material, group) ->
                val stockL = s.timberLengthFor(group.first().value.material)
                val cuts = group.flatMap { (idx, p) -> List(p.qty.coerceAtLeast(0)) { TimberCut(idx, p.name, p.lengthMm) } }
                    .sortedByDescending { it.lengthMm }
                val open = mutableListOf<MutableList<TimberCut>>()
                val remaining = mutableListOf<Double>()
                for (c in cuts) {
                    if (c.lengthMm > stockL) {
                        problems += "P${c.partIndex + 1} ${c.name} (${c.lengthMm.mm()} mm) is longer than your " +
                            "${stockL.mm()} mm timber – buy longer lengths."
                        continue
                    }
                    val need = c.lengthMm + kerf
                    // remaining already includes the kerf after each earlier cut; the last cut needs no kerf
                    val i = remaining.indexOfFirst { it + 1e-6 >= c.lengthMm }
                    if (i >= 0) {
                        open[i] += c
                        remaining[i] = remaining[i] - need
                    } else {
                        open += mutableListOf(c)
                        remaining += stockL - need
                    }
                }
                open.forEach { bars += TimberBar(material, stockL, it) }
            }

        return CutPlan(sheetLayouts, bars, problems.distinct())
    }

    private enum class SplitRule { SHORTER_LEFTOVER, LONGER_LEFTOVER, HORIZONTAL, VERTICAL }

    private val ORDERS: List<Comparator<Piece>> = listOf(
        compareByDescending<Piece> { it.l * it.w }.thenByDescending { it.l },
        compareByDescending<Piece> { it.l }.thenByDescending { it.w },
        compareByDescending<Piece> { it.w }.thenByDescending { it.l },
        compareByDescending<Piece> { it.l + it.w },
    )

    private fun packGroup(
        pieces: List<Piece>, key: Pair<String, Double>, usableL: Double, usableW: Double, kerf: Double, rule: SplitRule,
    ): List<OpenSheet> {
        val open = mutableListOf<OpenSheet>()
        for (pc in pieces) {
            if (open.none { place(it, pc, kerf, rule) }) {
                val sh = OpenSheet(key.first, key.second, usableL, usableW, kerf)
                open += sh
                place(sh, pc, kerf, rule)
            }
        }
        return open
    }

    /** Best-short-side-fit guillotine placement. Returns false if the piece doesn't fit this sheet. */
    private fun place(sh: OpenSheet, pc: Piece, kerf: Double, rule: SplitRule): Boolean {
        var best: Triple<Int, Boolean, Double>? = null // freeIndex, rotated, score
        sh.free.forEachIndexed { i, r ->
            val options = if (pc.locked) listOf(false) else listOf(false, true)
            for (rot in options) {
                val pw = (if (rot) pc.w else pc.l) + kerf
                val ph = (if (rot) pc.l else pc.w) + kerf
                if (pw <= r.w + 1e-6 && ph <= r.h + 1e-6) {
                    val score = minOf(r.w - pw, r.h - ph)
                    if (best == null || score < best!!.third) best = Triple(i, rot, score)
                }
            }
        }
        val b = best ?: return false
        val r = sh.free.removeAt(b.first)
        val rot = b.second
        val pl = if (rot) pc.w else pc.l
        val pw = if (rot) pc.l else pc.w
        val usedW = pl + kerf
        val usedH = pw + kerf
        sh.placed += Placement(pc.partIndex, pc.name, r.x, r.y, pl, pw, rot)

        // Guillotine split of the leftover space into two free rectangles.
        val rightW = r.w - usedW
        val bottomH = r.h - usedH
        val horizontal = when (rule) {
            SplitRule.SHORTER_LEFTOVER -> rightW < bottomH
            SplitRule.LONGER_LEFTOVER -> rightW >= bottomH
            SplitRule.HORIZONTAL -> true
            SplitRule.VERTICAL -> false
        }
        if (horizontal) {
            if (rightW > 0) sh.free += Rect(r.x + usedW, r.y, rightW, usedH)
            if (bottomH > 0) sh.free += Rect(r.x, r.y + usedH, r.w, bottomH)
        } else {
            if (rightW > 0) sh.free += Rect(r.x + usedW, r.y, rightW, r.h)
            if (bottomH > 0) sh.free += Rect(r.x, r.y + usedH, usedW, bottomH)
        }
        return true
    }
}
