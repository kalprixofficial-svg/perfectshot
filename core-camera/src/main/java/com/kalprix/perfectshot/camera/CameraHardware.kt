package com.kalprix.perfectshot.camera

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.os.Build
import android.util.Log
import android.util.Range
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import com.kalprix.perfectshot.scene.sceneBrightness
import com.kalprix.perfectshot.settings.Strictness
import com.kalprix.perfectshot.settings.WhiteBalance
import kotlin.math.hypot

/**
 * Finds the zoom levels at which this phone has a real lens, such as 0.5x, 1x and 3x. Phones
 * that don't say get just 1x, which makes auto zoom more careful.
 */
@OptIn(ExperimentalCamera2Interop::class)
fun realLenses(context: Context, info: CameraInfo): List<Float> = runCatching {
    val manager = context.getSystemService(CameraManager::class.java)
    val main = manager.getCameraCharacteristics(Camera2CameraInfo.from(info).cameraId)
    val mainReach = requireNotNull(main.reach())
    val others = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        main.physicalCameraIds.mapNotNull { manager.getCameraCharacteristics(it).reach() }
    } else {
        emptyList()
    }
    (others.map { it / mainReach } + 1f).filter { it in 0.3f..15f }.distinct().sorted()
}.onFailure { Log.w("PerfectShot", "Could not read lenses", it) }.getOrDefault(listOf(1f))

/** How far a lens sees relative to its sensor: bigger means more zoomed in. */
private fun CameraCharacteristics.reach(): Float? {
    val focal = get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
    val sensor = get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
    if (focal == null || sensor == null) return null
    val diagonal = hypot(sensor.width, sensor.height)
    return if (diagonal > 0) focal / diagonal else null
}

/** What the camera says it is actually doing, to check that a setting really took effect. */
class Readback(
    val sceneBrightness: Float?,
    val evIndex: Int?,
    val whiteBalance: Int?,
    val focusState: Int?,
    val iso: Int?,
    val shutterNs: Long?,
    val exposureLocked: Boolean?,
    val focusMode: Int?,
    val focusDistance: Float?,
    val gains: RggbChannelVector?,
    val colourTransform: ColorSpaceTransform?,
    val optical: Int?,
    val electronic: Int?,
    val frameNs: Long?,
    /** Time from the first row of the picture to the last. */
    val sweepNs: Long?,
    val noiseReduction: Int? = null,
    val sharpening: Int? = null,
)

@OptIn(ExperimentalCamera2Interop::class)
fun Preview.Builder.watchResults(onResult: (Readback) -> Unit): Preview.Builder = apply {
    Camera2Interop.Extender(this).setSessionCaptureCallback(
        object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
                val nanos = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                val boost = result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST) ?: 100
                val aperture = result.get(CaptureResult.LENS_APERTURE) ?: 1.8f
                onResult(
                    Readback(
                        sceneBrightness = if (iso == null || nanos == null) {
                            null
                        } else {
                            sceneBrightness(aperture, nanos / 1e9, iso * boost / 100f)
                        },
                        evIndex = result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION),
                        whiteBalance = result.get(CaptureResult.CONTROL_AWB_MODE),
                        focusState = result.get(CaptureResult.CONTROL_AF_STATE),
                        iso = iso,
                        shutterNs = nanos,
                        exposureLocked = result.get(CaptureResult.CONTROL_AE_LOCK),
                        focusMode = result.get(CaptureResult.CONTROL_AF_MODE),
                        focusDistance = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                        gains = result.get(CaptureResult.COLOR_CORRECTION_GAINS),
                        colourTransform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM),
                        optical = result.get(CaptureResult.LENS_OPTICAL_STABILIZATION_MODE),
                        electronic = result.get(CaptureResult.CONTROL_VIDEO_STABILIZATION_MODE),
                        frameNs = result.get(CaptureResult.SENSOR_FRAME_DURATION),
                        sweepNs = result.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW),
                        noiseReduction = result.get(CaptureResult.NOISE_REDUCTION_MODE),
                        sharpening = result.get(CaptureResult.EDGE_MODE),
                    ),
                )
            }
        },
    )
}

