package com.roombuilder.app.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** All lengths are millimetres. */

data class Measurement(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val mm: Double,
    val fromAr: Boolean = false,
)

enum class Stock { SHEET, TIMBER }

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

data class MaterialSettings(
    val sheetLengthMm: Double = 2440.0,
    val sheetWidthMm: Double = 1220.0,
    val carcassThicknessMm: Double = 18.0,
    val carcassMaterial: String = "Plywood",
    val backThicknessMm: Double = 6.0,
    val backMaterial: String = "MDF",
    val kerfMm: Double = 3.0,
    val edgeTrimMm: Double = 5.0,
    val timberStockLengthMm: Double = 2400.0,
    val timberSection: String = "45x70",
    val fitClearanceMm: Double = 10.0,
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
        p.plan?.let { put("plan", plan(it)) }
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
        plan = o.optJSONObject("plan")?.let { plan(it) },
    )

    fun measurement(m: Measurement) = JSONObject().apply {
        put("id", m.id); put("label", m.label); put("mm", m.mm); put("fromAr", m.fromAr)
    }

    fun measurement(o: JSONObject) = Measurement(
        id = o.optString("id", UUID.randomUUID().toString()),
        label = o.optString("label"),
        mm = o.optDouble("mm", 0.0),
        fromAr = o.optBoolean("fromAr"),
    )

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
    )
}

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotBlank() }

fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() } else null

/** 1234.0 -> "1234", 12.5 -> "12.5" */
fun Double.mm(): String =
    if (this % 1.0 == 0.0) this.toLong().toString() else String.format(java.util.Locale.US, "%.1f", this)

fun Double.cm(): String = String.format(java.util.Locale.US, "%.1f cm", this / 10.0)
