package com.kalprix.perfectshot.camera

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.kalprix.perfectshot.processing.LiveTools
import com.kalprix.perfectshot.scene.Box
import com.kalprix.perfectshot.scene.ColourCast
import com.kalprix.perfectshot.scene.Detections
import com.kalprix.perfectshot.scene.FrameMapper
import com.kalprix.perfectshot.scene.LightMap
import com.kalprix.perfectshot.scene.SubjectDetector
import kotlin.math.abs

private const val COLUMNS = 36
private const val ROWS = 64
private const val MASK_COLUMNS = 90
private const val MASK_ROWS = 160

class SceneFrame(
    val detections: Detections,
    val light: LightMap,
    /** Share of the picture at each of 64 brightness levels, from black to white. */
    val histogram: FloatArray?,
    val tools: ToolMask?,
    /** False when the detectors rested and the subjects are from the look before. */
    val fresh: Boolean,
    val cast: ColourCast?,
)

/**
 * Looks at the live picture about ten times a second on its own background thread. If the phone
 * is slower than that, frames are skipped, so the live view stays smooth.
 */
class SceneAnalyzer(
    private val mirrored: Boolean,
    /** Turn needed to make the picture upright for how the phone is being held. */
    private val uprightTurn: () -> Int,
    /** Shortest time between looks, or null to stop looking, for when the phone is too hot. */
    private val gapMs: () -> Long?,
    /** Shortest time between searches for subjects, which are by far the heaviest part. */
    private val detectGapMs: () -> Long,
    private val wantHistogram: () -> Boolean,
    /** Marks to work out for the screen, or null for none. */
    private val wantTools: () -> LiveTools?,
    private val onFrame: (SceneFrame) -> Unit,
) : ImageAnalysis.Analyzer {
    private val detector get() = SubjectDetector.shared
    private var started = false
    private var lastAt = 0L
    private var failures = 0
    private var detectedAt = 0L
    private var detectTook = 0L
    private var lastFound = Detections()
    private var cast: ColourCast? = null
    private var castAt = 0L

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(image: ImageProxy) {
        image.use { frame ->
            val now = SystemClock.elapsedRealtime()
            val media = frame.image
            val gap = gapMs()
            if (media == null || gap == null || now - lastAt < gap) return
            lastAt = now

            if (!started) detector.startFresh()
            started = true

            val turn = uprightTurn()
            val crop = frame.cropRect
            val w = frame.width.toFloat()
            val h = frame.height.toFloat()
            val mapper = FrameMapper(
                crop = Box(crop.left / w, crop.top / h, crop.right / w, crop.bottom / h),
                screenTurn = frame.imageInfo.rotationDegrees,
                uprightTurn = turn,
                mirrored = mirrored,
            )
            val light = measureLight(frame, mapper)
            val histogram = if (wantHistogram()) histogram(frame) else null
            val tools = wantTools()?.let { mark(frame, mapper, it) }
            val resting = now - detectedAt < restMs()
            val found = if (resting) lastFound else try {
                val picture = testPicture?.let { InputImage.fromBitmap(it, 0) }
                    ?: InputImage.fromMediaImage(media, turn)
                detector.detect(picture, now, mapper::uprightToScreen)
                    .also {
                        failures = 0
                        lastFound = it
                        detectedAt = SystemClock.elapsedRealtime()
                        detectTook = detectedAt - now
                    }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            } catch (e: Exception) {
                // Detection is a bonus: the camera must carry on without it.
                if (failures++ == 0) Log.w("PerfectShot", "Detection failed", e)
                Detections()
            }
            if (now - castAt > 700) {
                castAt = now
                cast = measureCast(frame)
            }
            onFrame(SceneFrame(found, light, histogram, tools, fresh = !resting, cast))
        }
    }

    /** Where detection may rest at all, a slow phone rests longer, so it is never busy with it for long. */
    private fun restMs(): Long {
        val asked = detectGapMs()
        return if (asked == 0L) 0 else maxOf(asked, detectTook * 5)
    }

    private fun histogram(frame: ImageProxy): FloatArray {
        val plane = frame.planes[0]
        val bytes = plane.buffer
        val crop = frame.cropRect
        val counts = IntArray(64)
        var total = 0
        for (y in crop.top until crop.bottom step 3) for (x in crop.left until crop.right step 3) {
            counts[(bytes.get(y * plane.rowStride + x * plane.pixelStride).toInt() and 0xFF) shr 2]++
            total++
        }
        return FloatArray(64) { if (total == 0) 0f else counts[it] / total.toFloat() }
    }

    private fun mark(frame: ImageProxy, mapper: FrameMapper, tools: LiveTools): ToolMask {
        val plane = frame.planes[0]
        val bytes = plane.buffer
        val right = frame.width - 1
        val bottom = frame.height - 1
        return ToolMask.of(
            MASK_COLUMNS, MASK_ROWS, tools,
            place = { column, row ->
                val (x, y) = mapper.screenToRaw((column + .5f) / MASK_COLUMNS, (row + .5f) / MASK_ROWS)
                (x * frame.width).toInt() to (y * frame.height).toInt()
            },
            light = { x, y ->
                bytes.get(y.coerceIn(0, bottom) * plane.rowStride + x.coerceIn(0, right) * plane.pixelStride).toInt() and 0xFF
            },
        )
    }

    /** Looks for near-grey surfaces that lean orange or blue, the sign of two kinds of light. */
    private fun measureCast(frame: ImageProxy): ColourCast? {
        if (frame.planes.size < 3) return null
        val (ys, us, vs) = frame.planes
        val crop = frame.cropRect
        var grey = 0
        var warm = 0
        var cool = 0
        for (row in 0 until 24) for (column in 0 until 24) {
            val x = crop.left + (crop.width() * (column + .5f) / 24).toInt()
            val y = crop.top + (crop.height() * (row + .5f) / 24).toInt()
            fun chroma(plane: ImageProxy.PlaneProxy) =
                (plane.buffer.get(y / 2 * plane.rowStride + x / 2 * plane.pixelStride).toInt() and 0xFF) - 128
            val bright = ys.buffer.get(y * ys.rowStride + x * ys.pixelStride).toInt() and 0xFF
            val u = chroma(us)
            val v = chroma(vs)
            if (bright !in 70..235 || abs(u) > 34 || abs(v) > 34) continue
            grey++
            if (v - u > 16) warm++ else if (v - u < -16) cool++
        }
        return if (grey < 80) null else ColourCast(warm / 576f, cool / 576f)
    }

    private fun measureLight(frame: ImageProxy, mapper: FrameMapper): LightMap {
        val plane = frame.planes[0]
        val bytes = plane.buffer
        val values = IntArray(COLUMNS * ROWS)
        for (row in 0 until ROWS) for (column in 0 until COLUMNS) {
            val (x, y) = mapper.screenToRaw((column + .5f) / COLUMNS, (row + .5f) / ROWS)
            val px = (x * frame.width).toInt().coerceIn(0, frame.width - 1)
            val py = (y * frame.height).toInt().coerceIn(0, frame.height - 1)
            values[row * COLUMNS + column] =
                bytes.get(py * plane.rowStride + px * plane.pixelStride).toInt() and 0xFF
        }
        return LightMap(COLUMNS, ROWS, values)
    }

    companion object {
        /** Automated tests put an upright picture here to stand in for the camera's. */
        @VisibleForTesting
        @Volatile
        var testPicture: Bitmap? = null
    }
}
