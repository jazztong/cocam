package io.github.jazztong.cocam

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import java.io.IOException

/** The CoCam album in the phone's gallery. */
class PhotoStore(context: Context) {
    val resolver = context.contentResolver
    val album: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun details() = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "CoCam_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/CoCam")
    }

    fun save(photo: Bitmap): Uri {
        val details = details().apply { put(MediaStore.Images.Media.IS_PENDING, 1) }
        val uri = resolver.insert(album, details) ?: throw IOException("No storage")
        try {
            val written = resolver.openOutputStream(uri)?.use { photo.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            if (written != true) throw IOException("Could not write")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun thumbnail(uri: Uri): Bitmap? = try {
        resolver.loadThumbnail(uri, Size(192, 192), null)
    } catch (_: IOException) {
        null
    }
}
