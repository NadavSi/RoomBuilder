@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.roombuilder.app.photo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.roombuilder.app.ar.MEASURE_LABELS
import com.roombuilder.app.engine.MeasureHow
import com.roombuilder.app.engine.PhotoMath
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoLine
import com.roombuilder.app.model.PhotoRef
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.Surface
import com.roombuilder.app.model.Units
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val Amber = Color(0xFFE8A33D)
private val Cyan = Color(0xFF00C8E6)
val SketchRed = Color(0xFFE5484D)
private const val REF = "ref"
/** Why a length can be far off: the scale only holds on the surface it was set on. */
private const val SAME_SURFACE = "Lengths are right only on the surface the scale is on; for anything sticking out " +
    "(a bed, a wardrobe's edge, the floor in front) type the tape measure value in the line."

/** Which point is being dragged: a line end (0/1) or a reference corner (0..3). */
private data class Handle(val owner: String, val index: Int)

@Composable
fun PhotoMeasureScreen(
    initial: PhotoSheet,
    bitmap: ImageBitmap,
    onDone: (PhotoSheet) -> Unit,
    onDelete: () -> Unit,
) {
    var sheet by remember { mutableStateOf(initial) }
    // measuring lines, or sketching the build freehand
    var sketching by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var canvas by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(0f) }        // screen px per photo px
    var origin by remember { mutableStateOf(Offset.Zero) }   // screen position of photo (0,0)
    var loupe by remember { mutableStateOf<Offset?>(null) }
    var refDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val handleR = with(density) { 26.dp.toPx() }
    val lineHit = with(density) { 18.dp.toPx() }
    val measurer = rememberTextMeasurer()
    val iw = sheet.w.toFloat(); val ih = sheet.h.toFloat()

    fun fitScale() = if (canvas.width == 0) 1f else min(canvas.width / iw, canvas.height / ih)
    LaunchedEffect(canvas) {
        if (canvas.width > 0 && scale == 0f) {
            scale = fitScale()
            origin = Offset((canvas.width - iw * scale) / 2, (canvas.height - ih * scale) / 2)
        }
    }
    fun toImg(o: Offset) = P2(((o.x - origin.x) / scale).coerceIn(0f, iw), ((o.y - origin.y) / scale).coerceIn(0f, ih))
    fun toScr(p: P2) = Offset(origin.x + p.x * scale, origin.y + p.y * scale)

    fun handles(): List<Pair<Handle, P2>> = buildList {
        sheet.ref?.pts?.forEachIndexed { i, p -> add(Handle(REF, i) to p) }
        sheet.lines.forEach { l -> add(Handle(l.id, 0) to l.a); add(Handle(l.id, 1) to l.b) }
    }
    fun hitHandle(o: Offset): Handle? = handles()
        .map { (h, p) -> h to (toScr(p) - o).getDistance() }
        .filter { it.second < handleR }.minByOrNull { it.second }?.first
    fun segDist(o: Offset, a: Offset, b: Offset): Float {
        val ab = b - a; val len2 = ab.x * ab.x + ab.y * ab.y
        if (len2 < 1f) return (o - a).getDistance()
        val t = (((o - a).x * ab.x + (o - a).y * ab.y) / len2).coerceIn(0f, 1f)
        return (o - (a + ab * t)).getDistance()
    }
    fun hitLine(o: Offset): String? {
        sheet.lines.map { it.id to segDist(o, toScr(it.a), toScr(it.b)) }
            .filter { it.second < lineHit }.minByOrNull { it.second }?.let { return it.first }
        val r = sheet.ref ?: return null
        val pts = r.pts.map { toScr(it) }
        val segs = if (r.kind == RefKind.RECT) pts.indices.map { pts[it] to pts[(it + 1) % 4] } else listOf(pts[0] to pts[1])
        return if (segs.any { (a, b) -> segDist(o, a, b) < lineHit }) REF else null
    }
    fun moveHandle(h: Handle, p: P2) {
        sheet = if (h.owner == REF) {
            val r = sheet.ref ?: return
            sheet.copy(ref = r.copy(pts = r.pts.toMutableList().also { it[h.index] = p }), refFound = false)
        } else sheet.copy(lines = sheet.lines.map { l ->
            if (l.id != h.owner) l else if (h.index == 0) l.copy(a = p) else l.copy(b = p)
        })
    }

    // leaving the screen counts as having seen a found sheet
    BackHandler { onDone(sheet.copy(refFound = false)) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Measure on photo") },
                navigationIcon = { IconButton(onClick = { onDone(sheet.copy(refFound = false)) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Done") } },
                actions = {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete photo", tint = Color.White) }
                    TextButton(onClick = { onDone(sheet.copy(refFound = false)) }) { Text("Done", color = Color.White, fontWeight = FontWeight.Bold) }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF2E4A3F), titleContentColor = Color.White, navigationIconContentColor = Color.White,
                ),
            )
        },
        containerColor = Color.Black,
    ) { pad ->
        val hint = when {
            sketching -> "Draw the rough shape of what you want, where it should go: outline, shelves, doors. " +
                "Pinch to zoom, two fingers to move. Claude follows the shape; sizes come from your measurements."
            sheet.refFound && sheet.ref != null ->
                "I found what looks like an A4 sheet (blue)" + (if (sheet.ref!!.surface == Surface.FLOOR) ", lying on the floor" else ", on a wall") +
                    ". If its corners aren't exactly on the sheet's corners, drag them there; zoom in with two fingers to be precise. " +
                    "Not right? Tap Change scale."
            sheet.ref == null -> "First mark something of known size: tap Set scale."
            selected == REF -> "Drag the blue corners exactly onto the object. Pinch to zoom, two fingers to move."
            sheet.lines.isEmpty() -> "Drag a finger across the photo to draw a measurement line. " + SAME_SURFACE
            else -> "Tap a line to name it (Claude reads the names), drag its ends to adjust. " + SAME_SURFACE
        }
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
          // a landscape photo on a portrait phone takes only the height it needs; the panel gets the rest
          val photoH = minOf(maxHeight - 220.dp, maxWidth * (ih / iw)).coerceAtLeast(maxHeight * 0.4f)
          Column(Modifier.fillMaxSize()) {
            Box(Modifier.height(photoH).fillMaxWidth().background(Color(0xFF111111))) {
                Canvas(
                    Modifier.fillMaxSize()
                        .onSizeChanged { canvas = it }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var handle = if (sketching) null else hitHandle(down.position)
                                var drawing: String? = null
                                var stroke = false
                                var last = down.position
                                var multi = false
                                var moved = false
                                val slop = viewConfiguration.touchSlop
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val pressed = ev.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    if (pressed.size >= 2) {
                                        if (!multi) {
                                            multi = true
                                            // a second finger means zoom, not a stroke
                                            if (stroke) { sheet = sheet.copy(sketch = sheet.sketch.dropLast(1)); stroke = false }
                                            drawing?.let { id -> sheet = sheet.copy(lines = sheet.lines.filterNot { it.id == id }) }
                                            drawing = null; handle = null; loupe = null
                                        }
                                        val fit = fitScale()
                                        val c = ev.calculateCentroid()
                                        val newScale = (scale * ev.calculateZoom()).coerceIn(fit, fit * 14f)
                                        val k = newScale / scale
                                        origin = c - (c - origin) * k + ev.calculatePan()
                                        scale = newScale
                                    } else if (!multi) {
                                        val p = pressed[0].position
                                        if (!moved && (p - down.position).getDistance() > slop) moved = true
                                        if (moved && sketching) {
                                            if (!stroke) {
                                                sheet = sheet.copy(sketch = sheet.sketch + listOf(listOf(toImg(down.position), toImg(p))))
                                                stroke = true; last = p
                                            } else if ((p - last).getDistance() > 2.5.dp.toPx()) {
                                                val cur = sheet.sketch.last()
                                                sheet = sheet.copy(sketch = sheet.sketch.dropLast(1) + listOf(cur + toImg(p)))
                                                last = p
                                            }
                                        } else if (moved) {
                                            val h = handle
                                            if (h != null) {
                                                moveHandle(h, toImg(p))
                                            } else if (drawing == null) {
                                                val l = PhotoLine(a = toImg(down.position), b = toImg(p))
                                                sheet = sheet.copy(lines = sheet.lines + l)
                                                drawing = l.id
                                                selected = l.id
                                            } else {
                                                moveHandle(Handle(drawing!!, 1), toImg(p))
                                            }
                                            loupe = p
                                        }
                                    }
                                    ev.changes.forEach { it.consume() }
                                }
                                loupe = null
                                if (!multi && !moved && !sketching) {
                                    selected = handle?.owner ?: hitLine(down.position)
                                }
                                drawing?.let { id ->
                                    val l = sheet.lines.firstOrNull { it.id == id }
                                    if (l != null && (toScr(l.a) - toScr(l.b)).getDistance() < handleR) {
                                        sheet = sheet.copy(lines = sheet.lines.filterNot { it.id == id })
                                        selected = null
                                    }
                                }
                                handle?.let { if (moved) selected = it.owner }
                            }
                        }
                ) {
                    if (scale == 0f) return@Canvas
                    drawImage(
                        bitmap,
                        dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                        dstSize = IntSize((iw * scale).roundToInt(), (ih * scale).roundToInt()),
                    )
                    drawSketch(sheet.sketch, ::toScr, alpha = 1f)
                    if (!sketching) {
                        drawMarks(sheet, selected, ::toScr, 1f, measurer, showLabels = true)
                        drawLabels(sheet, ::toScr, measurer)
                    }
                    loupe?.let { f -> drawLoupe(f, bitmap, sheet, selected, origin, scale, measurer) }
                }

            }

            // ---------- bottom panel ----------
            Surface(color = Color.White, modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("Measure", "Sketch").forEachIndexed { i, l ->
                            SegmentedButton(selected = sketching == (i == 1), onClick = { sketching = i == 1; selected = null },
                                shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(hint, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF6B756F))
                    Spacer(Modifier.height(12.dp))
                    if (sketching) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            OutlinedButton(onClick = { sheet = sheet.copy(sketch = sheet.sketch.dropLast(1)) }, enabled = sheet.sketch.isNotEmpty()) { Text("Undo") }
                            OutlinedButton(onClick = { sheet = sheet.copy(sketch = emptyList()) }, enabled = sheet.sketch.isNotEmpty()) { Text("Clear") }
                            Spacer(Modifier.weight(1f))
                            Text("${sheet.sketch.size} stroke${if (sheet.sketch.size == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF6B756F))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("The offline templates can't read a sketch, so a photo with one is planned by Claude.",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF6B756F))
                    } else {
                    val sel = selected
                    val line = sheet.lines.firstOrNull { it.id == sel }
                    when {
                        sel == REF && sheet.ref != null -> RefPanel(
                            ref = sheet.ref!!,
                            onChange = { sheet = sheet.copy(ref = it) },
                            onRemove = { sheet = sheet.copy(ref = null); selected = null },
                            onClose = { selected = null },
                        )
                        line != null -> key(line.id) {
                            LinePanel(
                                number = sheet.lines.indexOf(line) + 1,
                                line = line,
                                measured = PhotoMath.measure(sheet, line.copy(typedMm = null)),
                                onChange = { nl -> sheet = sheet.copy(lines = sheet.lines.map { if (it.id == nl.id) nl else it }) },
                                onRemove = { sheet = sheet.copy(lines = sheet.lines.filterNot { it.id == line.id }); selected = null },
                                onClose = { selected = null },
                            )
                        }
                        else -> Column {
                            if (sheet.lines.isNotEmpty()) {
                                Text("Lines", style = MaterialTheme.typography.titleSmall)
                                Spacer(Modifier.height(4.dp))
                                sheet.lines.forEachIndexed { n, l ->
                                    val m = PhotoMath.measure(sheet, l)
                                    Row(
                                        Modifier.fillMaxWidth().clickable { selected = l.id }.padding(vertical = 10.dp),
                                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    ) {
                                        Text("L${n + 1}", color = Color(0xFFB7791F), fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp))
                                        Text(l.label.ifBlank { "No label – tap to name it" }, modifier = Modifier.weight(1f),
                                            color = if (l.label.isBlank()) Color(0xFF6B756F) else Color.Unspecified)
                                        Text(m.mm?.let { Units.fmt(it) } ?: "?", fontWeight = FontWeight.SemiBold)
                                    }
                                    HorizontalDivider(color = Color(0xFFE4DED4))
                                }
                                Spacer(Modifier.height(14.dp))
                            }
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Button(onClick = { refDialog = true }) { Text(if (sheet.ref == null) "Set scale" else "Change scale") }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    sheet.ref?.let { r ->
                                        "Scale: ${r.name} " + if (r.kind == RefKind.RECT) Units.dims(r.widthMm, r.heightMm) else Units.fmt(r.widthMm)
                                    } ?: "No scale yet – lines can't be measured.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    }
                }
            }
          }
        }
    }

    if (refDialog) RefDialog(
        current = sheet.ref,
        onPick = { kind, name, w, h, surface ->
            val keep = sheet.ref?.takeIf { it.kind == kind }?.pts
            val pts = keep ?: if (kind == RefKind.RECT) {
                // start as a rectangle of the right shape in the middle of the photo
                val aspect = (w / h).toFloat()
                val bw = min(iw * 0.4f, ih * 0.4f * aspect); val bh = bw / aspect
                val x0 = (iw - bw) / 2; val y0 = (ih - bh) / 2
                listOf(P2(x0, y0), P2(x0 + bw, y0), P2(x0 + bw, y0 + bh), P2(x0, y0 + bh))
            } else listOf(P2(iw * 0.3f, ih * 0.5f), P2(iw * 0.7f, ih * 0.5f))
            sheet = sheet.copy(ref = PhotoRef(kind, pts, w, h, name, surface), anchor = null, refFound = false)
            selected = REF
            refDialog = false
        },
        onDismiss = { refDialog = false },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this photo?") },
        text = { Text("Its lines and the measurements taken from it are removed too.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

/** The user's freehand strokes: red with a dark edge so they show on any photo. */
fun DrawScope.drawSketch(strokes: List<List<P2>>, toScr: (P2) -> Offset, alpha: Float, width: Float = 3.5f) {
    strokes.forEach { st ->
        if (st.size < 2) return@forEach
        val path = Path().apply { val a = toScr(st[0]); moveTo(a.x, a.y); st.drop(1).forEach { val q = toScr(it); lineTo(q.x, q.y) } }
        drawPath(path, Color.Black.copy(alpha = 0.45f * alpha), style = Stroke((width + 2.5f) * density, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        drawPath(path, SketchRed.copy(alpha = alpha), style = Stroke(width * density, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

private fun DrawScope.drawMarks(
    sheet: PhotoSheet, selected: String?, toScr: (P2) -> Offset, k: Float,
    measurer: androidx.compose.ui.text.TextMeasurer, showLabels: Boolean,
) {
    val dp = density
    sheet.ref?.let { r ->
        val pts = r.pts.map(toScr)
        val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; if (r.kind == RefKind.RECT) close() }
        if (r.kind == RefKind.RECT) drawPath(path, Cyan.copy(alpha = 0.14f))
        drawPath(path, Color.Black.copy(alpha = 0.5f), style = Stroke(4.5f * dp * k))
        drawPath(path, Cyan, style = Stroke(2.5f * dp * k))
        pts.forEach { p ->
            drawCircle(Color.White, (if (selected == REF) 9f else 6f) * dp * k, p)
            drawCircle(Cyan, (if (selected == REF) 9f else 6f) * dp * k, p, style = Stroke(2.5f * dp * k))
        }
    }
    sheet.lines.forEachIndexed { i, l ->
        val a = toScr(l.a); val b = toScr(l.b)
        val sel = l.id == selected
        drawLine(Color.Black.copy(alpha = 0.55f), a, b, 6f * dp * k, StrokeCap.Round)
        drawLine(if (sel) Color.White else Amber, a, b, 3f * dp * k, StrokeCap.Round)
        listOf(a, b).forEach { p ->
            drawCircle(Color.White, (if (sel) 9f else 6f) * dp * k, p)
            drawCircle(Amber, (if (sel) 9f else 6f) * dp * k, p, style = Stroke(2.5f * dp * k))
        }
    }
}

/**
 * Line labels, each put where it covers no other label, line or handle: beside the middle of its line
 * if that's clear, else further along it, else on the other side.
 */
private fun DrawScope.drawLabels(
    sheet: PhotoSheet, toScr: (P2) -> Offset, measurer: androidx.compose.ui.text.TextMeasurer,
) {
    val dp = density
    val pad = 5f * dp
    val gap = 9f * dp
    val area = Rect(Offset.Zero, size)
    val style = TextStyle(fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
    val segs = sheet.lines.map { toScr(it.a) to toScr(it.b) } +
        (sheet.ref?.pts?.map(toScr)?.let { pts -> pts.indices.map { pts[it] to pts[(it + 1) % pts.size] } } ?: emptyList())
    val samples = segs.flatMap { (a, b) -> (0..32).map { a + (b - a) * (it / 32f) } }
    val placed = mutableListOf<Rect>()
    sheet.lines.forEachIndexed { i, l ->
        val a = toScr(l.a); val b = toScr(l.b)
        val m = PhotoMath.measure(sheet, l)
        val txt = "L${i + 1}" + (l.label.takeIf { it.isNotBlank() }?.let { " $it" } ?: "") + " · " + (m.mm?.let { Units.fmt(it) } ?: "?")
        val tl = measurer.measure(txt, style)
        val box = Size(tl.size.width + 2 * pad, tl.size.height + pad)
        val flat = kotlin.math.abs(b.x - a.x) >= kotlin.math.abs(b.y - a.y)
        fun inside(r: Rect) = r.left >= area.left && r.top >= area.top && r.right <= area.right && r.bottom <= area.bottom
        fun clamp(r: Rect): Rect {
            val dx = (area.left - r.left).coerceAtLeast(0f) - (r.right - area.right).coerceAtLeast(0f)
            val dy = (area.top - r.top).coerceAtLeast(0f) - (r.bottom - area.bottom).coerceAtLeast(0f)
            return r.translate(dx, dy)
        }
        // beside the line first, then further out; across a flat line before along it, beside a steep one before above it
        val step = box.height + 4f * dp
        val spots = (0..4).flatMap { k ->
            val d = gap + k * step
            listOf(0.5f, 0.32f, 0.68f, 0.15f, 0.85f).flatMap { t ->
                val p = a + (b - a) * t
                val up = Offset(p.x - box.width / 2, p.y - d - box.height)
                val down = Offset(p.x - box.width / 2, p.y + d)
                val right = Offset(p.x + d, p.y - box.height / 2)
                val left = Offset(p.x - d - box.width, p.y - box.height / 2)
                (if (flat) listOf(up, down, right, left) else listOf(right, left, up, down)).map { k to clamp(Rect(it, box)) }
            }
        }
        fun clearOfLabels(r: Rect) = placed.none { it.overlaps(r.inflate(2f * dp)) }
        fun clearOfLines(r: Rect) = samples.none { r.inflate(3f * dp).contains(it) }
        val (far, r) = spots.firstOrNull { (_, r) -> inside(r) && clearOfLabels(r) && clearOfLines(r) }
            ?: spots.firstOrNull { (_, r) -> clearOfLabels(r) }
            ?: spots.first()
        placed += r
        if (far > 0) {
            // a label pushed away from its line gets a leader back to the line's middle
            val mid = (a + b) / 2f
            val edge = Offset(mid.x.coerceIn(r.left, r.right), mid.y.coerceIn(r.top, r.bottom))
            drawLine(Color.Black.copy(alpha = 0.5f), edge, mid, 3f * dp, StrokeCap.Round)
            drawLine(Color.White, edge, mid, 1.4f * dp, StrokeCap.Round)
        }
        drawRoundRect(Color.Black.copy(alpha = 0.7f), r.topLeft, r.size, CornerRadius(8f * dp))
        drawText(tl, topLeft = r.topLeft + Offset(pad, pad / 2))
    }
}

/** A magnifier in the corner away from the finger, so a point can be placed on the exact pixel. */
private fun DrawScope.drawLoupe(
    finger: Offset, bitmap: ImageBitmap, sheet: PhotoSheet, selected: String?,
    origin: Offset, scale: Float, measurer: androidx.compose.ui.text.TextMeasurer,
) {
    val r = 64f * density
    val margin = 12f * density
    val left = finger.x > size.width / 2 || finger.y > r * 2 + margin * 2
    val c = Offset(if (left) margin + r else size.width - margin - r, margin + r + 30f * density)
    val k = scale * 3f
    val ip = Offset((finger.x - origin.x) / scale, (finger.y - origin.y) / scale)
    val toLoupe: (P2) -> Offset = { p -> c + (Offset(p.x, p.y) - ip) * k }
    val circle = Path().apply { addOval(Rect(c, r)) }
    clipPath(circle) {
        drawRect(Color.Black, c - Offset(r, r), Size(2 * r, 2 * r))
        val o = c - ip * k
        drawImage(bitmap, dstOffset = IntOffset(o.x.roundToInt(), o.y.roundToInt()),
            dstSize = IntSize((bitmap.width * k).roundToInt(), (bitmap.height * k).roundToInt()))
        drawMarks(sheet, selected, toLoupe, 0.6f, measurer, showLabels = false)
        drawLine(Color.White, c - Offset(r, 0f), c + Offset(r, 0f), 1f * density)
        drawLine(Color.White, c - Offset(0f, r), c + Offset(0f, r), 1f * density)
    }
    drawCircle(Color.White, r, c, style = Stroke(3f * density))
}

@Composable
private fun LengthField(label: String, mm: Double?, modifier: Modifier = Modifier, onChange: (Double?) -> Unit) {
    var text by remember { mutableStateOf(mm?.let { Units.num(it) } ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t; onChange(if (t.isBlank()) null else Units.parse(t)) },
        label = { Text("$label (${Units.unit.label})") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = text.isNotBlank() && Units.parse(text) == null,
        modifier = modifier,
    )
}

@Composable
private fun LinePanel(
    number: Int, line: PhotoLine, measured: com.roombuilder.app.engine.Measured,
    onChange: (PhotoLine) -> Unit, onRemove: () -> Unit, onClose: () -> Unit,
) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Line L$number", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        TextButton(onClick = onRemove) { Text("Delete") }
        TextButton(onClick = onClose) { Text("OK") }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MEASURE_LABELS.filter { it != "Other" }.forEach { l ->
            FilterChip(selected = line.label == l, onClick = { onChange(line.copy(label = l)) }, label = { Text(l) })
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = line.label, onValueChange = { onChange(line.copy(label = it)) },
            label = { Text("Label") }, singleLine = true, modifier = Modifier.weight(1f),
        )
        LengthField("Tape says", line.typedMm, Modifier.weight(1f)) { onChange(line.copy(typedMm = it)) }
    }
    Text(
        when (measured.how) {
            MeasureHow.PLANE -> "From the photo: ${Units.fmt(measured.mm!!)} – corrected for perspective; right only if this line is on the same flat surface as the reference."
            MeasureHow.SCALE -> "From the photo: ${Units.fmt(measured.mm!!)} – scaled from the reference line; rough unless it's at the same distance."
            else -> "No scale yet. Set a scale, or type what the tape says."
        } + if (line.typedMm != null) " Using your tape value." else "",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun RefPanel(ref: PhotoRef, onChange: (PhotoRef) -> Unit, onRemove: () -> Unit, onClose: () -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Scale: ${ref.name}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        TextButton(onClick = onRemove) { Text("Remove") }
        TextButton(onClick = onClose) { Text("OK") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LengthField(if (ref.kind == RefKind.RECT) "Width" else "Length", ref.widthMm, Modifier.weight(1f)) { v ->
            v?.takeIf { it > 0 }?.let { onChange(ref.copy(widthMm = it)) }
        }
        if (ref.kind == RefKind.RECT) LengthField("Height", ref.heightMm, Modifier.weight(1f)) { v ->
            v?.takeIf { it > 0 }?.let { onChange(ref.copy(heightMm = it)) }
        }
    }
    Text(
        if (ref.kind == RefKind.RECT) "Put the corners on the object's corners: top-left, top-right, bottom-right, bottom-left. " +
            "Anything else on that same flat surface then measures correctly, even from an angle."
        else "Put the two ends on the ends of the length you know.",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun RefDialog(current: PhotoRef?, onPick: (RefKind, String, Double, Double, Surface) -> Unit, onDismiss: () -> Unit) {
    var choice by remember { mutableIntStateOf(0) }
    var surface by remember { mutableStateOf(current?.surface ?: Surface.WALL) }
    var w by remember { mutableStateOf<Double?>(null) }
    var h by remember { mutableStateOf<Double?>(null) }
    var name by remember { mutableStateOf("Door") }
    val options = listOf(
        "A4 sheet, upright (21 × 29.7 cm)",
        "A4 sheet, sideways (29.7 × 21 cm)",
        "A rectangle I measured (door, window, wall…)",
        "A length I measured",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("What size do you know?") },
        text = {
            Column {
                Text("Tape an A4 sheet flat to the wall where the build will go, then take the photo. A bigger rectangle you've measured (a door, a tile) is even more accurate.",
                    style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                options.forEachIndexed { i, o ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(selected = choice == i, onClick = { choice = i })
                        Text(o, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (choice <= 2) {
                    Spacer(Modifier.height(10.dp))
                    Text("Where is it?", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(Surface.WALL to "On a wall", Surface.FLOOR to "Floor or table").forEachIndexed { i, (sf, l) ->
                            SegmentedButton(selected = surface == sf, onClick = { surface = sf }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
                        }
                    }
                    Text(
                        if (surface == Surface.WALL) "The build is shown standing against this wall."
                        else "The build is shown standing on this surface.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (choice >= 2) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(name, { name = it }, label = { Text("What is it?") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LengthField(if (choice == 2) "Width" else "Length", w, Modifier.weight(1f)) { w = it }
                        if (choice == 2) LengthField("Height", h, Modifier.weight(1f)) { h = it }
                    }
                }
            }
        },
        confirmButton = {
            val ok = when (choice) { 2 -> (w ?: 0.0) > 0 && (h ?: 0.0) > 0; 3 -> (w ?: 0.0) > 0; else -> true }
            TextButton(enabled = ok, onClick = {
                when (choice) {
                    0 -> onPick(RefKind.RECT, "A4 sheet", 210.0, 297.0, surface)
                    1 -> onPick(RefKind.RECT, "A4 sheet", 297.0, 210.0, surface)
                    2 -> onPick(RefKind.RECT, name.ifBlank { "Rectangle" }, w!!, h!!, surface)
                    else -> onPick(RefKind.LINE, name.ifBlank { "Known length" }, w!!, 0.0, surface)
                }
            }) { Text("Place it") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    LaunchedEffect(current) { if (current != null) name = current.name }
}
