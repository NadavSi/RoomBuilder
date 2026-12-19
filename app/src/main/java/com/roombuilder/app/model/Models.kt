package com.roombuilder.app.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** All lengths are millimetres internally; [Units] only changes what the user sees and types. */

data class Measurement(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val mm: Double,
    val fromAr: Boolean = false,
    /** "tape", "ar" or "photo". */
    val source: String = if (fromAr) "ar" else "tape",
    /** The photo this came from, so re-measuring that photo replaces it. */
    val photoId: String? = null,
    /** How it was worked out, e.g. "perspective-corrected from A4 sheet". */
    val note: String = "",
)

enum class Stock { SHEET, TIMBER }

/**
 * Where one piece sits in the finished build: a box, min corner + size in mm, with
 * x = left→right, y = floor→up, z = back (wall) → front. A sloped piece (a stair stringer, a brace,
 * a handrail) is that box tilted by [tiltDeg] about its own centre, around the [tiltAxis] ('z' or 'x'):
 * about z, a positive tilt raises its right (+x) end; about x, it raises its front (+z) end.
 * The sizes stay the piece's own, before tilting. [cuts] trim it where it meets other parts.
 */
data class Box3(
    val x: Double, val y: Double, val z: Double, val w: Double, val h: Double, val d: Double,
    val tiltDeg: Double = 0.0, val tiltAxis: Char = 'z',
    val cuts: List<Cut> = emptyList(),
) {
    val tilted: Boolean get() = tiltDeg != 0.0
}

/**
 * A straight saw cut across a piece, along the plane where build coordinate [axis] ('x', 'y' or 'z')
 * is [at] mm; [keepBelow] keeps the side below it. On a sloped piece, a cut on y is a level cut (where
 * it sits on the floor or tucks under a landing) and one on x or z is a plumb cut (where it butts a
 * post, header or landing).
 */
data class Cut(val axis: Char, val at: Double, val keepBelow: Boolean)

data class Part(
    val name: String,
    val qty: Int,
    val lengthMm: Double,
    val widthMm: Double,
    val thicknessMm: Double,
    val material: String,
    val stock: Stock = Stock.SHEET,
    /** If true the part may not be rotated on the sheet (keeps grain running along the length). */
    val grainLocked: Boolean = false,
    val notes: String = "",
    /** One box per piece (up to qty) for the 3D view and blueprint. Empty = not placed. */
    val boxes: List<Box3> = emptyList(),
)

data class HardwareItem(val name: String, val qty: Int, val spec: String = "")

data class BuildPlan(
    val title: String,
    val summary: String,
    val widthMm: Double,
    val heightMm: Double,
    val depthMm: Double,
    val parts: List<Part>,
    val hardware: List<HardwareItem>,
    val steps: List<String>,
    val warnings: List<String> = emptyList(),
    /** "template:<id>" or "claude". */
    val source: String,
)

/**
 * One kind of wood or board you can build with, as you'd buy it: e.g. 18 mm oak-veneered MDF in
 * 2440 × 1220 sheets, or planed pine 45 × 70 in 2400 mm lengths. For timber, [widthMm] × [thicknessMm]
 * is the section and [lengthMm] the stock length.
 */
