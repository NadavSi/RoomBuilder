package com.roombuilder.app.engine

import android.util.Base64
import com.roombuilder.app.model.Box3
import com.roombuilder.app.model.Cut
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.HardwareItem
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.WoodUse
import com.roombuilder.app.model.Units
import com.roombuilder.app.model.mm
import com.roombuilder.app.model.objects
import com.roombuilder.app.model.strings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/** An annotated photo of the space and the words that explain its markings. */
class PhotoInput(val jpeg: ByteArray, val caption: String)

/**
 * Asks Claude (Anthropic Messages API) for a build plan. Claude answers by calling the submit_plan
 * tool, whose input schema is the plan, so the reply is structured JSON. The reply is streamed:
 * plans with a 3D position for every part are long.
 */
class ClaudePlanner(private val apiKey: String, private val model: String) {

    /** What's sent: the same words and photos whether they go to the API or through Athena. */
    class Prompt(val system: String, val content: JSONArray, val schema: JSONObject)

    /**
     * [viaTool]: the API answers by calling submit_plan; Claude Code through Athena fills in the
     * same schema as its structured output instead, so it isn't told about a tool it doesn't have.
     */
    fun prompt(req: BuildRequest, viaTool: Boolean = true): Prompt {
        val s = req.settings
        val measurements = if (req.measurements.isEmpty()) "none" else
            req.measurements.joinToString("\n") { m ->
                "- ${m.label}: ${m.mm.mm()} mm (${when (m.source) { "ar" -> "AR scan"; "photo" -> "from photo, ${m.note}"; else -> "tape" }})"
            }

        val system = """
            You are an experienced cabinetmaker and carpenter. You turn a DIY build idea plus room measurements
            (and sometimes photos of the space) into a precise, buildable plan: every part with exact finished
            dimensions in millimetres, quantities, material and thickness, where each piece sits in the finished
            build, a hardware list, and clear step-by-step instructions.
            Rules:
            - All numeric fields in mm, rounded to whole mm. Length = the dimension along the grain / longest edge.
            - Account for material thickness in every part (e.g. shelves between sides are width minus 2×thickness).
            - Materials: build from the user's woods below. Put a wood's exact name in "material" and use its thickness.
              Use a variety where it suits the piece (e.g. a hardwood-veneered or solid top or doors on a plywood carcass)
              unless the idea asks for one material; the usual choice for each job is given. If the idea names a wood
              that isn't listed, use it and name it clearly.
${woodList(s)}
            - stock = "sheet" for panels cut from sheets, "timber" for sawn/planed lengths (for timber, width_mm and
              thickness_mm are the section).
            - No part may exceed one sheet; split big panels and say where the joint goes.
            - The build must fit the given overall size. Leave fitting clearance where it is built into a recess.
            - For a staircase or flight of steps, the width asked for is the stair's width across the treads and the
              depth is the length of its run (the going), whichever way it runs in the space. Overall width_mm and
              depth_mm are still the build's extent along x and z, so a stair running left-right has the run as its
              overall width_mm and the stair width as its depth_mm.
            - Include drawer runners, hinges, screws (with sizes), wall fixings, edge banding, glue as needed.
            - Add a warning for anything unsafe or that needs a professional (electrics, structural walls, gas).
            - Tall or heavy furniture must be fixed to the wall.
            Positions (for the 3D view and drawings): give every part one box per piece, so boxes has qty entries.
            Coordinates in mm: x from the build's left edge to the right, y from the floor up, z from the wall
            (back, z = 0) towards the front. Each box is its min corner (x_mm, y_mm, z_mm) and its size along
            each axis (w_mm along x, h_mm along y, d_mm along z). A box's three sizes must be the part's length,
            width and thickness in some order. Pieces must not overlap; touching is fine.
            Sloped pieces (stair stringers, carriages, braces, handrails, raking legs) must be shown sloped,
            never laid flat or upright: give the box as the piece lying level (its true length, width and
            thickness), placed so its centre is the centre of the sloped piece, plus tilt_deg and tilt_axis. The
            box turns about its own centre: tilt_axis "z" for a slope running left-right (positive tilt_deg raises
            its right, +x, end), "x" for a slope running back-front (positive raises its front, +z, end). For
            a stair the tilt is the pitch, atan(total rise / total going); the stringer runs from the floor at
            the bottom step to the landing or upper floor, under or beside every tread. Leave tilt out for
            level and upright pieces. In a sloped part's notes, give its angle and the plumb and level end cuts.
            Cut sloped pieces to fit: where one meets another part, give the cut in its box's cuts so it ends flush
            and doesn't run past or into that part. Each cut is a flat saw cut along the plane where axis (x, y or z)
            equals at_mm, keeping the side given by keep ("below" or "above" that value). On a stringer running
            along x: a plumb cut is axis x (e.g. keep below the face of the post or header it butts at the top, keep
            above the face of the landing it starts from), a level cut is axis y (e.g. keep below the underside of a
            landing it tucks under). The level cut where a sloped piece stands on the floor is made for you. Make the
            box long enough to reach every cut; its length on the cut list is the length before cutting.
            Photos: marked lines are labelled L1, L2… with their lengths; the blue shape is the known-size
            reference; red freehand strokes are the user's rough sketch of what they want, which sets the
            layout and look but not the sizes. There may be several photos of the same space from different
            angles, some with nothing marked: use them all together to understand the space. Tape measurements
            beat photo ones. Use the photos to spot what the plan must work around
            (skirting boards, sockets, switches, pipes, radiators, window sills, sloping ceilings, uneven walls)
            and mention them in steps or warnings. Don't invent sizes the photo can't give; if a needed size is
            missing, choose a sensible one and say so in a warning.
            Inspiration pictures, when there are any, come after the photos of the space and are captioned as
            such. They are NOT the user's space: they show something the user likes (a staircase, a shelf, a
            cabinet's style) and wants copied or borrowed from, as each caption says. Carry their design over
            (shape, structure, proportions, details, how it's put together) and make it fit the user's space and
            sizes; their sizes come from the user's measurements, never from the picture. Build it from the user's
            woods; if the picture's look needs another material, choose the nearest listed wood and say so. If
            what's shown can't sensibly be built at this size or by a DIYer, say so in a warning and plan the
            nearest thing that can.
            Writing: the user works in ${Units.unit.label}. In the summary, notes, steps and warnings write lengths
            in ${Units.unit.label} (screw and hardware sizes stay as sold, e.g. 4×40 mm). Numeric fields stay in mm.
            ${if (viaTool) "Always answer by calling the submit_plan tool exactly once." else "Answer with the finished plan as your structured output."}
        """.trimIndent()

        val size = listOfNotNull(
            req.widthMm?.let { "width ${it.mm()}" },
            req.heightMm?.let { "height ${it.mm()}" },
            req.depthMm?.let { "depth ${it.mm()}" },
        ).joinToString(", ").ifEmpty { "not given – choose sensible dimensions that fit the room" }

        val text = buildString {
            appendLine("Build idea: ${req.idea}")
            appendLine("Overall size to fit (mm): $size")
            appendLine("Room measurements:")
            appendLine(measurements)
            appendLine("Saw kerf: ${s.kerfMm.mm()} mm.")
            req.photos.forEach { appendLine(); appendLine(it.caption) }
            req.inspiration.forEach { appendLine(); appendLine(it.caption) }
            req.previous?.let { prev ->
                appendLine()
                appendLine("The plan as it stands, in the same shape as your answer:")
                appendLine(toJson(prev).toString())
                appendLine()
                appendLine("The user wants this changed: ${req.change.trim()}")
                appendLine("Revise the plan: make that change, keep everything else unless the change needs it, and make every part, " +
                    "position, hardware line and step agree with the result. If the change sets a height, length or position " +
                    "(e.g. reaching a ledge or a bed), make the finished build meet it exactly and say so in the summary.")
            }
            appendLine()
            append(if (viaTool) "Give the ${if (req.previous != null) "whole revised " else ""}plan by calling submit_plan."
                else "Give the ${if (req.previous != null) "whole revised " else ""}plan.")
        }

        val content = JSONArray()
        (req.photos + req.inspiration).forEach { ph ->
            content.put(JSONObject().put("type", "image").put("source", JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg")
                .put("data", Base64.encodeToString(ph.jpeg, Base64.NO_WRAP))))
        }
        content.put(JSONObject().put("type", "text").put("text", text))
        return Prompt(system, content, toolSchema().getJSONObject("input_schema"))
    }

