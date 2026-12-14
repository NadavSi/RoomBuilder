package com.roombuilder.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.roombuilder.app.engine.CameraPose
import com.roombuilder.app.engine.PaperFinder
import com.roombuilder.app.engine.PhotoMath
import com.roombuilder.app.model.Inspiration
import com.roombuilder.app.model.P2
import com.roombuilder.app.model.PhotoRef
import com.roombuilder.app.model.Surface
import com.roombuilder.app.model.PhotoSheet
import com.roombuilder.app.model.RefKind
import com.roombuilder.app.model.Units
import com.roombuilder.app.model.mm
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.max

/** Photos live in app-private storage, re-encoded upright at most [MAX_SIDE] px on the long edge. */
class PhotoStore(private val context: Context) {
    private val dir = File(context.filesDir, "photos").apply { mkdirs() }

    /** Where the camera app writes a new picture before it's imported. */
    fun captureUri(): Uri {
        val f = File(File(context.cacheDir, "capture").apply { mkdirs() }, "capture.jpg")
        f.delete()
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    }

    fun file(s: PhotoSheet) = File(dir, s.file)

    /** Decodes, turns upright (EXIF), scales down and saves a copy. Call off the main thread. */
    fun import(uri: Uri): PhotoSheet {
        val (upright, focal35) = decodeUpright(uri)
        val name = "${UUID.randomUUID()}.jpg"
        File(dir, name).outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val paper = runCatching { findPaper(upright) }.getOrNull()
        val sheet = PhotoSheet(file = name, w = upright.width, h = upright.height, focal35 = focal35)
            .let { s -> paper?.let { s.copy(ref = guessSurface(s, it), refFound = true) } ?: s }
        upright.recycle()
        return sheet
    }

    /** An inspiration picture: kept like a photo, but nothing is looked for in it. Call off the main thread. */
    fun importInspiration(uri: Uri): Inspiration {
        val (upright, _) = decodeUpright(uri)
        val name = "${UUID.randomUUID()}.jpg"
        File(dir, name).outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return Inspiration(file = name, w = upright.width, h = upright.height).also { upright.recycle() }
    }

    fun load(i: Inspiration): Bitmap? = BitmapFactory.decodeFile(File(dir, i.file).path)
    fun delete(i: Inspiration) { File(dir, i.file).delete() }
    /** The saved JPEG as it is: already upright and no bigger than [MAX_SIDE]. */
    fun jpeg(i: Inspiration): ByteArray? = File(dir, i.file).takeIf { it.exists() }?.readBytes()

