package com.adasa.camera.processing

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MediaSaver {
    const val ALBUM = "Adasa"
    val RELATIVE_PATH = "${Environment.DIRECTORY_DCIM}/$ALBUM"

    fun newName(prefix: String): String =
        prefix + "_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    fun imageValues(displayName: String, mime: String = "image/jpeg"): ContentValues = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
        put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
    }

    fun videoValues(displayName: String): ContentValues = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/$ALBUM")
    }

    fun encodeJpeg(bitmap: Bitmap, quality: Int = 95): ByteArray =
        ByteArrayOutputStream(bitmap.width * bitmap.height / 3).use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it)
            it.toByteArray()
        }

    /** Writes raw JPEG bytes (optionally with an appended Motion Photo video) to the gallery. */
    fun saveJpegBytes(context: Context, bytes: ByteArray, prefix: String = "ADASA", trailer: File? = null): Uri? {
        val resolver = context.contentResolver
        val values = imageValues(newName(prefix) + ".jpg").apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                trailer?.inputStream()?.use { it.copyTo(out) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
        return uri
    }

    fun saveBitmap(context: Context, bitmap: Bitmap, prefix: String = "ADASA"): Uri? =
        saveJpegBytes(context, encodeJpeg(bitmap), prefix)

    fun savePng(context: Context, bitmap: Bitmap, prefix: String = "ADASA"): Uri? {
        val resolver = context.contentResolver
        val values = imageValues(newName(prefix) + ".png", "image/png").apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
        return uri
    }

    data class Item(val uri: Uri, val isVideo: Boolean, val isLive: Boolean, val name: String, val dateMs: Long)

    /** Lists the media this app created (scoped storage: our own items need no permission). */
    fun listOwn(context: Context): List<Item> {
        val items = mutableListOf<Item>()
        val projection = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.RELATIVE_PATH,
        )
        val sel = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("%$ALBUM%")
        fun query(base: Uri, video: Boolean) {
            context.contentResolver.query(base, projection, sel, args, null)?.use { c ->
                val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nm = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dt = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                while (c.moveToNext()) {
                    val name = c.getString(nm) ?: ""
                    if (name.endsWith(".dng", true)) continue
                    items += Item(
                        ContentUris.withAppendedId(base, c.getLong(id)), video,
                        name.startsWith("MVIMG"), name, c.getLong(dt) * 1000,
                    )
                }
            }
        }
        query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false)
        query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
        return items.sortedByDescending { it.dateMs }
    }
}
