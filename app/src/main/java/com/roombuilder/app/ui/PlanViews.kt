package com.roombuilder.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateRotation
import com.roombuilder.app.photo.drawSketch
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.roombuilder.app.engine.CutPlan
import com.roombuilder.app.render.PhotoPlacement
import com.roombuilder.app.model.Surface
import com.roombuilder.app.engine.Homography
import com.roombuilder.app.engine.CameraPose
import com.roombuilder.app.engine.PhotoMath
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.Units
import com.roombuilder.app.render.Blueprint
import com.roombuilder.app.render.Scene
import com.roombuilder.app.render.View3D
import com.roombuilder.app.render.bounds
import com.roombuilder.app.render.solid
import com.roombuilder.app.render.hi
import com.roombuilder.app.render.partColor
import com.roombuilder.app.render.placed
import kotlin.math.roundToInt
import kotlin.math.abs

/** Parts the model gave no position for, as "P3, P5". */
fun BuildPlan.unplaced(): String = parts.withIndex().filter { it.value.boxes.isEmpty() }.joinToString(", ") { "P${it.index + 1}" }

@Composable
fun Model3DView(plan: BuildPlan, modifier: Modifier = Modifier) {
    var view by remember(plan) { mutableStateOf(View3D()) }
    var picked by remember(plan) { mutableStateOf<Int?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    if (plan.placed().isEmpty()) {
        Text("This plan has no part positions, so it can't be shown in 3D. Remake it to get a 3D view.")
        return
    }
    Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Line)) {
        Box(
            Modifier.fillMaxWidth().weight(1f).clipToBounds()
                .onSizeChanged { size = it }
                .pointerInput(plan) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        view = view.copy(
                            yawDeg = (view.yawDeg - pan.x * 0.35f) % 360f,
                            pitchDeg = (view.pitchDeg + pan.y * 0.25f).coerceIn(-10f, 85f),
                            zoom = (view.zoom * zoom).coerceIn(0.5f, 5f),
                        )
                    }
                }
                .pointerInput(plan) {
                    detectTapGestures { o ->
                        picked = Scene.hit(plan, view, RectF(0f, 0f, size.width.toFloat(), size.height.toFloat()), o.x, o.y)
                    }
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color(0xFFF7F4EE))
                drawIntoCanvas { c ->
                    Scene.draw(c.nativeCanvas, plan, view, RectF(0f, 0f, this.size.width, this.size.height), picked, 1.2f * density)
                }
            }
            Text("Drag to turn · pinch to zoom · tap a part", style = MaterialTheme.typography.labelSmall,
                color = Color.Gray, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("X-ray", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(6.dp))
            Switch(checked = view.xray, onCheckedChange = { view = view.copy(xray = it) })
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { view = View3D(xray = view.xray) }) { Text("Reset view") }
        }
        picked?.let { i ->
            val p = plan.parts[i]
            Text(
                "P${i + 1} · ${p.qty} × ${p.name} · ${Units.dims(p.lengthMm, p.widthMm, p.thicknessMm)} · ${p.material}",
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            )
        }
        plan.unplaced().takeIf { it.isNotEmpty() }?.let {
            Text("Not shown (no position given): $it", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp))
        }
    }
}

@Composable
fun BlueprintView(plan: BuildPlan, cut: CutPlan?, materials: MaterialSettings) {
    var scale by remember(plan) { mutableFloatStateOf(1f) }
    var offset by remember(plan) { mutableStateOf(Offset.Zero) }
    val b = plan.placed().bounds()
    // tall builds get a taller drawing
    val aspect = if (b == null) 1f else ((b.w + b.d) / (b.h + b.d)).toFloat().coerceIn(0.55f, 1.6f)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Line)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(aspect).clipToBounds()
                    .pointerInput(plan) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val ns = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (ns == 1f) Offset.Zero else centroid - (centroid - offset) * (ns / scale) + pan
                            scale = ns
                        }
                    }
                    .pointerInput(plan) { detectTapGestures(onDoubleTap = { scale = 1f; offset = Offset.Zero }) }
            ) {
                Canvas(Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                }) {
                    drawIntoCanvas { c ->
                        Blueprint.draw(c.nativeCanvas, plan, RectF(0f, 0f, size.width, size.height), Blueprint.SCREEN, density * 0.95f)
                    }
                }
            }
        }
        Text("Pinch to zoom, double-tap to reset.", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        MaterialsList(plan, cut, materials)
    }
}

