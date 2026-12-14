package com.roombuilder.app.engine

import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.HardwareItem
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Measurement
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.WoodUse
import com.roombuilder.app.model.mm
import com.roombuilder.app.model.len
import com.roombuilder.app.model.Units
import com.roombuilder.app.model.Box3
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

data class BuildRequest(
    val idea: String,
    val widthMm: Double?,
    val heightMm: Double?,
    val depthMm: Double?,
    val measurements: List<Measurement>,
    val settings: MaterialSettings,
    val photos: List<PhotoInput> = emptyList(),
    /** Pictures of things to copy or borrow from (not the user's space), sent after [photos]. */
    val inspiration: List<PhotoInput> = emptyList(),
    /** Asking for a change to a plan already made: that plan, and what the user wants different. */
    val previous: BuildPlan? = null,
    val change: String = "",
)

/** Things we can pull out of a free-text idea, e.g. "bookcase with 5 shelves and no back". */
data class IdeaHints(
    val shelves: Int? = null,
    val doors: Int? = null,
    val noBack: Boolean = false,
    val wantsDrawers: Boolean = false,
) {
    companion object {
        fun parse(idea: String): IdeaHints {
            val t = idea.lowercase()
            // "5 shelves", "5x shelves", "5 adjustable shelves" – but not "300 mm shelves"
            fun num(word: String): Int? =
                Regex("""(\d+)\s*(?:x\s*)?(?:(?!mm\b|cm\b|m\b)[a-z-]+\s+)?$word""")
                    .find(t)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..30 }
            return IdeaHints(
                shelves = num("shel(?:f|ves)"),
                doors = num("doors?"),
                noBack = "no back" in t || "without back" in t || "open back" in t,
                wantsDrawers = "drawer" in t,
            )
        }
    }
}

abstract class Template(
    val id: String,
    val displayName: String,
    val keywords: List<String>,
    val defaultW: Double,
    val defaultH: Double,
    val defaultD: Double,
    val maxD: Double,
) {
    abstract fun build(req: BuildRequest): BuildPlan

    protected class Dims(val w: Double, val h: Double, val d: Double, val warnings: MutableList<String>)

    protected fun dims(req: BuildRequest): Dims {
        val warnings = mutableListOf<String>()
        val w = req.widthMm ?: defaultW
        val h = req.heightMm ?: defaultH
        var d = req.depthMm ?: defaultD
        if (d > maxD) {
            warnings += "Depth ${d.len()} is deeper than usual for a $displayName; using ${defaultD.len()}. " +
                "Change the depth field if you really want it deeper."
            d = defaultD
        }
        return Dims(floor(w), floor(h), floor(d), warnings)
    }
}

private fun r(v: Double) = floor(v)

private fun sheet(
    name: String, qty: Int, l: Double, w: Double, s: MaterialSettings,
    grain: Boolean = false, notes: String = "", back: Boolean = false, boxes: List<Box3> = emptyList(),
    use: WoodUse = if (back) WoodUse.BACKS else WoodUse.BOARDS,
) = s.wood(use).let { wood ->
    Part(
        name = name, qty = qty, lengthMm = r(l), widthMm = r(w),
        thicknessMm = wood.thicknessMm, material = wood.name,
        stock = Stock.SHEET, grainLocked = grain, notes = notes, boxes = boxes,
    )
}

/** A flat panel lying in the front (x–y) plane: where it sits in the build. */
private class PanelFrame(val x: Double, val y: Double, val z: Double, val w: Double, val h: Double)

/** Splits a panel that is bigger than one sheet into equal strips; joints should land on a shelf/divider. */
private fun splitPanel(
    name: String, l: Double, w: Double, s: MaterialSettings, back: Boolean, notes: String, frame: PanelFrame? = null,
): List<Part> {
    val wood = s.wood(if (back) WoodUse.BACKS else WoodUse.BOARDS)
    val maxL = wood.lengthMm - 2 * s.edgeTrimMm
    val maxW = wood.widthMm - 2 * s.edgeTrimMm
    val th = wood.thicknessMm
    val long = max(l, w); val short = minOf(l, w)
    if (long <= maxL && short <= maxW) return listOf(sheet(name, 1, l, w, s, notes = notes, back = back,
        boxes = frame?.let { listOf(Box3(it.x, it.y, it.z, it.w, it.h, th)) } ?: emptyList()))
    // Cut it into a grid of equal pieces; try both orientations and keep the one with fewer pieces.
    val aL = ceil(long / maxL).toInt(); val aS = ceil(short / maxW).toInt()
    val bL = ceil(long / maxW).toInt(); val bS = ceil(short / maxL).toInt()
    val (nL, nS) = if (aL * aS <= bL * bS) aL to aS else bL to bS
    val n = nL * nS
    // lay the grid over the frame: the long count runs along the frame's longer side
    val boxes = frame?.let { f ->
        val (cols, rows) = if (f.h >= f.w) nS to nL else nL to nS
        val cw = f.w / cols; val ch = f.h / rows
        (0 until rows).flatMap { rI -> (0 until cols).map { cI -> Box3(f.x + cI * cw, f.y + rI * ch, f.z, cw, ch, th) } }
    } ?: emptyList()
    return listOf(sheet("$name ($n pieces)", n, long / nL, short / nS, s, back = back, boxes = boxes,
        notes = "Too big for one sheet: cut $n pieces (${nL} along the length × ${nS} across) and join them over a shelf, divider or batten. $notes"))
}

