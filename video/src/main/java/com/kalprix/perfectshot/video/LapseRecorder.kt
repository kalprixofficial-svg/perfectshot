package com.kalprix.perfectshot.video

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.Surface

/**
 * Saves a silent video from frames that are drawn onto its [surface]. CameraX only records in
 * real time, so a time-lapse needs its own recorder.
 */
class LapseRecorder private constructor(
    private val context: Context,
    private val codec: MediaCodec,
    private val muxer: MediaMuxer,
    private val file: ParcelFileDescriptor,
    private val uri: Uri,
    val surface: Surface,
) {
    @Volatile private var ending = false
    private var frames = 0
    private var onSaved: (Uri?) -> Unit = {}

    private val writer = Thread({
        val good = try {
            write()
            frames > 0
        } catch (e: RuntimeException) {
            Log.e("PerfectShot", "The time-lapse stopped early", e)
            false
        }
        val kept = close() && good
        if (kept) {
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
        } else {
            context.contentResolver.delete(uri, null, null)
        }
        Log.i("PerfectShot", "Time-lapse finished with $frames frames, kept: $kept")
        Handler(Looper.getMainLooper()).post { onSaved(uri.takeIf { kept }) }
    }, "time-lapse")

    /** Call once nothing more will be drawn. [saved] always runs once, on the main thread. */
    fun finish(saved: (Uri?) -> Unit) {
        onSaved = saved
        ending = true
        runCatching { codec.signalEndOfInputStream() }
    }

    private fun write() {
        val info = MediaCodec.BufferInfo()
        var track = -1
        var waited = 0
        while (true) {
            val i = codec.dequeueOutputBuffer(info, 50_000)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
            } else if (i >= 0) {
                waited = 0
                val part = codec.getOutputBuffer(i)
                val setup = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (part != null && info.size > 0 && !setup && track >= 0) {
                    muxer.writeSampleData(track, part, info)
                    frames++
                }
                codec.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            } else if (ending && ++waited > 100) {
                Log.w("PerfectShot", "The encoder never said it was done")
                return
            }
        }
    }

    private fun close(): Boolean {
        runCatching { codec.stop() }
        codec.release()
        surface.release()
        val whole = runCatching { muxer.stop() }.isSuccess
        runCatching { muxer.release() }
        runCatching { file.close() }
        return whole
    }

    companion object {
        /** [turn] is how far players must turn the picture clockwise. Null if this phone can't do it. */
        fun start(context: Context, name: String, width: Int, height: Int, bitsPerSecond: Int, turn: Int): LapseRecorder? {
            val details = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/PerfectShot")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            var uri: Uri? = null
            var codec: MediaCodec? = null
            var file: ParcelFileDescriptor? = null
            return try {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitsPerSecond)
                    setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = codec.createInputSurface()
                codec.start()
                uri = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, details))
                file = checkNotNull(resolver.openFileDescriptor(uri, "rw"))
                val muxer = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer.setOrientationHint(turn)
                LapseRecorder(context, codec, muxer, file, uri, surface).also { it.writer.start() }
            } catch (e: Exception) {
                Log.e("PerfectShot", "A time-lapse can't start", e)
                codec?.release()
                file?.close()
                uri?.let { resolver.delete(it, null, null) }
                null
            }
        }
    }
}