data class Wood(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val stock: Stock = Stock.SHEET,
    val thicknessMm: Double,
    val lengthMm: Double,
    val widthMm: Double,
    /** Its colour in the 3D views, ARGB. */
    val color: Int,
) {
    /** "18 mm Oak-veneered MDF" or "Pine timber 45×70". */
    val label: String get() = if (stock == Stock.TIMBER) "$name ${thicknessMm.mm()}×${widthMm.mm()}" else "${thicknessMm.mm()} mm $name"
    /** "2440 × 1220 sheets" or "2400 lengths", in mm. */
    val sizeText: String get() = if (stock == Stock.TIMBER) "${lengthMm.mm()} mm lengths" else "${lengthMm.mm()} × ${widthMm.mm()} sheets"

    fun matches(material: String, thickness: Double, kind: Stock) =
        stock == kind && name.equals(material.trim(), ignoreCase = true) && (kind == Stock.TIMBER || kotlin.math.abs(thicknessMm - thickness) < 0.6)

    companion object {
        // colours for the 3D views
        const val BIRCH = 0xFFDDBB8A.toInt()
        const val PINE = 0xFFE4C48C.toInt()
        const val OAK = 0xFFC49A64.toInt()
        const val WALNUT = 0xFF7A5238.toInt()
        const val CHERRY = 0xFFA5603E.toInt()
        const val MDF = 0xFFCDBAA0.toInt()
        const val WHITE = 0xFFECEAE4.toInt()
        const val GREY = 0xFF9A9893.toInt()
        const val BLACK = 0xFF3A3835.toInt()
        val COLORS = listOf(BIRCH, PINE, OAK, CHERRY, WALNUT, MDF, WHITE, GREY, BLACK)

        val DEFAULTS = listOf(
            Wood("ply18", "Plywood", Stock.SHEET, 18.0, 2440.0, 1220.0, BIRCH),
            Wood("mdf6", "MDF", Stock.SHEET, 6.0, 2440.0, 1220.0, MDF),
            Wood("oakmdf18", "Oak-veneered MDF", Stock.SHEET, 18.0, 2440.0, 1220.0, OAK),
            Wood("walnutply18", "Walnut-veneered plywood", Stock.SHEET, 18.0, 2440.0, 1220.0, WALNUT),
            Wood("melamine18", "White melamine chipboard", Stock.SHEET, 18.0, 2800.0, 2070.0, WHITE),
            Wood("pineboard18", "Pine furniture board", Stock.SHEET, 18.0, 2400.0, 600.0, PINE),
            Wood("oaktop27", "Solid oak worktop", Stock.SHEET, 27.0, 3000.0, 620.0, OAK),
            Wood("pine45x70", "Pine timber", Stock.TIMBER, 45.0, 2400.0, 70.0, PINE),
        )
        val DEFAULT_USES = mapOf(
            WoodUse.BOARDS to "ply18", WoodUse.BACKS to "mdf6", WoodUse.FRONTS to "ply18",
            WoodUse.TOPS to "ply18", WoodUse.TIMBER to "pine45x70",
        )
    }
}

/** What a wood is used for in the templates' builds; Claude gets the whole list to choose from. */
enum class WoodUse(val label: String, val detail: String, val stock: Stock) {
    BOARDS("Main boards", "sides, tops, bottoms, dividers and shelves of cabinets", Stock.SHEET),
    BACKS("Backs", "back panels", Stock.SHEET),
    FRONTS("Doors and fronts", "doors and drawer fronts", Stock.SHEET),
    TOPS("Worktops and wall shelves", "desk and bench tops, floating shelves", Stock.SHEET),
    TIMBER("Timber", "frames and legs", Stock.TIMBER),
}

