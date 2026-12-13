@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.roombuilder.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.roombuilder.app.ar.MEASURE_LABELS
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.export.Exporter
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Measurement
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.mm
import java.text.DateFormat
import java.util.Date

val Forest = Color(0xFF2E4A3F)
val Amber = Color(0xFFE8A33D)
val Paper = Color(0xFFF6F3EE)

@Composable
fun RoomBuilderTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Forest, onPrimary = Color.White,
            secondary = Amber, onSecondary = Color.Black,
            background = Paper, surface = Color.White,
            secondaryContainer = Color(0xFFF3E3C4), primaryContainer = Color(0xFFD5E3DB),
        ),
        content = content,
    )
}

// ============================ Home ============================

@Composable
fun HomeScreen(vm: AppViewModel) {
    var confirmDelete by remember { mutableStateOf<com.roombuilder.app.model.Project?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Room Builder") },
                actions = { IconButton(onClick = { vm.screen = Screen.Settings }) { Icon(Icons.Filled.Settings, "Settings") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White, actionIconContentColor = Color.White),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { vm.newProject() }, containerColor = Amber) { Text("New project") }
        },
        containerColor = Paper,
    ) { pad ->
        if (vm.projects.isEmpty()) {
            Column(Modifier.padding(pad).fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center) {
                Text("Measure a room, describe a build, get the cut list.", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                Text("1. Scan the space with AR (or type the sizes)\n2. Say what you want – \"bookcase for this alcove\", \"wardrobe with 2 doors\"\n3. Get parts, sheet cut layouts, hardware and steps")
            }
        } else {
            LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(vm.projects, key = { it.id }) { p ->
                    Card(Modifier.fillMaxWidth().clickable { vm.open(p) }) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${p.measurements.size} measurements · " +
                                        (p.plan?.let { "${it.parts.sumOf { pt -> pt.qty }} parts" } ?: "no plan yet") +
                                        " · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(p.updatedAt)),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            IconButton(onClick = { confirmDelete = p }) { Icon(Icons.Filled.Delete, "Delete") }
                        }
                    }
                }
            }
        }
    }
    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${p.name}\"?") },
            confirmButton = { TextButton(onClick = { vm.delete(p); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

// ============================ Editor ============================

@Composable
fun EditorScreen(vm: AppViewModel) {
    val p = vm.project
    val context = LocalContext.current
    var addMeasurement by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var tab by remember(p.id) { mutableIntStateOf(0) }

    BackHandler { if (vm.dirty) vm.save(); vm.screen = Screen.Home }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(p.name, Modifier.clickable { rename = true }, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = { if (vm.dirty) vm.save(); vm.screen = Screen.Home }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                actions = { TextButton(onClick = { vm.save() }, enabled = vm.dirty) { Text("Save", color = if (vm.dirty) Color.White else Color.White.copy(alpha = 0.5f)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White, navigationIconContentColor = Color.White),
            )
        },
        containerColor = Paper,
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---------- Room ----------
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("1 · The space", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        if (p.measurements.isEmpty()) Text("No measurements yet.", style = MaterialTheme.typography.bodySmall)
                        p.measurements.forEach { m ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(m.label + if (m.fromAr) "  (AR)" else "", Modifier.weight(1f))
                                Text("${m.mm.mm()} mm", fontWeight = FontWeight.SemiBold)
                                IconButton(onClick = { vm.update { it.copy(measurements = it.measurements - m) } }) {
                                    Icon(Icons.Filled.Delete, "Remove")
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.screen = Screen.Ar }) { Text("Scan with AR") }
                            OutlinedButton(onClick = { addMeasurement = true }) { Text("Type a size") }
                        }
                        Text(
                            "AR is accurate to about ±1–2 cm. Check critical sizes with a tape before cutting.",
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }

            // ---------- Idea ----------
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("2 · What do you want to build?", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = p.idea, onValueChange = { v -> vm.update { it.copy(idea = v) } },
                            placeholder = { Text("e.g. Floor-to-ceiling bookcase for the alcove with 6 shelves") },
                            modifier = Modifier.fillMaxWidth(), minLines = 2,
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Templates.all.forEach { t ->
                                SuggestionChip(onClick = { vm.update { it.copy(idea = t.displayName) } }, label = { Text(t.displayName) })
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Overall size (mm) – leave blank for defaults", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DimField("Width", p.buildWidthMm, p.measurements, vm.materials.fitClearanceMm, Modifier.weight(1f)) { v -> vm.update { it.copy(buildWidthMm = v) } }
                            DimField("Height", p.buildHeightMm, p.measurements, vm.materials.fitClearanceMm, Modifier.weight(1f)) { v -> vm.update { it.copy(buildHeightMm = v) } }
                            DimField("Depth", p.buildDepthMm, p.measurements, 0.0, Modifier.weight(1f)) { v -> vm.update { it.copy(buildDepthMm = v) } }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { vm.generate() }, enabled = !vm.busy) { Text(if (p.plan == null) "Make the plan" else "Remake plan") }
                            OutlinedButton(onClick = { vm.generate(forceClaude = true) }, enabled = !vm.busy) { Text("Ask Claude") }
                            if (vm.busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        }
                        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                    }
                }
            }

            // ---------- Results ----------
            val plan = p.plan
            if (plan != null) {
                item {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Column(Modifier.padding(16.dp)) {
                            Text(plan.title, style = MaterialTheme.typography.titleLarge)
                            Text(plan.summary)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${plan.widthMm.mm()} W × ${plan.heightMm.mm()} H × ${plan.depthMm.mm()} D mm · " +
                                    if (plan.source == "claude") "designed by Claude – double-check sizes" else "offline template",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            vm.cutPlan?.let { c ->
                                Spacer(Modifier.height(8.dp))
                                Text("Buy:", fontWeight = FontWeight.SemiBold)
                                c.sheetCounts.forEach { (k, n) -> Text("• $n sheet${if (n > 1) "s" else ""} $k (${vm.materials.sheetLengthMm.mm()}×${vm.materials.sheetWidthMm.mm()})") }
                                c.barCounts.forEach { (k, n) -> Text("• $n × ${vm.materials.timberStockLengthMm.mm()} mm $k") }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { vm.save(); Exporter.sharePdf(context, vm.project, vm.cutPlan) }) { Text("Share PDF") }
                                OutlinedButton(onClick = { Exporter.shareText(context, vm.project, vm.cutPlan) }) { Text("Share text") }
                            }
                        }
                    }
                }
                val problems = plan.warnings + (vm.cutPlan?.problems ?: emptyList())
                if (problems.isNotEmpty()) item {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF1D6))) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Check these", fontWeight = FontWeight.SemiBold)
                            problems.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
                item {
                    TabRow(selectedTabIndex = tab, containerColor = Paper) {
                        listOf("Parts", "Cuts", "Hardware", "Steps").forEachIndexed { i, t ->
                            Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                        }
                    }
                }
                when (tab) {
                    0 -> itemsIndexed(plan.parts) { i, pt ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Row {
                                    Text("P${i + 1}", fontWeight = FontWeight.Bold, color = Forest, modifier = Modifier.width(40.dp))
                                    Text("${pt.qty} × ${pt.name}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                }
                                Text(
                                    "${pt.lengthMm.mm()} × ${pt.widthMm.mm()} × ${pt.thicknessMm.mm()} mm · ${pt.material}" +
                                        (if (pt.stock == Stock.TIMBER) " (timber)" else "") + (if (pt.grainLocked) " · grain along length" else ""),
                                    modifier = Modifier.padding(start = 40.dp),
                                )
                                if (pt.notes.isNotBlank()) Text(pt.notes, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 40.dp))
                            }
                        }
                    }
                    1 -> {
                        val c = vm.cutPlan
                        if (c == null || (c.sheets.isEmpty() && c.bars.isEmpty())) item { Text("No cuts to lay out.") }
                        else {
                            item {
                                Text("Kerf ${vm.materials.kerfMm.mm()} mm and ${vm.materials.edgeTrimMm.mm()} mm edge trim allowed for. " +
                                    "Grey = offcut. Rip long cuts first.", style = MaterialTheme.typography.bodySmall)
                            }
                            itemsIndexed(c.sheets) { i, sh -> SheetDiagram(i + 1, sh) }
                            itemsIndexed(c.bars) { i, b -> TimberDiagram(i + 1, b) }
                        }
                    }
                    2 -> items(plan.hardware) { h ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text("${h.qty} ×", fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp))
                            Column {
                                Text(h.name)
                                if (h.spec.isNotBlank()) Text(h.spec, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    else -> itemsIndexed(plan.steps) { i, s ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text("${i + 1}.", fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp))
                            Text(s)
                        }
                    }
                }
                item { Spacer(Modifier.height(48.dp)) }
            }
        }
    }

    if (addMeasurement) ManualMeasurementDialog(
        onAdd = { vm.addMeasurements(listOf(it)); addMeasurement = false },
        onDismiss = { addMeasurement = false },
    )
    if (rename) {
        var name by remember { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text("Project name") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.update { it.copy(name = name.ifBlank { it.name }) }; rename = false }) { Text("OK") } },
        )
    }
    if (vm.needsTemplateChoice) {
        AlertDialog(
            onDismissRequest = { vm.needsTemplateChoice = false },
            title = { Text("Pick the closest build") },
            text = {
                Column {
                    Text("I couldn't match that idea to an offline template. Pick one below, or add an Anthropic API key in Settings so Claude can design anything.")
                    Spacer(Modifier.height(8.dp))
                    Templates.all.forEach { t ->
                        TextButton(onClick = { vm.generate(templateId = t.id) }) { Text(t.displayName) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.needsTemplateChoice = false }) { Text("Cancel") } },
        )
    }
}

