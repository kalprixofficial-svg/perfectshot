package com.kalprix.perfectshot.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Records standard video to the gallery. */
class VideoRecorder(context: Context) {
    private val context = context.applicationContext
    private var recording: Recording? = null

    val isRecording: Boolean get() = recording != null

    fun hasSoundPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun newUseCase(): VideoCapture<Recorder> = VideoCapture.withOutput(
        Recorder.Builder()
            .setQualitySelector(
                QualitySelector.fromOrderedList(
                    listOf(Quality.FHD, Quality.HD, Quality.SD),
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD),
                ),
            )
            .build(),
    )

    /**
     * [onFinished] always runs once: with the saved video, or null if nothing could be kept.
     * A recording cut short, such as by leaving the app, is still saved up to that point.
     */
    @SuppressLint("MissingPermission") // Sound is only switched on when it has been allowed.
    fun start(video: VideoCapture<Recorder>, onSeconds: (Int) -> Unit, onFinished: (Uri?) -> Unit) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val details = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "PerfectShot_$stamp.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/PerfectShot")
            }
        }
        val output = MediaStoreOutputOptions
            .Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(details)
            .build()
        recording = video.output.prepareRecording(context, output)
            .apply { if (hasSoundPermission()) withAudioEnabled() }
            .start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Status ->
                        onSeconds((event.recordingStats.recordedDurationNanos / 1_000_000_000).toInt())
                    is VideoRecordEvent.Finalize -> {
                        recording = null
                        if (event.hasError()) {
                            Log.w("PerfectShot", "Recording ended early: error ${event.error}", event.cause)
                        }
                        val saved = event.outputResults.outputUri
                        val kept = event.recordingStats.numBytesRecorded > 0 && saved != Uri.EMPTY &&
                            event.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA
                        onFinished(if (kept) saved else null)
                    }
                }
            }
    }

    fun stop() {
        recording?.stop()
    }
}