    /** The picture upright (EXIF), at most [MAX_SIDE] on its long side, and its lens as a 35 mm equivalent. */
    private fun decodeUpright(uri: Uri): Pair<Bitmap, Double?> {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // decodeStream returns null when only reading bounds; it's the stream that must not be null
        val stream = cr.openInputStream(uri) ?: throw IOException("Couldn't open that picture.")
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("That file isn't a picture I can read.")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val raw = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IOException("Couldn't decode that picture.")
        val exif = runCatching { cr.openInputStream(uri)?.use { ExifInterface(it) } }.getOrNull()
        val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            ?: ExifInterface.ORIENTATION_NORMAL
        // the lens as a 35 mm equivalent: with the reference rectangle it fixes where the camera stood
        val focal35 = exif?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)?.takeIf { it in 8..300 }?.toDouble()

        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        val scale = MAX_SIDE.toFloat() / max(raw.width, raw.height)
        if (scale < 1f) m.postScale(scale, scale)
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (upright !== raw) raw.recycle()
        return upright to focal35
    }

    /** An A4 sheet in the photo, if one stands out: corners in the photo's pixels. */
    private fun findPaper(bmp: Bitmap): List<P2>? {
        val k = FIND_SIDE.toFloat() / max(bmp.width, bmp.height)
        val sw = max(1, (bmp.width * k).toInt()); val sh = max(1, (bmp.height * k).toInt())
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (small !== bmp) small.recycle()
        val f = PaperFinder.find(px, sw, sh) ?: return null
        val sx = bmp.width.toFloat() / sw; val sy = bmp.height.toFloat() / sh
        return f.corners.map { P2(it.x * sx, it.y * sy) }
    }

    /**
     * On a wall unless the photo plainly looks down onto it. A phone is held upright, so a wall's
     * face points across the photo while a floor seen at a slant points up it.
     */
    private fun guessSurface(s: PhotoSheet, pts: List<P2>): PhotoRef {
        val wall = PhotoRef(RefKind.RECT, pts, 210.0, 297.0, "A4 sheet", Surface.WALL)
        val toImage = PhotoMath.imageToPlane(wall)?.inverse() ?: return wall
        val pose = CameraPose.from(toImage, s.w, s.h, s.focal35) ?: return wall
        return if (kotlin.math.abs(pose.r3[1]) > 0.6) wall.copy(surface = Surface.FLOOR) else wall
    }

    fun load(s: PhotoSheet): Bitmap? = BitmapFactory.decodeFile(file(s).path)

    fun delete(s: PhotoSheet) { file(s).delete() }

    /**
     * The photo with the reference and every line drawn on and numbered (L1, L2…), so Claude can see
     * exactly what each measurement is. Returns JPEG bytes, or null if the photo is gone.
     */
    fun annotatedJpeg(s: PhotoSheet): ByteArray? {
        val src = load(s) ?: return null
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        src.recycle()
        val c = Canvas(bmp)
        val k = max(bmp.width, bmp.height) / 1000f
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f * k; strokeCap = Paint.Cap.ROUND }
        val halo = Paint(line).apply { color = Color.argb(170, 0, 0, 0); strokeWidth = 8f * k }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f * k; typeface = Typeface.DEFAULT_BOLD; color = Color.WHITE }
        val tag = Paint(Paint.ANTI_ALIAS_FLAG)

        fun label(x: Float, y: Float, s: String, bg: Int) {
            val w = text.measureText(s); val pad = 6f * k
            tag.color = bg
            c.drawRoundRect(RectF(x - w / 2 - pad, y - text.textSize - pad / 2, x + w / 2 + pad, y + pad), 6f * k, 6f * k, tag)
            c.drawText(s, x - w / 2, y - pad / 3, text)
        }

        val cyan = Color.rgb(0, 200, 230)
        s.ref?.let { r ->
            line.color = cyan
            val path = Path().apply {
                moveTo(r.pts[0].x, r.pts[0].y); r.pts.drop(1).forEach { lineTo(it.x, it.y) }
                if (r.kind == RefKind.RECT) close()
            }
            c.drawPath(path, halo); c.drawPath(path, line)
            val cx = r.pts.map { it.x }.average().toFloat(); val cy = r.pts.map { it.y }.average().toFloat()
            label(cx, cy, "REF ${r.name}: " + if (r.kind == RefKind.RECT) "${r.widthMm.mm()}×${r.heightMm.mm()} mm" else "${r.widthMm.mm()} mm",
                Color.argb(210, 0, 120, 140))
        }
        if (s.sketch.isNotEmpty()) {
            val red = Paint(line).apply { color = Color.rgb(229, 72, 77); strokeWidth = 5f * k; strokeJoin = Paint.Join.ROUND }
            val redHalo = Paint(halo).apply { strokeWidth = 9f * k; strokeJoin = Paint.Join.ROUND }
            s.sketch.forEach { st ->
                val path = Path().apply { moveTo(st[0].x, st[0].y); st.drop(1).forEach { lineTo(it.x, it.y) } }
                c.drawPath(path, redHalo); c.drawPath(path, red)
            }
        }
        val amber = Color.rgb(232, 163, 61)
        s.lines.forEachIndexed { i, l ->
            line.color = amber
            c.drawLine(l.a.x, l.a.y, l.b.x, l.b.y, halo)
            c.drawLine(l.a.x, l.a.y, l.b.x, l.b.y, line)
            val m = PhotoMath.measure(s, l)
            val v = m.mm?.let { " ${it.mm()} mm" } ?: ""
            label((l.a.x + l.b.x) / 2, (l.a.y + l.b.y) / 2, "L${i + 1}$v", Color.argb(210, 120, 70, 0))
        }
        // Claude sees at most about 1568 px on the long side; sending more only makes the request bigger
        val k2 = SEND_SIDE.toFloat() / max(bmp.width, bmp.height)
        val send = if (k2 < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k2).toInt(), (bmp.height * k2).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        send.compress(Bitmap.CompressFormat.JPEG, 85, out)
        if (send !== bmp) send.recycle()
        bmp.recycle()
        return out.toByteArray()
    }

    /** Words that go with the annotated photo: what the reference is and what each line measures. */
    fun describe(index: Int, s: PhotoSheet): String = buildString {
        append("Photo ${index + 1}. ")
        val r = s.ref
        when {
            r == null && s.lines.isEmpty() && s.sketch.isEmpty() ->
                append("Nothing marked on it: use it to see the space, its surroundings, obstacles (sockets, pipes, skirting, windows) and style. ")
            r == null -> append("No reference size marked, so lines have no scale – estimate from familiar objects only if you must, and say so. ")
            r.kind == RefKind.RECT -> append("Reference (blue): '${r.name}', a rectangle of ${r.widthMm.mm()}×${r.heightMm.mm()} mm. " +
                "Lengths are perspective-corrected onto that flat surface, so they are reliable only for lines lying on the same surface. ")
            else -> append("Reference (blue): '${r.name}', a line of ${r.widthMm.mm()} mm. Lengths are scaled from it, " +
                "which holds only for lines at a similar distance from the camera and roughly parallel to the photo. ")
        }
        if (s.sketch.isNotEmpty()) append("Red freehand strokes: the user's rough sketch of the build they want, drawn where it should go. " +
            "Follow its overall shape and layout (sections, shelves, doors, drawers, openings) and its rough proportions; " +
            "take sizes from the measurements, never by scaling the sketch. ")
        if (s.lines.isEmpty()) append("No lines drawn.")
        s.lines.forEachIndexed { i, l ->
            val m = PhotoMath.measure(s, l)
            append("\n- L${i + 1} '${l.label.ifBlank { "unlabelled" }}': ")
            append(m.mm?.let { "${it.mm()} mm (${m.how.text})" } ?: "unknown length (${m.how.text})")
        }
    }

    companion object {
        const val MAX_SIDE = 2048
        /** The size the paper is looked for at: plenty for a sheet, quick on a phone. */
        const val FIND_SIDE = 480
        const val SEND_SIDE = 1568
        /** Photos sent with one planning request; past that only the marked-up ones go. */
        const val MAX_SENT = 20
        /** For on-screen labels in the user's unit. */
        fun shortLen(mm: Double?) = mm?.let { Units.fmt(it) } ?: "?"
    }
}
