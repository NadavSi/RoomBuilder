package com.roombuilder.app.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.roombuilder.app.data.PhotoStore
import com.roombuilder.app.data.ProjectStore
import com.roombuilder.app.data.SettingsStore
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.CutOptimizer
import com.roombuilder.app.engine.CutPlan
import com.roombuilder.app.engine.PhotoInput
import com.roombuilder.app.engine.PhotoMath
import com.roombuilder.app.engine.PlanResult
import com.roombuilder.app.engine.PlanRouter
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.EraseStroke
import com.roombuilder.app.model.Inspiration
import com.roombuilder.app.model.RoomSettings
import com.roombuilder.app.engine.Inpaint
import com.roombuilder.app.model.LengthUnit
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Measurement
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class Screen {
    data object Home : Screen()
    data object Editor : Screen()
    data object Ar : Screen()
    data class Photo(val id: String) : Screen()
    data object Settings : Screen()
    data object Ideas : Screen()
    data object Woods : Screen()
}

/** The project screen's tabs. */
enum class ProjectTab(val label: String) { SPACE("Space"), DESIGN("Design"), MODEL("3D"), BLUEPRINT("Blueprint"), BUILD("Build") }

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ProjectStore(app)
    val photos = PhotoStore(app)
    val settings = SettingsStore(app)

    var screen by mutableStateOf<Screen>(Screen.Home)
    var projects by mutableStateOf(store.list())
        private set
    var project by mutableStateOf(Project())
        private set
    var cutPlan by mutableStateOf<CutPlan?>(null)
        private set
    /**
     * Jobs running for each project (by id), with what each is doing now, e.g. "Claude is designing…
     * 14 KB". A job belongs to the project it was started in, and so does its result: switching to
     * another project meanwhile neither shows the job there nor puts its result there.
     */
    private var jobs by mutableStateOf<Map<String, String?>>(emptyMap())
    val busy: Boolean get() = project.id in jobs
    val progress: String? get() = jobs[project.id]
    private fun setJob(id: String, progress: String?) { jobs = jobs + (id to progress) }
    private fun endJob(id: String) { jobs = jobs - id }

    var error by mutableStateOf<String?>(null)
    var needsTemplateChoice by mutableStateOf(false)

    /** Stands in for [PlanRouter] in tests. */
    internal var planner: (suspend (BuildRequest) -> PlanResult)? = null

    /** A design that finished for a project that wasn't open: its id and name, until it's opened or dismissed. */
    var designReady by mutableStateOf<Pair<String, String>?>(null)

    /** What a finished job had to say, kept for its project if it wasn't open then, and shown when it's opened. */
    private class Outcome(val note: String? = null, val error: String? = null, val needsChoice: Boolean = false)
    private val outcomes = mutableMapOf<String, Outcome>()
    var materials by mutableStateOf(settings.materials)
        private set
    var dirty by mutableStateOf(false)
        private set

    private val bitmaps = mutableMapOf<String, ImageBitmap>()

    var tab by mutableStateOf(ProjectTab.SPACE)
    var ideas by mutableStateOf(settings.ideas)
        private set

    fun addIdea(text: String) {
        val t = text.trim()
        if (t.isEmpty() || ideas.any { it.equals(t, ignoreCase = true) }) return
        ideas = listOf(t) + ideas; settings.ideas = ideas
    }
    fun removeIdea(text: String) { ideas = ideas - text; settings.ideas = ideas }

    fun projectFromIdea(text: String) {
        newProject()
        project = project.copy(idea = text)
        dirty = true
    }

    init {
        Units.unit = settings.unit
        com.roombuilder.app.render.PartColors.materials = materials
    }

    /** The woods (and cutting numbers) changed: keep them, and re-lay the cuts for the new sheet sizes. */
    fun saveMaterials(m: MaterialSettings) {
        settings.materials = m
        materials = m
        com.roombuilder.app.render.PartColors.materials = m
        project.plan?.let { cutPlan = CutOptimizer.optimize(it.parts, m) }
    }

    /** One part made of another of your woods (same thickness, so its sizes still hold). */
    fun setPartWood(index: Int, wood: com.roombuilder.app.model.Wood) {
        val plan = project.plan ?: return
        val pt = plan.parts.getOrNull(index) ?: return
        val parts = plan.parts.toMutableList().also { it[index] = pt.copy(material = wood.name) }
        update { it.copy(plan = plan.copy(parts = parts)) }
        cutPlan = CutOptimizer.optimize(parts, materials)
        save()
    }

    fun newProject() {
        project = Project(name = "Project ${projects.size + 1}")
        cutPlan = null; dirty = false; error = null
        tab = ProjectTab.SPACE
        screen = Screen.Editor
    }

    fun open(p: Project) {
        project = p
        cutPlan = p.plan?.let { CutOptimizer.optimize(it.parts, materials) }
        dirty = false; error = null; planNote = null; needsTemplateChoice = false
        outcomes.remove(p.id)?.let { o -> planNote = o.note; error = o.error; needsTemplateChoice = o.needsChoice }
        if (designReady?.first == p.id) designReady = null
        tab = if (p.plan != null) ProjectTab.MODEL else ProjectTab.SPACE
        screen = Screen.Editor
    }

    /** Projects save themselves: on leaving, switching tabs, and when the app goes to the background. */
    fun saveIfDirty() { if (dirty) save() }

    fun update(transform: (Project) -> Project) {
        project = transform(project).copy(updatedAt = System.currentTimeMillis())
        dirty = true
    }

    /**
     * Changes project [id] and saves it: the open one if it still is, else its stored copy, so a job
     * that ends after the user has moved to another project lands in its own. False if it's gone.
     */
    private fun updateProject(id: String, transform: (Project) -> Project): Boolean {
        if (project.id == id) { update(transform); save(); return true }
        val stored = store.list().firstOrNull { it.id == id } ?: return false
        store.save(transform(stored).copy(updatedAt = System.currentTimeMillis()))
        projects = store.list()
        return true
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
                buildHeightMm = it.buildHeightMm ?: find("Ceiling height", "Alcove height", "Wall height")?.minus(c),
                buildDepthMm = it.buildDepthMm ?: find("Alcove depth"),
            )
        }
    }

    fun save() {
        store.save(project)
        projects = store.list()
        dirty = false
    }

    /** Which part of the Build tab is showing: 0 materials, 1 cuts, 2 steps. */
    var buildSection by mutableStateOf(0)
    /** Whether the 3D tab opens on the photo view (it remembers the choice per project after that). */
    var showInPhoto by mutableStateOf(false)
    /** The 3D tab view to switch to once (2 = the 3D room), e.g. after tapping "your 3D room is ready". */
    var openModelMode by mutableStateOf<Int?>(null)

    /** Opens a project straight on its 3D room. */
    fun openRoom(projectId: String) {
        saveIfDirty()
        val p = if (project.id == projectId) project else store.list().firstOrNull { it.id == projectId } ?: return
        if (p.plan == null) return
        if (project.id != projectId) open(p)
        screen = Screen.Editor
        tab = ProjectTab.MODEL
        openModelMode = 2
    }

    /** Whether we've asked to send notifications (asked once, the first time a room is built). */
    var askedNotify: Boolean
        get() = settings.askedNotify
        set(v) { settings.askedNotify = v }

    companion object {
        /** Cleaned photos and room textures are this many pixels on their long side, at most. */
        const val CLEAN_SIDE = 1400
        /** Inspiration pictures that go with a plan, at most. */
        const val MAX_INSPIRATION = 6
    }

    fun rename(p: Project, name: String) {
        val n = name.trim().ifEmpty { return }
        if (project.id == p.id) { project = project.copy(name = n); save() }
        else { store.save(p.copy(name = n)); projects = store.list() }
    }

    /**
     * Moves the open project's design (plan and the changes asked for on it) to project [targetId],
     * replacing any design there, then opens that project. Photos and measurements stay put.
     */
    fun moveDesign(targetId: String) {
        val plan = project.plan ?: return
        if (targetId == project.id) return
        val changes = project.changes
        val moved = updateProject(targetId) { it.copy(plan = plan, changes = changes) }
        if (!moved) { error = "That project isn't there any more."; return }
        update { it.copy(plan = null, changes = emptyList()) }
        save()
        planNote = null
        store.list().firstOrNull { it.id == targetId }?.let { open(it) }
    }

    /** Opens the project whose design just finished in the background. */
    fun openReady() {
        val id = designReady?.first ?: return
        designReady = null
        saveIfDirty()
        store.list().firstOrNull { it.id == id }?.let { open(it) }
    }

    fun deleteCurrent() {
        val p = project
        dirty = false
        delete(p)
        screen = Screen.Home
    }

    fun delete(p: Project) {
        p.photos.forEach { photos.delete(it) }
        p.inspiration.forEach { photos.delete(it) }
        store.delete(p.id)
        projects = store.list()
    }

    fun saveSettings(apiKey: String, model: String, m: MaterialSettings, unit: LengthUnit) {
        settings.apiKey = apiKey
        settings.model = model
        settings.unit = unit
        Units.unit = unit
        saveMaterials(m)
    }

    // ---------------- printing ----------------

    /** What printing the materials list is doing now ("Translating into Hebrew…"), or null. */
    var printStatus by mutableStateOf<String?>(null)
        private set
    private val hebrew by lazy { com.roombuilder.app.engine.TranslationCache(getApplication()) }

    /**
     * Prints the materials list, or shares it as a PDF. In Hebrew, the plan's own words that the phone has no
     * Hebrew for (Claude's part names, notes and steps, your woods' names) are translated by Claude first, once: the
     * answers are kept. Without Claude, or if it fails, those words stay in English and a message says so.
     * [context] must be an Activity, for the print dialog.
     */
    fun printMaterials(context: android.content.Context, lang: com.roombuilder.app.export.PrintLang, share: Boolean, withSteps: Boolean = true) {
        val p = project; val cut = cutPlan; val m = materials
        if (printStatus != null) return
        viewModelScope.launch {
            var note: String? = null
            if (lang == com.roombuilder.app.export.PrintLang.HE) {
                val need = com.roombuilder.app.export.MaterialsPrint.untranslated(p, cut, withSteps).filter { hebrew.get(it) == null }
                if (need.isNotEmpty() && !claudeReady) {
                    note = "Some of the plan's words stay in English: pair with Athena or add an API key in Settings to translate them."
                } else if (need.isNotEmpty()) {
                    printStatus = "Translating into Hebrew…"
                    try {
                        hebrew.putAll(com.roombuilder.app.engine.Translator.toHebrew(need, settings.apiKey, settings.model,
                            settings.athenaUrl, settings.athenaToken) { msg -> viewModelScope.launch(Dispatchers.Main) { if (printStatus != null) printStatus = msg } })
                    } catch (e: Exception) {
                        note = "Couldn't translate everything (${e.message?.trimEnd('.') ?: "no answer"}), so some words stay in English."
                    } finally {
                        printStatus = null
                    }
                }
            }
            val ex = com.roombuilder.app.export.MaterialsPrint
            try {
                if (share) ex.share(context, p, cut, m, lang, hebrew::get, withSteps) else ex.print(context, p, cut, m, lang, hebrew::get, withSteps)
            } catch (e: Exception) {
                note = "Couldn't make the materials list: ${e.message}"
            }
            note?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    // ---------------- photos ----------------

    fun captureUri(): Uri = photos.captureUri()

    /** Copies a picture (from the camera or the gallery) into the project and opens it for measuring. */
    fun importPhoto(uri: Uri) {
        val id = project.id
        setJob(id, "Loading the photo…"); error = null
        viewModelScope.launch {
            try {
                val sheet = withContext(Dispatchers.IO) { photos.import(uri) }
                updateProject(id) { it.copy(photos = it.photos + sheet) }
                if (project.id == id) screen = Screen.Photo(sheet.id)
            } catch (e: Exception) {
                if (project.id == id) error = e.message ?: "Couldn't load that photo."
            } finally {
                endJob(id)
            }
        }
    }

    fun bitmap(s: PhotoSheet): ImageBitmap? =
        bitmaps[s.id] ?: photos.load(s)?.asImageBitmap()?.also { bitmaps[s.id] = it }

    /** Stores the edited photo and replaces the measurements taken from it. */
    fun savePhoto(s: PhotoSheet) {
        val fromPhoto = buildList {
            s.ref?.takeIf { it.kind == RefKind.RECT && !it.name.startsWith("A4") }?.let { r ->
                add(Measurement(label = "${r.name} width", mm = r.widthMm, source = "tape", photoId = s.id, note = "reference size"))
                add(Measurement(label = "${r.name} height", mm = r.heightMm, source = "tape", photoId = s.id, note = "reference size"))
            }
            s.lines.forEachIndexed { i, l ->
                val m = PhotoMath.measure(s, l)
                val mm = m.mm ?: return@forEachIndexed
                add(Measurement(
                    label = l.label.ifBlank { "Photo line L${i + 1}" }, mm = Math.round(mm).toDouble(),
                    source = if (l.typedMm != null) "tape" else "photo", photoId = s.id,
                    note = if (l.typedMm != null) "typed" else "${m.how.text} from ${s.ref?.name ?: "reference"}",
                ))
            }
        }
        update { p ->
            p.copy(
                photos = p.photos.map { if (it.id == s.id) s else it },
                measurements = p.measurements.filter { it.photoId != s.id } + fromPhoto,
            )
        }
        autofillDims()
        save()
        screen = Screen.Editor
    }

    /** Everything about where the build stands in a photo, saved together. */
    fun setPlacement(id: String, anchor: P2, turn: Float, tilt: Float, lean: Float, offset: Float) {
        update { p -> p.copy(photos = p.photos.map {
            if (it.id == id) it.copy(anchor = anchor, turnDeg = turn, tiltDeg = tilt, leanDeg = lean, offsetMm = offset) else it
        }) }
    }

    fun setRotation(id: String, turn: Float, tilt: Float, lean: Float) {
        update { p -> p.copy(photos = p.photos.map { if (it.id == id) it.copy(turnDeg = turn, tiltDeg = tilt, leanDeg = lean) else it }) }
    }

    fun setTurn(id: String, deg: Float) {
        update { p -> p.copy(photos = p.photos.map { if (it.id == id) it.copy(turnDeg = deg) else it }) }
    }

    fun setAnchor(id: String, anchor: P2) {
        update { p -> p.copy(photos = p.photos.map { if (it.id == id) it.copy(anchor = anchor) else it }) }
    }

    fun setErase(id: String, strokes: List<EraseStroke>) {
        update { p -> p.copy(photos = p.photos.map { if (it.id == id) it.copy(erase = strokes) else it }) }
    }

    fun setRoom(room: RoomSettings) { update { it.copy(room = room) } }

    /** Photos with things brushed out: the strokes they were cleaned for, and the result (scaled down). */
    private val cleaned = mutableStateMapOf<String, Pair<List<EraseStroke>, ImageBitmap>>()
    private val cleaning = mutableStateMapOf<String, Boolean>()

    /** Whether a photo's brushed-out parts are still being filled in. */
    fun isCleaning(id: String) = cleaning[id] == true

    /**
     * The photo with its brushed-out parts filled in. The fill runs in the background: until it's
     * done this is the last result, or the photo as taken.
     */
    fun cleanBitmap(s: PhotoSheet): ImageBitmap? {
        if (s.erase.isEmpty()) return bitmap(s)
        val have = cleaned[s.id]
        if (have != null && have.first == s.erase) return have.second
        if (cleaning[s.id] != true) {
            cleaning[s.id] = true
            val strokes = s.erase
            viewModelScope.launch {
                val out = withContext(Dispatchers.Default) {
                    runCatching {
                        val src = photos.load(s) ?: return@runCatching null
                        val k = minOf(1f, CLEAN_SIDE.toFloat() / maxOf(src.width, src.height))
                        val bm = if (k < 1f) android.graphics.Bitmap.createScaledBitmap(src, (src.width * k).toInt(), (src.height * k).toInt(), true) else src
                        val w = bm.width; val h = bm.height
                        val px = IntArray(w * h); bm.getPixels(px, 0, w, 0, 0, w, h)
                        val filled = Inpaint.fill(px, w, h, Inpaint.mask(strokes, w, h, w.toFloat() / s.w))
                        android.graphics.Bitmap.createBitmap(filled, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
                    }.getOrNull()
                }
                if (out != null) cleaned[s.id] = strokes to out
                cleaning[s.id] = false
            }
        }
        return have?.second ?: bitmap(s)
    }

    // ---------------- inspiration pictures ----------------

    private val ideaBitmaps = mutableMapOf<String, ImageBitmap>()
    fun bitmap(i: Inspiration): ImageBitmap? =
        ideaBitmaps[i.id] ?: photos.load(i)?.asImageBitmap()?.also { ideaBitmaps[i.id] = it }

    /** Adds pictures (from the gallery) to copy or take ideas from. */
    fun addInspiration(uris: List<Uri>) {
        val room = MAX_INSPIRATION - project.inspiration.size
        if (uris.isEmpty()) return
        if (room <= 0) { error = "That's the most pictures that can go with a plan ($MAX_INSPIRATION). Remove one to add another."; return }
        val id = project.id
        setJob(id, "Adding the pictures…"); error = null
        viewModelScope.launch {
            try {
                val added = withContext(Dispatchers.IO) { uris.take(room).mapNotNull { runCatching { photos.importInspiration(it) }.getOrNull() } }
                updateProject(id) { it.copy(inspiration = it.inspiration + added) }
                if (project.id == id) {
                    if (added.size < minOf(uris.size, room)) error = "Some of those couldn't be read as pictures."
                    else if (uris.size > room) error = "Only $room more could be added: up to $MAX_INSPIRATION pictures go with a plan."
                }
            } finally { endJob(id) }
        }
    }

    fun setInspirationNote(id: String, note: String) {
        update { p -> p.copy(inspiration = p.inspiration.map { if (it.id == id) it.copy(note = note) else it }) }
    }

    fun removeInspiration(id: String) {
        project.inspiration.firstOrNull { it.id == id }?.let { photos.delete(it) }
        ideaBitmaps.remove(id)
        update { p -> p.copy(inspiration = p.inspiration.filter { it.id != id }) }
        save()
    }

    fun deletePhoto(id: String) {
        project.photos.firstOrNull { it.id == id }?.let { photos.delete(it) }
        bitmaps.remove(id); cleaned.remove(id)
        update { p -> p.copy(photos = p.photos.filter { it.id != id }, measurements = p.measurements.filter { it.photoId != id }) }
        save()
        screen = Screen.Editor
    }

    // ---------------- planning ----------------

    /** How the last plan was made, when worth saying (Athena was down, so the API key was used). */
    var planNote by mutableStateOf<String?>(null)

    /** Whether Claude can be used at all: paired with Athena, or an API key. */
    val claudeReady get() = (settings.athenaUrl.isNotBlank() && settings.athenaToken.isNotBlank()) || settings.apiKey.isNotBlank()

    /** Says so when the plan came out a different size from the one asked for in the Design tab. */
    private fun sizeCheck(p: com.roombuilder.app.model.Project, plan: BuildPlan): String? {
        val off = com.roombuilder.app.engine.SizeCheck.mismatches(plan, p.buildWidthMm, p.buildHeightMm, p.buildDepthMm, p.idea, p.name)
        if (off.isEmpty()) return null
        return "You asked for " + off.joinToString(", ") { (n, want, got) -> "$n ${Units.fmt(want)} but the plan's is ${Units.fmt(got)}" } +
            ". Use Change the plan to put it right."
    }

    /** Asks Claude to change the current plan as the user describes. */
    /** Keeps what's typed in the change box with the project, until the change is made. */
    fun setPendingChange(text: String) { if (text != project.pendingChange) update { it.copy(pendingChange = text) } }

    fun refine(change: String) {
        val prev = project.plan ?: return
        if (change.isBlank()) return
        setPendingChange(change)
        generate(forceClaude = true, previous = prev, change = change.trim())
    }

    fun generate(forceClaude: Boolean = false, templateId: String? = null, previous: BuildPlan? = null, change: String = "") {
        val p = project
        if (p.id in jobs) return
        // stored now, so the result has somewhere to go if the user opens another project meanwhile
        save()
        setJob(p.id, null); error = null; needsTemplateChoice = false; planNote = null
        outcomes.remove(p.id)
        viewModelScope.launch {
            // every photo goes: unmarked ones still show the space; marked-up ones first if there are very many
            // inspiration pictures go too, after the photos of the space; they share the limit
            val liked = p.inspiration.take(MAX_INSPIRATION)
            val inputs = withContext(Dispatchers.IO) {
                val marked = p.photos.filter { it.ref != null || it.lines.isNotEmpty() || it.sketch.isNotEmpty() }
                (marked + (p.photos - marked.toSet())).take(PhotoStore.MAX_SENT - liked.size).mapIndexedNotNull { i, s ->
                    photos.annotatedJpeg(s)?.let { PhotoInput(it, photos.describe(i, s)) }
                }
            }
            val ideas = withContext(Dispatchers.IO) {
                liked.mapNotNull { photos.jpeg(it) to it }.filter { it.first != null }.mapIndexed { k, (jpeg, i) ->
                    PhotoInput(jpeg!!, "Inspiration picture ${k + 1} (image ${inputs.size + k + 1}; not the user's space). " +
                        (if (i.note.isNotBlank()) "What the user wants from it: ${i.note.trim()}"
                        else "The user didn't say what to take from it: borrow its design for the build idea."))
                }
            }
            val req = BuildRequest(p.idea, p.buildWidthMm, p.buildHeightMm, p.buildDepthMm, p.measurements, materials, inputs,
                previous = previous, change = change, inspiration = ideas)
            setJob(p.id, if (forceClaude || templateId == null) "Working on it…" else null)
            val r = try {
                planner?.invoke(req) ?: PlanRouter.generate(req, settings.apiKey, settings.model, forceClaude, templateId,
                    athenaUrl = settings.athenaUrl, athenaToken = settings.athenaToken, careful = settings.carefulDesign) { msg ->
                    viewModelScope.launch(Dispatchers.Main) { if (p.id in jobs) setJob(p.id, msg) }
                }
            } catch (e: Exception) {
                PlanResult.Error(e.message ?: "The design couldn't be made.")
            } finally {
                endJob(p.id)
            }
            // the result goes to the project it was asked for, open or not
            val open = project.id == p.id
            when (r) {
                is PlanResult.Ok -> {
                    val note = listOfNotNull(r.note, sizeCheck(p, r.plan)).joinToString(" ").ifEmpty { null }
                    val saved = updateProject(p.id) {
                        it.copy(plan = r.plan, name = if (it.name.startsWith("Project ")) r.plan.title else it.name,
                            changes = if (change.isNotBlank()) it.changes + change else emptyList(),
                            // made, so the typed change is done with (unless it was edited meanwhile)
                            pendingChange = if (it.pendingChange.trim() == change.trim()) "" else it.pendingChange)
                    }
                    if (!saved) return@launch
                    if (open) {
                        planNote = note
                        cutPlan = CutOptimizer.optimize(r.plan.parts, materials)
                        tab = ProjectTab.MODEL
                    } else {
                        note?.let { outcomes[p.id] = Outcome(note = it) }
                        designReady = p.id to (store.list().firstOrNull { it.id == p.id }?.name ?: p.name)
                    }
                }
                PlanResult.NeedsChoice -> if (open) needsTemplateChoice = true else outcomes[p.id] = Outcome(needsChoice = true)
                is PlanResult.Error -> if (open) error = r.message else outcomes[p.id] = Outcome(error = r.message)
            }
        }
    }
}