data class MaterialSettings(
    /** Your woods and boards, to build with. */
    val woods: List<Wood> = Wood.DEFAULTS,
    /** Which wood each use takes, by id. */
    val uses: Map<WoodUse, String> = Wood.DEFAULT_USES,
    val kerfMm: Double = 3.0,
    val edgeTrimMm: Double = 5.0,
    val fitClearanceMm: Double = 10.0,
) {
    /** The wood for [u]: the one chosen, else the first of the right kind, never nothing. */
    fun wood(u: WoodUse): Wood =
        woods.firstOrNull { it.id == uses[u] && it.stock == u.stock }
            ?: woods.firstOrNull { it.stock == u.stock }
            ?: Wood.DEFAULTS.first { it.id == Wood.DEFAULT_USES[u] }

    /** The wood a part is made of, if it's one of yours. */
    fun find(material: String, thicknessMm: Double, stock: Stock): Wood? =
        woods.firstOrNull { it.matches(material, thicknessMm, stock) }
            ?: if (stock == Stock.TIMBER) null else woods.firstOrNull { it.stock == stock && it.name.equals(material.trim(), ignoreCase = true) }

    /** Sheet size for a part's material: its own if it's in the list, else the main boards'. */
    fun sheetFor(material: String, thicknessMm: Double): Pair<Double, Double> =
        (find(material, thicknessMm, Stock.SHEET) ?: wood(WoodUse.BOARDS)).let { it.lengthMm to it.widthMm }

    fun timberLengthFor(material: String): Double =
        (woods.firstOrNull { it.stock == Stock.TIMBER && it.name.equals(material.trim(), ignoreCase = true) } ?: wood(WoodUse.TIMBER)).lengthMm

    // the main boards, backs and timber, as the templates and planners use them
    val carcassMaterial get() = wood(WoodUse.BOARDS).name
    val carcassThicknessMm get() = wood(WoodUse.BOARDS).thicknessMm
    val sheetLengthMm get() = wood(WoodUse.BOARDS).lengthMm
    val sheetWidthMm get() = wood(WoodUse.BOARDS).widthMm
    val backMaterial get() = wood(WoodUse.BACKS).name
    val backThicknessMm get() = wood(WoodUse.BACKS).thicknessMm
    val timberMaterial get() = wood(WoodUse.TIMBER).name
    val timberStockLengthMm get() = wood(WoodUse.TIMBER).lengthMm
    /** "45x70": thickness × width. */
    val timberSection get() = wood(WoodUse.TIMBER).let { "${it.thicknessMm.mm()}x${it.widthMm.mm()}" }
}

// ---------------- Photos ----------------

/** A point in the saved photo's pixels. */
data class P2(val x: Float, val y: Float)

data class PhotoLine(
    val id: String = UUID.randomUUID().toString(),
    val a: P2,
    val b: P2,
    val label: String = "",
    /** A size the user measured with a tape; beats anything worked out from the photo. */
    val typedMm: Double? = null,
)

enum class RefKind { LINE, RECT }

/**
 * The known size that gives the photo its scale. LINE: 2 points and [widthMm].
 * RECT: 4 corners (top-left, top-right, bottom-right, bottom-left) and its real width × height,
 * which also corrects perspective for anything on the same flat surface.
 */
data class PhotoRef(
    val kind: RefKind,
    val pts: List<P2>,
    val widthMm: Double,
    val heightMm: Double = 0.0,
    val name: String = "Reference",
    /** What the rectangle lies on: the build stands against that wall, or on that floor. */
    val surface: Surface = Surface.WALL,
)

enum class Surface { WALL, FLOOR }

data class PhotoSheet(
    val id: String = UUID.randomUUID().toString(),
    /** File name in the app's private photos folder. */
    val file: String,
    val w: Int,
    val h: Int,
    val lines: List<PhotoLine> = emptyList(),
    val ref: PhotoRef? = null,
    /** Where the bottom-centre of the build goes in the "in your photo" view, photo pixels. */
    val anchor: P2? = null,
    /** The camera's focal length as a 35 mm equivalent, from the photo's EXIF; null if it had none. */
    val focal35: Double? = null,
    /** How far the build is turned about its own centre in the "in your photo" view, degrees. */
    val turnDeg: Float = 0f,
    /** Tipped about its left-right axis, degrees: positive brings the top toward the camera. */
    val tiltDeg: Float = 0f,
    /** Leaning sideways about its front-back axis, degrees: positive leans the top to the right. */
    val leanDeg: Float = 0f,
    /** How far the build stands off the reference's surface in the photo view, mm (out from the wall, up off the floor). */
    val offsetMm: Float = 0f,
    /** The reference was found by the app, not marked by the user, and nobody has checked it yet. */
    val refFound: Boolean = false,
    /** The user's rough freehand drawing of the build they want, strokes in photo pixels. */
    val sketch: List<List<P2>> = emptyList(),
    /** Things brushed out of the photo (furniture, clutter), filled from what's around them. */
    val erase: List<EraseStroke> = emptyList(),
)

/**
 * A picture of something the user likes and wants copied or borrowed from (a staircase they saw,
 * a shelf's style): not their space. Sent to Claude with [note], what to take from it.
 */
