package com.kalprix.perfectshot.camera

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.util.Log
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

@OptIn(ExperimentalCamera2Interop::class)
fun CameraControl.setWhiteBalance(choice: WhiteBalance) {
    val options = CaptureRequestOptions.Builder()
    if (choice != WhiteBalance.AUTO) {
        options.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, choice.cameraMode())
    }
    // Replaces whatever was set before, so Auto simply leaves the camera to itself.
    Camera2CameraControl.from(this).setCaptureRequestOptions(options.build())
}
