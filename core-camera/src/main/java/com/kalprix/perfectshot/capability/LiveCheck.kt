package com.kalprix.perfectshot.capability

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.RggbChannelVector
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

private class CheckFailed(message: String) : Exception(message)

/**
 * Sends real settings to each lens and compares them with what the camera reports back, because
 * some phones advertise controls that they then ignore. The normal camera must be closed first.
 */
class LiveCheck(context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)

    suspend fun run(lenses: List<CameraCapabilities>, onResult: (LiveResult) -> Unit) {
        val thread = HandlerThread("live-check").apply { start() }
        try {
            // Hidden lenses are tried too: opening one is the only way to know it is really blocked.
            for (lens in lenses.filter { it.parentId == null }) {
                check(lens, Handler(thread.looper), onResult)
            }
        } finally {
            thread.quitSafely()
        }
    }

    private suspend fun check(lens: CameraCapabilities, handler: Handler, onResult: (LiveResult) -> Unit) {
        fun tell(setting: String, asked: String, reported: String, outcome: Outcome) {
            Log.i("PerfectShot", "Live check ${lens.id} $setting: $asked / $reported / $outcome")
            onResult(LiveResult(lens.id, setting, asked, reported, outcome))
        }
        fun skip(setting: String, why: String) = tell(setting, "", why, Outcome.SKIPPED)
        fun judge(setting: String, asked: String, reported: String, ok: Boolean) =
            tell(setting, asked, reported, if (ok) Outcome.PASSED else Outcome.FAILED)

        var device: CameraDevice? = null
        var reader: ImageReader? = null
        try {
            val camera = open(lens.id, handler)
            device = camera
            val eye = Brightness()
            val pictures = reader(lens.id)
            reader = pictures
            pictures.setOnImageAvailableListener(eye, handler)
            val session = startSession(camera, pictures, handler)

            suspend fun send(frames: Int = 12, change: CaptureRequest.Builder.() -> Unit): TotalCaptureResult {
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                request.addTarget(pictures.surface)
                request.change()
                return settle(session, request.build(), frames, handler)
            }

            send(frames = 20) {}
            judge("Live picture", "", if (eye.seen) "Frames are arriving" else "No frames arrived", eye.seen)

            val iso = lens.iso
            val shutter = lens.shutterNs
            if (lens.manualSensor && iso != null && shutter != null) {
                suspend fun expose(wantIso: Int, wantNs: Long): Pair<TotalCaptureResult, Float> {
                    val result = send {
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                        set(CaptureRequest.SENSOR_SENSITIVITY, wantIso)
                        set(CaptureRequest.SENSOR_EXPOSURE_TIME, wantNs)
                        set(CaptureRequest.SENSOR_FRAME_DURATION, 33_333_333L)
                    }
                    return result to eye.level
                }
                val lowIso = 100.coerceIn(iso)
                val highIso = 800.coerceIn(iso)
                val fast = 2_000_000L.coerceIn(shutter)
                val slow = 20_000_000L.coerceIn(shutter)
                val (_, darker) = expose(lowIso, fast)
                val (result, brighter) = expose(highIso, slow)
                val gotIso = result.get(CaptureResult.SENSOR_SENSITIVITY)
                val gotNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                judge("Manual ISO", "$highIso", "${gotIso ?: "no answer"}", gotIso != null && abs(gotIso - highIso) <= highIso * 0.1)
                judge("Manual shutter", shutterText(slow), gotNs?.let(::shutterText) ?: "no answer",
                    gotNs != null && abs(gotNs - slow) <= slow * 0.05)
                if (brighter < 12) {
                    skip("Exposure changes the picture", "Too dark to tell. Point at something lit and try again")
                } else {
                    judge("Exposure changes the picture", "brighter", "%.0f to %.0f of 255".format(java.util.Locale.US, darker, brighter),
                        brighter > darker + 8)
                }
            } else {
                skip("Manual ISO and shutter", "This lens does not offer them")
            }

            val closest = lens.closestFocus
            if (lens.manualFocus && closest != null) {
                val want = closest / 2
                val got = send(frames = 25) {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                    set(CaptureRequest.LENS_FOCUS_DISTANCE, want)
                }.get(CaptureResult.LENS_FOCUS_DISTANCE)
                judge("Manual focus", distance(want), got?.let(::distance) ?: "no answer",
                    got != null && abs(got - want) <= closest * 0.08f)
            } else {
                skip("Manual focus", if (closest == 0f) "This lens has fixed focus" else "This lens does not offer it")
            }

            if ("Tungsten" in lens.whiteBalance) {
                val got = send {
                    set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT)
                }.get(CaptureResult.CONTROL_AWB_MODE)
                val ok = got == CaptureResult.CONTROL_AWB_MODE_INCANDESCENT
                judge("White balance preset", "Tungsten", if (ok) "Tungsten" else "something else", ok)
            } else {
                skip("White balance preset", "This lens does not offer it")
            }

            if (lens.manualColour) {
                val normal = send {}
                val want = RggbChannelVector(2.4f, 1f, 1f, 1.4f)
                val got = send {
                    set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                    set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                    set(CaptureRequest.COLOR_CORRECTION_GAINS, want)
                    normal.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let {
                        set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, it)
                    }
                }.get(CaptureResult.COLOR_CORRECTION_GAINS)
                judge("Manual colour temperature", gains(want), got?.let(::gains) ?: "no answer",
                    got != null && abs(got.red - want.red) < .15f && abs(got.blue - want.blue) < .15f)
            } else {
                skip("Manual colour temperature", "This lens does not offer it")
            }

            if (lens.ev.endInclusive > 0 && lens.evStep > 0) {
                val want = (1f.coerceAtMost(lens.ev.endInclusive) / lens.evStep).toInt()
                val got = send {
                    set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, want)
                }.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION)
                judge("Exposure compensation", "+$want steps", got?.let { "+$it steps" } ?: "no answer", got == want)
            } else {
                skip("Exposure compensation", "This lens does not offer it")
            }
        } catch (e: TimeoutCancellationException) {
            judge("Camera responds", "", "No answer in time", false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("PerfectShot", "Live check failed on ${lens.id}", e)
            val why = when (e) {
                is SecurityException -> "blocked by the phone"
                is CheckFailed -> e.message.orEmpty()
                is CameraAccessException, is IllegalArgumentException, is IllegalStateException -> "refused by the phone"
                else -> "failed (${e.javaClass.simpleName})"
            }
            judge("Camera opens", "", why.replaceFirstChar(Char::uppercase), false)
        } finally {
            device?.close()
            reader?.close()
            delay(300) // Give the camera a moment to close before the next one opens.
        }
    }

    /** The app's own camera may still be closing, so a busy camera is tried again for a while. */
    private suspend fun open(id: String, handler: Handler): CameraDevice {
        var problem: Exception? = null
        repeat(12) {
            try {
                return withTimeout(5000) { openOnce(id, handler) }
            } catch (e: TimeoutCancellationException) {
                throw CheckFailed("did not open in time")
            } catch (e: CheckFailed) {
                problem = e
            } catch (e: CameraAccessException) {
                problem = e
            }
            delay(400)
        }
        throw problem ?: CheckFailed("did not open")
    }

    @SuppressLint("MissingPermission") // The report can only be reached once access is granted.
    private suspend fun openOnce(id: String, handler: Handler): CameraDevice =
        suspendCancellableCoroutine { wait ->
            manager.openCamera(
                id,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (wait.isActive) wait.resume(camera) else camera.close()
                    }

                    override fun onDisconnected(camera: CameraDevice) = fail(camera, "taken by another app")

                    override fun onError(camera: CameraDevice, error: Int) = fail(camera, "refused by the phone (error $error)")

                    private fun fail(camera: CameraDevice, why: String) {
                        camera.close()
                        if (wait.isActive) wait.resumeWithException(CheckFailed(why))
                    }
                },
                handler,
            )
        }

    private fun reader(id: String): ImageReader {
        val sizes = manager.getCameraCharacteristics(id)
            .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888)
        val size = sizes?.filter { it.width >= 320 }?.minByOrNull { it.width * it.height }
            ?: throw CheckFailed("gives no picture data")
        return ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 3)
    }

    private suspend fun startSession(device: CameraDevice, reader: ImageReader, handler: Handler): CameraCaptureSession =
        withTimeout(5000) {
            suspendCancellableCoroutine { wait ->
                @Suppress("DEPRECATION") // The replacement needs Android 9; this works on all.
                device.createCaptureSession(
                    listOf(reader.surface),
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) {
                            if (wait.isActive) wait.resume(session)
                        }

                        override fun onConfigureFailed(session: CameraCaptureSession) {
                            if (wait.isActive) wait.resumeWithException(CheckFailed("could not start"))
                        }
                    },
                    handler,
                )
            }
        }

    /** Repeats a request until its settings have had [frames] frames to take effect. */
    private suspend fun settle(
        session: CameraCaptureSession,
        request: CaptureRequest,
        frames: Int,
        handler: Handler,
    ): TotalCaptureResult = withTimeout(15_000) {
        suspendCancellableCoroutine { wait ->
            var count = 0
            session.setRepeatingRequest(
                request,
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        if (++count >= frames && wait.isActive) wait.resume(result)
                    }
                },
                handler,
            )
        }
    }

    private class Brightness : ImageReader.OnImageAvailableListener {
        @Volatile var seen = false
        @Volatile var level = 0f

        override fun onImageAvailable(reader: ImageReader) {
            val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
            image.use {
                val bytes = it.planes[0].buffer
                var sum = 0L
                var count = 0
                for (i in 0 until bytes.remaining() step 97) {
                    sum += bytes.get(i).toInt() and 0xFF
                    count++
                }
                if (count > 0) level = sum / count.toFloat()
                seen = true
            }
        }
    }

    private fun distance(dioptres: Float) =
        if (dioptres <= 0.01f) "far away" else "%.0f cm".format(java.util.Locale.US, 100 / dioptres)

    private fun gains(v: RggbChannelVector) = "red %.1f, blue %.1f".format(java.util.Locale.US, v.red, v.blue)
}