data class Inspiration(
    val id: String = UUID.randomUUID().toString(),
    /** File name in the app's private photos folder. */
    val file: String,
    val w: Int,
    val h: Int,
    val note: String = "",
)

/** One brush stroke over something to remove from a photo: points and brush radius in photo pixels. */
data class EraseStroke(val pts: List<P2>, val radius: Float)

/**
 * The room the build is shown in, in the 3D room view. Coordinates are those of the main photo's
 * reference rectangle (its plane is the back wall): [centerMm] is where the room's middle falls
 * along the wall. Sizes in mm.
 */
data class RoomSettings(
    val photoId: String,
    val widthMm: Double,
    val heightMm: Double,
    val depthMm: Double,
    val centerMm: Double,
    /** Other photos that show the same reference rectangle, untouched, so they share its coordinates. */
    val extraPhotoIds: List<String> = emptyList(),
)

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "New project",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val measurements: List<Measurement> = emptyList(),
    val idea: String = "",
    val buildWidthMm: Double? = null,
    val buildHeightMm: Double? = null,
    val buildDepthMm: Double? = null,
    val plan: BuildPlan? = null,
    val photos: List<PhotoSheet> = emptyList(),
    /** Changes asked of the current plan, oldest first; cleared when the plan is made afresh. */
    val changes: List<String> = emptyList(),
    /** A change typed in but not made yet: kept until it succeeds, so a failed or slow one needn't be retyped. */
    val pendingChange: String = "",
    /** The 3D room view's room, once the user has set it up; null until then. */
    val room: RoomSettings? = null,
    /** Pictures of things to copy or take ideas from, for the design. */
    val inspiration: List<Inspiration> = emptyList(),
)

// ---------------- JSON ----------------

object Json {
    fun project(p: Project): JSONObject = JSONObject().apply {
        put("id", p.id); put("name", p.name)
        put("createdAt", p.createdAt); put("updatedAt", p.updatedAt)
        put("measurements", JSONArray().apply { p.measurements.forEach { put(measurement(it)) } })
        put("idea", p.idea)
        p.buildWidthMm?.let { put("buildWidthMm", it) }
        p.buildHeightMm?.let { put("buildHeightMm", it) }
        p.buildDepthMm?.let { put("buildDepthMm", it) }
        if (p.changes.isNotEmpty()) put("changes", JSONArray(p.changes))
        if (p.pendingChange.isNotBlank()) put("pendingChange", p.pendingChange)
        p.plan?.let { put("plan", plan(it)) }
        put("photos", JSONArray().apply { p.photos.forEach { put(photo(it)) } })
        if (p.inspiration.isNotEmpty()) put("inspiration", JSONArray().apply {
            p.inspiration.forEach { i -> put(JSONObject().put("id", i.id).put("file", i.file).put("w", i.w).put("h", i.h).put("note", i.note)) }
        })
        p.room?.let { r ->
            put("room", JSONObject().apply {
                put("photoId", r.photoId); put("widthMm", r.widthMm); put("heightMm", r.heightMm)
                put("depthMm", r.depthMm); put("centerMm", r.centerMm)
                if (r.extraPhotoIds.isNotEmpty()) put("extraPhotoIds", JSONArray(r.extraPhotoIds))
            })
        }
    }

