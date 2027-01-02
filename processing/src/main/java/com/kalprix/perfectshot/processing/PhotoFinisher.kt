package com.kalprix.perfectshot.processing

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.media.MediaCodecList
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.heifwriter.HeifWriter
import com.kalprix.perfectshot.settings.Look
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A change to make to a photo before it is saved. [name] is written into the file, so its origin stays clear. */
class Edit(val name: String, val change: (Bitmap) -> Unit)

/** The saved photo, and what had to be left out if something went wrong. */
class Finished(val uri: Uri?, val problem: String?)

/**
 * Gives a photo its look and file type, then adds it to the gallery. The camera's own file waits
 * in a private folder until that has worked, so a photo is never lost halfway.
 */
class PhotoFinisher(context: Context) {
    private val context = context.applicationContext
    private val waiting get() = File(context.filesDir, "unfinished").apply { mkdirs() }

    fun newFile(stamp: String) = File(waiting, "PerfectShot_$stamp.jpg")

    /** Runs even if the screen closes meanwhile. [onDone] is called on the main thread. */
    fun finish(source: File, look: Look, heic: Boolean, edit: Edit? = null, onDone: (Finished) -> Unit) {
        background.launch {
            val done = oneAtATime.withLock { withContext(Dispatchers.Default) { work(source, look, heic, edit) } }
            onDone(done)
        }
    }

    /** Where photos that will become one are kept until they are merged. */
    fun frameFile(stamp: String, number: Int) = File(File(context.cacheDir, "stack").apply { mkdirs() }, "$stamp-$number.jpg")

    /** Merges [frames] into one photo and saves it. The frames are deleted afterwards. */
    fun finishStack(frames: List<File>, stamp: String, look: Look, name: String, wish: ToneWish, onDone: (Finished) -> Unit) {
        background.launch {
            val done = oneAtATime.withLock {
                withContext(Dispatchers.Default) {
                    try {
                        // Later photos are often shakier, as the hand tires, so only the first few are compared.
                        val best = runCatching { PhotoStack.sharpest(frames.take(4)) }.getOrDefault(frames.first())
                        val source = newFile(stamp)
                        if (!best.renameTo(source)) best.copyTo(source, overwrite = true)
                        val others = frames - best
                        work(source, look, heic = false, Edit("$name, ${frames.size} photos merged") { PhotoStack.merge(it, others, wish) })
                    } catch (e: Exception) {
                        Log.e("PerfectShot", "Merging failed", e)
                        Finished(null, null)
                    } finally {
                        frames.forEach(File::delete)
                    }
                }
            }
            onDone(done)
        }
    }

    /** Saves photos left over from a crash or a dead battery, just as the camera took them. */
    fun rescue() {
        background.launch(Dispatchers.IO) {
            oneAtATime.withLock {
                waiting.listFiles().orEmpty().filter { it.name.endsWith(".jpg") && it.length() > 0 }.forEach {
                    if (System.currentTimeMillis() - it.lastModified() > 60_000 && addToGallery(it, heic = false) != null) it.delete()
                }
            }
        }
    }