private fun screwsPerJoint(depth: Double) = max(3, ceil(depth / 120).toInt())

private fun edgeBandingItem(totalMm: Double): HardwareItem {
    val metres = ceil(totalMm * 1.1 / 1000.0).toInt() // +10% waste
    return HardwareItem("Iron-on edge banding", metres, "22 mm wide, in metres")
}

private fun hingesFor(doorH: Double) = when {
    doorH <= 900 -> 2
    doorH <= 1600 -> 3
    else -> 4
}

private fun shelfCount(innerH: Double, spacing: Double) = max(1, (innerH / spacing).roundToInt() - 1)

// ---- where carcass parts sit (x = left→right, y = up, z = wall→front) ----

private fun sides(w: Double, h: Double, back: Double, t: Double, carcD: Double) =
    listOf(Box3(0.0, 0.0, back, t, h, carcD), Box3(w - t, 0.0, back, t, h, carcD))

private fun dividers(bays: Int, bayW: Double, t: Double, y0: Double, back: Double, innerH: Double, carcD: Double) =
    (1 until bays).map { i -> Box3(t + i * bayW + (i - 1) * t, y0, back, t, innerH, carcD) }

/** [perBay] evenly spaced shelves in each bay between y0 and y0 + innerH. */
private fun shelvesIn(bays: Int, perBay: Int, bayW: Double, t: Double, y0: Double, innerH: Double, back: Double, depth: Double) =
    (0 until bays).flatMap { bay ->
        val x0 = t + bay * (bayW + t) + 1
        (1..perBay).map { k -> Box3(x0, y0 + k * innerH / (perBay + 1) - t / 2, back, bayW - 2, t, depth) }
    }

/** Full-overlay doors across the front, standing on the plinth line. */
private fun doorBoxes(doors: Int, doorW: Double, doorH: Double, gap: Double, plinth: Double, d: Double, t: Double) =
    (0 until doors).map { i -> Box3(gap / 2 + i * (doorW + gap), plinth + gap / 2, d, doorW, doorH, t) }

// ============================================================================

