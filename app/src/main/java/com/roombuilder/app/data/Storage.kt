package com.roombuilder.app.data

import android.content.Context
import com.roombuilder.app.model.Json
import com.roombuilder.app.model.LengthUnit
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Project
import org.json.JSONObject
import java.io.File

class ProjectStore(context: Context) {
    private val dir = File(context.filesDir, "projects").apply { mkdirs() }

    fun list(): List<Project> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { f -> runCatching { Json.project(JSONObject(f.readText())) }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    fun save(p: Project) {
        val tmp = File(dir, "${p.id}.json.tmp")
        tmp.writeText(Json.project(p).toString())
        tmp.renameTo(File(dir, "${p.id}.json"))
    }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
    }
}

/** App settings. The API key is stored in app-private storage on this phone only. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString("apiKey", "") ?: ""
        set(v) = prefs.edit().putString("apiKey", v.trim()).apply()

    /** Athena's address, e.g. https://example.com/athena: plans then run on the user's Claude subscription. */
    var athenaUrl: String
        get() = prefs.getString("athenaUrl", "") ?: ""
        set(v) = prefs.edit().putString("athenaUrl", v.trim()).apply()

    /** This phone's token from pairing with Athena; empty when not paired. */
    var athenaToken: String
        get() = prefs.getString("athenaToken", "") ?: ""
        set(v) = prefs.edit().putString("athenaToken", v).apply()

    var athenaName: String
        get() = prefs.getString("athenaName", "") ?: ""
        set(v) = prefs.edit().putString("athenaName", v).apply()

    var model: String
        get() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = prefs.edit().putString("model", v.trim().ifEmpty { DEFAULT_MODEL }).apply()

    /** The ideas list: suggestions offered when describing a build. Starts with a few examples. */
    var ideas: List<String>
        get() = prefs.getString("ideas", null)?.let { j ->
            runCatching { org.json.JSONArray(j).let { a -> List(a.length()) { a.getString(it) } } }.getOrNull()
        } ?: DEFAULT_IDEAS
        set(v) = prefs.edit().putString("ideas", org.json.JSONArray(v).toString()).apply()

    var unit: LengthUnit
        get() = runCatching { LengthUnit.valueOf(prefs.getString("unit", "MM") ?: "MM") }.getOrDefault(LengthUnit.MM)
        set(v) = prefs.edit().putString("unit", v.name).apply()

    var materials: MaterialSettings
        get() {
            val d = MaterialSettings()
            fun f(k: String, def: Double) = prefs.getFloat(k, def.toFloat()).toDouble()
            return MaterialSettings(
                sheetLengthMm = f("sheetL", d.sheetLengthMm),
                sheetWidthMm = f("sheetW", d.sheetWidthMm),
                carcassThicknessMm = f("carcT", d.carcassThicknessMm),
                carcassMaterial = prefs.getString("carcM", d.carcassMaterial) ?: d.carcassMaterial,
                backThicknessMm = f("backT", d.backThicknessMm),
                backMaterial = prefs.getString("backM", d.backMaterial) ?: d.backMaterial,
                kerfMm = f("kerf", d.kerfMm),
                edgeTrimMm = f("trim", d.edgeTrimMm),
                timberStockLengthMm = f("timberL", d.timberStockLengthMm),
                timberSection = prefs.getString("timberS", d.timberSection) ?: d.timberSection,
                fitClearanceMm = f("clear", d.fitClearanceMm),
            )
        }
        set(m) = prefs.edit()
            .putFloat("sheetL", m.sheetLengthMm.toFloat())
            .putFloat("sheetW", m.sheetWidthMm.toFloat())
            .putFloat("carcT", m.carcassThicknessMm.toFloat())
            .putString("carcM", m.carcassMaterial)
            .putFloat("backT", m.backThicknessMm.toFloat())
            .putString("backM", m.backMaterial)
            .putFloat("kerf", m.kerfMm.toFloat())
            .putFloat("trim", m.edgeTrimMm.toFloat())
            .putFloat("timberL", m.timberStockLengthMm.toFloat())
            .putString("timberS", m.timberSection)
            .putFloat("clear", m.fitClearanceMm.toFloat())
            .apply()

    companion object {
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
    }
}

val DEFAULT_IDEAS = listOf(
    "Floor-to-ceiling bookcase for an alcove",
    "Wardrobe with 2 doors, a hanging rail and a hat shelf",
    "Kitchen base cabinet with doors and one shelf",
    "Desk with a shelf above, wall to wall",
    "Garage workbench with a lower shelf",
    "Floating wall shelves",
)
