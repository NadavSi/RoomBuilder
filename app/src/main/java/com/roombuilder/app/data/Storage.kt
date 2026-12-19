package com.roombuilder.app.data

import android.content.Context
import com.roombuilder.app.model.Json
import com.roombuilder.app.model.LengthUnit
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.Wood
import com.roombuilder.app.model.WoodJson
import com.roombuilder.app.model.WoodUse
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

    var askedNotify: Boolean
        get() = prefs.getBoolean("askedNotify", false)
        set(v) = prefs.edit().putBoolean("askedNotify", v).apply()

    /** Whether Claude thinks longer over a design ("high" effort through Athena): slower, for tricky builds. */
    var carefulDesign: Boolean
        get() = prefs.getBoolean("carefulDesign", false)
        set(v) = prefs.edit().putBoolean("carefulDesign", v).apply()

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
            val saved = prefs.getString("woods", null)?.let { j -> runCatching { WoodJson.woods(org.json.JSONArray(j)) }.getOrNull() }
            val (woods, uses) = if (saved != null && saved.isNotEmpty()) {
                saved to (prefs.getString("woodUses", null)?.let { runCatching { WoodJson.uses(JSONObject(it)) }.getOrNull() } ?: Wood.DEFAULT_USES)
            } else migrated()
            return MaterialSettings(
                woods = woods, uses = Wood.DEFAULT_USES + uses,
                kerfMm = f("kerf", d.kerfMm), edgeTrimMm = f("trim", d.edgeTrimMm), fitClearanceMm = f("clear", d.fitClearanceMm),
            )
        }
        set(m) = prefs.edit()
            .putString("woods", WoodJson.woods(m.woods).toString())
            .putString("woodUses", WoodJson.uses(m.uses).toString())
            .putFloat("kerf", m.kerfMm.toFloat())
            .putFloat("trim", m.edgeTrimMm.toFloat())
            .putFloat("clear", m.fitClearanceMm.toFloat())
            .apply()

    /** Before the wood list: one board, one back and one timber were set. They join the list and keep their jobs. */
    private fun migrated(): Pair<List<Wood>, Map<WoodUse, String>> {
        if (!prefs.contains("carcM") && !prefs.contains("timberS")) return Wood.DEFAULTS to Wood.DEFAULT_USES
        fun f(k: String, def: Double) = prefs.getFloat(k, def.toFloat()).toDouble()
        val sheetL = f("sheetL", 2440.0); val sheetW = f("sheetW", 1220.0)
        val woods = Wood.DEFAULTS.toMutableList()
        val uses = Wood.DEFAULT_USES.toMutableMap()
        fun keep(use: WoodUse, w: Wood) {
            val same = woods.firstOrNull { it.stock == w.stock && it.name.equals(w.name, true) && it.thicknessMm == w.thicknessMm &&
                it.lengthMm == w.lengthMm && it.widthMm == w.widthMm }
            val id = same?.id ?: w.id.also { woods += w }
            uses[use] = id
        }
        val board = Wood(name = prefs.getString("carcM", "Plywood") ?: "Plywood", thicknessMm = f("carcT", 18.0),
            lengthMm = sheetL, widthMm = sheetW, color = Wood.BIRCH)
        keep(WoodUse.BOARDS, board); keep(WoodUse.FRONTS, board); keep(WoodUse.TOPS, board)
        keep(WoodUse.BACKS, Wood(name = prefs.getString("backM", "MDF") ?: "MDF", thicknessMm = f("backT", 6.0),
            lengthMm = sheetL, widthMm = sheetW, color = Wood.MDF))
        val sec = Regex("""\d+(\.\d+)?""").findAll(prefs.getString("timberS", "45x70") ?: "45x70").map { it.value.toDouble() }.toList()
        val (thin, wide) = if (sec.size >= 2) minOf(sec[0], sec[1]) to maxOf(sec[0], sec[1]) else 45.0 to 70.0
        keep(WoodUse.TIMBER, Wood(name = "Pine timber", stock = Stock.TIMBER, thicknessMm = thin, widthMm = wide,
            lengthMm = f("timberL", 2400.0), color = Wood.PINE))
        return woods to uses
    }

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