object BookcaseTemplate : Template(
    "bookcase", "Bookcase / shelving unit",
    listOf("bookcase", "bookshelf", "book shelf", "shelving unit", "shelf unit", "shelving", "shelves", "shelf"),
    defaultW = 800.0, defaultH = 1800.0, defaultD = 300.0, maxD = 500.0,
) {
    override fun build(req: BuildRequest): BuildPlan {
        val s = req.settings; val hints = IdeaHints.parse(req.idea)
        val dm = dims(req); val w = dm.w; val h = dm.h; val d = dm.d; val warnings = dm.warnings
        val t = s.carcassThicknessMm; val b = if (hints.noBack) 0.0 else s.backThicknessMm
        val plinth = 70.0
        val carcD = d - b
        val inner = w - 2 * t
        val bays = max(1, ceil(inner / 800.0).toInt())
        val bayW = (inner - (bays - 1) * t) / bays
        val innerH = h - plinth - 2 * t
        val perBay = hints.shelves?.let { ceil(it.toDouble() / bays).toInt() } ?: shelfCount(innerH, 330.0)
        val shelves = perBay * bays

        val parts = mutableListOf(
            sheet("Side", 2, h, carcD, s, grain = true, notes = "Edge band front edge. Drill 5 mm shelf-pin holes every 32 mm.",
                boxes = sides(w, h, b, t, carcD)),
            sheet("Top", 1, inner, carcD, s, notes = "Fits between the sides. Edge band front edge.",
                boxes = listOf(Box3(t, h - t, b, inner, t, carcD))),
            sheet("Bottom", 1, inner, carcD, s, notes = "Fits between the sides, top face at ${(plinth + t).len()}.",
                boxes = listOf(Box3(t, plinth, b, inner, t, carcD))),
            sheet("Plinth front", 1, inner, plinth, s, notes = "Under the bottom, flush with the front.",
                boxes = listOf(Box3(t, 0.0, d - t, inner, plinth, t))),
            sheet("Plinth rear rail", 1, inner, plinth, s, notes = "Under the bottom at the back.",
                boxes = listOf(Box3(t, 0.0, b, inner, plinth, t))),
        )
        if (bays > 1) parts += sheet("Divider", bays - 1, innerH, carcD, s, grain = true,
            notes = "Between bottom and top. Edge band front edge. Drill shelf-pin holes both faces.",
            boxes = dividers(bays, bayW, t, plinth + t, b, innerH, carcD))
        parts += sheet("Shelf", shelves, bayW - 2, carcD - 20, s,
            notes = "Adjustable, 2 mm play, set back 20 mm. Edge band front edge.",
            boxes = shelvesIn(bays, perBay, bayW, t, plinth + t, innerH, b, carcD - 20))
        if (!hints.noBack) parts += splitPanel("Back panel", h, w, s, back = true,
            notes = "Screw into sides, top, bottom${if (bays > 1) ", dividers" else ""} – it squares the unit.",
            frame = PanelFrame(0.0, 0.0, 0.0, w, h))

        val joints = 4 + 2 * (bays - 1) + 4
        val hw = mutableListOf(
            HardwareItem("Wood screws", joints * screwsPerJoint(carcD), "4×40 mm, countersunk (or 7×50 confirmat)"),
            HardwareItem("Shelf pins", shelves * 4, "5 mm"),
            HardwareItem("Wood glue", 1, "PVA, 250 ml"),
        )
        if (!hints.noBack) {
            val backScrews = ceil((2 * (w + h) + (bays - 1) * h) / 150.0).toInt()
            hw += HardwareItem("Back panel screws", backScrews, "3.5×16 mm, every 150 mm")
        }
        if (h > 900) hw += HardwareItem("Anti-tip wall brackets + plugs/screws", 2, "Pick plugs to suit your wall (masonry or plasterboard)")
        hw += edgeBandingItem(2 * h + 2 * inner + (bays - 1) * innerH + shelves * (bayW - 2))

        if (bayW - 2 > 800 && t <= 18) warnings += "Shelves over 800 mm wide in ${t.mm()} mm board will sag under books."
        if (hints.wantsDrawers) warnings += "Drawers aren't part of the offline bookcase template – tap \"Ask Claude\" for a design with drawers."

        val steps = listOf(
            "Cut all parts using the cut layouts. Label each part with its P-number in pencil.",
            "Apply edge banding to the front edges listed in the parts table, then trim flush.",
            "Drill 5 mm shelf-pin holes on the inside of the sides${if (bays > 1) " and both faces of the dividers" else ""}: two rows, 40 mm in from front and back, every 32 mm. Use a scrap jig so every row matches.",
            "Screw the plinth front and rear rail under the bottom panel.",
            "Glue and screw the sides to the top and to the bottom/plinth assembly (pre-drill and countersink).",
            if (bays > 1) "Fit the divider(s): measure ${bayW.len()} bays from the inside of each side, then screw through top and bottom." else "Check the frame is square by measuring both diagonals – they must match.",
            if (!hints.noBack) "Lay the unit face-down, square it (equal diagonals), then screw on the back panel every 150 mm." else "Without a back the unit can rack – add a rear top rail and fix it firmly to the wall.",
            "Stand it up, fix it to the wall with the anti-tip brackets, then insert pins and shelves.",
        )
        return BuildPlan(
            title = "Bookcase ${Units.dims(w, h, d)}",
            summary = "$bays bay${if (bays > 1) "s" else ""}, $shelves adjustable shelves, ${t.mm()} mm ${s.carcassMaterial.lowercase()} carcass on a ${plinth.len()} plinth.",
            widthMm = w, heightMm = h, depthMm = d,
            parts = parts, hardware = hw, steps = steps, warnings = warnings, source = "template:$id",
        )
    }
}