/** A mm field with a menu to fill it from a room measurement. */
@Composable
private fun DimField(
    label: String, value: Double?, measurements: List<Measurement>, clearance: Double,
    modifier: Modifier, onChange: (Double?) -> Unit,
) {
    var text by remember { mutableStateOf(value?.mm() ?: "") }
    // follow outside changes (e.g. picked from a measurement) without fighting the user's typing
    LaunchedEffect(value) { if (text.toDoubleOrNull() != value) text = value?.mm() ?: "" }
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = text,
            onValueChange = { t ->
                val clean = t.filter { it.isDigit() || it == '.' }
                text = clean
                onChange(clean.toDoubleOrNull())
            },
            label = { Text(label) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            trailingIcon = {
                if (measurements.isNotEmpty()) Text("▾", Modifier.clickable { menu = true }.padding(8.dp))
            },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            measurements.forEach { m ->
                DropdownMenuItem(
                    text = { Text("${m.label}: ${m.mm.mm()}" + if (clearance > 0) " − ${clearance.mm()} fit gap" else "") },
                    onClick = { onChange(m.mm - clearance); menu = false },
                )
            }
        }
    }
}

@Composable
private fun ManualMeasurementDialog(onAdd: (Measurement) -> Unit, onDismiss: () -> Unit) {
    var label by remember { mutableStateOf(MEASURE_LABELS.first()) }
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a measurement") },
        text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MEASURE_LABELS.forEach { l -> FilterChip(selected = label == l, onClick = { label = l }, label = { Text(l) }) }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = value, onValueChange = { t -> value = t.filter { it.isDigit() || it == '.' } },
                    label = { Text("Size in mm") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { value.toDoubleOrNull()?.let { onAdd(Measurement(label = label, mm = it)) } },
                enabled = value.toDoubleOrNull() != null) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ============================ Settings ============================

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val m0 = vm.materials
    var key by remember { mutableStateOf(vm.settings.apiKey) }
    var model by remember { mutableStateOf(vm.settings.model) }
    val fields = remember {
        mutableStateMapOf(
            "Sheet length" to m0.sheetLengthMm.mm(), "Sheet width" to m0.sheetWidthMm.mm(),
            "Board thickness" to m0.carcassThicknessMm.mm(), "Back thickness" to m0.backThicknessMm.mm(),
            "Saw kerf" to m0.kerfMm.mm(), "Sheet edge trim" to m0.edgeTrimMm.mm(),
            "Timber stock length" to m0.timberStockLengthMm.mm(), "Fit clearance" to m0.fitClearanceMm.mm(),
        )
    }
    var board by remember { mutableStateOf(m0.carcassMaterial) }
    var back by remember { mutableStateOf(m0.backMaterial) }
    var section by remember { mutableStateOf(m0.timberSection) }

    fun save() {
        fun d(k: String, def: Double) = fields[k]?.toDoubleOrNull()?.takeIf { it >= 0 } ?: def
        vm.saveSettings(
            key, model,
            MaterialSettings(
                sheetLengthMm = d("Sheet length", m0.sheetLengthMm), sheetWidthMm = d("Sheet width", m0.sheetWidthMm),
                carcassThicknessMm = d("Board thickness", m0.carcassThicknessMm), carcassMaterial = board.ifBlank { m0.carcassMaterial },
                backThicknessMm = d("Back thickness", m0.backThicknessMm), backMaterial = back.ifBlank { m0.backMaterial },
                kerfMm = d("Saw kerf", m0.kerfMm), edgeTrimMm = d("Sheet edge trim", m0.edgeTrimMm),
                timberStockLengthMm = d("Timber stock length", m0.timberStockLengthMm), timberSection = section.ifBlank { m0.timberSection },
                fitClearanceMm = d("Fit clearance", m0.fitClearanceMm),
            ),
        )
    }
    BackHandler { save(); vm.screen = Screen.Home }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = { save(); vm.screen = Screen.Home }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White, navigationIconContentColor = Color.White),
            )
        },
        containerColor = Paper,
    ) { pad ->
        LazyColumn(Modifier.padding(pad).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("Claude (for ideas the templates don't cover)", style = MaterialTheme.typography.titleMedium) }
            item {
                OutlinedTextField(key, { key = it }, label = { Text("Anthropic API key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            }
            item { OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item { Text("Get a key at console.anthropic.com. It's stored only on this phone. API use is billed to your Anthropic account.", style = MaterialTheme.typography.bodySmall) }
            item { HorizontalDivider() }
            item { Text("Materials (mm)", style = MaterialTheme.typography.titleMedium) }
            item { OutlinedTextField(board, { board = it }, label = { Text("Board material") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(back, { back = it }, label = { Text("Back panel material") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(section, { section = it }, label = { Text("Timber section, e.g. 45x70") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            items(fields.keys.sorted()) { k ->
                OutlinedTextField(
                    value = fields[k] ?: "", onValueChange = { t -> fields[k] = t.filter { it.isDigit() || it == '.' } },
                    label = { Text(k) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            item { Text("Fit clearance is taken off measured widths/heights so the build slides into the space.", style = MaterialTheme.typography.bodySmall) }
        }
    }
}
