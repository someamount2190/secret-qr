package com.secretqr.app.qr

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Saving and sharing generated QR page images.
 *
 *  - [saveToGallery] writes each page as a PNG into Pictures/SecretQR via MediaStore.
 *    On API 29+ no permission is needed; on older devices WRITE_EXTERNAL_STORAGE is required
 *    (declared with maxSdkVersion=28 and requested by the UI before calling this).
 *  - [shareImages] writes the pages to cache and hands them to the system share sheet as
 *    image/png attachments through a FileProvider.
 */
object QrFiles {

    private const val AUTHORITY = "com.secretqr.app.fileprovider"
    private const val ALBUM = "SecretQR"

    /** Save [bitmaps] to the device gallery. Returns the number of images written. */
    suspend fun saveToGallery(context: Context, bitmaps: List<Bitmap>): Int =
        withContext(Dispatchers.IO) {
            val stamp = System.currentTimeMillis()
            var saved = 0
            bitmaps.forEachIndexed { i, bmp ->
                val name = "secretqr_${stamp}_p${i + 1}.png"
                if (saveOne(context, bmp, name)) saved++
            }
            saved
        }

    private fun saveOne(context: Context, bmp: Bitmap, name: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/" + ALBUM,
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        try {
            resolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: return false
        } catch (_: Exception) {
            // Write failed partway — roll back the pending MediaStore row so we don't leave an
            // empty/half-written image in the gallery, and report this page as not saved.
            resolver.delete(uri, null, null)
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return true
    }

    /**
     * Write [bitmaps] to the app cache and launch a share-sheet with them attached as PNG images.
     * The intent is started on the thread that resumes this call (the UI calls it from a main-scope
     * coroutine), after the file writes complete on the IO dispatcher.
     */
    suspend fun shareImages(context: Context, bitmaps: List<Bitmap>) {
        val uris = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "shared_qr").apply {
                mkdirs()
                // Drop any previously shared images so the cache doesn't grow unbounded.
                listFiles()?.forEach { it.delete() }
            }
            val stamp = System.currentTimeMillis()
            ArrayList<Uri>(bitmaps.size).apply {
                bitmaps.forEachIndexed { i, bmp ->
                    val f = File(dir, "secretqr_${stamp}_p${i + 1}.png")
                    FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    add(FileProvider.getUriForFile(context, AUTHORITY, f))
                }
            }
        }
        if (uris.isEmpty()) return
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/png"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }.apply { addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        context.startActivity(Intent.createChooser(intent, "Share Secret QR"))
    }
}