object CabinetTemplate : Template(
    "cabinet", "Cabinet with doors",
    listOf("cabinet", "cupboard", "sideboard", "tv unit", "tv stand", "vanity", "storage unit", "credenza"),
    defaultW = 800.0, defaultH = 900.0, defaultD = 450.0, maxD = 650.0,
) {
    override fun build(req: BuildRequest): BuildPlan {
        val s = req.settings; val hints = IdeaHints.parse(req.idea)
        val dm = dims(req); val w = dm.w; val h = dm.h; val d = dm.d; val warnings = dm.warnings
        val t = s.carcassThicknessMm; val b = s.backThicknessMm
        val plinth = 100.0
        val carcD = d - b
        val inner = w - 2 * t
        val bays = max(1, ceil(inner / 1000.0).toInt())
        val bayW = (inner - (bays - 1) * t) / bays
        val innerH = h - plinth - 2 * t
        val perBay = hints.shelves?.let { ceil(it.toDouble() / bays).toInt() } ?: shelfCount(innerH, 350.0)
        val shelves = perBay * bays
        val doors = hints.doors ?: (bays * if (bayW > 550) 2 else 1)
        val gap = 3.0
        val doorW = (w - gap - (doors - 1) * gap) / doors
        val doorH = h - plinth - gap

        val parts = mutableListOf(
            sheet("Side", 2, h, carcD, s, grain = true, notes = "Edge band front edge. Shelf-pin holes inside.",
                boxes = sides(w, h, b, t, carcD)),
            sheet("Top", 1, inner, carcD, s, notes = "Between the sides.", boxes = listOf(Box3(t, h - t, b, inner, t, carcD))),
            sheet("Bottom", 1, inner, carcD, s, notes = "Between the sides, on the plinth.",
                boxes = listOf(Box3(t, plinth, b, inner, t, carcD))),
            sheet("Plinth front", 1, inner, plinth, s, notes = "Set back 20 mm for toe space.",
                boxes = listOf(Box3(t, 0.0, d - 20 - t, inner, plinth, t))),
            sheet("Plinth rear rail", 1, inner, plinth, s, boxes = listOf(Box3(t, 0.0, b, inner, plinth, t))),
        )
        if (bays > 1) parts += sheet("Divider", bays - 1, innerH, carcD, s, grain = true, notes = "Edge band front edge.",
            boxes = dividers(bays, bayW, t, plinth + t, b, innerH, carcD))
        parts += sheet("Shelf", shelves, bayW - 2, carcD - 20, s, notes = "Adjustable. Edge band front edge.",
            boxes = shelvesIn(bays, perBay, bayW, t, plinth + t, innerH, b, carcD - 20))
        parts += sheet("Door", doors, doorH, doorW, s, grain = true, use = WoodUse.FRONTS,
            notes = "Full overlay, ${gap.mm()} mm gaps. Edge band all 4 edges. 35 mm hinge cups 22 mm from edge.",
            boxes = doorBoxes(doors, doorW, doorH, gap, plinth, d, s.wood(WoodUse.FRONTS).thicknessMm))
        parts += splitPanel("Back panel", h - plinth, w, s, back = true, notes = "Screw on every 150 mm.",
            frame = PanelFrame(0.0, plinth, 0.0, w, h - plinth))

        val hingeEach = hingesFor(doorH)
        val joints = 4 + 2 * (bays - 1) + 4
        val hw = listOf(
            HardwareItem("Concealed hinges, full overlay, soft-close", doors * hingeEach, "35 mm cup, 110°, with mounting plates"),
            HardwareItem("Handles or knobs", doors, ""),
            HardwareItem("Wood screws", joints * screwsPerJoint(carcD), "4×40 mm countersunk"),
            HardwareItem("Hinge screws", doors * hingeEach * 4, "4×16 mm (if not supplied)"),
            HardwareItem("Shelf pins", shelves * 4, "5 mm"),
            HardwareItem("Back panel screws", ceil((2 * (w + h - plinth)) / 150.0).toInt(), "3.5×16 mm"),
            HardwareItem("Wood glue", 1, "PVA, 250 ml"),
            HardwareItem("Wall fixing brackets + plugs/screws", 2, "To suit your wall"),
            edgeBandingItem(2 * h + 2 * inner + shelves * bayW + doors * 2 * (doorW + doorH)),
        )
        if (hints.wantsDrawers) warnings += "Drawers aren't in the offline cabinet template – tap \"Ask Claude\" for drawers."
        if (doorW > 600) warnings += "Doors wider than 600 mm (${doorW.len()}) may sag – consider ${doors + 1} doors."

        val steps = listOf(
            "Cut all parts from the cut layouts and label them with their P-numbers.",
            "Edge band the sides, shelves and all four edges of each door.",
            "Drill shelf-pin holes inside the sides${if (bays > 1) " and dividers" else ""}.",
            "Drill 35 mm hinge cups in the doors, 22 mm from the hinge edge, ${hingeEach} per door (100 mm from top and bottom, rest evenly spaced).",
            "Assemble plinth, bottom, sides and top with glue and screws. Check diagonals for square.",
            "Screw on the back panel to lock the carcass square.",
            "Mount the hinge plates on the sides, clip doors on, and adjust the hinges for even ${gap.mm()} mm gaps.",
            "Fit handles, fix the cabinet to the wall, insert shelves.",
        )
        return BuildPlan(
            title = "Cabinet ${Units.dims(w, h, d)}",
            summary = "$doors door${if (doors > 1) "s" else ""}, $shelves adjustable shelf/shelves, ${t.mm()} mm ${s.carcassMaterial.lowercase()} on a ${plinth.len()} plinth.",
            widthMm = w, heightMm = h, depthMm = d,
            parts = parts, hardware = hw, steps = steps, warnings = warnings, source = "template:$id",
        )
    }
}

