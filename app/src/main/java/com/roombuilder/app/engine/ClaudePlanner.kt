package com.roombuilder.app.engine

import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.HardwareItem
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.Stock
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

/**
 * Asks Claude (Anthropic Messages API) for a build plan. The model is forced to answer through a tool
 * whose input schema is the plan, so the reply is always structured JSON.
 */
class ClaudePlanner(private val apiKey: String, private val model: String) {

    suspend fun plan(req: BuildRequest): BuildPlan = withContext(Dispatchers.IO) {
        val s = req.settings
        val measurements = if (req.measurements.isEmpty()) "none" else
            req.measurements.joinToString("\n") { "- ${it.label}: ${it.mm.mm()} mm" }

        val system = """
            You are an experienced cabinetmaker and carpenter. You turn a DIY build idea plus room measurements
            into a precise, buildable plan: every part with exact finished dimensions in millimetres, quantities,
            material and thickness, a hardware list, and clear step-by-step instructions.
            Rules:
            - All dimensions in mm, rounded to whole mm. Length = the dimension along the grain / longest edge.
            - Account for material thickness in every part (e.g. shelves between sides are width minus 2×thickness).
            - Default sheet material: ${s.carcassThicknessMm.mm()} mm ${s.carcassMaterial}; backs: ${s.backThicknessMm.mm()} mm ${s.backMaterial};
              sheets are ${s.sheetLengthMm.mm()}×${s.sheetWidthMm.mm()} mm. Timber stock: ${s.timberSection} mm in ${s.timberStockLengthMm.mm()} mm lengths.
              Use other materials only if the idea needs them; then name them clearly.
            - stock = "sheet" for panels cut from sheets, "timber" for sawn/planed lengths (for timber, width_mm and
              thickness_mm are the section).
            - No part may exceed one sheet; split big panels and say where the joint goes.
            - The build must fit the given overall size. Leave fitting clearance where it is built into a recess.
            - Include drawer runners, hinges, screws (with sizes), wall fixings, edge banding, glue as needed.
            - Add a warning for anything unsafe or that needs a professional (electrics, structural walls, gas).
            - Tall or heavy furniture must be fixed to the wall.
        """.trimIndent()

        val size = listOfNotNull(
            req.widthMm?.let { "width ${it.mm()}" },
            req.heightMm?.let { "height ${it.mm()}" },
            req.depthMm?.let { "depth ${it.mm()}" },
        ).joinToString(", ").ifEmpty { "not given – choose sensible dimensions that fit the room" }

        val user = """
            Build idea: ${req.idea}
            Overall size to fit (mm): $size
            Room measurements:
            $measurements
            Saw kerf: ${s.kerfMm.mm()} mm.
            Give the plan by calling submit_plan.
        """.trimIndent()

        val body = JSONObject().apply {
            put("model", model)
            put("max_tokens", 8000)
            put("system", system)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
            put("tools", JSONArray().put(toolSchema()))
            put("tool_choice", JSONObject().put("type", "tool").put("name", "submit_plan"))
        }

        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("content-type", "application/json")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault(text)
                throw IOException(
                    when (code) {
                        401 -> "Your Anthropic API key was rejected. Check it in Settings."
                        404 -> "Model \"$model\" not found. Change the model name in Settings."
                        429 -> "Rate limited by the API – wait a minute and try again."
                        else -> "Claude API error $code: $msg"
                    }
                )
            }
            val content = JSONObject(text).getJSONArray("content")
            val input = content.objects().firstOrNull { it.optString("type") == "tool_use" }?.optJSONObject("input")
                ?: throw IOException("Claude didn't return a plan. Try rephrasing the idea.")
            parse(input, req)
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(o: JSONObject, req: BuildRequest): BuildPlan {
        val overall = o.optJSONObject("overall") ?: JSONObject()
        val parts = o.optJSONArray("parts").objects().mapNotNull { p ->
            val l = p.optDouble("length_mm", 0.0)
            val w = p.optDouble("width_mm", 0.0)
            val th = p.optDouble("thickness_mm", req.settings.carcassThicknessMm)
            if (l.isNaN() || w.isNaN() || l <= 0 || w <= 0) return@mapNotNull null
            Part(
                name = p.optString("name", "Part"),
                qty = p.optInt("qty", 1).coerceIn(1, 500),
                lengthMm = Math.round(l).toDouble(),
                widthMm = Math.round(w).toDouble(),
                thicknessMm = th,
                material = p.optString("material", req.settings.carcassMaterial),
                stock = if (p.optString("stock") == "timber") Stock.TIMBER else Stock.SHEET,
                grainLocked = p.optBoolean("grain_locked", false),
                notes = p.optString("notes"),
            )
        }
        if (parts.isEmpty()) throw IOException("Claude's plan had no usable parts. Try again with more detail.")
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
            warnings = o.optJSONArray("warnings").strings(),
            source = "claude",
        )
    }

    private fun toolSchema(): JSONObject {
        fun str() = JSONObject().put("type", "string")
        fun num() = JSONObject().put("type", "number")
        fun obj(props: Map<String, JSONObject>, required: List<String>) = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
            .put("required", JSONArray(required))
        fun arr(items: JSONObject) = JSONObject().put("type", "array").put("items", items)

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
            ),
            listOf("name", "qty", "length_mm", "width_mm", "thickness_mm", "material", "stock"),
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
            .put("description", "Submit the finished build plan with cut list, hardware and steps.")
            .put("input_schema", schema)
    }
}
