package com.roombuilder.app.ui

import android.graphics.RectF
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalContext
import com.roombuilder.app.work.RoomBuilds
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.EraseStroke
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.RoomSettings
import com.roombuilder.app.model.Units
import com.roombuilder.app.render.RoomSetup
import com.roombuilder.app.render.SourcePixels
import com.roombuilder.app.render.SurfaceTexture
import com.roombuilder.app.engine.Inpaint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import com.roombuilder.app.render.RoomView
import kotlin.math.roundToInt

/** Photos the 3D room can be built from: a scale rectangle on a wall, so the camera can be worked out. */
fun PhotoSheet.canRoom(): Boolean = RoomSetup.frame(this) != null

/**
 * The build in a 3D model of the room. The room is a box at the measured size, its walls and floor
 * textured from the photos (with anything brushed out filled in), and the build stands where it
 * was placed in the main photo. Drag to turn around it, pinch to zoom in, even into the room.
 */
@Composable
fun Room3DView(vm: AppViewModel, plan: BuildPlan, roomPhotos: List<PhotoSheet>, modifier: Modifier = Modifier) {
    val project = vm.project
    val saved = project.room
    val main = roomPhotos.firstOrNull { it.id == saved?.photoId } ?: roomPhotos.firstOrNull() ?: return
    val defaults = remember(main.id, main.ref, main.anchor, plan) { RoomSetup.frame(main)?.let { RoomSetup.defaults(project, plan, it) } } ?: return
    val room = saved?.takeIf { it.photoId == main.id } ?: defaults
    var edit by remember(room) { mutableStateOf(room) }
    val built = remember(plan, edit, project.photos) { RoomSetup.scene(project, plan, edit) }
    if (built == null) { Text("This photo's scale rectangle can't place a camera; mark it again."); return }
    val (scene, sheets) = built
    // one texture per surface, straightened out of the photos and grown to cover it. Built as a
    // background job (rebuilt, after a pause, when the room or the erasing changes) that carries on
    // when the user leaves the app, and sends a notification when it's done; kept for next time.
    val ctx = LocalContext.current
    val key = remember(project.id, edit, sheets) { RoomBuilds.key(project.id, edit, sheets) }
    val builds by RoomBuilds.state.collectAsState()
    val status = builds[project.id]?.takeIf { it.key == key }
    var textures by remember(main.id) { mutableStateOf<List<SurfaceTexture>?>(null) }
    var loaded by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(key, status) {
        if (loaded == key) return@LaunchedEffect
        val have = withContext(Dispatchers.IO) { RoomBuilds.load(ctx, project.id, key) }
        if (have != null && have.size == scene.walls.size) { textures = have; loaded = key; return@LaunchedEffect }
        if (status != null) return@LaunchedEffect   // already going (or failed: don't loop)
        delay(300)
        vm.saveIfDirty()   // the job reads the project (its erasing) from storage
        RoomBuilds.start(ctx, project.id, key, edit)
    }
    val busy = loaded != key && status?.failed != true
    // asked once, the first time a room is built: so it can say when it's ready
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(busy) {
        if (busy && Build.VERSION.SDK_INT >= 33 && !RoomBuilds.canNotify(ctx) && !vm.askedNotify) {
            vm.askedNotify = true
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    var view by remember(main.id) { mutableStateOf(RoomView()) }
    var adjusting by remember { mutableStateOf(false) }
    var opacity by remember { mutableFloatStateOf(1f) }
    var erasing by remember { mutableStateOf<String?>(null) }
    var pickErase by remember { mutableStateOf(false) }
    fun save(r: RoomSettings) { edit = r; vm.setRoom(r) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                OutlinedButton(onClick = { if (sheets.size == 1) erasing = sheets[0].id else pickErase = true }) { Text("Erase objects") }
                DropdownMenu(expanded = pickErase, onDismissRequest = { pickErase = false }) {
                    sheets.forEach { s ->
                        DropdownMenuItem(text = { Text("Photo ${project.photos.indexOfFirst { it.id == s.id } + 1}") },
                            onClick = { pickErase = false; erasing = s.id })
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (adjusting) FilledTonalButton(onClick = { adjusting = false }) { Text("Hide adjustments") }
            else OutlinedButton(onClick = { adjusting = true }) { Text("Adjust") }
        }
        Card(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Line)) {
            Box(Modifier.fillMaxSize().clipToBounds()) {
                val density = LocalDensity.current.density
                Canvas(
                    Modifier.fillMaxSize().pointerInput(main.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            view = view.copy(
                                yawDeg = (view.yawDeg - pan.x * 0.3f).coerceIn(-85f, 85f),
                                pitchDeg = (view.pitchDeg + pan.y * 0.25f).coerceIn(-5f, 80f),
                                zoom = (view.zoom * zoom).coerceIn(0.5f, 4f),
                            )
                        }
                    }.pointerInput(main.id) { detectTapGestures(onDoubleTap = { view = RoomView() }) }
                ) {
                    drawIntoCanvas { c ->
                        scene.draw(c.nativeCanvas, RectF(0f, 0f, size.width, size.height), view, textures ?: emptyList(), opacity, density)
                    }
                }
                if (adjusting) OverlayPanel(Modifier.align(Alignment.TopCenter)) {
                    fun sized(name: String, mm: Double) = "$name ${Units.fmt(mm)}"
                    OverlaySlider(sized("Width", edit.widthMm), edit.widthMm.toFloat(), 1500f..10000f,
                        onChange = { edit = edit.copy(widthMm = it.toDouble()) }, onDone = { save(edit) })
                    OverlaySlider(sized("Height", edit.heightMm), edit.heightMm.toFloat(), 2000f..4500f,
                        onChange = { edit = edit.copy(heightMm = it.toDouble()) }, onDone = { save(edit) })
                    OverlaySlider(sized("Depth", edit.depthMm), edit.depthMm.toFloat(), 1500f..10000f,
                        onChange = { edit = edit.copy(depthMm = it.toDouble()) }, onDone = { save(edit) })
                    val c0 = defaults.centerMm.toFloat()
                    OverlaySlider("Slide room", edit.centerMm.toFloat(), (c0 - 3000f)..(c0 + 3000f),
                        onChange = { edit = edit.copy(centerMm = it.toDouble()) }, onDone = { save(edit) })
                    OverlaySlider("See-through", opacity, 0.25f..1f, onChange = { opacity = it })
                    val others = project.photos.filter { RoomSetup.sameReference(main, it) && it.canRoom() }
                    if (roomPhotos.size > 1 || others.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (roomPhotos.size > 1) {
                                Text("Main:", style = MaterialTheme.typography.labelSmall)
                                roomPhotos.forEach { ph ->
                                    FilterChip(selected = ph.id == main.id, label = { Text("${project.photos.indexOf(ph) + 1}") }, onClick = {
                                        if (ph.id != main.id) RoomSetup.frame(ph)?.let { vm.setRoom(RoomSetup.defaults(project, plan, it)) }
                                    })
                                }
                            }
                            if (others.isNotEmpty()) {
                                Text("Also use:", style = MaterialTheme.typography.labelSmall)
                                others.forEach { ph ->
                                    val on = ph.id in edit.extraPhotoIds
                                    FilterChip(selected = on, label = { Text("Photo ${project.photos.indexOf(ph) + 1}") }, onClick = {
                                        save(edit.copy(extraPhotoIds = if (on) edit.extraPhotoIds - ph.id else edit.extraPhotoIds + ph.id))
                                    })
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            textures?.let { t ->
                                "Photographed: " + scene.walls.indices.filter { t[it].photographed > 0.005f }
                                    .joinToString(", ") { "${scene.walls[it].name.lowercase()} ${(t[it].photographed * 100).roundToInt()}%" }
                                    .ifEmpty { "none" }
                            } ?: "",
                            style = MaterialTheme.typography.labelSmall, color = Muted, modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { save(defaults) }, enabled = edit != defaults,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("Reset") }
                    }
                }
                if (busy) BuildingBanner(RoomBuilds.canNotify(ctx), Modifier.align(if (adjusting) Alignment.BottomCenter else Alignment.TopCenter))
                if (status?.failed == true && loaded != key) Text("The room couldn't be built from these photos.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.TopCenter).padding(8.dp))
                if (!busy || !adjusting) Text("Drag to look around · pinch to zoom in · double-tap to reset", style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                        .background(Color.White.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        Text(
            "Each wall and the floor is straightened out of the photo that shows most of it; what the photo doesn't show is " +
                "carried on from what it does. A photo tilted down a little shows more floor. Brush out furniture with " +
                "Erase objects: it's left out and the surface grown over it." +
                (if (project.photos.any { RoomSetup.sameReference(main, it) }) " Photos taken with the scale sheet in the same place can be ticked under Adjust." else ""),
            style = MaterialTheme.typography.bodySmall, color = Muted,
        )
    }

    erasing?.let { id ->
        project.photos.firstOrNull { it.id == id }?.let { s -> EraseDialog(vm, s) { erasing = null } }
    }
}

/** Over the room while it's being built: it carries on in the background and says when it's done. */
@Composable
private fun BuildingBanner(canNotify: Boolean, modifier: Modifier) {
    Surface(modifier.padding(10.dp).fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = Forest.copy(alpha = 0.92f)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
            Column(Modifier.padding(start = 12.dp)) {
                Text("Building the room…", style = MaterialTheme.typography.labelLarge, color = Color.White)
                Text(
                    if (canNotify) "You can use other apps meanwhile: we'll send a notification when it's ready."
                    else "You can use other apps meanwhile. Allow Room Builder's notifications to be told when it's ready.",
                    style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f),
                )
            }
        }
    }
}

/**
 * Brush over things to take out of a photo. Each stroke is saved as it's drawn, and "Show result"
 * shows the photo with them filled in.
 */
@Composable
fun EraseDialog(vm: AppViewModel, sheet: PhotoSheet, onClose: () -> Unit) {
    // read inside gesture handlers that outlive a recomposition, so always the latest
    val strokes by rememberUpdatedState(sheet.erase)
    var live by remember { mutableStateOf<List<P2>>(emptyList()) }
    var brushDp by remember { mutableFloatStateOf(22f) }
    var preview by remember { mutableStateOf(false) }
    val original = vm.bitmap(sheet)
    val result = if (preview) vm.cleanBitmap(sheet) else null
    val density = LocalDensity.current.density

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF1E1E1E)) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Erase objects", style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.weight(1f))
                    val light = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.White.copy(alpha = 0.35f))
                    TextButton(onClick = { vm.setErase(sheet.id, strokes.dropLast(1)) }, enabled = strokes.isNotEmpty(), colors = light) { Text("Undo") }
                    TextButton(onClick = { vm.setErase(sheet.id, emptyList()) }, enabled = strokes.isNotEmpty(), colors = light) { Text("Clear") }
                    Button(onClick = { vm.saveIfDirty(); onClose() }) { Text("Done") }
                }
                Text(
                    if (preview) "The photo with the brushed parts filled in. Turn off Show result to brush more."
                    else "Brush over furniture and clutter to take it out. It's filled in from the wall or floor around it; plain surfaces work best.",
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFFCCCCCC),
                )
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    val aspect = sheet.w.toFloat() / sheet.h
                    val fitW = if (maxWidth / maxHeight > aspect) maxHeight * aspect else maxWidth
                    var boxSize by remember { mutableStateOf(IntSize.Zero) }
                    val k = { if (sheet.w > 0) boxSize.width / sheet.w.toFloat() else 1f }
                    Box(
                        Modifier.width(fitW).aspectRatio(aspect).onSizeChanged { boxSize = it }
                            .pointerInput(sheet.id, preview) {
                                if (preview) return@pointerInput
                                detectDragGestures(
                                    onDragStart = { o -> live = listOf(P2(o.x / k(), o.y / k())) },
                                    onDragEnd = {
                                        if (live.isNotEmpty()) vm.setErase(sheet.id, strokes + EraseStroke(live, brushDp * density / k()))
                                        live = emptyList()
                                    },
                                    onDragCancel = { live = emptyList() },
                                ) { change, _ ->
                                    change.consume()
                                    live = live + P2(change.position.x / k(), change.position.y / k())
                                }
                            }
                            .pointerInput(sheet.id, preview) {
                                if (preview) return@pointerInput
                                detectTapGestures { o ->
                                    vm.setErase(sheet.id, strokes + EraseStroke(listOf(P2(o.x / k(), o.y / k())), brushDp * density / k()))
                                }
                            }
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val img = result ?: original
                            if (img != null) drawImage(img, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                            if (preview) return@Canvas
                            val s = size.width / sheet.w
                            val paint = Color(0xFFE5484D).copy(alpha = 0.5f)
                            fun stroke(pts: List<P2>, r: Float) {
                                if (pts.size == 1) { drawCircle(paint, r * s, Offset(pts[0].x * s, pts[0].y * s)); return }
                                val path = Path().apply { moveTo(pts[0].x * s, pts[0].y * s); pts.drop(1).forEach { lineTo(it.x * s, it.y * s) } }
                                drawPath(path, paint, style = Stroke(width = 2 * r * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                            strokes.forEach { stroke(it.pts, it.radius) }
                            if (live.isNotEmpty()) stroke(live, brushDp * density / (size.width / sheet.w))
                        }
                        if (preview && vm.isCleaning(sheet.id)) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Brush", style = MaterialTheme.typography.labelMedium, color = Color.White, modifier = Modifier.width(52.dp))
                    Slider(value = brushDp, onValueChange = { brushDp = it }, valueRange = 6f..60f, modifier = Modifier.weight(1f), enabled = !preview)
                    Spacer(Modifier.width(12.dp))
                    Text("Show result", style = MaterialTheme.typography.labelMedium, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Switch(checked = preview, onCheckedChange = { preview = it }, enabled = strokes.isNotEmpty() || preview)
                }
            }
        }
    }
}