object WardrobeTemplate : Template(
    "wardrobe", "Wardrobe",
    listOf("wardrobe", "closet", "armoire", "clothes", "hanging"),
    defaultW = 1200.0, defaultH = 2200.0, defaultD = 600.0, maxD = 700.0,
) {
    override fun build(req: BuildRequest): BuildPlan {
        val s = req.settings; val hints = IdeaHints.parse(req.idea)
        val dm = dims(req); val w = dm.w; val h = dm.h; val d = dm.d; val warnings = dm.warnings
        val t = s.carcassThicknessMm; val b = s.backThicknessMm
        val plinth = 70.0
        val carcD = d - b
        val inner = w - 2 * t
        val bays = max(1, ceil(inner / 1000.0).toInt())
        val bayW = (inner - (bays - 1) * t) / bays
        val innerH = h - plinth - 2 * t
        val extraShelves = hints.shelves ?: 0
        val doors = hints.doors ?: (bays * if (bayW > 550) 2 else 1)
        val gap = 3.0
        val doorW = (w - gap - (doors - 1) * gap) / doors
        val doorH = h - plinth - gap
        val hingeEach = hingesFor(doorH)

        val hatY = h - t - 300 - t
        val parts = mutableListOf(
            sheet("Side", 2, h, carcD, s, grain = true, notes = "Edge band front edge.", boxes = sides(w, h, b, t, carcD)),
            sheet("Top", 1, inner, carcD, s, boxes = listOf(Box3(t, h - t, b, inner, t, carcD))),
            sheet("Bottom", 1, inner, carcD, s, boxes = listOf(Box3(t, plinth, b, inner, t, carcD))),
            sheet("Plinth front", 1, inner, plinth, s, boxes = listOf(Box3(t, 0.0, d - t, inner, plinth, t))),
            sheet("Plinth rear rail", 1, inner, plinth, s, boxes = listOf(Box3(t, 0.0, b, inner, plinth, t))),
            sheet("Hat shelf", bays, bayW - 2, carcD - 20, s, notes = "Fixed 300 mm below the top. Edge band front.",
                boxes = (0 until bays).map { bay -> Box3(t + bay * (bayW + t) + 1, hatY, b, bayW - 2, t, carcD - 20) }),
        )
        if (bays > 1) parts += sheet("Divider", bays - 1, innerH, carcD, s, grain = true, notes = "Edge band front edge.",
            boxes = dividers(bays, bayW, t, plinth + t, b, innerH, carcD))
        if (extraShelves > 0) parts += sheet("Extra shelf", extraShelves, bayW - 2, carcD - 20, s, notes = "Adjustable.",
            boxes = (0 until extraShelves).map { j ->
                val bay = j % bays
                val inBay = (extraShelves - bay + bays - 1) / bays   // how many land in this bay
                val k = j / bays + 1
                val span = hatY - (plinth + t)
                Box3(t + bay * (bayW + t) + 1, plinth + t + k * span / (inBay + 1) - t / 2, b, bayW - 2, t, carcD - 20)
            })
        parts += sheet("Door", doors, doorH, doorW, s, grain = true, use = WoodUse.FRONTS, notes = "Full overlay. Edge band all edges.",
            boxes = doorBoxes(doors, doorW, doorH, gap, plinth, d, s.wood(WoodUse.FRONTS).thicknessMm))
        parts += splitPanel("Back panel", h - plinth, w, s, back = true, notes = "Screw on every 150 mm.",
            frame = PanelFrame(0.0, plinth, 0.0, w, h - plinth))

        val joints = 4 + 2 * (bays - 1) + 4 + 2 * bays
        val hw = listOf(
            HardwareItem("Wardrobe rail (oval)", bays, "Cut to ${(bayW - 2).len()} each"),
            HardwareItem("Rail end supports", bays * 2, "Fix 50 mm below hat shelf, centred front-to-back"),
            HardwareItem("Concealed hinges, full overlay, soft-close", doors * hingeEach, "35 mm cup, 110°"),
            HardwareItem("Handles", doors, ""),
            HardwareItem("Wood screws", joints * screwsPerJoint(carcD), "4×40 mm countersunk"),
            HardwareItem("Shelf pins", extraShelves * 4, "5 mm"),
            HardwareItem("Back panel screws", ceil((2 * (w + h - plinth) + (bays - 1) * h) / 150.0).toInt(), "3.5×16 mm"),
            HardwareItem("Anti-tip wall brackets + plugs/screws", 2, "Essential for a unit this tall"),
            HardwareItem("Wood glue", 1, "PVA, 500 ml"),
            edgeBandingItem(2 * h + (bays - 1) * innerH + (bays + extraShelves) * bayW + doors * 2 * (doorW + doorH)),
        ).filter { it.qty > 0 }

        if (h > s.sheetLengthMm - 2 * s.edgeTrimMm) warnings += "Sides (${h.len()}) are longer than your sheets – use a taller plinth or longer sheets."
        if (h > 2350) warnings += "A ${h.len()} unit can't be tilted upright under a typical 2500 mm ceiling – build it in place or leave 100 mm+ clearance."
        if (hints.wantsDrawers) warnings += "Drawers aren't in the offline wardrobe template – tap \"Ask Claude\" for drawers."

        val steps = listOf(
            "Cut all parts and label them with their P-numbers.",
            "Edge band visible edges and all door edges.",
            "Assemble the carcass on its back near where it will stand (it's big).",
            "Fit the hat shelf in each bay 300 mm below the top with screws through the sides/divider.",
            "Square the carcass (equal diagonals) and screw on the back panel.",
            "Stand it up, fix it to the wall with the anti-tip brackets.",
            "Cut each rail to ${(bayW - 2).len()} and fit it on its end supports 50 mm below the hat shelf.",
            "Drill hinge cups, hang doors (${hingeEach} hinges each), adjust gaps, fit handles.",
        )
        return BuildPlan(
            title = "Wardrobe ${Units.dims(w, h, d)}",
            summary = "$bays hanging bay${if (bays > 1) "s" else ""} with hat shelf and rail, $doors doors.",
            widthMm = w, heightMm = h, depthMm = d,
            parts = parts, hardware = hw, steps = steps, warnings = warnings, source = "template:$id",
        )
    }
}

