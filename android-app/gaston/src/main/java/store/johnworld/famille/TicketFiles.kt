package store.johnworld.famille

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Receipts as the phone hands them over: a photo just taken, a file picked, or one shared by another app. */
class TicketFiles(private val context: Context) {
    private val authority = "${context.packageName}.tickets"
    private val place get() = File(File(context.cacheDir, "tickets").apply { mkdirs() }, "photo.jpg")

    /** Always the same place, so that it is found again if the app was closed meanwhile. */
    fun photo(): Uri = FileProvider.getUriForFile(context, authority, place)

    fun photoPlace(): Uri { place.delete(); return photo() }

    fun isPhoto(uri: Uri) = uri.authority == authority

    /** Null when it cannot be read. The photo taken for Gaston is erased, whatever happens. */
    fun load(uri: Uri): Ticket? = try {
        val type = context.contentResolver.getType(uri)
        when {
            type == "application/pdf" -> open(uri) { Ticket(it.readNBytesOrLess(MAX_TICKET_BYTES + 1), type) }
            type?.startsWith("image/") == true -> picture(uri)
            else -> null
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } finally {
        if (isPhoto(uri)) place.delete()
    }

    /** Drawn again as a plain JPEG: lighter, upright, and without the place and date the phone writes in photos. */
    private fun picture(uri: Uri): Ticket? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(uri) { BitmapFactory.decodeStream(it, null, size) }
        if (size.outWidth <= 0 || size.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = reduction(size.outWidth, size.outHeight) }
        val opened = open(uri) { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val turn = open(uri) {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        val scale = minOf(1f, PHOTO_SIDE.toFloat() / maxOf(opened.width, opened.height))
        val upright = Bitmap.createBitmap(opened, 0, 0, opened.width, opened.height, Matrix().apply { postScale(scale, scale); postRotate(turn) }, true)
        for (quality in listOf(85, 60, 40)) {
            val bytes = ByteArrayOutputStream().also { upright.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            if (bytes.size <= MAX_TICKET_BYTES) return Ticket(bytes, "image/jpeg")
        }
        return null
    }

    private fun <T> open(uri: Uri, read: (java.io.InputStream) -> T): T? = context.contentResolver.openInputStream(uri)?.use(read)

    private fun java.io.InputStream.readNBytesOrLess(limit: Int): ByteArray {
        val all = ByteArrayOutputStream()
        val part = ByteArray(64 * 1024)
        while (all.size() < limit) {
            val read = read(part, 0, minOf(part.size, limit - all.size()))
            if (read < 0) break
            all.write(part, 0, read)
        }
        return all.toByteArray()
    }

    /**
     * A receipt shared by another app. Only another app's content is accepted: a path, or an address of our own, would
     * make this app read its private files on someone else's behalf.
     */
    fun shared(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
        return uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.substringAfterLast('@')?.startsWith(context.packageName) == false }
    }
}