    fun project(o: JSONObject): Project = Project(
        id = o.getString("id"),
        name = o.optString("name", "Project"),
        createdAt = o.optLong("createdAt"),
        updatedAt = o.optLong("updatedAt"),
        measurements = o.optJSONArray("measurements").objects().map { measurement(it) },
        idea = o.optString("idea"),
        buildWidthMm = o.optDoubleOrNull("buildWidthMm"),
        buildHeightMm = o.optDoubleOrNull("buildHeightMm"),
        buildDepthMm = o.optDoubleOrNull("buildDepthMm"),
        changes = o.optJSONArray("changes")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
        pendingChange = o.optString("pendingChange", ""),
        plan = o.optJSONObject("plan")?.let { plan(it) },
        photos = o.optJSONArray("photos").objects().mapNotNull { runCatching { photo(it) }.getOrNull() },
        inspiration = o.optJSONArray("inspiration").objects().mapNotNull { i ->
            runCatching { Inspiration(i.getString("id"), i.getString("file"), i.getInt("w"), i.getInt("h"), i.optString("note")) }.getOrNull()
        },
        room = o.optJSONObject("room")?.let { r ->
            runCatching {
                RoomSettings(
                    photoId = r.getString("photoId"), widthMm = r.getDouble("widthMm"), heightMm = r.getDouble("heightMm"),
                    depthMm = r.getDouble("depthMm"), centerMm = r.getDouble("centerMm"),
                    extraPhotoIds = r.optJSONArray("extraPhotoIds").strings(),
                )
            }.getOrNull()
        },
    )

    fun measurement(m: Measurement) = JSONObject().apply {
        put("id", m.id); put("label", m.label); put("mm", m.mm); put("fromAr", m.fromAr)
        put("source", m.source); m.photoId?.let { put("photoId", it) }; put("note", m.note)
    }

    fun measurement(o: JSONObject): Measurement {
        val fromAr = o.optBoolean("fromAr")
        return Measurement(
            id = o.optString("id", UUID.randomUUID().toString()),
            label = o.optString("label"),
            mm = o.optDouble("mm", 0.0),
            fromAr = fromAr,
            source = o.optString("source", if (fromAr) "ar" else "tape"),
            photoId = o.optString("photoId").ifEmpty { null },
            note = o.optString("note"),
        )
    }

    fun plan(p: BuildPlan) = JSONObject().apply {
        put("title", p.title); put("summary", p.summary)
        put("widthMm", p.widthMm); put("heightMm", p.heightMm); put("depthMm", p.depthMm)
        put("source", p.source)
        put("parts", JSONArray().apply { p.parts.forEach { put(part(it)) } })
        put("hardware", JSONArray().apply {
            p.hardware.forEach { put(JSONObject().put("name", it.name).put("qty", it.qty).put("spec", it.spec)) }
        })
        put("steps", JSONArray(p.steps))
        put("warnings", JSONArray(p.warnings))
    }

    fun plan(o: JSONObject) = BuildPlan(
        title = o.optString("title"),
        summary = o.optString("summary"),
        widthMm = o.optDouble("widthMm", 0.0),
        heightMm = o.optDouble("heightMm", 0.0),
        depthMm = o.optDouble("depthMm", 0.0),
        parts = o.optJSONArray("parts").objects().map { part(it) },
        hardware = o.optJSONArray("hardware").objects().map {
            HardwareItem(it.optString("name"), it.optInt("qty", 1), it.optString("spec"))
        },
        steps = o.optJSONArray("steps").strings(),
        warnings = o.optJSONArray("warnings").strings(),
        source = o.optString("source", "template"),
    )

    fun part(p: Part) = JSONObject().apply {
        put("name", p.name); put("qty", p.qty)
        put("lengthMm", p.lengthMm); put("widthMm", p.widthMm); put("thicknessMm", p.thicknessMm)
        put("material", p.material); put("stock", p.stock.name)
        put("grainLocked", p.grainLocked); put("notes", p.notes)
        put("boxes", JSONArray().apply {
            // a tilted or cut box adds its angle and axis (0 = x, 2 = z), then each cut as axis (0, 1, 2), at, keep below (1 or 0)
            p.boxes.forEach { b ->
                val more = if (!b.tilted && b.cuts.isEmpty()) emptyList()
                    else listOf(b.tiltDeg, if (b.tiltAxis == 'x') 0.0 else 2.0) +
                        b.cuts.flatMap { c -> listOf("xyz".indexOf(c.axis).toDouble(), c.at, if (c.keepBelow) 1.0 else 0.0) }
                put(JSONArray(listOf(b.x, b.y, b.z, b.w, b.h, b.d) + more))
            }
        })
    }

