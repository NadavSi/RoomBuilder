@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.roombuilder.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.ar.core.ArCoreApk
import com.roombuilder.app.ar.ArMeasureScreen
import com.roombuilder.app.ar.MEASURE_LABELS
import com.roombuilder.app.engine.Templates
import com.roombuilder.app.export.Exporter
import com.roombuilder.app.export.PrintLang
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.LengthUnit
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.WoodUse
import com.roombuilder.app.model.Wood
import com.roombuilder.app.model.Measurement
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.Part
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.Units
import com.roombuilder.app.model.len
import com.roombuilder.app.model.mm
import com.roombuilder.app.photo.PhotoMeasureScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

val Forest = Color(0xFF2E4A3F)
val Amber = Color(0xFFE8A33D)
val Paper = Color(0xFFF6F3EE)
val Line = Color(0xFFE4DED4)
val Muted = Color(0xFF6B756F)

/** Asks ARCore whether this phone can do AR; the screenshot test swaps it out, since there is no ARCore there. */
object ArCheck {
    var availability: (android.content.Context) -> ArCoreApk.Availability? =
        { runCatching { ArCoreApk.getInstance().checkAvailability(it) }.getOrNull() }
}

@Composable
fun RoomBuilderTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Forest, onPrimary = Color.White,
            secondary = Amber, onSecondary = Color.Black,
            background = Paper, surface = Paper,
            primaryContainer = Color(0xFFD5E3DB), onPrimaryContainer = Color(0xFF15251E),
            secondaryContainer = Color(0xFFF6E3C0), onSecondaryContainer = Color(0xFF3A2A0C),
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFBF9F6),
            surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFEFEBE4),
            surfaceVariant = Color(0xFFEFEBE4), outlineVariant = Line, outline = Color(0xFFB9B2A6),
        ),
        content = content,
    )
}

// ============================ Shell: side menu + routing ============================

/** The whole app: a side menu (projects, ideas, settings) around whichever screen is showing. */
@Composable
fun RoomBuilderApp(vm: AppViewModel, drawerOpen: Boolean = false) {
    val drawer = rememberDrawerState(if (drawerOpen) DrawerValue.Open else DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val screen = vm.screen
    val topLevel = screen == Screen.Home || screen == Screen.Ideas || screen == Screen.Settings || screen == Screen.Woods
    fun go(s: Screen) { vm.saveIfDirty(); vm.screen = s; scope.launch { drawer.close() } }
    val openMenu: () -> Unit = { scope.launch { drawer.open() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        // the 3D view and the photo use drags of their own
        gesturesEnabled = topLevel || drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Paper, modifier = Modifier.width(300.dp)) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    Text("Room Builder", style = MaterialTheme.typography.headlineSmall, color = Forest,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 28.dp))
                    Text("Measure the space, plan the build", style = MaterialTheme.typography.bodySmall, color = Muted,
                        modifier = Modifier.padding(start = 16.dp, top = 2.dp))
                    // an alpha until it's stable: say so
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() }
                    Text("Version ${version ?: "alpha"}", style = MaterialTheme.typography.labelSmall, color = Muted,
                        modifier = Modifier.padding(start = 16.dp, top = 2.dp, bottom = 20.dp))
                    NavigationDrawerItem(
                        label = { Text("All projects") }, icon = { Icon(Icons.Filled.Home, null) },
                        badge = { Text("${vm.projects.size}") },
                        selected = screen == Screen.Home, onClick = { go(Screen.Home) },
                    )
                    NavigationDrawerItem(
                        label = { Text("Ideas") }, icon = { Icon(Icons.Filled.Star, null) },
                        badge = { Text("${vm.ideas.size}") },
                        selected = screen == Screen.Ideas, onClick = { go(Screen.Ideas) },
                    )
                    NavigationDrawerItem(
                        label = { Text("Woods") }, icon = { Icon(Icons.Filled.Build, null) },
                        badge = { Text("${vm.materials.woods.size}") },
                        selected = screen == Screen.Woods, onClick = { go(Screen.Woods) },
                    )
                    NavigationDrawerItem(
                        label = { Text("Settings") }, icon = { Icon(Icons.Filled.Settings, null) },
                        selected = screen == Screen.Settings, onClick = { go(Screen.Settings) },
                    )
                    if (vm.projects.isNotEmpty()) {
                        HorizontalDivider(Modifier.padding(16.dp), color = Line)
                        Text("Recent", style = MaterialTheme.typography.labelLarge, color = Muted, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                        vm.projects.take(5).forEach { p ->
                            NavigationDrawerItem(
                                label = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                selected = screen == Screen.Editor && vm.project.id == p.id,
                                onClick = { vm.saveIfDirty(); vm.open(p); scope.launch { drawer.close() } },
                            )
                        }
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
        Crossfade(targetState = screen, animationSpec = tween(220), label = "screen") { s ->
            when (s) {
                Screen.Home -> HomeScreen(vm, openMenu)
                Screen.Ideas -> IdeasScreen(vm, openMenu)
                Screen.Settings -> SettingsScreen(vm, openMenu)
                Screen.Woods -> WoodsScreen(vm, openMenu)
                Screen.Editor -> EditorScreen(vm)
                is Screen.Photo -> {
                    val sheet = vm.project.photos.firstOrNull { it.id == s.id }
                    val bmp = sheet?.let { vm.bitmap(it) }
                    if (sheet == null || bmp == null) {
                        LaunchedEffect(s.id) { vm.error = "That photo couldn't be opened."; vm.screen = Screen.Editor }
                    } else key(s.id) {
                        PhotoMeasureScreen(sheet, bmp, onDone = { vm.savePhoto(it) }, onDelete = { vm.deletePhoto(s.id) })
                    }
                }
                Screen.Ar -> {
                    BackHandler { vm.screen = Screen.Editor }
                    ArMeasureScreen(
                        onDone = { ms -> vm.addMeasurements(ms); vm.screen = Screen.Editor },
                        onCancel = { vm.screen = Screen.Editor },
                    )
                }
            }
        }
        // a design asked for in another project finished while this one was open
        vm.designReady?.let { (_, name) ->
            if (screen != Screen.Ar && screen !is Screen.Photo) DesignReadyBar(name, onOpen = { vm.openReady() },
                onDismiss = { vm.designReady = null }, modifier = Modifier.align(Alignment.BottomCenter))
        }
        }
    }
}

