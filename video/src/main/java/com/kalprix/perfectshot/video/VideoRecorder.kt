package com.kalprix.perfectshot.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.core.CameraInfo
import androidx.camera.core.DynamicRange
import androidx.camera.video.ExperimentalAudioApi
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import com.kalprix.perfectshot.audio.SoundDesk
import com.kalprix.perfectshot.settings.SoundShape
import com.kalprix.perfectshot.settings.VideoCodec
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Where sound comes from. Without a [desk] it is recorded as it is, which is the most reliable way. */
class SoundPlan(val source: Int, val shape: SoundShape, val stereo: Boolean, val desk: SoundDesk?)

/** Records video to the gallery. */
class VideoRecorder(context: Context) {
    private val context = context.applicationContext
    private var recording: Recording? = null

    private var lapse: LapseRecorder? = null
    private var endLapse: (() -> Unit)? = null

    val isRecording: Boolean get() = recording != null || lapse != null

    fun hasSoundPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Which sizes can be recorded with each codec, and whether the camera can steady them. */
    fun abilities(info: CameraInfo): Pair<Map<VideoCodec, Set<VideoSize>>, Boolean> {
        var steady = false
        val sizes = VideoCodec.entries.associateWith { codec ->
            runCatching {
                val able = Recorder.getVideoCapabilities(info, codec.type) ?: return@runCatching emptySet<VideoSize>()
                steady = steady || able.isStabilizationSupported
                able.getSupportedQualities(DynamicRange.SDR).mapNotNull { quality ->
                    QUALITIES.entries.firstOrNull { it.value == quality }?.key
                }.toSet()
            }.getOrDefault(emptySet())
        }
        return sizes to steady
    }

    /** [holdRate] is false when the camera can only keep the frame rate with a hand-set exposure. */
    @OptIn(ExperimentalAudioApi::class)
    fun newUseCase(video: VideoSettings, holdRate: Boolean, sound: SoundPlan): VideoCapture<Recorder> {
        val quality = QUALITIES[video.size] ?: Quality.FHD
        val making = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(quality)),
            )
            .setVideoMimeType(video.codec.type)
            .setTargetVideoEncodingBitRate(bitRate(video))
            // Left alone, some phones record video with the narrow sound meant for phone calls.
            .setAudioMimeType(MediaFormat.MIMETYPE_AUDIO_AAC)
            .setTargetAudioSampleRate(48_000)
        if (sound.source != MediaRecorder.AudioSource.CAMCORDER) useSource(making, sound.source)
        if (sound.stereo) making.setTargetAudioChannelCount(2)
        if (sound.desk != null) {
            making.setAudioProcessors(listOf(SoundProcessor(sound.desk, sound.shape)))
        }
        val recorder = making.build()
        val builder = VideoCapture.Builder(recorder)
        if (holdRate) builder.setTargetFrameRate(Range(video.fps, video.fps))
        if (video.steady.electronic) builder.setVideoStabilizationEnabled(true)
        return builder.build()
    }

    /**
     * CameraX has no public way yet to record from a plugged-in microphone. This setting exists but
     * is meant for its own use, so it is only touched when such a microphone is wanted, and has to
     * be checked again whenever CameraX is updated.
     */
    @SuppressLint("RestrictedApi", "WrongConstant")
    private fun useSource(making: Recorder.Builder, source: Int) {
        making.setAudioSource(source)
    }

    /**
     * Starts a silent time-lapse and returns where to draw its frames, or null if it can't start.
     * [onStop] must stop the drawing, and then call [finishLapse].
     */
    fun startLapse(width: Int, height: Int, bitsPerSecond: Int, turn: Int, onStop: () -> Unit): Surface? {
        val made = LapseRecorder.start(context, newName(), width, height, bitsPerSecond, turn) ?: return null
        lapse = made
        endLapse = onStop
        return made.surface
    }

    fun finishLapse(onFinished: (Uri?) -> Unit) {
        lapse?.finish {
            lapse = null
            onFinished(it)
        }
    }

    private fun newName() = "PerfectShot_${SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())}.mp4"

    /** Slow motion this phone can really record: the camera and the encoder both have to agree. */
    fun highSpeedSizes(info: CameraInfo): Set<VideoSize> = runCatching {
        val able = Recorder.getHighSpeedVideoCapabilities(info) ?: return@runCatching emptySet<VideoSize>()
        able.getSupportedQualities(DynamicRange.SDR).mapNotNull { q -> QUALITIES.entries.firstOrNull { it.value == q }?.key }.toSet()
    }.getOrDefault(emptySet())

    fun newSlowUseCase(video: VideoSettings): VideoCapture<Recorder> {
        val quality = QUALITIES.getValue(video.size)
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(quality))
            .setTargetVideoEncodingBitRate(bitRate(video))
            .build()
        return VideoCapture.withOutput(recorder)
    }

    fun pause() {
        recording?.pause()
    }

    fun resume() {
        recording?.resume()
    }

    /**
     * [onFinished] always runs once: with the saved video, or null if nothing could be kept.
     * A recording cut short, such as by leaving the app, is still saved up to that point.
     */
    @SuppressLint("MissingPermission") // Sound is only switched on when it has been allowed.
    fun start(video: VideoCapture<Recorder>, withSound: Boolean, onSeconds: (Int) -> Unit, onLevel: (Double) -> Unit, onPaused: (Boolean) -> Unit, onFinished: (Uri?) -> Unit) {
        val details = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, newName())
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
            .apply { if (withSound && hasSoundPermission()) withAudioEnabled() }
            .start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Status -> {
                        onSeconds((event.recordingStats.recordedDurationNanos / 1_000_000_000).toInt())
                        onLevel(event.recordingStats.audioStats.audioAmplitude)
                    }
                    is VideoRecordEvent.Pause -> onPaused(true)
                    is VideoRecordEvent.Resume -> onPaused(false)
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
        endLapse?.invoke()
        endLapse = null
        recording?.stop()
    }

    /** How much shorter the sound of a saved video is than its picture, or 0 when it has no sound. */
    fun missingSoundMs(video: Uri): Long {
        val reader = MediaExtractor()
        return try {
            reader.setDataSource(context, video, null)
            val lengths = (0 until reader.trackCount).map(reader::getTrackFormat).associate {
                it.getString(MediaFormat.KEY_MIME).orEmpty().substringBefore('/') to it.getLong(MediaFormat.KEY_DURATION) / 1000
            }
            val sound = lengths["audio"]
            val picture = lengths["video"]
            if (sound == null || picture == null) 0 else maxOf(0, picture - sound)
        } catch (e: java.io.IOException) {
            0
        } catch (e: RuntimeException) {
            0
        } finally {
            reader.release()
        }
    }

    private companion object {
        val QUALITIES = mapOf(
            VideoSize.HD to Quality.HD,
            VideoSize.FHD to Quality.FHD,
            VideoSize.QHD to Quality.QHD,
            VideoSize.UHD to Quality.UHD,
        )
    }
}