    fun part(o: JSONObject) = Part(
        name = o.optString("name"),
        qty = o.optInt("qty", 1),
        lengthMm = o.optDouble("lengthMm", 0.0),
        widthMm = o.optDouble("widthMm", 0.0),
        thicknessMm = o.optDouble("thicknessMm", 18.0),
        material = o.optString("material", "Plywood"),
        stock = runCatching { Stock.valueOf(o.optString("stock", "SHEET")) }.getOrDefault(Stock.SHEET),
        grainLocked = o.optBoolean("grainLocked"),
        notes = o.optString("notes"),
        boxes = o.optJSONArray("boxes").let { a ->
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
                val b = a.optJSONArray(i) ?: return@mapNotNull null
                if (b.length() < 6) null
                else Box3(b.optDouble(0), b.optDouble(1), b.optDouble(2), b.optDouble(3), b.optDouble(4), b.optDouble(5),
                    tiltDeg = b.optDouble(6, 0.0), tiltAxis = if (b.optInt(7, 2) == 0) 'x' else 'z',
                    cuts = (8 until b.length() - 2 step 3).map { k ->
                        Cut("xyz"[b.optInt(k).coerceIn(0, 2)], b.optDouble(k + 1), b.optInt(k + 2) == 1)
                    })
            }
        },
    )

    private fun pt(p: P2) = JSONArray(listOf(p.x.toDouble(), p.y.toDouble()))
    private fun pt(a: JSONArray) = P2(a.optDouble(0).toFloat(), a.optDouble(1).toFloat())

    fun photo(s: PhotoSheet) = JSONObject().apply {
        put("id", s.id); put("file", s.file); put("w", s.w); put("h", s.h)
        put("lines", JSONArray().apply {
            s.lines.forEach { l ->
                put(JSONObject().apply {
                    put("id", l.id); put("a", pt(l.a)); put("b", pt(l.b)); put("label", l.label)
                    l.typedMm?.let { put("typedMm", it) }
                })
            }
        })
        s.ref?.let { r ->
            put("ref", JSONObject().apply {
                put("kind", r.kind.name); put("pts", JSONArray().apply { r.pts.forEach { put(pt(it)) } })
                put("widthMm", r.widthMm); put("heightMm", r.heightMm); put("name", r.name); put("surface", r.surface.name)
            })
        }
        s.anchor?.let { put("anchor", pt(it)) }
        s.focal35?.let { put("focal35", it) }
        if (s.turnDeg != 0f) put("turnDeg", s.turnDeg.toDouble())
        if (s.tiltDeg != 0f) put("tiltDeg", s.tiltDeg.toDouble())
        if (s.leanDeg != 0f) put("leanDeg", s.leanDeg.toDouble())
        if (s.offsetMm != 0f) put("offsetMm", s.offsetMm.toDouble())
        if (s.refFound) put("refFound", true)
        // each stroke as a flat x0, y0, x1, y1… list, to keep project files small
        if (s.sketch.isNotEmpty()) put("sketch", JSONArray().apply {
            s.sketch.forEach { st -> put(JSONArray().apply { st.forEach { put(Math.round(it.x * 10) / 10.0); put(Math.round(it.y * 10) / 10.0) } }) }
        })
        if (s.erase.isNotEmpty()) put("erase", JSONArray().apply {
            s.erase.forEach { st ->
                put(JSONObject().apply {
                    put("r", Math.round(st.radius * 10) / 10.0)
                    put("pts", JSONArray().apply { st.pts.forEach { put(Math.round(it.x * 10) / 10.0); put(Math.round(it.y * 10) / 10.0) } })
                })
            }
        })
    }

    fun photo(o: JSONObject) = PhotoSheet(
        id = o.getString("id"),
        file = o.getString("file"),
        w = o.getInt("w"),
        h = o.getInt("h"),
        lines = o.optJSONArray("lines").objects().map { l ->
            PhotoLine(
                id = l.optString("id", UUID.randomUUID().toString()),
                a = pt(l.getJSONArray("a")), b = pt(l.getJSONArray("b")),
                label = l.optString("label"), typedMm = l.optDoubleOrNull("typedMm"),
            )
        },
        ref = o.optJSONObject("ref")?.let { r ->
            PhotoRef(
                kind = runCatching { RefKind.valueOf(r.optString("kind")) }.getOrDefault(RefKind.LINE),
                pts = r.optJSONArray("pts").let { a -> if (a == null) emptyList() else (0 until a.length()).map { pt(a.getJSONArray(it)) } },
                widthMm = r.optDouble("widthMm", 0.0),
                heightMm = r.optDouble("heightMm", 0.0),
                name = r.optString("name", "Reference"),
                surface = runCatching { Surface.valueOf(r.optString("surface")) }.getOrDefault(Surface.WALL),
            )
        }?.takeIf { (it.kind == RefKind.LINE && it.pts.size == 2) || (it.kind == RefKind.RECT && it.pts.size == 4) },
        anchor = o.optJSONArray("anchor")?.let { pt(it) },
        focal35 = o.optDoubleOrNull("focal35"),
        turnDeg = o.optDouble("turnDeg", 0.0).toFloat(),
        tiltDeg = o.optDouble("tiltDeg", 0.0).toFloat(),
        leanDeg = o.optDouble("leanDeg", 0.0).toFloat(),
        offsetMm = o.optDouble("offsetMm", 0.0).toFloat(),
        refFound = o.optBoolean("refFound", false),
        sketch = o.optJSONArray("sketch").let { a ->
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
                a.optJSONArray(i)?.let { st -> (0 until st.length() / 2).map { P2(st.getDouble(2 * it).toFloat(), st.getDouble(2 * it + 1).toFloat()) } }
            }.filter { it.size >= 2 }
        },
        erase = o.optJSONArray("erase").objects().mapNotNull { e ->
            val a = e.optJSONArray("pts") ?: return@mapNotNull null
            val pts = (0 until a.length() / 2).map { P2(a.getDouble(2 * it).toFloat(), a.getDouble(2 * it + 1).toFloat()) }
            if (pts.isEmpty()) null else EraseStroke(pts, e.optDouble("r", 20.0).toFloat())
        },
    )
}