/**
 * Moves this project's design (its plan: the 3D model, blueprint and build plan) to another project,
 * e.g. one that came out in the wrong project. Photos and measurements stay where they are.
 */
@Composable
private fun MoveDesignDialog(vm: AppViewModel, p: Project, onDismiss: () -> Unit) {
    val others = remember(vm.projects) { vm.projects.filter { it.id != p.id } }
    var target by remember { mutableStateOf<Project?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move \"${p.plan?.title ?: "the design"}\" to…") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Text("Its 3D model, blueprint and build plan go to the project you pick. Photos and measurements stay here.",
                    style = MaterialTheme.typography.bodyMedium, color = Muted)
                Spacer(Modifier.height(8.dp))
                others.forEach { o ->
                    Row(Modifier.fillMaxWidth().clickable { target = o }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = target?.id == o.id, onClick = { target = o })
                        Column {
                            Text(o.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (o.plan != null) Text("Its design \"${o.plan.title}\" will be replaced", style = MaterialTheme.typography.labelSmall, color = Muted)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = target != null, onClick = { target?.let { vm.moveDesign(it.id) }; onDismiss() }) { Text("Move") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DesignReadyBar(name: String, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("The new design for \"$name\" is ready", Modifier.weight(1f), color = MaterialTheme.colorScheme.inverseOnSurface,
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = onDismiss) { Text("Later", color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.7f)) }
            TextButton(onClick = onOpen) { Text("Open", color = MaterialTheme.colorScheme.inversePrimary) }
        }
    }
}

// ============================ Shared pieces ============================

@Composable
internal fun TopBar(title: String, onMenu: (() -> Unit)? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            when {
                onBack != null -> IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                onMenu != null -> IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, "Menu") }
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Forest, titleContentColor = Color.White,
            navigationIconContentColor = Color.White, actionIconContentColor = Color.White,
        ),
    )
}

/** A white rounded block with a hairline edge: the one container used everywhere. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Color.White, border = BorderStroke(1.dp, Line)) {
        Column(Modifier.padding(padding), content = content)
    }
}

@Composable
internal fun SectionTitle(text: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Muted) }
    }
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = Muted, modifier = modifier)

/**
 * A text field with a dropdown of choices. Editable ones take any text and filter the list as you type;
 * the arrow always shows the whole list.
 */
@Composable
fun ComboField(
    value: String, onValueChange: (String) -> Unit, label: String, options: List<String>,
    modifier: Modifier = Modifier, editable: Boolean = true, singleLine: Boolean = true,
    supporting: String? = null, placeholder: String? = null,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    var open by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it; filtering = false }, modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { onValueChange(it); if (editable) { filtering = true; open = true } },
            readOnly = !editable, singleLine = singleLine, maxLines = if (singleLine) 1 else 3,
            label = { Text(label) },
            placeholder = placeholder?.let { { Text(it) } },
            supportingText = supporting?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            keyboardOptions = keyboard,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
                .menuAnchor(if (editable) MenuAnchorType.PrimaryEditable else MenuAnchorType.PrimaryNotEditable),
        )
        val shown = if (filtering && value.isNotBlank()) options.filter { it.contains(value.trim(), ignoreCase = true) && it != value } else options
        ExposedDropdownMenu(expanded = open && shown.isNotEmpty(), onDismissRequest = { open = false }) {
            shown.forEach { o ->
                DropdownMenuItem(
                    text = { Text(o) },
                    onClick = { onValueChange(o); open = false },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

// ============================ Projects ============================

@Composable
fun HomeScreen(vm: AppViewModel, onMenu: () -> Unit) {
    var confirmDelete by remember { mutableStateOf<Project?>(null) }
    var renaming by remember { mutableStateOf<Project?>(null) }
    Scaffold(
        topBar = { TopBar("Projects", onMenu = onMenu) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { vm.newProject() }, containerColor = Amber, contentColor = Color.Black,
                icon = { Icon(Icons.Filled.Add, null) }, text = { Text("New project") },
            )
        },
        containerColor = Paper,
    ) { pad ->
        if (vm.projects.isEmpty()) {
            Column(Modifier.padding(pad).fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center) {
                Text("Measure a space, describe a build, get the plan.", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(16.dp))
                listOf(
                    "Photograph the space and draw measurement lines on it, or scan with AR, or type sizes.",
                    "Say what you want: \"bookcase for this alcove\", \"wardrobe with 2 doors\".",
                    "Get a 3D view, a blueprint, the materials, cut layouts and steps.",
                ).forEachIndexed { i, t -> StepRow(i + 1, t) }
            }
        } else {
            LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(vm.projects, key = { it.id }) { p ->
                    ProjectRow(vm, p, onRename = { renaming = p }, onDelete = { confirmDelete = p })
                }
            }
        }
    }
    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${p.name}\"?") },
            text = { Text("Its photos and plan are deleted too.") },
            confirmButton = { TextButton(onClick = { vm.delete(p); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
    renaming?.let { p -> RenameDialog(p.name, onDone = { vm.rename(p, it); renaming = null }, onDismiss = { renaming = null }) }
}

@Composable
private fun ProjectRow(vm: AppViewModel, p: Project, onRename: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { vm.open(p) },
        shape = RoundedCornerShape(16.dp), color = Color.White, border = BorderStroke(1.dp, Line),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val thumb = p.photos.firstOrNull()?.let { vm.bitmap(it) }
            if (thumb != null) {
                Image(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
            } else {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Text(p.name.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = Forest)
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.plan?.title ?: "No plan yet", style = MaterialTheme.typography.bodyMedium,
                    color = if (p.plan == null) Muted else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${p.measurements.size} size${if (p.measurements.size == 1) "" else "s"} · " +
                        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(p.updatedAt)),
                    style = MaterialTheme.typography.bodySmall, color = Muted,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Muted) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Project name") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, shape = RoundedCornerShape(12.dp)) },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun StepRow(n: Int, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(Forest), contentAlignment = Alignment.Center) {
            Text("$n", color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 3.dp))
    }
}

// ============================ Ideas ============================