@OptIn(ExperimentalCamera2Interop::class)
fun CameraInfo.cameraId(): String? = runCatching { Camera2CameraInfo.from(this).cameraId }.getOrNull()

fun selectorFor(cameraId: String): CameraSelector = CameraSelector.Builder()
    .addCameraFilter { all -> all.filter { it.cameraId() == cameraId } }
    .build()

fun WhiteBalance.cameraMode(): Int = when (this) {
    WhiteBalance.AUTO -> CaptureRequest.CONTROL_AWB_MODE_AUTO
    WhiteBalance.DAYLIGHT -> CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
    WhiteBalance.CLOUDY -> CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
    WhiteBalance.SHADE -> CaptureRequest.CONTROL_AWB_MODE_SHADE
    WhiteBalance.TUNGSTEN -> CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
    WhiteBalance.FLUORESCENT -> CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
}

/** The camera's number for it, the same for noise reduction and for sharpening. */
fun Strictness.cameraMode(): Int? = when (this) {
    Strictness.AUTO -> null
    Strictness.OFF -> 0
    Strictness.LOW -> 1
    Strictness.HIGH -> 2
}

/** Everything the app asks of the camera directly. Null leaves that part to the camera. */
class DirectRequest(
    val whiteBalance: WhiteBalance = WhiteBalance.AUTO,
    val gains: RggbChannelVector? = null,
    val colourTransform: ColorSpaceTransform? = null,
    val exposure: Pair<Int, Long>? = null,
    val exposureLock: Boolean = false,
    val focusDistance: Float? = null,
    val macroFocus: Boolean = false,
    /** Frames per second to hold, for video. */
    val fps: Int? = null,
    val optical: Boolean? = null,
    val noiseReduction: Strictness = Strictness.AUTO,
    val sharpening: Strictness = Strictness.AUTO,
)

/** Replaces whatever was asked before, so leaving something out hands it back to the camera. */
@OptIn(ExperimentalCamera2Interop::class)
fun CameraControl.ask(want: DirectRequest) {
    val options = CaptureRequestOptions.Builder()
    fun <T : Any> set(key: CaptureRequest.Key<T>, value: T) {
        options.setCaptureRequestOption(key, value)
    }
    if (want.gains != null) {
        set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
        set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
        set(CaptureRequest.COLOR_CORRECTION_GAINS, want.gains)
        want.colourTransform?.let { set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, it) }
    } else if (want.whiteBalance != WhiteBalance.AUTO) {
        set(CaptureRequest.CONTROL_AWB_MODE, want.whiteBalance.cameraMode())
    }
    want.exposure?.let { (iso, ns) ->
        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
        set(CaptureRequest.SENSOR_SENSITIVITY, iso)
        set(CaptureRequest.SENSOR_EXPOSURE_TIME, ns)
        set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(ns, 1_000_000_000L / (want.fps ?: 30)))
    }
    if (want.fps != null && want.exposure == null) {
        set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(want.fps, want.fps))
    }
    want.optical?.let {
        set(
            CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
            if (it) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF,
        )
    }
    want.noiseReduction.cameraMode()?.let { set(CaptureRequest.NOISE_REDUCTION_MODE, it) }
    want.sharpening.cameraMode()?.let { set(CaptureRequest.EDGE_MODE, it) }
    if (want.exposureLock) set(CaptureRequest.CONTROL_AE_LOCK, true)
    if (want.focusDistance != null) {
        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
        set(CaptureRequest.LENS_FOCUS_DISTANCE, want.focusDistance)
    } else if (want.macroFocus) {
        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_MACRO)
    }
    Camera2CameraControl.from(this).setCaptureRequestOptions(options.build())
}