@Composable
fun MaterialsList(plan: BuildPlan, cut: CutPlan?, materials: MaterialSettings) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Line)) {
        Column(Modifier.padding(14.dp)) {
            Text("Materials list", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Row {
                Text("#", Modifier.width(34.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                Text("Qty", Modifier.width(34.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                Text("Part", Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                Text("L × W × T (${Units.unit.label})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            plan.parts.forEachIndexed { i, p ->
                Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                    Text("P${i + 1}", Modifier.width(34.dp), color = Forest, fontWeight = FontWeight.SemiBold)
                    Text("${p.qty}", Modifier.width(34.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name)
                        Text(p.material + if (p.stock == Stock.TIMBER) " (timber)" else "", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(listOf(p.lengthMm, p.widthMm, p.thicknessMm).joinToString(" × ") { Units.num(it) })
                }
            }
            cut?.let { c ->
                Spacer(Modifier.height(10.dp))
                Text("To buy", style = MaterialTheme.typography.titleSmall)
                c.sheetCounts.forEach { (k, n) ->
                    Text("• $n sheet${if (n > 1) "s" else ""} $k (${Units.dims(materials.sheetLengthMm, materials.sheetWidthMm)})")
                }
                c.barCounts.forEach { (k, n) -> Text("• $n × ${Units.fmt(materials.timberStockLengthMm)} $k") }
            }
            if (plan.hardware.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Hardware", style = MaterialTheme.typography.titleSmall)
                plan.hardware.forEach { h -> Text("• ${h.qty} × ${h.name}" + if (h.spec.isNotBlank()) " – ${h.spec}" else "") }
            }
        }
    }
}

/** Whether a photo has enough to place the build on it. */
fun PhotoSheet.canPlace(): Boolean = ref != null &&
    (PhotoMath.imageToPlane(ref) != null || PhotoMath.mmPerPx(ref) != null)

/**
 * The build in the photo, in 3D. The reference rectangle and the lens give where the camera stood;
 * the build is drawn from there, standing against the rectangle's wall or on its floor. Drag to
 * move it; on a floor it can be turned.
 */
@Composable
fun InRoomView(
    plan: BuildPlan, sheet: PhotoSheet, bitmap: ImageBitmap,
    /** More buttons for the row above the photo, left of Adjust. */
    toolbar: @Composable RowScope.() -> Unit = {},
    onPlace: (anchor: P2, turn: Float, tilt: Float, lean: Float, offset: Float) -> Unit,
) {
    val ref = sheet.ref ?: return
    val toPlane = remember(ref) { PhotoMath.imageToPlane(ref) }
    val toImage = remember(toPlane) { toPlane?.inverse() }
    val pose = remember(toImage, sheet.focal35) { toImage?.let { CameraPose.from(it, sheet.w, sheet.h, sheet.focal35) } }
    if (toPlane == null || toImage == null || pose == null) {
        FlatInRoomView(plan, sheet, bitmap, toolbar) { a -> onPlace(a, sheet.turnDeg, sheet.tiltDeg, sheet.leanDeg, sheet.offsetMm) }
        return
    }
    if (plan.placed().isEmpty()) { Text("This plan has no part positions to draw."); return }

    val quad = remember(ref) { PhotoMath.orderQuad(ref.pts) }
    val refCentre = remember(quad) { P2(quad.sumOf { it.x.toDouble() }.toFloat() / 4, quad.sumOf { it.y.toDouble() }.toFloat() / 4) }
    val defaultAnchor = remember(pose, ref) { PhotoPlacement.defaultAnchor(sheet, toPlane, toImage, pose) }
    var anchor by remember(sheet.id, ref) { mutableStateOf(sheet.anchor ?: defaultAnchor) }
    var turn by remember(sheet.id) { mutableFloatStateOf(sheet.turnDeg) }
    var tilt by remember(sheet.id) { mutableFloatStateOf(sheet.tiltDeg) }
    var lean by remember(sheet.id) { mutableFloatStateOf(sheet.leanDeg) }
    var offset by remember(sheet.id) { mutableFloatStateOf(sheet.offsetMm) }
    var opacity by remember { mutableFloatStateOf(0.85f) }
    var turning by remember { mutableStateOf(false) }
    val placement = remember(plan, pose, anchor, turn, tilt, lean, offset, ref.surface) {
        val (au, av) = toPlane.map(anchor.x.toDouble(), anchor.y.toDouble())
        PhotoPlacement(plan, pose, ref.surface, au, av, turn.toDouble(), tilt.toDouble(), lean.toDouble(), offset.toDouble())
    }
    fun save() = onPlace(anchor, turn, tilt, lean, offset)
    val faces = remember(placement) { placement.faces() }
    val shadow = remember(placement) { placement.footprint() }
    val axes = rememberUpdatedState(remember(placement) { placement.axes() })
    val aspect = sheet.w.toFloat() / sheet.h
    val wall = ref.surface == Surface.WALL

    /** Moves the build [mm] along one of the room's directions: 0 right, 1 up, 2 toward the camera. */
    fun move(axis: Int, mm: Float) {
        val (au0, av0) = toPlane.map(anchor.x.toDouble(), anchor.y.toDouble())
        var au = au0; var av = av0
        when (axis) {
            0 -> au += mm
            1 -> if (wall) av -= mm else offset = (offset + mm).coerceIn(-500f, 3000f)
            2 -> if (wall) offset = (offset + mm).coerceIn(-500f, 3000f) else av += mm
        }
        if (au != au0 || av != av0) {
            val (ix, iy) = toImage.map(au, av)
            if (ix.isFinite() && iy.isFinite()) anchor = P2(ix.toFloat(), iy.toFloat())
        }
    }

    /** Turns the build [deg] about one of its own axes: 0 left-right (tilt), 1 up (turn), 2 front-back (lean). */
    fun rotate(axis: Int, deg: Float) {
        when (axis) {
            0 -> tilt = (tilt + deg).coerceIn(-45f, 45f)
            1 -> { var t = turn + deg; while (t > 180f) t -= 360f; while (t < -180f) t += 360f; turn = t }
            2 -> lean = (lean + deg).coerceIn(-45f, 45f)
        }
    }

    var adjusting by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdjustToggle(adjusting, { adjusting = it }, toolbar)
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Line)) {
          Box(Modifier.fillMaxWidth().aspectRatio(aspect).clipToBounds()) {
            var boxSize by remember { mutableStateOf(IntSize.Zero) }
            Box(
                Modifier.fillMaxSize()
                    .onSizeChanged { boxSize = it }
                    .pointerInput(sheet.id) {
                        // one finger slides it along its surface, two fingers twist it
                        awaitEachGesture {
                            awaitFirstDown() // not one the axis widget already took
                            var moved = false; var turned = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                val k = boxSize.width / sheet.w.toFloat()
                                if (pressed.size >= 2) {
                                    val r = ev.calculateRotation()
                                    // a clockwise twist on screen turns it clockwise seen from above
                                    if (r != 0f) { rotate(1, -r); turned = true }
                                } else {
                                    val c = pressed[0]
                                    val d = c.position - c.previousPosition
                                    if (d != Offset.Zero && k > 0f) {
                                        anchor = P2(
                                            (anchor.x + d.x / k).coerceIn(0f, sheet.w.toFloat()),
                                            (anchor.y + d.y / k).coerceIn(0f, sheet.h.toFloat()),
                                        )
                                        moved = true
                                    }
                                }
                                ev.changes.forEach { it.consume() }
                            }
                            if (moved || turned) save()
                        }
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val k = size.width / sheet.w
                    drawImage(bitmap, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    if (sheet.sketch.isNotEmpty()) drawSketch(sheet.sketch, { Offset(it.x * k, it.y * k) }, alpha = 0.6f, width = 2.5f)
                    fun path(pts: List<P2>) = Path().apply {
                        moveTo(pts[0].x * k, pts[0].y * k); pts.drop(1).forEach { lineTo(it.x * k, it.y * k) }; close()
                    }
                    shadow?.let { drawPath(path(it), Color.Black.copy(alpha = 0.22f * opacity)) }
                    val edge = Color(0xFF50391F).copy(alpha = opacity)
                    faces.forEach { f ->
                        val pth = path(f.pts)
                        drawPath(pth, Color(f.color).copy(alpha = opacity))
                        drawPath(pth, edge, style = Stroke(1.1f * density))
                    }
                    val a = Offset(anchor.x * k, anchor.y * k)
                    drawCircle(Color.White, 7f * density, a)
                    drawCircle(Color(0xFFE8A33D), 7f * density, a, style = Stroke(2.5f * density))
                }
                AxisGizmo(
                    axes = axes.value, turning = turning,
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                    photoToScreen = { if (sheet.w > 0) boxSize.width / sheet.w.toFloat() else 1f },
                    onMove = { i, mm -> move(i, mm) }, onRotate = { i, deg -> rotate(i, deg) }, onDone = { save() },
                )
                Row(
                    Modifier.align(Alignment.BottomStart).padding(start = 132.dp, bottom = 12.dp)
                        .background(Color.White.copy(alpha = 0.9f), RoundedCornerShape(50)).padding(3.dp),
                ) {
                    listOf("Move" to false, "Turn" to true).forEach { (label, t) ->
                        Box(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(if (turning == t) Color(0xFF2E4A3F) else Color.Transparent)
                                .clickable { turning = t }.padding(horizontal = 12.dp, vertical = 6.dp),
                        ) { Text(label, style = MaterialTheme.typography.labelMedium, color = if (turning == t) Color.White else Color(0xFF2E4A3F)) }
                    }
                }
            }
            if (adjusting) OverlayPanel(Modifier.align(Alignment.TopCenter)) {
                OverlaySlider("See-through", opacity, 0.25f..1f, onChange = { opacity = it })
                OverlaySlider("Turn ${turn.roundToInt()}°", turn, -180f..180f, onChange = { turn = it }, onDone = { save() })
                OverlaySlider("Tilt ${tilt.roundToInt()}°", tilt, -45f..45f, onChange = { tilt = it }, onDone = { save() })
                OverlaySlider("Lean ${lean.roundToInt()}°", lean, -45f..45f, onChange = { lean = it }, onDone = { save() })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (wall) "Out from the wall " else "Up off the floor ") + Units.fmt(offset.toDouble()),
                        style = MaterialTheme.typography.labelSmall, color = Muted, modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { anchor = defaultAnchor; turn = 0f; tilt = 0f; lean = 0f; offset = 0f; save() },
                        enabled = turn != 0f || tilt != 0f || lean != 0f || offset != 0f || anchor != defaultAnchor,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) { Text("Reset") }
                }
            }
          }
        }
        Text(
            (if (turning) "Turn: drag a coloured arrow sideways to turn the build about it – red tips it toward you, blue spins it, green leans it."
            else "Move: drag along a coloured arrow – red left/right, blue up/down, green " +
                (if (wall) "out from the wall." else "toward you or away.")) +
                " Or drag the photo to slide it, and twist with two fingers to spin it.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            if (wall) "Standing against the wall your scale rectangle (\"${ref.name}\") is on; the dot is where it meets the floor." +
                (if (sheet.anchor == null) " It starts where the floor would be if the photo was taken at about 1.4 m high." else "")
            else "Standing on the surface your scale rectangle (\"${ref.name}\") lies on.",
            style = MaterialTheme.typography.bodySmall, color = Muted,
        )
        placementWarnings(sheet, quad, pose, refCentre, toPlane).forEach { w ->
            Text(w, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9A6312))
        }
    }
}

/** The button above the photo that shows or hides the adjustment sliders on it. */
@Composable
internal fun AdjustToggle(adjusting: Boolean, set: (Boolean) -> Unit, leading: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        leading()
        Spacer(Modifier.weight(1f))
        if (adjusting) FilledTonalButton(onClick = { set(false) }) { Text("Hide adjustments") }
        else OutlinedButton(onClick = { set(true) }) { Text("Adjust") }
    }
}