@Composable
fun IdeasScreen(vm: AppViewModel, onMenu: () -> Unit) {
    var text by remember { mutableStateOf("") }
    Scaffold(topBar = { TopBar("Ideas", onMenu = onMenu) }, containerColor = Paper) { pad ->
        LazyColumn(Modifier.padding(pad).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Hint("Things you'd like to build. They're offered as suggestions when you describe a build, and you can start a project from one.")
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        text, { text = it }, placeholder = { Text("e.g. Shoe rack under the stairs") },
                        singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledIconButton(onClick = { vm.addIdea(text); text = "" }, enabled = text.isNotBlank(), modifier = Modifier.size(52.dp)) {
                        Icon(Icons.Filled.Add, "Add idea")
                    }
                }
            }
            if (vm.ideas.isEmpty()) item { Hint("No ideas yet.") }
            items(vm.ideas, key = { it }) { idea ->
                var menu by remember { mutableStateOf(false) }
                Surface(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { menu = true },
                    shape = RoundedCornerShape(14.dp), color = Color.White, border = BorderStroke(1.dp, Line),
                ) {
                    Row(Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(idea, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Muted) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Start a project") }, onClick = { menu = false; vm.projectFromIdea(idea) })
                                DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; vm.removeIdea(idea) })
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================ Project ============================

@Composable
fun EditorScreen(vm: AppViewModel) {
    val p = vm.project
    val context = LocalContext.current
    var addMeasurement by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var printMaterials by remember { mutableStateOf(false) }
    var moveDesign by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }

    var pendingCapture by rememberSaveable { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) pendingCapture?.let { vm.importPhoto(it) }
    }
    fun launchCamera() { val u = vm.captureUri(); pendingCapture = u; takePicture.launch(u) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else vm.error = "Camera permission is needed to take a photo. You can pick one from the gallery instead."
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.importPhoto(it) } }
    fun takePhoto() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    // ARCore says once whether this phone can do AR at all; the option stays, greyed out, if it can't
    var arAvailability by remember { mutableStateOf<ArCoreApk.Availability?>(null) }
    LaunchedEffect(Unit) {
        repeat(12) {
            val a = ArCheck.availability(context) ?: return@LaunchedEffect
            arAvailability = a
            if (!a.isTransient) return@LaunchedEffect
            delay(400)
        }
    }
    val arUnsupported = arAvailability?.isUnsupported == true

    fun leave() { vm.saveIfDirty(); vm.screen = Screen.Home }
    BackHandler { leave() }

    Scaffold(
        topBar = {
            Column {
                TopBar(p.name, onBack = { leave() }) {
                    var share by remember { mutableStateOf(false) }
                    var more by remember { mutableStateOf(false) }
                    if (p.plan != null) Box {
                        IconButton(onClick = { share = true }) { Icon(Icons.Filled.Share, "Share") }
                        DropdownMenu(expanded = share, onDismissRequest = { share = false }) {
                            DropdownMenuItem(text = { Text("Share as PDF") }, onClick = { share = false; vm.save(); Exporter.sharePdf(context, vm.project, vm.cutPlan) })
                            DropdownMenuItem(text = { Text("Share as text") }, onClick = { share = false; Exporter.shareText(context, vm.project, vm.cutPlan) })
                            DropdownMenuItem(text = { Text("Print materials list…") }, onClick = { share = false; printMaterials = true })
                        }
                    }
                    Box {
                        IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { more = false; rename = true })
                            if (p.plan != null && vm.projects.any { it.id != p.id })
                                DropdownMenuItem(text = { Text("Move design to…") }, onClick = { more = false; moveDesign = true })
                            DropdownMenuItem(text = { Text("Delete project") }, onClick = { more = false; confirmDelete = true })
                        }
                    }
                }
                ProjectTabs(vm.tab) { vm.saveIfDirty(); vm.tab = it }
            }
        },
        floatingActionButton = {
            if (vm.tab == ProjectTab.SPACE) Box {
                ExtendedFloatingActionButton(
                    onClick = { addMenu = true }, containerColor = Amber, contentColor = Color.Black,
                    icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add measurement") },
                )
                DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                    MenuChoice("Take a photo", "Tape an A4 sheet to the wall first, for scale") { addMenu = false; takePhoto() }
                    MenuChoice("Choose a photo", "From your gallery") {
                        addMenu = false; pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    MenuChoice("Scan with AR", if (arUnsupported) "This phone doesn't support AR" else "Tap points in the room", enabled = !arUnsupported) {
                        addMenu = false; vm.screen = Screen.Ar
                    }
                    MenuChoice("Type a size", "From a tape measure") { addMenu = false; addMeasurement = true }
                }
            }
        },
        containerColor = Paper,
    ) { pad ->
        AnimatedContent(
            targetState = vm.tab,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
            modifier = Modifier.padding(pad).fillMaxSize(),
            label = "tab",
        ) { t ->
            val plan = p.plan
            when {
                t == ProjectTab.SPACE -> SpaceTab(vm, arUnsupported)
                t == ProjectTab.DESIGN -> DesignTab(vm)
                plan == null -> NoPlan(vm)
                t == ProjectTab.MODEL -> ModelTab(vm, plan)
                t == ProjectTab.BLUEPRINT -> LazyColumn(contentPadding = PaddingValues(16.dp)) { item { BlueprintView(plan, vm.cutPlan, vm.materials) } }
                else -> BuildTab(vm, plan)
            }
        }
    }

    if (addMeasurement) ManualMeasurementDialog(
        onAdd = { vm.addMeasurements(listOf(it)); addMeasurement = false },
        onDismiss = { addMeasurement = false },
    )
    if (rename) RenameDialog(p.name, onDone = { vm.rename(p, it); rename = false }, onDismiss = { rename = false })
    if (moveDesign) MoveDesignDialog(vm, p, onDismiss = { moveDesign = false })
    vm.printStatus?.let { status ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Materials list") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(status)
                }
            },
            confirmButton = {},
        )
    }
    if (printMaterials) PrintMaterialsDialog(
        onPrint = { lang, steps -> printMaterials = false; vm.save(); vm.printMaterials(context, lang, share = false, withSteps = steps) },
        onShare = { lang, steps -> printMaterials = false; vm.save(); vm.printMaterials(context, lang, share = true, withSteps = steps) },
        onDismiss = { printMaterials = false },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete \"${p.name}\"?") },
        text = { Text("Its photos and plan are deleted too.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteCurrent() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
    if (vm.needsTemplateChoice) {
        AlertDialog(
            onDismissRequest = { vm.needsTemplateChoice = false },
            title = { Text("Pick the closest build") },
            text = {
                Column {
                    Text("That idea doesn't match an offline template. Pick one, or pair with Athena or add an Anthropic API key in Settings so Claude can design anything.")
                    Spacer(Modifier.height(8.dp))
                    Templates.all.forEach { t -> TextButton(onClick = { vm.generate(templateId = t.id) }) { Text(t.displayName) } }
                }
            },
            confirmButton = { TextButton(onClick = { vm.needsTemplateChoice = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MenuChoice(title: String, detail: String, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        enabled = enabled, onClick = onClick,
        text = {
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = if (enabled) Muted else Muted.copy(alpha = 0.6f))
            }
        },
    )
}

/** Equal-width tabs with a sliding colour; five fit on a phone without scrolling. */
@Composable
private fun ProjectTabs(selected: ProjectTab, onSelect: (ProjectTab) -> Unit) {
    Surface(color = Paper) {
        Column {
            Row(Modifier.fillMaxWidth().height(48.dp)) {
                ProjectTab.entries.forEach { t ->
                    val on = t == selected
                    val ink by animateColorAsState(if (on) Forest else Muted, tween(200), label = "tabInk")
                    val bar by animateColorAsState(if (on) Forest else Color.Transparent, tween(200), label = "tabBar")
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clickable { onSelect(t) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom,
                    ) {
                        Text(t.label, color = ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1, softWrap = false)
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.width(36.dp).height(3.dp).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(bar))
                    }
                }
            }
            HorizontalDivider(color = Line)
        }
    }
}

@Composable
private fun NoPlan(vm: AppViewModel) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("No plan yet", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text("Say what you want to build on the Design tab, then make the plan.", textAlign = TextAlign.Center, color = Muted)
        Spacer(Modifier.height(16.dp))
        Button(onClick = { vm.tab = ProjectTab.DESIGN }) { Text("Go to Design") }
    }
}

// ---------- Space ----------

@Composable
private fun SpaceTab(vm: AppViewModel, arUnsupported: Boolean) {
    val p = vm.project
    LazyColumn(contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 104.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (p.photos.isEmpty() && p.measurements.isEmpty()) item {
            Panel {
                Text("Measure the space", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Tap Add measurement. The quickest way: tape an A4 sheet to the wall, take a photo, then draw lines on it. You can also scan with AR or type sizes from a tape.")
            }
        }
        if (p.photos.isNotEmpty()) {
            item { SectionTitle("Photos", "Tap to measure") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(p.photos, key = { it.id }) { ph ->
                        Box(Modifier.size(156.dp, 117.dp).clip(RoundedCornerShape(14.dp)).clickable { vm.screen = Screen.Photo(ph.id) }) {
                            vm.bitmap(ph)?.let { Image(it, "Photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                            Text(
                                (if (ph.ref == null) "No scale yet" else "${ph.lines.size} line${if (ph.lines.size == 1) "" else "s"}") +
                                    if (ph.sketch.isNotEmpty()) " · sketch" else "",
                                color = Color.White, style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
        if (p.measurements.isNotEmpty()) {
            item { SectionTitle("Measurements", "${p.measurements.size}") }
            item {
                Panel(padding = 0.dp) {
                    p.measurements.forEachIndexed { i, m ->
                        if (i > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 16.dp))
                        MeasurementRow(m) { vm.update { it.copy(measurements = it.measurements - m) } }
                    }
                }
            }
        }
        vm.error?.let { e -> item { Text(e, color = MaterialTheme.colorScheme.error) } }
        item {
            Hint(
                (if (arUnsupported) "This phone doesn't support AR scanning, so use a photo or a tape. " else "") +
                    "Photo and AR sizes are good to a centimetre or two. Check critical sizes with a tape before cutting.",
            )
        }
    }
}

@Composable
private fun MeasurementRow(m: Measurement, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clickable { menu = true }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.label, style = MaterialTheme.typography.bodyLarge)
                val src = when (m.source) {
                    "ar" -> "AR scan"
                    "photo" -> "Photo · ${m.note}"
                    else -> m.note.ifBlank { "Tape" }.replaceFirstChar { it.uppercase() }
                }
                Text(src, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Text(m.mm.len(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Remove") }, leadingIcon = { Icon(Icons.Filled.Close, null) }, onClick = { menu = false; onRemove() })
        }
    }
}

// ---------- Design ----------

private enum class Designer(val label: String, val detail: String) {
    AUTO("Automatic", "Uses an offline template when the idea matches one, otherwise asks Claude."),
    CLAUDE("Claude", "Always designs with Claude: through Athena on your subscription when paired, otherwise with your API key. Your photos are sent too."),
}

/** How long Claude thinks over a design. */
@Composable
private fun ThinkingPanel(vm: AppViewModel) {
    var careful by remember { mutableStateOf(vm.settings.carefulDesign) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionTitle("Think longer")
                Hint(if (careful) "Claude thinks harder over each design. Better for tricky builds, but it can take 10–20 minutes."
                    else "Designs usually take a few minutes. Turn on for tricky builds; it can then take 10–20 minutes.")
            }
            Switch(checked = careful, onCheckedChange = { careful = it; vm.settings.carefulDesign = it })
        }
        Hint("Through Athena only.", Modifier.padding(top = 4.dp))
    }
}

/** Fine-tuning a plan in words: what's wrong with it, and Claude revises the whole plan to match. */
@Composable
private fun ChangePanel(vm: AppViewModel) {
    val p = vm.project
    // what's typed is kept with the project until the change is made, so a failed one needn't be retyped
    var text by remember(p.id) { mutableStateOf(p.pendingChange) }
    // a change made elsewhere (it succeeded and was cleared) shows here too
    LaunchedEffect(p.pendingChange) { if (p.pendingChange.isEmpty() && !vm.busy) text = "" }
    val suggestions = remember(p.measurements) {
        p.measurements.filter { it.note != "reference size" }.map { m ->
            "Make it reach ${m.label.lowercase()}: ${Units.fmt(m.mm)}"
        } + listOf(
            "The top must reach the ledge at … cm",
            "Make it fit the alcove width exactly",
            "Add one more shelf",
            "Use 18 mm plywood instead",
            "Add doors to the bottom section",
        )
    }
    Panel {
        SectionTitle("Change the plan")
        Hint("Say what's wrong or what to change; Claude revises the whole plan and keeps the rest.")
        Spacer(Modifier.height(8.dp))
        ComboField(
            value = text, onValueChange = { text = it; vm.setPendingChange(it) }, label = "What should change?", options = suggestions, singleLine = false,
            placeholder = "e.g. The top step must reach the bunk ledge at 150 cm",
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { vm.refine(text) },
            enabled = !vm.busy && text.isNotBlank() && vm.claudeReady,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        ) { Text("Change it") }
        if (!vm.claudeReady) Hint("Needs Claude: pair with Athena or add an API key in Settings.", Modifier.padding(top = 6.dp))
        if (p.changes.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("Changed so far", style = MaterialTheme.typography.titleSmall)
            p.changes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = Muted) }
        }
    }
}

/**
 * Pictures of things to copy or take ideas from (a staircase seen somewhere, a shelf's style), each
 * with a note of what to take from it. They go to Claude with the photos of the space.
 */
@Composable
private fun InspirationPanel(vm: AppViewModel) {
    val list = vm.project.inspiration
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AppViewModel.MAX_INSPIRATION)) { uris ->
        vm.addInspiration(uris)
    }
    var open by remember { mutableStateOf<String?>(null) }
    Panel {
        SectionTitle("Pictures to copy from", if (list.isEmpty()) "optional" else "${list.size} of ${AppViewModel.MAX_INSPIRATION}")
        Hint("Seen a staircase, a shelf or a cabinet you'd like to copy or take ideas from? Add its picture and say what you want from it. " +
            "It isn't your space: sizes still come from your measurements.")
        if (list.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                list.forEachIndexed { k, i ->
                    Column(Modifier.width(132.dp).clip(RoundedCornerShape(12.dp)).clickable { open = i.id }) {
                        Box(Modifier.size(132.dp, 99.dp).clip(RoundedCornerShape(12.dp)).background(Line)) {
                            vm.bitmap(i)?.let { Image(it, "Picture ${k + 1}", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                        }
                        Text(i.note.ifBlank { "Tap to say what to take from it" }, style = MaterialTheme.typography.bodySmall,
                            color = if (i.note.isBlank()) Muted else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            enabled = !vm.busy && list.size < AppViewModel.MAX_INSPIRATION,
        ) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add pictures") }
        if (list.isNotEmpty() && !vm.claudeReady)
            Hint("Only Claude can use pictures: pair with Athena or add an API key in Settings. The templates plan without them.",
                Modifier.padding(top = 6.dp))
    }
    open?.let { id ->
        list.firstOrNull { it.id == id }?.let { i -> InspirationDialog(vm, i) { open = null } }
    }
}

@Composable
private fun InspirationDialog(vm: AppViewModel, i: com.roombuilder.app.model.Inspiration, onClose: () -> Unit) {
    var note by remember { mutableStateOf(i.note) }
    AlertDialog(
        onDismissRequest = { vm.setInspirationNote(i.id, note.trim()); vm.saveIfDirty(); onClose() },
        title = { Text("What to take from it") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                vm.bitmap(i)?.let {
                    Image(it, null, contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().aspectRatio(i.w.toFloat() / i.h).clip(RoundedCornerShape(10.dp)))
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note for Claude") }, shape = RoundedCornerShape(12.dp),
                    placeholder = { Text("e.g. Copy the open treads and the side stringer, in oak") },
                    minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { vm.setInspirationNote(i.id, note.trim()); vm.saveIfDirty(); onClose() }) { Text("Done") } },
        dismissButton = {
            TextButton(onClick = { vm.removeInspiration(i.id); onClose() }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        },
    )
}

@Composable
private fun DesignTab(vm: AppViewModel) {
    val p = vm.project
    var designer by rememberSaveable { mutableStateOf(Designer.AUTO) }
    // the offline templates can't read a sketch, so a sketched photo goes to Claude
    val sketched = p.photos.any { it.sketch.isNotEmpty() }
    // nor a picture to copy: those go to Claude too, when there's a way to reach it
    val liked = p.inspiration.isNotEmpty() && vm.claudeReady
    LazyColumn(Modifier.imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Panel {
                SectionTitle("What do you want to build?")
                Spacer(Modifier.height(8.dp))
                ComboField(
                    value = p.idea, onValueChange = { v -> vm.update { it.copy(idea = v) } },
                    label = "Your idea", options = vm.ideas, singleLine = false,
                    placeholder = "e.g. Bookcase for the alcove with 6 shelves",
                    supporting = "Pick one of your ideas or describe it in your own words.",
                )
            }
        }
        item { InspirationPanel(vm) }
        item {
            Panel {
                SectionTitle("Size", Units.unit.label)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DimField("Width", p.buildWidthMm, p.measurements, vm.materials.fitClearanceMm, Modifier.weight(1f)) { v -> vm.update { it.copy(buildWidthMm = v) } }
                    DimField("Height", p.buildHeightMm, p.measurements, vm.materials.fitClearanceMm, Modifier.weight(1f)) { v -> vm.update { it.copy(buildHeightMm = v) } }
                    DimField("Depth", p.buildDepthMm, p.measurements, 0.0, Modifier.weight(1f)) { v -> vm.update { it.copy(buildDepthMm = v) } }
                }
                Spacer(Modifier.height(6.dp))
                Hint("Leave blank for sensible defaults. The arrow fills a size from your measurements.")
            }
        }
        item {
            Panel {
                SectionTitle("Designed by")
                Spacer(Modifier.height(8.dp))
                ComboField(
                    value = designer.label, onValueChange = { v -> designer = Designer.entries.first { it.label == v } },
                    label = "Designer", options = Designer.entries.map { it.label }, editable = false,
                    supporting = when {
                        designer == Designer.AUTO && sketched ->
                            "You've sketched on a photo, so Claude designs it (through Athena, or your API key) and gets your photos."
                        designer == Designer.AUTO && liked ->
                            "You've added pictures to copy from, so Claude designs it (through Athena, or your API key) and gets them."
                        else -> designer.detail
                    },
                )
            }
        }
        item {
            Button(
                onClick = { vm.generate(forceClaude = designer == Designer.CLAUDE || sketched || liked) }, enabled = !vm.busy && p.idea.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
            ) { Text(if (p.plan == null) "Make the plan" else "Remake the plan", style = MaterialTheme.typography.titleMedium) }
        }
        if (vm.busy) item {
            Column {
                LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)), color = Forest)
                vm.progress?.let { Hint(it, Modifier.padding(top = 6.dp)) }
            }
        }
        vm.error?.let { e -> item { Text(e, color = MaterialTheme.colorScheme.error) } }
        vm.planNote?.let { n -> item { Hint(n) } }
        p.plan?.let { plan ->
            item { PlanSummary(plan) }
            item { ChangePanel(vm) }
            val problems = plan.warnings + (vm.cutPlan?.problems ?: emptyList())
            if (problems.isNotEmpty()) item {
                Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFFFFF4DF), border = BorderStroke(1.dp, Color(0xFFF0D9A8))) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, null, tint = Color(0xFFB7791F), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Check these", fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(4.dp))
                        problems.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanSummary(plan: BuildPlan) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(plan.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(4.dp))
            Text(plan.summary, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(6.dp))
            Text(
                "${Units.dims(plan.widthMm, plan.heightMm, plan.depthMm)} (W × H × D) · " +
                    if (plan.source == "claude") "designed by Claude, double-check sizes" else "offline template",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
            )
        }
    }
}

// ---------- 3D ----------

@Composable
private fun ModelTab(vm: AppViewModel, plan: BuildPlan) {
    val placeables = vm.project.photos.filter { it.canPlace() }
    val roomPhotos = vm.project.photos.filter { it.canRoom() }
    var photoId by rememberSaveable(vm.project.id) { mutableStateOf<String?>(null) }
    val placeable = placeables.firstOrNull { it.id == photoId } ?: placeables.firstOrNull()
    // 0 the model on its own, 1 drawn into a photo, 2 standing in a 3D room made from the photos
    var mode by rememberSaveable(vm.project.id) { mutableStateOf(if (vm.showInPhoto) 1 else 0) }
    LaunchedEffect(vm.openModelMode) { vm.openModelMode?.let { mode = it; vm.openModelMode = null } }
    val modes = buildList {
        add("Model")
        if (placeable != null) add("In your photo")
        if (roomPhotos.isNotEmpty()) add("3D room")
    }
    val modeLabel = when (mode) { 1 -> "In your photo"; 2 -> "3D room"; else -> "Model" }.takeIf { it in modes } ?: "Model"
    var erasing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        vm.planNote?.let { Hint(it) }
        if (modes.size > 1) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                modes.forEachIndexed { i, l ->
                    SegmentedButton(
                        selected = modeLabel == l,
                        onClick = { mode = when (l) { "In your photo" -> 1; "3D room" -> 2; else -> 0 } },
                        shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                    ) { Text(l, maxLines = 1) }
                }
            }
        }
        when (modeLabel) {
            "In your photo" -> {
                // with several scaled photos, pick which one to stand it in
                if (placeables.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    placeables.forEach { ph ->
                        val n = vm.project.photos.indexOf(ph) + 1
                        FilterChip(selected = ph.id == placeable?.id, onClick = { photoId = ph.id }, label = { Text("Photo $n") })
                    }
                }
                val bmp = placeable?.let { vm.cleanBitmap(it) }
                if (placeable != null && bmp != null) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        InRoomView(plan, placeable, bmp, toolbar = { OutlinedButton(onClick = { erasing = true }) { Text("Erase objects") } }) { a, t, ti, l, off -> vm.setPlacement(placeable.id, a, t, ti, l, off) }
                    }
                }
                if (erasing && placeable != null) EraseDialog(vm, placeable) { erasing = false }
            }
            "3D room" -> Room3DView(vm, plan, roomPhotos, Modifier.weight(1f))
            else -> {
                Model3DView(plan, Modifier.weight(1f))
                if (placeable == null && vm.project.photos.isNotEmpty())
                    Hint("Set a scale on a photo to see the build drawn into it.")
                else if (placeable != null && roomPhotos.isEmpty())
                    Hint("Mark a scale rectangle on a wall in a photo to see the build in a 3D model of your room.")
            }
        }
    }
}