object DeskTemplate : Template(
    "desk", "Desk",
    listOf("desk", "work desk", "computer desk", "study table", "writing table", "table"),
    defaultW = 1200.0, defaultH = 740.0, defaultD = 600.0, maxD = 900.0,
) {
    override fun build(req: BuildRequest): BuildPlan {
        val s = req.settings
        val dm = dims(req); val w = dm.w; val d = dm.d; val warnings = dm.warnings
        // desk height should be ergonomic regardless of room height
        val h = if (req.heightMm == null || req.heightMm > 1100) 740.0 else dm.h
        if (req.heightMm != null && req.heightMm > 1100) warnings += "Used 740 mm desk height (the height field looked like a room height)."
        val t = s.carcassThicknessMm
        val tt = s.wood(WoodUse.TOPS).thicknessMm
        val topT = 2 * tt
        val legD = d - 30

        val parts = listOf(
            sheet("Top layer", 2, w, d, s, use = WoodUse.TOPS, notes = "Glue and screw two layers for a stiff ${topT.mm()} mm top. Edge band front and ends.",
                boxes = listOf(Box3(0.0, h - topT, 0.0, w, tt, d), Box3(0.0, h - tt, 0.0, w, tt, d))),
            sheet("Leg panel", 2, h - topT, legD, s, grain = true, notes = "Flush with the back of the top, 30 mm in from the front.",
                boxes = listOf(Box3(0.0, 0.0, 0.0, t, h - topT, legD), Box3(w - t, 0.0, 0.0, t, h - topT, legD))),
            sheet("Modesty panel", 1, w - 2 * t, 350.0, s, notes = "Between the legs, 100 mm back from the front edge.",
                boxes = listOf(Box3(t, h - topT - 350, d - 100 - t, w - 2 * t, 350.0, t))),
            sheet("Rear rail", 1, w - 2 * t, 100.0, s, notes = "Between the legs at the back, under the top.",
                boxes = listOf(Box3(t, h - topT - 100, 0.0, w - 2 * t, 100.0, t))),
        )
        val hw = listOf(
            HardwareItem("Steel corner brackets", 8, "40 mm, with 4×16 mm screws"),
            HardwareItem("Wood screws", 40, "4×30 mm (top layers) + 4×50 mm (frame)"),
            HardwareItem("Cable grommet", 1, "60 mm, rear centre"),
            HardwareItem("Levelling feet or felt pads", 4, ""),
            HardwareItem("Wood glue", 1, "PVA, 250 ml"),
            edgeBandingItem(2 * (w + d) + 2 * 2 * (h - topT)),
        )
        if (w > 1600) warnings += "Over 1600 mm wide: add a centre leg or a steel stiffener under the top."
        val steps = listOf(
            "Cut parts and label them.",
            "Glue the two top layers face to face, screw from underneath every 200 mm, and clamp until dry. Sand the edges flush and edge band.",
            "Screw the modesty panel and the rear rail between the two leg panels (modesty 100 mm back from front, rail flush at the top back).",
            "Check the frame is square, then flip the top upside down, centre the frame on it, and fix with corner brackets (2 per leg, 4 along the rails).",
            "Drill the cable grommet hole at rear centre, fit feet, flip upright.",
        )
        return BuildPlan(
            title = "Desk ${Units.dims(w, h, d)}",
            summary = "Panel-leg desk with a ${topT.mm()} mm laminated top, modesty panel and cable grommet.",
            widthMm = w, heightMm = h, depthMm = d,
            parts = parts, hardware = hw, steps = steps, warnings = warnings, source = "template:$id",
        )
    }
}

