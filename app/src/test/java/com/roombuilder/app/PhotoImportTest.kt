package com.roombuilder.app

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.roombuilder.app.data.PhotoStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PhotoImportTest {
    @Test fun importsAPhotoUprightAndScaledDown() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        // a 4000×3000 landscape shot from a phone held upright: EXIF says rotate 90°
        val src = File(ctx.cacheDir, "shot.jpg")
        Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
            .also { b -> src.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
        ExifInterface(src.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString()); saveAttributes()
        }
        val store = PhotoStore(ctx)
        val sheet = store.import(Uri.fromFile(src))
        assertTrue("portrait after rotation: ${sheet.w}x${sheet.h}", sheet.h > sheet.w)
        assertEquals(PhotoStore.MAX_SIDE, sheet.h)
        assertEquals(1536, sheet.w)
        assertTrue(store.file(sheet).length() > 0)
        assertTrue(store.annotatedJpeg(sheet)!!.isNotEmpty())
    }
}