    private fun work(source: File, look: Look, heic: Boolean, edit: Edit? = null): Finished {
        val made = File(context.cacheDir, source.nameWithoutExtension + if (heic) ".heic" else "-look.jpg")
        try {
            fun read() = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inMutable = true })
                ?: throw IOException("The photo could not be read")
            var photo = read()
            var problem: String? = null
            if (edit != null) {
                val went = runCatching { edit.change(photo) }.onFailure { Log.e("PerfectShot", "${edit.name} failed", it) }
                if (went.isFailure) {
                    // It may have been half done, so start again from the camera's own photo.
                    photo.recycle()
                    photo = read()
                    problem = "Your phone couldn't merge the photos, so the best single one was saved"
                }
            }
            if (!look.untouched) PhotoLook.apply(photo, look)
            if (heic) writeHeic(photo, source, made) else writeJpeg(photo, source, made, edit?.name.takeIf { problem == null })
            photo.recycle()
            val uri = addToGallery(made, heic, source.nameWithoutExtension) ?: throw IOException("The gallery refused the photo")
            source.delete()
            return Finished(uri, problem)
        } catch (e: Exception) {
            Log.e("PerfectShot", "Finishing failed", e)
        } catch (e: OutOfMemoryError) {
            Log.e("PerfectShot", "Not enough memory to finish", e)
        } finally {
            made.delete()
        }
        // Better a plain photo than none.
        val plain = addToGallery(source, heic = false)
        if (plain != null) source.delete()
        return Finished(plain, if (heic) "Saved as a plain JPEG instead" else "Saved without the look")
    }

    private fun writeJpeg(photo: Bitmap, source: File, made: File, note: String?) {
        made.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 97, it) }
        copyDetails(ExifInterface(source), ExifInterface(made), upright = false, note)
    }

    private fun writeHeic(photo: Bitmap, source: File, made: File) {
        val details = ExifInterface(source)
        val writer = HeifWriter.Builder(made.path, photo.width, photo.height, HeifWriter.INPUT_MODE_BITMAP)
            .setQuality(95)
            .setRotation(details.rotationDegrees)
            .build()
        writer.use {
            it.start()
            it.addBitmap(photo)
            exifBlock(details)?.let { block -> it.addExifData(0, block, 0, block.size) }
            it.stop(30_000)
        }
    }

    /** HEIC stores camera details in the same form as JPEG, so a tiny JPEG is used to build them. */
    private fun exifBlock(details: ExifInterface): ByteArray? {
        val small = File(context.cacheDir, "details.jpg")
        try {
            small.outputStream().use {
                Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 50, it)
            }
            copyDetails(details, ExifInterface(small), upright = true)
            return findExif(small.readBytes())
        } finally {
            small.delete()
        }
    }

    private fun copyDetails(from: ExifInterface, to: ExifInterface, upright: Boolean, note: String? = null) {
        for (tag in DETAILS) from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
        if (upright) to.setAttribute(ExifInterface.TAG_ORIENTATION, "1")
        to.setAttribute(ExifInterface.TAG_SOFTWARE, "PerfectShot")
        if (note != null) to.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, note)
        to.saveAttributes()
    }

    private fun addToGallery(file: File, heic: Boolean, name: String = file.nameWithoutExtension): Uri? {
        val resolver = context.contentResolver
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val details = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name + if (heic) ".heic" else ".jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, if (heic) "image/heic" else "image/jpeg")
            if (modern) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/PerfectShot")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        var uri: Uri? = null
        return try {
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, details) ?: return null
            val out = resolver.openOutputStream(uri) ?: throw IOException("No access")
            out.use { target -> file.inputStream().use { it.copyTo(target) } }
            if (modern) resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            uri
        } catch (e: Exception) {
            Log.e("PerfectShot", "Could not add to the gallery", e)
            uri?.let { runCatching { resolver.delete(it, null, null) } }
            null
        }
    }

    companion object {
        private val background = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private val oneAtATime = Mutex()

        /** HEIC needs Android 9 and a video chip that can make it. */
        val canMakeHeic: Boolean by lazy {
            Build.VERSION.SDK_INT >= 28 && runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
                    codec.isEncoder && codec.supportedTypes.any {
                        it.equals("image/vnd.android.heic", true) || it.equals("video/hevc", true)
                    }
                }
            }.getOrDefault(false)
        }

        /** Finds the camera details inside a JPEG, starting with the letters "Exif". */
        internal fun findExif(jpeg: ByteArray): ByteArray? {
            var at = 2
            while (at + 4 < jpeg.size && jpeg[at] == 0xFF.toByte()) {
                val kind = jpeg[at + 1].toInt() and 0xFF
                val length = ((jpeg[at + 2].toInt() and 0xFF) shl 8) or (jpeg[at + 3].toInt() and 0xFF)
                if (kind == 0xE1 && at + 2 + length <= jpeg.size) {
                    val block = jpeg.copyOfRange(at + 4, at + 2 + length)
                    if (block.size > 6 && String(block, 0, 4, Charsets.US_ASCII) == "Exif") return block
                }
                if (kind == 0xDA) return null
                at += 2 + length
            }
            return null
        }

        private val DETAILS = listOf(
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_SENSITIVITY_TYPE, ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_EXPOSURE_MODE,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_APERTURE_VALUE,
            ExifInterface.TAG_BRIGHTNESS_VALUE, ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_FLASH,
            ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_LIGHT_SOURCE, ExifInterface.TAG_SCENE_CAPTURE_TYPE, ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
            ExifInterface.TAG_SUBJECT_DISTANCE, ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        )
    }
}

/** Runs the same colour program as the live view over a whole photo. */
object PhotoLook {
    private const val STRIP = 1024

    /** Changes [photo] in place, a strip at a time to save memory. */
    fun apply(photo: Bitmap, look: Look) {
        val gl = Gl()
        try {
            val limit = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, limit, 0)
            val width = photo.width
            val height = photo.height
            if (width > limit[0] || height > limit[0]) throw GlProblem("The photo is too large for the graphics chip")
            val source = Gl.texture(GLES20.GL_TEXTURE_2D)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, photo, 0)
            Gl.check("Loading the photo")

            val rows = minOf(STRIP, height)
            val result = Gl.texture(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, rows, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null,
            )
            val frame = IntArray(1)
            GLES20.glGenFramebuffers(1, frame, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frame[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, result, 0,
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                throw GlProblem("The graphics chip can't hold this photo")
            }

            val program = LookProgram(live = false)
            val straight = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
            val (x, y) = sharpenStep(width, height)
            val numbers = look.numbers()
            val pixels = ByteBuffer.allocateDirect(width * rows * 4)
            val canvas = Canvas(photo)
            var top = 0
            while (top < height) {
                val count = minOf(rows, height - top)
                // Slides the whole photo past the strip, so every strip lines up exactly.
                GLES20.glViewport(0, -top, width, height)
                program.draw(GLES20.GL_TEXTURE_2D, source, straight, x, y, numbers, null)
                pixels.rewind()
                GLES20.glReadPixels(0, 0, width, count, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                Gl.check("Applying the look")
                pixels.rewind()
                val strip = Bitmap.createBitmap(width, count, Bitmap.Config.ARGB_8888)
                strip.copyPixelsFromBuffer(pixels)
                canvas.drawBitmap(strip, 0f, top.toFloat(), null)
                strip.recycle()
                top += count
            }
        } finally {
            gl.close()
        }
    }
}