// ---------- Build ----------

@Composable
private fun BuildTab(vm: AppViewModel, plan: BuildPlan) {
    Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            listOf("Materials", "Cuts", "Steps").forEachIndexed { i, l ->
                SegmentedButton(selected = vm.buildSection == i, onClick = { vm.buildSection = i }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (vm.buildSection) {
                0 -> materialsSection(vm, plan)
                1 -> {
                    val c = vm.cutPlan
                    if (c == null || (c.sheets.isEmpty() && c.bars.isEmpty())) item { Hint("No cuts to lay out.") }
                    else {
                        item {
                            Hint("Kerf ${vm.materials.kerfMm.mm()} mm and ${vm.materials.edgeTrimMm.mm()} mm edge trim allowed for. " +
                                "Sizes in ${Units.unit.label}. Grey is offcut. Rip long cuts first.")
                        }
                        itemsIndexed(c.sheets) { i, sh -> SheetDiagram(i + 1, sh) }
                        itemsIndexed(c.bars) { i, b -> TimberDiagram(i + 1, b) }
                    }
                }
                else -> item {
                    Panel {
                        plan.steps.forEachIndexed { i, s -> StepRow(i + 1, s) }
                        if (plan.steps.isEmpty()) Hint("No steps in this plan.")
                    }
                }
            }
        }
    }
}