/**
 * Sliders laid over the top of the photo, see-through so the build stays in view while they move.
 * Touches on the panel stay on it: the photo underneath doesn't slide the build.
 */
@Composable
internal fun OverlayPanel(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(8.dp)
            .background(Color.White.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
            .pointerInput(Unit) { } // takes the touch, so the photo below doesn't get it
            .padding(horizontal = 10.dp, vertical = 2.dp),
        content = content,
    )
}

@Composable
internal fun OverlaySlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit, onDone: () -> Unit = {},
) = Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(34.dp)) {
    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.width(104.dp))
    Slider(value = value, onValueChange = onChange, onValueChangeFinished = onDone, valueRange = range, modifier = Modifier.weight(1f))
}

private val AXIS_COLORS = listOf(Color(0xFFE5484D), Color(0xFF3E8ED0), Color(0xFF46A758))

/**
 * The three directions of the room as the photo shows them, in a corner of the photo: drag along
 * one to move the build that way (or, turning, sideways across one to turn about it). Each arrow
 * points where that direction goes in the photo, so the build follows the finger.
 */
@Composable
private fun AxisGizmo(
    axes: List<Pair<P2, Float>?>, turning: Boolean, modifier: Modifier,
    photoToScreen: () -> Float,
    onMove: (axis: Int, mm: Float) -> Unit, onRotate: (axis: Int, deg: Float) -> Unit, onDone: () -> Unit,
) {
    val current = rememberUpdatedState(axes)
    val turningNow = rememberUpdatedState(turning)
    Canvas(
        modifier.size(116.dp).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume() // the photo underneath doesn't move it too
                val c = Offset(size.width / 2f, size.height / 2f)
                val reach = 46.dp.toPx()
                // the arrow under the finger, or else the one the first movement runs along
                fun nearest(p: Offset): Int? = current.value.withIndex().mapNotNull { (i, ax) ->
                    ax ?: return@mapNotNull null
                    val dir = Offset(ax.first.x, ax.first.y)
                    val v = p - c
                    val t = (v.x * dir.x + v.y * dir.y).coerceIn(-reach, reach)
                    val off = (v - dir * t).getDistance()
                    if (off < 18.dp.toPx() && abs(t) > 8.dp.toPx()) i to off else null
                }.minByOrNull { it.second }?.first
                var axis = nearest(down.position)
                var acted = false
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    val d = ch.position - ch.previousPosition
                    ch.consume()
                    if (d == Offset.Zero) continue
                    if (axis == null && !turningNow.value) {
                        if ((ch.position - down.position).getDistance() < viewConfiguration.touchSlop) continue
                        val m = ch.position - down.position
                        axis = current.value.withIndex().filter { it.value != null }
                            .maxByOrNull { (_, ax) -> abs(m.x * ax!!.first.x + m.y * ax.first.y) }?.index
                    }
                    val i = axis ?: continue
                    val ax = current.value[i] ?: continue
                    if (turningNow.value) {
                        // sideways across the arrow turns about it
                        val across = ax.first.x * d.y - ax.first.y * d.x
                        onRotate(i, across / density * 0.6f)
                    } else {
                        val along = d.x * ax.first.x + d.y * ax.first.y
                        val pxPerMm = ax.second * photoToScreen()
                        if (pxPerMm > 0f) onMove(i, along / pxPerMm)
                    }
                    acted = true
                }
                if (acted) onDone()
            }
        }
    ) {
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(Color.White.copy(alpha = 0.82f), size.minDimension / 2, c)
        drawCircle(Color(0xFF2E4A3F).copy(alpha = 0.25f), size.minDimension / 2, c, style = Stroke(1.dp.toPx()))
        val long = 40.dp.toPx(); val short = 26.dp.toPx()
        // farther-back arrows first, so the one toward the viewer sits on top
        axes.withIndex().sortedBy { it.index == 2 }.forEach { (i, ax) ->
            ax ?: return@forEach
            val dir = Offset(ax.first.x, ax.first.y)
            val col = AXIS_COLORS[i]
            drawLine(col.copy(alpha = 0.45f), c, c - dir * short, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(col.copy(alpha = 0.45f), 5.dp.toPx(), c - dir * short)
            drawLine(col, c, c + dir * long, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            val tip = c + dir * long
            if (turning) {
                drawCircle(Color.White, 8.dp.toPx(), tip)
                drawCircle(col, 8.dp.toPx(), tip, style = Stroke(3.dp.toPx()))
            } else {
                drawCircle(col, 8.dp.toPx(), tip)
                drawCircle(Color.White, 3.dp.toPx(), tip)
            }
        }
        drawCircle(Color(0xFF2E4A3F), 5.dp.toPx(), c)
    }
}

/** Why the placement may be off, in words. */
private fun placementWarnings(sheet: PhotoSheet, quad: List<P2>, pose: CameraPose, refCentre: P2, toPlane: Homography): List<String> = buildList {
    fun d(a: P2, b: P2) = kotlin.math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble())
    val shortest = (0 until 4).minOf { d(quad[it], quad[(it + 1) % 4]) }
    if (shortest < 0.05 * minOf(sheet.w, sheet.h))
        add("The scale rectangle is small in this photo, so the placement can be off by a few centimetres. Something bigger (a door, a tile, a sheet of board) or a closer photo helps.")
    val (u, v) = toPlane.map(refCentre.x.toDouble(), refCentre.y.toDouble())
    if (pose.obliquityDeg(u, v) > 60)
        add("The scale rectangle is seen at a sharp angle; a photo taken more square-on places the build better.")
    if (!pose.lensKnown) add("This photo doesn't say which lens took it, so a typical phone lens is assumed.")
}

