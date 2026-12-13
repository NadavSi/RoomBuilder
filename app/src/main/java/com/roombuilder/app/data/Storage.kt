package com.roombuilder.app.data

import android.content.Context
import com.roombuilder.app.model.Json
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

    var model: String
        get() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = prefs.edit().putString("model", v.trim().ifEmpty { DEFAULT_MODEL }).apply()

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