private fun LazyListScope.materialsSection(vm: AppViewModel, plan: BuildPlan) {
    val m = vm.materials
    vm.cutPlan?.let { c ->
        // each wood in its own sheet size or stock length
        val rows = c.sheets.groupBy { "${it.thicknessMm.mm()}mm ${it.material}" }.map { (k, shs) ->
            Triple(shs.size, "$k sheet${if (shs.size > 1) "s" else ""}", Units.dims(shs[0].sheetLengthMm, shs[0].sheetWidthMm))
        } + c.bars.groupBy { it.material }.map { (k, bs) -> Triple(bs.size, "$k timber", Units.fmt(bs[0].stockLengthMm) + " lengths") }
        if (rows.isNotEmpty()) {
            item { SectionTitle("To buy") }
            item {
                Panel(padding = 0.dp) {
                    rows.forEachIndexed { i, (q, name, size) ->
                        if (i > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 16.dp))
                        BuyRow(q, name, size)
                    }
                }
            }
        }
    }
    if (plan.hardware.isNotEmpty()) {
        item { SectionTitle("Hardware") }
        item {
            Panel(padding = 0.dp) {
                plan.hardware.forEachIndexed { i, h ->
                    if (i > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 16.dp))
                    BuyRow(h.qty, h.name, h.spec)
                }
            }
        }
    }
    item { SectionTitle("Cut list", "${plan.parts.sumOf { it.qty }} pieces") }
    item {
        Panel(padding = 0.dp) {
            plan.parts.forEachIndexed { i, pt ->
                if (i > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 16.dp))
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text("P${i + 1}", color = Forest, fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${pt.qty} × ${pt.name}", fontWeight = FontWeight.Medium)
                        Text(
                            Units.dims(pt.lengthMm, pt.widthMm, pt.thicknessMm) +
                                (if (pt.stock == Stock.TIMBER) " (timber)" else "") + (if (pt.grainLocked) " · grain along length" else ""),
                            style = MaterialTheme.typography.bodySmall, color = Muted,
                        )
                        PartWood(vm, i, pt)
                        if (pt.notes.isNotBlank()) Text(pt.notes, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

/**
 * A part's wood, with a menu to change it to another of your woods of the same kind and thickness
 * (another thickness would change the part's sizes: that needs the plan remade).
 */
@Composable
private fun PartWood(vm: AppViewModel, index: Int, pt: Part) {
    val m = vm.materials
    val mine = m.find(pt.material, pt.thicknessMm, pt.stock)
    val choices = m.woods.filter { it.stock == pt.stock && (pt.stock == Stock.TIMBER || kotlin.math.abs(it.thicknessMm - pt.thicknessMm) < 0.6) }
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp))
                .then(if (choices.size > 1 || (choices.isNotEmpty() && mine == null)) Modifier.clickable { open = true } else Modifier)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Swatch(mine?.color ?: com.roombuilder.app.render.partColor(pt), 14)
            Text(pt.material, style = MaterialTheme.typography.bodySmall, color = Forest, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 6.dp))
            if (choices.size > 1 || (choices.isNotEmpty() && mine == null)) Icon(Icons.Filled.ArrowDropDown, "Change wood", tint = Forest, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { w ->
                DropdownMenuItem(
                    leadingIcon = { Swatch(w.color, 18) },
                    text = { Text(w.name + if (w.id == mine?.id) "  ✓" else "") },
                    onClick = { open = false; vm.setPartWood(index, w) },
                )
            }
        }
    }
}

