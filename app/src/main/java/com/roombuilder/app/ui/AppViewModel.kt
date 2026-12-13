package com.roombuilder.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.roombuilder.app.data.ProjectStore
import com.roombuilder.app.data.SettingsStore
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.CutOptimizer
import com.roombuilder.app.engine.CutPlan
import com.roombuilder.app.engine.PlanResult
import com.roombuilder.app.engine.PlanRouter
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Measurement
import com.roombuilder.app.model.Project
import kotlinx.coroutines.launch

sealed class Screen {
    data object Home : Screen()
    data object Editor : Screen()
    data object Ar : Screen()
    data object Settings : Screen()
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ProjectStore(app)
    val settings = SettingsStore(app)

    var screen by mutableStateOf<Screen>(Screen.Home)
    var projects by mutableStateOf(store.list())
        private set
    var project by mutableStateOf(Project())
        private set
    var cutPlan by mutableStateOf<CutPlan?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var needsTemplateChoice by mutableStateOf(false)
    var materials by mutableStateOf(settings.materials)
        private set
    var dirty by mutableStateOf(false)
        private set

    fun newProject() {
        project = Project(name = "Project ${projects.size + 1}")
        cutPlan = null; dirty = false
        screen = Screen.Editor
    }

    fun open(p: Project) {
        project = p
        cutPlan = p.plan?.let { CutOptimizer.optimize(it.parts, materials) }
        dirty = false
        screen = Screen.Editor
    }

    fun update(transform: (Project) -> Project) {
        project = transform(project).copy(updatedAt = System.currentTimeMillis())
        dirty = true
    }

    fun addMeasurements(ms: List<Measurement>) {
        update { it.copy(measurements = it.measurements + ms) }
        autofillDims()
    }

    /** Pre-fill the build size from measurements whose labels look like width/height/depth. */
    fun autofillDims() {
        val c = materials.fitClearanceMm
        val ms = project.measurements
        // first label in priority order wins, e.g. "Alcove width" beats "Window width"
        fun find(vararg labels: String): Double? = labels.firstNotNullOfOrNull { l ->
            ms.lastOrNull { it.label.equals(l, ignoreCase = true) }?.mm
        }
        update {
            it.copy(
                buildWidthMm = it.buildWidthMm ?: find("Alcove width", "Wall width")?.minus(c),
                buildHeightMm = it.buildHeightMm ?: find("Ceiling height")?.minus(c),
                buildDepthMm = it.buildDepthMm ?: find("Alcove depth"),
            )
        }
    }

    fun save() {
        store.save(project)
        projects = store.list()
        dirty = false
    }

    fun delete(p: Project) {
        store.delete(p.id)
        projects = store.list()
    }

    fun saveSettings(apiKey: String, model: String, m: MaterialSettings) {
        settings.apiKey = apiKey
        settings.model = model
        settings.materials = m
        materials = m
        project.plan?.let { cutPlan = CutOptimizer.optimize(it.parts, m) }
    }

    fun generate(forceClaude: Boolean = false, templateId: String? = null) {
        val p = project
        val req = BuildRequest(p.idea, p.buildWidthMm, p.buildHeightMm, p.buildDepthMm, p.measurements, materials)
        busy = true; error = null; needsTemplateChoice = false
        viewModelScope.launch {
            when (val r = PlanRouter.generate(req, settings.apiKey, settings.model, forceClaude, templateId)) {
                is PlanResult.Ok -> {
                    update { it.copy(plan = r.plan, name = if (it.name.startsWith("Project ")) r.plan.title else it.name) }
                    cutPlan = CutOptimizer.optimize(r.plan.parts, materials)
                    save()
                }
                PlanResult.NeedsChoice -> needsTemplateChoice = true
                is PlanResult.Error -> error = r.message
            }
            busy = false
        }
    }
}
