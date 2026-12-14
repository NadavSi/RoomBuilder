package com.roombuilder.app.ar

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.view.Surface as AndroidSurface
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import com.roombuilder.app.model.Measurement
import com.roombuilder.app.model.len

val MEASURE_LABELS = listOf(
    "Wall width", "Ceiling height", "Alcove width", "Alcove depth", "Floor length",
    "Window width", "Window height", "Sill height", "Door width", "Skirting height", "Other",
)

@Suppress("DEPRECATION")
private fun displayRotationOf(activity: Activity): Int =
    if (Build.VERSION.SDK_INT >= 30) activity.display?.rotation ?: AndroidSurface.ROTATION_0
    else (activity.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation

private fun Context.findActivity(): Activity? {
    var c = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

/** Creates and configures the ARCore session, asking to install Google Play Services for AR if needed. */
private class ArSessionController(private val activity: Activity) {
    var session: Session? = null
        private set
    private var installRequested = false

    /** Returns null when ready, otherwise a message (pending install or a hard error) and whether it's fatal. */
    fun ensure(): Pair<String, Boolean>? {
        if (session != null) return null
        return try {
            when (ArCoreApk.getInstance().requestInstall(activity, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    "Installing Google Play Services for AR…" to false
                }
                ArCoreApk.InstallStatus.INSTALLED -> {
                    val s = Session(activity)
                    val cfg = Config(s).apply {
                        planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                        focusMode = Config.FocusMode.AUTO
                        updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                        if (s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) depthMode = Config.DepthMode.AUTOMATIC
                    }
                    s.configure(cfg)
                    session = s
                    null
                }
                else -> "AR unavailable" to true
            }
        } catch (e: UnavailableDeviceNotCompatibleException) {
            "This phone doesn't support ARCore. Enter measurements by hand instead." to true
        } catch (e: UnavailableUserDeclinedInstallationException) {
            "Google Play Services for AR is needed for scanning." to true
        } catch (e: UnavailableArcoreNotInstalledException) {
            "Install Google Play Services for AR from the Play Store." to true
        } catch (e: UnavailableApkTooOldException) {
            "Update Google Play Services for AR from the Play Store." to true
        } catch (e: UnavailableSdkTooOldException) {
            "This app needs updating to work with your ARCore version." to true
        } catch (e: Exception) {
            "Couldn't start AR: ${e.message}" to true
        }
    }

    fun close() { session?.close(); session = null }
}

@Composable
fun ArMeasureScreen(onDone: (List<Measurement>) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val activity = remember { context.findActivity() }
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPermission = it }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    if (!hasPermission || activity == null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("Camera permission is needed to scan the room.", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            TextButton(onClick = onCancel) { Text("Enter measurements by hand") }
        }
        return
    }

    val controller = remember { ArSessionController(activity) }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var snapshot by remember { mutableStateOf(ArSnapshot()) }
    val labels = remember { mutableStateListOf<String>() } // one per completed segment
    var askLabelFor by remember { mutableStateOf<Int?>(null) }

    val renderer = remember {
        MeasureRenderer(
            sessionProvider = { controller.session },
            displayRotation = { displayRotationOf(activity) },
            onSnapshot = { s ->
                // a new segment just completed -> ask for its label
                if (s.segmentLengthsMm.size > labels.size) {
                    while (labels.size < s.segmentLengthsMm.size) labels += ""
                    askLabelFor = s.segmentLengthsMm.size - 1
                } else if (s.segmentLengthsMm.size < labels.size) {
                    while (labels.size > s.segmentLengthsMm.size) labels.removeAt(labels.lastIndex)
                }
                snapshot = s
            },
        )
    }
    val glView = remember {
        GLSurfaceView(context).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setWillNotDraw(false)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        fun resume() {
            status = controller.ensure()
            val s = controller.session ?: return
            try {
                s.resume()
                glView.onResume()
            } catch (e: CameraNotAvailableException) {
                status = "Camera not available – close other camera apps and try again." to true
            }
        }
        fun pause() {
            glView.onPause()
            controller.session?.pause()
        }
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> resume()
                Lifecycle.Event.ON_PAUSE -> pause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resume()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            pause()
            renderer.releaseAnchors()
            controller.close()
        }
    }

    val fatalMessage = status?.takeIf { it.second }?.first
    if (fatalMessage != null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text(fatalMessage, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onCancel) { Text("Enter measurements by hand") }
        }
        return
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { glView }, modifier = Modifier.fillMaxSize())

        // Overlay: points, lines, labels, reticle
        Canvas(Modifier.fillMaxSize()) {
            val pts = snapshot.points
            val accent = Color(0xFFE8A33D)
            for (i in 0 until pts.size / 2) {
                val a = pts[2 * i]; val b = pts[2 * i + 1]
                if (a != null && b != null) drawLine(Color.White, Offset(a.x, a.y), Offset(b.x, b.y), strokeWidth = 6f)
            }
            if (pts.size % 2 == 1) {
                val a = pts.last(); val r = snapshot.reticle
                if (a != null && r != null && snapshot.reticleOnSurface)
                    drawLine(accent, Offset(a.x, a.y), Offset(r.x, r.y), strokeWidth = 5f)
            }
            pts.forEach { p -> if (p != null) drawCircle(accent, 14f, Offset(p.x, p.y)) }
            snapshot.reticle?.let { r ->
                val c = if (snapshot.reticleOnSurface) Color.White else Color.White.copy(alpha = 0.35f)
                drawCircle(c, 34f, Offset(r.x, r.y), style = Stroke(4f))
                drawCircle(c, 5f, Offset(r.x, r.y))
            }
        }
        // distance labels at segment midpoints
        snapshot.segmentLengthsMm.forEachIndexed { i, len ->
            val a = snapshot.points.getOrNull(2 * i); val b = snapshot.points.getOrNull(2 * i + 1)
            if (a != null && b != null) {
                DistanceTag(
                    text = (labels.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { "$it · " } ?: "") + len.len(),
                    x = (a.x + b.x) / 2, y = (a.y + b.y) / 2,
                )
            }
        }

        // Top: guidance and live distance
        Column(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(color = Color.Black.copy(alpha = 0.6f), shape = RoundedCornerShape(20.dp)) {
                Text(status?.first ?: snapshot.message, color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            snapshot.liveLengthMm?.let {
                Spacer(Modifier.height(8.dp))
                Text(it.len(), color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Bottom controls
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
            if (labels.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(snapshot.segmentLengthsMm) { i, len ->
                        AssistChip(
                            onClick = { askLabelFor = i },
                            label = { Text("${labels.getOrNull(i)?.ifBlank { "Measurement ${i + 1}" }} ${len.len()}") },
                            colors = AssistChipDefaults.assistChipColors(containerColor = Color.White),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onCancel, colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White)) { Text("Cancel") }
                FilledIconButton(
                    onClick = { renderer.send(MeasureRenderer.Cmd.AddPoint) },
                    enabled = snapshot.reticleOnSurface,
                    modifier = Modifier.size(72.dp),
                ) { Text("+", fontSize = 36.sp) }
                OutlinedButton(onClick = { renderer.send(MeasureRenderer.Cmd.Undo) },
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White)) { Text("Undo") }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    onDone(snapshot.segmentLengthsMm.mapIndexed { i, len ->
                        Measurement(label = labels.getOrNull(i)?.ifBlank { "Measurement ${i + 1}" } ?: "Measurement ${i + 1}",
                            mm = Math.round(len).toDouble(), fromAr = true)
                    })
                },
                enabled = snapshot.segmentLengthsMm.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save ${snapshot.segmentLengthsMm.size} measurement(s)") }
        }
    }

    askLabelFor?.let { idx ->
        AlertDialog(
            onDismissRequest = { askLabelFor = null },
            title = { Text("What did you measure?") },
            text = {
                Column {
                    snapshot.segmentLengthsMm.getOrNull(idx)?.let { Text(it.len(), style = MaterialTheme.typography.headlineSmall) }
                    Spacer(Modifier.height(8.dp))
                    MEASURE_LABELS.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { l ->
                                FilterChip(
                                    selected = labels.getOrNull(idx) == l,
                                    onClick = { if (idx < labels.size) labels[idx] = l; askLabelFor = null },
                                    label = { Text(l) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { askLabelFor = null }) { Text("Skip") } },
        )
    }
}

@Composable
private fun DistanceTag(text: String, x: Float, y: Float) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    with(density) {
        Box(Modifier.offset(x = x.toDp() - 60.dp, y = y.toDp() - 16.dp)) {
            Surface(color = Color.White, shape = RoundedCornerShape(12.dp)) {
                Text(text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
}