@Composable
private fun BuyRow(qty: Int, name: String, detail: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$qty", style = MaterialTheme.typography.headlineSmall, color = Forest, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, modifier = Modifier.width(44.dp))
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = Muted)
        }
    }
}

/** A size field with a dropdown to fill it from a room measurement. */
@Composable
private fun DimField(
    label: String, value: Double?, measurements: List<Measurement>, clearance: Double,
    modifier: Modifier, onChange: (Double?) -> Unit,
) {
    var text by remember { mutableStateOf(value?.let { Units.num(it) } ?: "") }
    // follow outside changes (picked from a measurement, a unit change) without fighting the user's typing
    LaunchedEffect(value, Units.unit) {
        val typed = Units.parse(text)
        if (typed == null || value == null || kotlin.math.abs(typed - value) > 0.01) text = value?.let { Units.num(it) } ?: ""
    }
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = text,
            onValueChange = { t -> text = t; onChange(if (t.isBlank()) null else Units.parse(t)) },
            isError = text.isNotBlank() && Units.parse(text) == null,
            label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            trailingIcon = if (measurements.isEmpty()) null else {
                { IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.ArrowDropDown, "Fill from a measurement") } }
            },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            measurements.forEach { m ->
                DropdownMenuItem(
                    text = { Text("${m.label}: ${m.mm.len()}" + if (clearance > 0) " − ${clearance.mm()} mm fit gap" else "") },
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ComboField(label, { label = it }, "What you measured", MEASURE_LABELS)
                OutlinedTextField(
                    value = value, onValueChange = { t -> value = t },
                    label = { Text("Size in ${Units.unit.label}") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = value.isNotBlank() && Units.parse(value) == null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { Units.parse(value)?.let { onAdd(Measurement(label = label.ifBlank { "Size" }, mm = it)) } },
                enabled = Units.parse(value) != null) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ============================ Settings ============================

/** Pairing with Athena, so Claude's plans run on the user's Claude subscription. */
@Composable
private fun AthenaPanel(vm: AppViewModel) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(vm.settings.athenaUrl) }
    var code by remember { mutableStateOf("") }
    var paired by remember { mutableStateOf(vm.settings.athenaToken.isNotBlank()) }
    var name by remember { mutableStateOf(vm.settings.athenaName) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    Panel {
        SectionTitle("Claude through Athena", if (paired) "connected" else null)
        Hint("Plans with Claude Code on your Claude subscription, through your Athena server. " +
            "If Athena can't be reached, your API key below is used instead.")
        Spacer(Modifier.height(10.dp))
        if (paired) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Paired as \"${name.ifBlank { "this phone" }}\"", style = MaterialTheme.typography.bodyMedium)
                    Text(vm.settings.athenaUrl, style = MaterialTheme.typography.bodySmall, color = Muted)
                }
                TextButton(onClick = {
                    busy = true; msg = null
                    scope.launch {
                        val ok = com.roombuilder.app.engine.AthenaPlanner(vm.settings.athenaUrl, vm.settings.athenaToken, vm.settings.model).ping()
                        msg = if (ok) "Athena answered: all good." else "Athena didn't answer. Plans will use your API key until it does."
                        busy = false
                    }
                }, enabled = !busy) { Text("Test") }
                TextButton(onClick = {
                    vm.settings.athenaToken = ""; vm.settings.athenaName = ""; paired = false; msg = "Disconnected. Also remove it on Athena's RoomBuilder page."
                }) { Text("Disconnect") }
            }
        } else {
            OutlinedTextField(url, { url = it }, label = { Text("Athena address") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                placeholder = { Text("https://…/athena") }, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(code, { code = it.uppercase().take(9) }, label = { Text("Pairing code") }, singleLine = true,
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                Button(onClick = {
                    busy = true; msg = null
                    scope.launch {
                        try {
                            val base = com.roombuilder.app.engine.AthenaPlanner.normalise(url)
                            val (token, got) = com.roombuilder.app.engine.AthenaPlanner.pair(base, code, android.os.Build.MODEL ?: "Phone")
                            vm.settings.athenaUrl = base; vm.settings.athenaToken = token; vm.settings.athenaName = got
                            url = base; name = got; paired = true; code = ""; msg = "Paired. Claude's plans now run on your subscription."
                        } catch (e: Exception) {
                            msg = e.message ?: "Couldn't pair."
                        }
                        busy = false
                    }
                }, enabled = !busy && url.isNotBlank() && code.replace("-", "").length >= 8) { Text("Pair") }
            }
            Spacer(Modifier.height(6.dp))
            Hint("Get the code on Athena's RoomBuilder page: your Athena address + /api/roombuilder, signed in.")
        }
        msg?.let { Spacer(Modifier.height(6.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = if (paired) Forest else MaterialTheme.colorScheme.error) }
    }
}

private val CLAUDE_MODELS = listOf("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5")

@Composable
fun SettingsScreen(vm: AppViewModel, onMenu: () -> Unit) {
    val m0 = vm.materials
    var key by remember { mutableStateOf(vm.settings.apiKey) }
    var model by remember { mutableStateOf(vm.settings.model) }
    var unit by remember { mutableStateOf(Units.unit) }
    var kerf by remember { mutableStateOf(m0.kerfMm.mm()) }
    var trim by remember { mutableStateOf(m0.edgeTrimMm.mm()) }
    var clearance by remember { mutableStateOf(m0.fitClearanceMm.mm()) }

    fun num(s: String, def: Double) = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 } ?: def

    // saved as you go, a moment after the last change
    LaunchedEffect(key, model, unit, kerf, trim, clearance) {
        delay(350)
        // the woods are kept on their own page; only the cutting numbers are set here
        vm.saveSettings(
            key, model,
            vm.materials.copy(kerfMm = num(kerf, m0.kerfMm), edgeTrimMm = num(trim, m0.edgeTrimMm), fitClearanceMm = num(clearance, m0.fitClearanceMm)),
            unit,
        )
    }
    val numKeys = KeyboardOptions(keyboardType = KeyboardType.Decimal)

    Scaffold(topBar = { TopBar("Settings", onMenu = onMenu) }, containerColor = Paper) { pad ->
        LazyColumn(Modifier.padding(pad).imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Panel {
                    SectionTitle("Units")
                    Spacer(Modifier.height(10.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        LengthUnit.entries.forEachIndexed { i, u ->
                            SegmentedButton(selected = unit == u, onClick = { unit = u; Units.unit = u },
                                shape = SegmentedButtonDefaults.itemShape(i, LengthUnit.entries.size)) { Text(u.label) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Hint("Sizes are shown and typed in this unit; you can also type one, e.g. \"120cm\". Wood and cutting sizes stay in mm.")
                }
            }
            item { AthenaPanel(vm) }
            item { ThinkingPanel(vm) }
            item {
                Panel {
                    SectionTitle("Claude API key", if (vm.settings.athenaToken.isNotBlank()) "if Athena can't" else null)
                    Hint(if (vm.settings.athenaToken.isNotBlank()) "Used only when Athena can't be reached or can't plan."
                        else "Designs builds the templates don't cover. Or pair with Athena above to use your Claude subscription.")
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(key, { key = it }, label = { Text("Anthropic API key") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation())
                    Spacer(Modifier.height(8.dp))
                    ComboField(model, { model = it }, "Model", CLAUDE_MODELS)
                    Spacer(Modifier.height(6.dp))
                    Hint("Get a key at console.anthropic.com. It's kept only on this phone; use is billed to your Anthropic account.")
                }
            }
            item {
                Panel(Modifier.clickable { vm.screen = Screen.Woods }) {
                    SectionTitle("Woods", "${vm.materials.woods.size} in your list")
                    Spacer(Modifier.height(6.dp))
                    WoodUse.entries.forEach { u ->
                        val w = vm.materials.wood(u)
                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Swatch(w.color, 14)
                            Text("${u.label}: ", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                            Text(w.label, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.screen = Screen.Woods }) { Text("Woods and boards") }
                }
            }
            item {
                Panel {
                    SectionTitle("Cutting and fit", "mm")
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ComboField(kerf, { kerf = it }, "Kerf", listOf("2", "3", "4"), Modifier.weight(1f), keyboard = numKeys)
                        ComboField(trim, { trim = it }, "Trim", listOf("0", "5", "10"), Modifier.weight(1f), keyboard = numKeys)
                        ComboField(clearance, { clearance = it }, "Fit gap", listOf("5", "10", "15"), Modifier.weight(1f), keyboard = numKeys)
                    }
                    Spacer(Modifier.height(6.dp))
                    Hint("Kerf is the saw blade's width; trim is cut off sheet edges. The fit gap comes off measured widths and heights so the build slides into the space.")
                }
            }
        }
    }
}

/** Picks the language for the printed materials list: tables of what to buy and cut, and drawings of the cuts. */
@Composable
private fun PrintMaterialsDialog(onPrint: (PrintLang, Boolean) -> Unit, onShare: (PrintLang, Boolean) -> Unit, onDismiss: () -> Unit) {
    var lang by rememberSaveable { mutableStateOf(PrintLang.forDevice) }
    var steps by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Print materials list") },
        text = {
            Column {
                Text("The wood and hardware to buy and every part to cut, as tables, with a drawing of the cuts on each sheet and timber length, and the build steps.")
                Spacer(Modifier.height(6.dp))
                Text("In Hebrew, words of the plan the app has no Hebrew for (Claude's names, notes and steps, your own woods) are translated by Claude first.",
                    style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                Text("Language", style = MaterialTheme.typography.titleSmall)
                PrintLang.entries.forEach { l ->
                    Row(
                        Modifier.fillMaxWidth().clickable { lang = l }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = lang == l, onClick = { lang = l })
                        Text(l.label)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { steps = !steps }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = steps, onCheckedChange = { steps = it })
                    Text("Include the build steps")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPrint(lang, steps) }) { Text("Print") } },
        dismissButton = {
            Row {
                TextButton(onClick = { onShare(lang, steps) }) { Text("Share PDF") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