object WorkbenchTemplate : Template(
    "workbench", "Workbench (timber frame)",
    listOf("workbench", "work bench", "garage bench", "potting bench", "bench"),
    defaultW = 1500.0, defaultH = 900.0, defaultD = 600.0, maxD = 900.0,
) {
    override fun build(req: BuildRequest): BuildPlan {
        val s = req.settings
        val dm = dims(req); val w = dm.w; val d = dm.d; val warnings = dm.warnings
        val h = if (req.heightMm == null || req.heightMm > 1200) 900.0 else dm.h
        if (req.heightMm != null && req.heightMm > 1200) warnings += "Used 900 mm bench height (the height field looked like a room height)."
        val (thin, wide) = parseSection(s.timberSection)
        val t = s.carcassThicknessMm
        val tt = s.wood(WoodUse.TOPS).thicknessMm
        val topT = 2 * tt
        val frameL = w - 100
        val frameD = d - 100
        val timber = s.timberMaterial
        fun tb(name: String, qty: Int, len: Double, notes: String = "", boxes: List<Box3> = emptyList()) =
            Part(name, qty, r(len), wide, thin, timber, Stock.TIMBER, notes = notes, boxes = boxes)
        val railYs = listOf(h - topT - wide, 150.0)

        val parts = listOf(
            tb("Leg", 4, h - topT, "Square ends. Wide face to the front.",
                boxes = listOf(50.0, 50 + frameL - wide).flatMap { x ->
                    listOf(50 + thin, 50 + frameD - 2 * thin).map { z -> Box3(x, 0.0, z, wide, h - topT, thin) }
                }),
            tb("Long rail", 4, frameL, "2 at the top, 2 at 150 mm from the floor, screwed to the outside of the legs.",
                boxes = railYs.flatMap { y -> listOf(50.0, 50 + frameD - thin).map { z -> Box3(50.0, y, z, frameL, wide, thin) } }),
            tb("Short rail", 4, frameD - 2 * thin, "Between the long rails at each end.",
                boxes = railYs.flatMap { y ->
                    listOf(50 + wide, 50 + frameL - wide - thin).map { x -> Box3(x, y, 50 + thin, thin, wide, frameD - 2 * thin) }
                }),
            sheet("Top layer", 2, w, d, s, use = WoodUse.TOPS, notes = "Two layers glued and screwed = ${topT.mm()} mm top, 50 mm overhang.",
                boxes = listOf(Box3(0.0, h - topT, 0.0, w, tt, d), Box3(0.0, h - tt, 0.0, w, tt, d))),
            sheet("Lower shelf", 1, frameL, frameD, s, notes = "Notch ${thin.mm()}×${wide.mm()} mm at each corner around the legs.",
                boxes = listOf(Box3(50.0, 150 + wide, 50.0, frameL, t, frameD))),
        )
        val hw = listOf(
            HardwareItem("Structural screws", 48, "6×90 mm (frame joints, 3 per joint)"),
            HardwareItem("Wood screws", 40, "4×40 mm (top layers and shelf)"),
            HardwareItem("Wood glue", 1, "PVA, 500 ml"),
        )
        val steps = listOf(
            "Cut timber to length from the timber plan and sheet parts from the cut layouts.",
            "Build two end frames: screw a short rail between two legs at the top and at 150 mm up.",
            "Join the end frames with the long rails screwed to the outside faces of the legs (3 screws per joint, pre-drill).",
            "Check diagonals for square. Notch the lower shelf around the legs and drop it onto the lower rails.",
            "Glue and screw the two top layers together, then fix the top to the frame from below, 50 mm overhang all round.",
        )
        return BuildPlan(
            title = "Workbench ${Units.dims(w, h, d)}",
            summary = "Timber-frame bench (${s.timberSection} mm), ${topT.mm()} mm double-layer top and a lower shelf.",
            widthMm = w, heightMm = h, depthMm = d,
            parts = parts, hardware = hw, steps = steps, warnings = warnings, source = "template:$id",
        )
    }

    private fun parseSection(sec: String): Pair<Double, Double> {
        val n = Regex("""\d+(\.\d+)?""").findAll(sec).map { it.value.toDouble() }.toList()
        return if (n.size >= 2) minOf(n[0], n[1]) to max(n[0], n[1]) else 45.0 to 70.0
    }
}