    suspend fun plan(req: BuildRequest, onProgress: (Int) -> Unit = {}): BuildPlan = withContext(Dispatchers.IO) {
        val pr = prompt(req)
        val system = pr.system
        val content = pr.content

        val body = JSONObject().apply {
            put("model", model)
            put("max_tokens", 32000)
            put("stream", true)
            put("system", system)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            put("tools", JSONArray().put(toolSchema()))
            // Current models refuse a forced tool choice; the system prompt asks for the tool instead.
            put("tool_choice", JSONObject().put("type", "auto"))
        }

        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000 // between streamed events, not for the whole reply
            doOutput = true
            setRequestProperty("content-type", "application/json")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                val msg = runCatching { JSONObject(err).getJSONObject("error").getString("message") }.getOrDefault(err)
                throw IOException(
                    when (code) {
                        401 -> "Your Anthropic API key was rejected. Check it in Settings."
                        404 -> "Model \"$model\" not found. Change the model name in Settings."
                        413 -> "The photos are too large to send. Use fewer photos."
                        429 -> "Rate limited by the API – wait a minute and try again."
                        529 -> "Claude is overloaded right now – try again in a minute."
                        else -> "Claude API error $code: $msg"
                    }
                )
            }
            val input = readStream(conn, onProgress)
            parse(input, req)
        } finally {
            conn.disconnect()
        }
    }

    /** Reads the server-sent events and returns the submit_plan tool input. */
    private fun readStream(conn: HttpURLConnection, onProgress: (Int) -> Unit): JSONObject {
        val json = StringBuilder()
        val said = StringBuilder()
        var toolIndex = -1
        var stop: String? = null
        conn.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (!line.startsWith("data:")) continue
                val ev = runCatching { JSONObject(line.removePrefix("data:").trim()) }.getOrNull() ?: continue
                when (ev.optString("type")) {
                    "content_block_start" -> {
                        val b = ev.optJSONObject("content_block")
                        if (b?.optString("type") == "tool_use" && b.optString("name") == "submit_plan") toolIndex = ev.optInt("index")
                    }
                    "content_block_delta" -> {
                        val d = ev.optJSONObject("delta") ?: continue
                        when (d.optString("type")) {
                            "input_json_delta" -> if (ev.optInt("index") == toolIndex) {
                                json.append(d.optString("partial_json")); onProgress(json.length)
                            }
                            "text_delta" -> said.append(d.optString("text"))
                        }
                    }
                    "message_delta" -> ev.optJSONObject("delta")?.optString("stop_reason")?.takeIf { it.isNotEmpty() && it != "null" }?.let { stop = it }
                    "error" -> throw IOException("Claude stopped with an error: " +
                        (ev.optJSONObject("error")?.optString("message") ?: "unknown"))
                }
            }
        }
        when (stop) {
            "max_tokens" -> throw IOException("The plan came out too long to finish. Try a simpler idea, or split it into parts.")
            "refusal" -> throw IOException("Claude declined to plan this. Try describing the build differently.")
        }
        if (json.isEmpty()) {
            val reply = said.toString().trim()
            throw IOException(if (reply.isNotEmpty()) "Claude replied instead of planning: ${reply.take(400)}"
                else "Claude didn't return a plan. Try rephrasing the idea.")
        }
        return runCatching { JSONObject(json.toString()) }.getOrElse { throw IOException("Claude's plan arrived garbled. Try again.") }
    }

    /** A plan in the shape Claude answers in, so it can be handed back to revise. */
    fun toJson(p: BuildPlan): JSONObject = JSONObject().apply {
        fun r(v: Double) = Math.round(v).toDouble()
        put("title", p.title); put("summary", p.summary)
        put("overall", JSONObject().put("width_mm", r(p.widthMm)).put("height_mm", r(p.heightMm)).put("depth_mm", r(p.depthMm)))
        put("parts", JSONArray().apply {
            p.parts.forEach { pt ->
                put(JSONObject().put("name", pt.name).put("qty", pt.qty).put("length_mm", r(pt.lengthMm)).put("width_mm", r(pt.widthMm))
                    .put("thickness_mm", r(pt.thicknessMm)).put("material", pt.material)
                    .put("stock", if (pt.stock == Stock.TIMBER) "timber" else "sheet").put("grain_locked", pt.grainLocked)
                    .apply { if (pt.notes.isNotBlank()) put("notes", pt.notes) }
                    .put("boxes", JSONArray().apply {
                        pt.boxes.forEach { b -> put(JSONObject().put("x_mm", r(b.x)).put("y_mm", r(b.y)).put("z_mm", r(b.z))
                            .put("w_mm", r(b.w)).put("h_mm", r(b.h)).put("d_mm", r(b.d))
                            .apply { if (b.tilted) put("tilt_deg", Math.round(b.tiltDeg * 10) / 10.0).put("tilt_axis", b.tiltAxis.toString()) }
                            .apply {
                                if (b.cuts.isNotEmpty()) put("cuts", JSONArray().apply {
                                    b.cuts.forEach { c -> put(JSONObject().put("axis", c.axis.toString()).put("at_mm", r(c.at)).put("keep", if (c.keepBelow) "below" else "above")) }
                                })
                            }) }
                    }))
            }
        })
        put("hardware", JSONArray().apply { p.hardware.forEach { h -> put(JSONObject().put("name", h.name).put("qty", h.qty).put("spec", h.spec)) } })
        put("steps", JSONArray(p.steps))
        put("warnings", JSONArray(p.warnings))
    }

    /** The user's woods for the prompt, each with what it's usually used for. */
    internal fun woodList(s: MaterialSettings): String = s.woods.joinToString("\n") { w ->
        val jobs = WoodUse.entries.filter { s.wood(it).id == w.id }.joinToString(", ") { it.detail }
        "              • ${w.label}, ${w.sizeText}" + (if (jobs.isNotEmpty()) " — usual for $jobs" else "")
    }

    fun parse(o: JSONObject, req: BuildRequest): BuildPlan {
        val overall = o.optJSONObject("overall") ?: JSONObject()
        val layoutIssues = mutableListOf<String>()
        val parts = o.optJSONArray("parts").objects().mapNotNull { p ->
            val l = p.optDouble("length_mm", 0.0)
            val w = p.optDouble("width_mm", 0.0)
            val th = p.optDouble("thickness_mm", req.settings.carcassThicknessMm)
            if (l.isNaN() || w.isNaN() || l <= 0 || w <= 0) return@mapNotNull null
            val qty = p.optInt("qty", 1).coerceIn(1, 500)
            val boxes = p.optJSONArray("boxes").objects().mapNotNull { b ->
                val v = listOf("x_mm", "y_mm", "z_mm", "w_mm", "h_mm", "d_mm").map { b.optDouble(it, Double.NaN) }
                if (v.any { it.isNaN() } || v[3] <= 0 || v[4] <= 0 || v[5] <= 0) null
                else {
                    val tilt = b.optDouble("tilt_deg", 0.0).let { if (it.isNaN() || abs(it) < 0.5 || abs(it) > 89.5) 0.0 else it }
                    val cuts = b.optJSONArray("cuts").objects().mapNotNull { c ->
                        val axis = c.optString("axis").lowercase().firstOrNull()?.takeIf { it in "xyz" } ?: return@mapNotNull null
                        val at = c.optDouble("at_mm", Double.NaN).takeIf { it.isFinite() } ?: return@mapNotNull null
                        Cut(axis, at, keepBelow = c.optString("keep") != "above")
                    }
                    Box3(v[0], v[1], v[2], v[3], v[4], v[5], tiltDeg = tilt, tiltAxis = if (b.optString("tilt_axis") == "x") 'x' else 'z', cuts = cuts)
                }
            }.take(qty)
            val name = p.optString("name", "Part")
            // the 3D view must show the parts on the cut list, not something else
            val want = listOf(l, w, th).sorted()
            val off = boxes.count { b -> listOf(b.w, b.h, b.d).sorted().zip(want).any { (x, y) -> abs(x - y) > 3 } }
            if (off > 0) layoutIssues += name
            Part(
                name = name,
                qty = qty,
                lengthMm = Math.round(l).toDouble(),
                widthMm = Math.round(w).toDouble(),
                thicknessMm = th,
                material = p.optString("material", req.settings.carcassMaterial),
                stock = if (p.optString("stock") == "timber") Stock.TIMBER else Stock.SHEET,
                grainLocked = p.optBoolean("grain_locked", false),
                notes = angleNote(p.optString("notes"), boxes),
                boxes = boxes,
            )
        }
        if (parts.isEmpty()) throw IOException("Claude's plan had no usable parts. Try again with more detail.")
        val warnings = o.optJSONArray("warnings").strings().toMutableList()
        if (layoutIssues.isNotEmpty()) warnings += "In the 3D view, ${layoutIssues.take(4).joinToString(", ")} " +
            "${if (layoutIssues.size == 1) "doesn't" else "don't"} match the cut list sizes – trust the cut list, and check the design."
        return BuildPlan(
            title = o.optString("title", "Custom build"),
            summary = o.optString("summary"),
            widthMm = overall.optDouble("width_mm", req.widthMm ?: 0.0),
            heightMm = overall.optDouble("height_mm", req.heightMm ?: 0.0),
            depthMm = overall.optDouble("depth_mm", req.depthMm ?: 0.0),
            parts = parts,
            hardware = o.optJSONArray("hardware").objects().map {
                HardwareItem(it.optString("name"), it.optInt("qty", 1), it.optString("spec"))
            },
            steps = o.optJSONArray("steps").strings(),
            warnings = warnings,
            source = "claude",
        )
    }

    /** A sloped part's notes say its angle and the angles of its end cuts, if Claude's didn't. */
    internal fun angleNote(notes: String, boxes: List<Box3>): String {
        val tilt = boxes.firstOrNull { it.tilted }?.tiltDeg?.let { abs(it) } ?: return notes
        if ("°" in notes) return notes
        val a = Math.round(tilt * 10) / 10.0; val p = Math.round((90 - tilt) * 10) / 10.0
        val add = "Slopes at $a° from level: plumb cuts are at $p° to its edge, level cuts at $a°."
        return if (notes.isBlank()) add else "${notes.trim()} $add"
    }

    private fun toolSchema(): JSONObject {
        fun str() = JSONObject().put("type", "string")
        fun num() = JSONObject().put("type", "number")
        fun obj(props: Map<String, JSONObject>, required: List<String>) = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
            .put("required", JSONArray(required))
        fun arr(items: JSONObject) = JSONObject().put("type", "array").put("items", items)

        val boxKeys = listOf("x_mm", "y_mm", "z_mm", "w_mm", "h_mm", "d_mm")
        val box = obj(
            boxKeys.associateWith { num() } + mapOf(
                "tilt_deg" to num().put("description", "Only for a sloped piece: degrees it is turned about its own centre."),
                "tilt_axis" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("x", "z")))
                    .put("description", "z: slope runs left-right, positive raises the +x end. x: slope runs back-front, positive raises the +z end."),
                "cuts" to arr(obj(mapOf(
                    "axis" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("x", "y", "z"))),
                    "at_mm" to num(),
                    "keep" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("below", "above"))),
                ), listOf("axis", "at_mm", "keep"))).put("description", "Saw cuts that trim the piece where it meets other parts: plumb cuts (x or z) and level cuts (y)."),
            ),
            boxKeys,
        )
        val part = obj(
            mapOf(
                "name" to str(),
                "qty" to JSONObject().put("type", "integer"),
                "length_mm" to num(),
                "width_mm" to num(),
                "thickness_mm" to num(),
                "material" to str(),
                "stock" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("sheet", "timber"))),
                "grain_locked" to JSONObject().put("type", "boolean"),
                "notes" to str(),
                "boxes" to arr(box).put("description", "One box per piece, where it sits in the finished build."),
            ),
            listOf("name", "qty", "length_mm", "width_mm", "thickness_mm", "material", "stock", "boxes"),
        )
        val hardware = obj(mapOf("name" to str(), "qty" to JSONObject().put("type", "integer"), "spec" to str()), listOf("name", "qty"))
        val schema = obj(
            mapOf(
                "title" to str(),
                "summary" to str(),
                "overall" to obj(mapOf("width_mm" to num(), "height_mm" to num(), "depth_mm" to num()),
                    listOf("width_mm", "height_mm", "depth_mm")),
                "parts" to arr(part),
                "hardware" to arr(hardware),
                "steps" to arr(str()),
                "warnings" to arr(str()),
            ),
            listOf("title", "summary", "overall", "parts", "hardware", "steps"),
        )
        return JSONObject()
            .put("name", "submit_plan")
            .put("description", "Submit the finished build plan with cut list, part positions, hardware and steps.")
            .put("input_schema", schema)
    }
}
