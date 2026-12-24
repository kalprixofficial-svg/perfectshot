package com.kalprix.perfectshot.camera

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Size
import androidx.camera.core.ImageCapture
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where photos go: the phone's own gallery, in an album called PerfectShot. */
object PhotoStore {
    fun newStamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    /** A RAW photo and its JPEG share a [stamp], so they sit together in the gallery. */
    fun newPhoto(
        resolver: ContentResolver,
        raw: Boolean = false,
        stamp: String = newStamp(),
    ): ImageCapture.OutputFileOptions {
        val details = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "PerfectShot_$stamp.${if (raw) "dng" else "jpg"}")
            put(MediaStore.MediaColumns.MIME_TYPE, if (raw) "image/x-adobe-dng" else "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/PerfectShot")
            }
        }
        return ImageCapture.OutputFileOptions.Builder(
            resolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            details,
        ).build()
    }

    /** The newest photo or video taken with this app that is still in the gallery. */
    suspend fun latest(context: Context): Uri? = withContext(Dispatchers.IO) {
        listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .mapNotNull { album -> runCatching { newestIn(context, album) }.getOrNull() }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun newestIn(context: Context, album: Uri): Pair<Uri, Long>? = context.contentResolver.query(
        album,
        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED),
        "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
        arrayOf("PerfectShot_%"),
        "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC",
    )?.use { rows ->
        if (rows.moveToFirst()) ContentUris.withAppendedId(album, rows.getLong(0)) to rows.getLong(1) else null
    }

    fun freeBytes(): Long = runCatching {
        StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    /** A small preview of a saved photo, or null if the phone can't make one. */
    suspend fun thumbnail(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(uri, Size(256, 256), null)
            } else {
                val resolver = context.contentResolver
                val id = requireNotNull(uri.lastPathSegment).toLong()
                @Suppress("DEPRECATION")
                if (resolver.getType(uri).orEmpty().startsWith("video")) {
                    MediaStore.Video.Thumbnails.getThumbnail(resolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                } else {
                    MediaStore.Images.Thumbnails.getThumbnail(resolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
                }
            }
        }.getOrNull()
    }
}