object WoodJson {
    fun wood(w: Wood) = JSONObject().apply {
        put("id", w.id); put("name", w.name); put("stock", w.stock.name); put("t", w.thicknessMm)
        put("l", w.lengthMm); put("w", w.widthMm); put("color", w.color)
    }
    fun wood(o: JSONObject) = Wood(
        id = o.optString("id", UUID.randomUUID().toString()), name = o.optString("name", "Wood"),
        stock = runCatching { Stock.valueOf(o.optString("stock")) }.getOrDefault(Stock.SHEET),
        thicknessMm = o.optDouble("t", 18.0), lengthMm = o.optDouble("l", 2440.0), widthMm = o.optDouble("w", 1220.0),
        color = o.optInt("color", Wood.BIRCH),
    )
    fun woods(ws: List<Wood>) = JSONArray().apply { ws.forEach { put(wood(it)) } }
    fun woods(a: JSONArray?) = a.objects().map { wood(it) }
    fun uses(u: Map<WoodUse, String>) = JSONObject().apply { u.forEach { (k, v) -> put(k.name, v) } }
    fun uses(o: JSONObject?): Map<WoodUse, String> =
        if (o == null) emptyMap() else WoodUse.entries.mapNotNull { u -> o.optString(u.name).ifEmpty { null }?.let { u to it } }.toMap()
}

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotBlank() }

fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() } else null

/** 1234.0 -> "1234", 12.5 -> "12.5" — raw millimetres, for material specs and prompts. */
fun Double.mm(): String =
    if (this % 1.0 == 0.0) this.toLong().toString() else String.format(java.util.Locale.US, "%.1f", this)

/** A length in the user's chosen unit, with the unit: "180 cm". */
fun Double.len(): String = Units.fmt(this)

/** Kept for the AR screen's live readout. */
fun Double.cm(): String = String.format(java.util.Locale.US, "%.1f cm", this / 10.0)
