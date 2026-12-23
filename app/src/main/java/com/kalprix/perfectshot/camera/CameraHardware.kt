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
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.Preview
import com.kalprix.perfectshot.scene.sceneBrightness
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

/** Reports how bright the real scene is, worked out from the camera's own exposure settings. */
@OptIn(ExperimentalCamera2Interop::class)
fun Preview.Builder.watchBrightness(onBrightness: (Float) -> Unit): Preview.Builder = apply {
    Camera2Interop.Extender(this).setSessionCaptureCallback(
        object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: return
                val nanos = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return
                val boost = result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST) ?: 100
                val aperture = result.get(CaptureResult.LENS_APERTURE) ?: 1.8f
                sceneBrightness(aperture, nanos / 1e9, iso * boost / 100f)?.let(onBrightness)
            }
        },
    )
}
