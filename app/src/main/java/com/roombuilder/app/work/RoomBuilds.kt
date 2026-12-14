package com.roombuilder.app.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.roombuilder.app.MainActivity
import com.roombuilder.app.R
import com.roombuilder.app.data.PhotoStore
import com.roombuilder.app.data.ProjectStore
import com.roombuilder.app.engine.Inpaint
import com.roombuilder.app.model.Json
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.RoomSettings
import com.roombuilder.app.render.RoomSetup
import com.roombuilder.app.render.SourcePixels
import com.roombuilder.app.render.SurfaceTexture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * The 3D room's textures are built in the background, as a WorkManager job, so it carries on while
 * the user does other things on the phone; a notification says when it's ready. Results are kept on
 * disk per project, under a key made from everything they depend on, so a room already built opens
 * at once.
 */
object RoomBuilds {
    /** A build for one project: which [key] it's for, and whether it's still going. */
    data class Status(val key: String, val running: Boolean, val failed: Boolean = false)

    private val _state = MutableStateFlow<Map<String, Status>>(emptyMap())
    /** By project id. */
    val state: StateFlow<Map<String, Status>> = _state

    /** Whether one of the app's screens is showing; when it isn't, a finished build sends a notification. */
    @Volatile var appVisible = false

    /** The latest textures built in this process, so the view needn't read them back from disk. */
    private val recent = object : LinkedHashMap<String, List<SurfaceTexture>>(4, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<SurfaceTexture>>?) = size > 2
    }

    // bump when the textures come out differently for the same inputs
    private const val VERSION = 1
    const val CHANNEL_READY = "room_ready"
    private const val CHANNEL_WORK = "room_building"
    const val EXTRA_PROJECT = "openRoomProject"

    /** Everything the textures depend on: the room, and each photo used with its reference and erasing. */
    fun key(projectId: String, room: RoomSettings, sheets: List<PhotoSheet>): String {
        val text = buildString {
            append(VERSION).append('|').append(projectId).append('|')
            append(roomJson(room)).append('|')
            sheets.forEach { append(Json.photo(it).toString()).append('|') }
        }
        return MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun dir(ctx: Context, projectId: String) = File(ctx.filesDir, "rooms/$projectId")

    /** The textures for [key], if they've been built: from memory, or from disk. */
    fun load(ctx: Context, projectId: String, key: String): List<SurfaceTexture>? {
        synchronized(recent) { recent[key]?.let { return it } }
        val d = File(dir(ctx, projectId), key)
        val meta = File(d, "meta.txt").takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() } ?: return null
        return runCatching {
            meta.mapIndexed { i, line ->
                val (shown, source) = line.split(' ')
                val bm = BitmapFactory.decodeFile(File(d, "$i.jpg").path) ?: error("missing")
                SurfaceTexture(bm, shown.toFloat(), source.toInt())
            }
        }.getOrNull()?.also { t -> synchronized(recent) { recent[key] = t } }
    }

    /** Starts building the textures for [room] in the background, in place of any build already going for the project. */
    fun start(ctx: Context, projectId: String, key: String, room: RoomSettings) {
        _state.update { it + (projectId to Status(key, running = true)) }
        val req = OneTimeWorkRequestBuilder<RoomBuildWorker>()
            .setInputData(workDataOf("project" to projectId, "key" to key, "room" to roomJson(room).toString()))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("room-$projectId", ExistingWorkPolicy.REPLACE, req)
    }

    /** The build itself: the photos straightened onto each surface and grown over the rest, saved for later. */
    internal suspend fun build(ctx: Context, projectId: String, key: String, room: RoomSettings): Boolean = withContext(Dispatchers.Default) {
        val project = ProjectStore(ctx).list().firstOrNull { it.id == projectId } ?: return@withContext false
        val plan = project.plan ?: return@withContext false
        val (scene, sheets) = RoomSetup.scene(project, plan, room) ?: return@withContext false
        val photos = PhotoStore(ctx)
        val pix = sheets.map { s -> photos.load(s)?.let { sourcePixels(it, s) } }
        val textures = scene.buildTextures(pix)
        // replaced by a newer build meanwhile: don't write over it
        coroutineContext.ensureActive()
        // written beside, then moved into place, so a half-written set is never read
        val root = dir(ctx, projectId)
        val tmp = File(root, "$key.tmp").apply { deleteRecursively(); mkdirs() }
        textures.forEachIndexed { i, t -> File(tmp, "$i.jpg").outputStream().use { t.bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) } }
        File(tmp, "meta.txt").writeText(textures.joinToString("\n") { "${it.photographed} ${it.source}" })
        // only the latest room is kept per project
        // (another build's .tmp may be in progress: leave it)
        root.listFiles()?.filter { !it.name.endsWith(".tmp") }?.forEach { it.deleteRecursively() }
        tmp.renameTo(File(root, key))
        synchronized(recent) { recent[key] = textures }
        true
    }

    internal fun finished(ctx: Context, projectId: String, key: String, ok: Boolean) {
        _state.update { m ->
            // a newer build may have replaced this one meanwhile
            if (m[projectId]?.key == key) m + (projectId to Status(key, running = false, failed = !ok)) else m
        }
        if (ok && !appVisible) notifyReady(ctx, projectId)
    }

    /** A photo's pixels for the room's textures, with the erased parts marked. Off the main thread. */
    fun sourcePixels(bm: Bitmap, s: PhotoSheet): SourcePixels {
        val w = bm.width; val h = bm.height
        val px = IntArray(w * h); bm.getPixels(px, 0, w, 0, 0, w, h)
        val k = w.toFloat() / s.w
        return SourcePixels(px, w, h, k, if (s.erase.isEmpty()) null else Inpaint.mask(s.erase, w, h, k))
    }

    fun roomJson(r: RoomSettings): JSONObject = (Json.project(com.roombuilder.app.model.Project(id = "", room = r)).getJSONObject("room"))

    fun roomFrom(j: String): RoomSettings? = runCatching {
        Json.project(JSONObject().put("id", "").put("room", JSONObject(j))).room
    }.getOrNull()

    // ---------------- notifications ----------------

    fun canNotify(ctx: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private fun channels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_READY, "3D room ready", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "When a 3D room you started building is ready to look at" })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_WORK, "Building a 3D room", NotificationManager.IMPORTANCE_LOW)
            .apply { description = "Shown while a 3D room is being built" })
    }

    private fun notifyReady(ctx: Context, projectId: String) {
        if (!canNotify(ctx)) return
        channels(ctx)
        val name = ProjectStore(ctx).list().firstOrNull { it.id == projectId }?.name ?: "Your project"
        val open = Intent(ctx, MainActivity::class.java).putExtra(EXTRA_PROJECT, projectId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(ctx, projectId.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL_READY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Your 3D room is ready")
            .setContentText("$name: tap to see the build standing in your room.")
            .setContentIntent(pi).setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(projectId.hashCode(), n) }
    }

    /** For older phones, where a quick background job runs as a foreground service with a notification. */
    internal fun workingInfo(ctx: Context): ForegroundInfo {
        channels(ctx)
        val n = NotificationCompat.Builder(ctx, CHANNEL_WORK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Building your 3D room…")
            .setOngoing(true).setSilent(true)
            .build()
        return ForegroundInfo(0x3D, n)
    }
}

class RoomBuildWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val project = inputData.getString("project") ?: return Result.failure()
        val key = inputData.getString("key") ?: return Result.failure()
        val room = inputData.getString("room")?.let { RoomBuilds.roomFrom(it) } ?: return Result.failure()
        val ok = runCatching { RoomBuilds.build(applicationContext, project, key, room) }.getOrDefault(false)
        RoomBuilds.finished(applicationContext, project, key, ok)
        return if (ok) Result.success() else Result.failure()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = RoomBuilds.workingInfo(applicationContext)
}