/**
 * With only a reference length there's no camera to work out: the build's front is drawn flat at
 * that length's scale.
 *
 * (Was: the build's front drawn onto the photo at true scale. With a rectangle reference it follows the
 * wall's perspective; with a line it's simply scaled. Drag to move it.)
 */
@Composable
private fun FlatInRoomView(plan: BuildPlan, sheet: PhotoSheet, bitmap: ImageBitmap, toolbar: @Composable RowScope.() -> Unit, onAnchor: (P2) -> Unit) {
    val ref = sheet.ref ?: return
    val toPlane = remember(ref) { PhotoMath.imageToPlane(ref) }
    val toImage = remember(toPlane) { toPlane?.inverse() }
    val mmPerPx = remember(ref) { PhotoMath.mmPerPx(ref) }
    val boxes = remember(plan) { plan.placed() }
    val b = remember(boxes) { boxes.bounds() }
    if (b == null) { Text("This plan has no part positions to draw."); return }

    val defaultAnchor = remember(ref) {
        if (ref.kind == RefKind.RECT) P2((ref.pts[2].x + ref.pts[3].x) / 2, (ref.pts[2].y + ref.pts[3].y) / 2)
        else P2(sheet.w / 2f, sheet.h * 0.9f)
    }
    var anchor by remember(sheet.id) { mutableStateOf(sheet.anchor ?: defaultAnchor) }
    var opacity by remember { mutableFloatStateOf(0.8f) }
    val aspect = sheet.w.toFloat() / sheet.h

    /** A point of the build's front (x right, y up, mm from its bottom-centre) → photo pixels. */
    fun project(x: Double, y: Double): P2? {
        val hm = toImage
        if (hm != null && toPlane != null) {
            val (au, av) = toPlane.map(anchor.x.toDouble(), anchor.y.toDouble())
            val (ix, iy) = hm.map(au + x, av - y)
            return if (ix.isFinite() && iy.isFinite()) P2(ix.toFloat(), iy.toFloat()) else null
        }
        val k = mmPerPx ?: return null
        return P2(anchor.x + (x / k).toFloat(), anchor.y - (y / k).toFloat())
    }

    var adjusting by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AdjustToggle(adjusting, { adjusting = it }, toolbar)
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Line)) {
          Box(Modifier.fillMaxWidth().aspectRatio(aspect).clipToBounds()) {
            var boxSize by remember { mutableStateOf(IntSize.Zero) }
            Box(
                Modifier.fillMaxSize()
                    .onSizeChanged { boxSize = it }
                    .pointerInput(sheet.id) {
                        detectDragGestures(onDragEnd = { onAnchor(anchor) }) { change, drag ->
                            change.consume()
                            val s = boxSize.width / sheet.w.toFloat()
                            anchor = P2(
                                (anchor.x + drag.x / s).coerceIn(0f, sheet.w.toFloat()),
                                (anchor.y + drag.y / s).coerceIn(0f, sheet.h.toFloat()),
                            )
                        }
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val s = size.width / sheet.w
                    drawImage(bitmap, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    fun scr(p: P2) = Offset(p.x * s, p.y * s)
                    val cx = (b.minX + b.maxX) / 2
                    boxes.sortedBy { it.box.hi()[2] }.forEach { pb ->
                        // the part's outline seen from the front: its corners' hull, so sloped parts show sloped
                        val outline = Blueprint.hull(pb.box.solid().points.map { (it[0] - cx).toFloat() to (it[1] - b.minY).toFloat() })
                        val corners = outline.map { (x, y) -> project(x.toDouble(), y.toDouble()) }
                        if (corners.size < 3 || corners.any { it == null }) return@forEach
                        val pts = corners.map { scr(it!!) }
                        val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                        drawPath(path, Color(partColor(plan.parts[pb.part])).copy(alpha = opacity))
                        drawPath(path, Color(0xFF50391F).copy(alpha = opacity), style = Stroke(1.2f * density))
                    }
                    val a = scr(anchor)
                    drawCircle(Color.White, 6f * density, a)
                    drawCircle(Color(0xFFE8A33D), 6f * density, a, style = Stroke(2f * density))
                }
            }
            if (adjusting) OverlayPanel(Modifier.align(Alignment.TopCenter)) {
                OverlaySlider("See-through", opacity, 0.25f..1f, onChange = { opacity = it })
            }
          }
        }
        Text(
            if (toImage != null) "Drawn to scale on the surface of your reference rectangle (\"${ref.name}\"). Drag to move it; the dot is its bottom-centre."
            else "Drawn at the scale of your reference line – only right at that distance from the camera. Drag to move it.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
