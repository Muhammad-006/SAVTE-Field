package pk.savte.field.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.UUID

/** Photos waiting to be sent. They live in the app's private storage, never in the shared gallery. */
object PhotoFiles {
    private const val MAX_SIDE = 1600

    fun temporary(context: Context) = File(context.cacheDir, "capture-${UUID.randomUUID()}.jpg")

    /** Copies the picture in upright and at a sensible size. Re-encoding also drops where it was taken. */
    fun keep(context: Context, uri: Uri): String? = runCatching {
        fun open() = context.contentResolver.openInputStream(uri)!!
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, size) }
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val raw = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
        val turn = open().use { ExifInterface(it).rotationDegrees }
        val shrink = minOf(1f, MAX_SIDE.toFloat() / maxOf(raw.width, raw.height))
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postScale(shrink, shrink); postRotate(turn.toFloat()) }, true)
        val folder = File(context.filesDir, "photos").apply { mkdirs() }
        val file = File(folder, "${UUID.randomUUID()}.jpg")
        file.outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        if (uri.scheme == "file") uri.path?.let { File(it).delete() }
        file.path
    }.getOrNull()

    fun clear(context: Context) {
        File(context.filesDir, "photos").deleteRecursively()
    }
}