object WallShelvesTemplate : Template(
    "wall_shelves", "Floating wall shelves",
    listOf("floating shel", "wall shel", "shelves on the wall", "shelf on the wall", "wall-mounted shel", "wall mounted shel"),
    defaultW = 900.0, defaultH = 1200.0, defaultD = 220.0, maxD = 350.0,
) {
    override fun build(req: BuildRequest): BuildPlan {
        val s = req.settings; val hints = IdeaHints.parse(req.idea)
        val dm = dims(req); val w = dm.w; val h = dm.h; val d = dm.d; val warnings = dm.warnings
        val count = hints.shelves ?: 3
        val t = s.wood(WoodUse.TOPS).thicknessMm
        val brackets = max(2, ceil(w / 400.0).toInt())
        val spacing = h / (count + 1)
        val parts = listOf(
            sheet("Shelf layer", count * 2, w, d, s, grain = true, use = WoodUse.TOPS,
                notes = "Glue pairs face to face = ${(2 * t).mm()} mm thick shelves. Edge band front and ends.",
                boxes = (1..count).flatMap { k ->
                    val y = spacing * k
                    listOf(Box3(0.0, y, 0.0, w, t, d), Box3(0.0, y + t, 0.0, w, t, d))
                }),
        )
        val hw = listOf(
            HardwareItem("Hidden floating-shelf brackets (rod type)", brackets * count, "Rods ≥ ${(d * 0.7).roundToInt()} mm long, 12 mm Ø"),
            HardwareItem("Wall plugs + screws", brackets * count * 2, "Masonry: 8 mm plugs, 5×60 screws. Plasterboard: fix into studs"),
            HardwareItem("Wood glue", 1, "PVA, 250 ml"),
            edgeBandingItem(count * (w + 2 * d)),
        )
        if (w > 1200) warnings += "Shelves over 1200 mm need a bracket every 400 mm and a solid wall."
        val steps = listOf(
            "Cut the shelf layers and glue them in pairs; clamp flat overnight. Sand flush and edge band.",
            "Mark a level line for each shelf, about ${spacing.roundToInt()} mm apart over a ${h.len()} zone.",
            "Fix the brackets on each line: $brackets per shelf, evenly spaced, ending 100 mm from each end. Check for pipes and cables before drilling.",
            "Hold each shelf against its brackets, mark the rod positions on the back edge, and drill matching holes 1 mm oversize, centred in the thickness.",
            "Slide the shelves onto the rods. A dab of construction adhesive in the holes stops them pulling off.",
        )
        return BuildPlan(
            title = "$count floating shelves ${Units.dims(w, d)}",
            summary = "$count shelves, ${(2 * t).mm()} mm thick, on $brackets hidden brackets each.",
            widthMm = w, heightMm = h, depthMm = d,
            parts = parts, hardware = hw, steps = steps, warnings = warnings, source = "template:$id",
        )
    }
}

object Templates {
    // order matters: more specific phrases first
    val all: List<Template> = listOf(
        WallShelvesTemplate, WardrobeTemplate, WorkbenchTemplate, CabinetTemplate, DeskTemplate, BookcaseTemplate,
    )

    fun match(idea: String): Template? {
        val t = idea.lowercase()
        return all.firstOrNull { tpl -> tpl.keywords.any { it in t } }
    }

    fun byId(id: String) = all.firstOrNull { it.id == id }
}
