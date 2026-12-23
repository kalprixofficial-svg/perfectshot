package com.kalprix.perfectshot.camera

import android.content.Context
import android.net.Uri
import android.util.Log
import android.util.Rational
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import java.util.concurrent.TimeUnit

private const val TAG = "PerfectShot"
private const val MAX_PHOTOS_IN_PROGRESS = 3

enum class Flash(val mode: Int, val label: String) {
    AUTO(ImageCapture.FLASH_MODE_AUTO, "Auto"),
    ON(ImageCapture.FLASH_MODE_ON, "On"),
    OFF(ImageCapture.FLASH_MODE_OFF, "Off");

    fun next(): Flash = entries[(ordinal + 1) % entries.size]
}

/** A one-line message for the screen. Each one is a new object, so repeats still show. */
class Notice(val text: String)

/**
 * Owns the camera. The screen reads the state below and calls the functions; everything here
 * runs on the main thread, while CameraX does the heavy work on its own threads.
 */
@Stable
class CameraController(
    context: Context,
    private val owner: LifecycleOwner,
    private val previewView: PreviewView,
) {
    private val appContext = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var zoomSource: LiveData<ZoomState>? = null
    private var stateSource: LiveData<CameraState>? = null
    private var captureRotation = Surface.ROTATION_0
    private var minZoom = 1f
    private var maxZoom = 1f
    private var released = false

    /** Set when the camera can't be used at all right now; null when everything is fine. */
    var problem by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<Notice?>(null)
    var zoom by mutableFloatStateOf(1f)
        private set
    var flash by mutableStateOf(Flash.AUTO)
        private set
    var hasFlash by mutableStateOf(false)
        private set
    var canFlip by mutableStateOf(false)
        private set
    var isFront by mutableStateOf(false)
        private set
    var lastPhoto by mutableStateOf<Uri?>(null)
        private set
    var photosInProgress by mutableIntStateOf(0)
        private set

    private val zoomObserver = Observer<ZoomState> {
        zoom = it.zoomRatio
        minZoom = it.minZoomRatio
        maxZoom = it.maxZoomRatio
    }

    private val stateObserver = Observer<CameraState> { state ->
        problem = state.error?.let { error ->
            when (error.code) {
                CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE ->
                    "Another app is using the camera. Close it and come back."
                CameraState.ERROR_CAMERA_DISABLED ->
                    "The camera is switched off on this phone."
                CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED ->
                    "Turn off Do Not Disturb to use the camera."
                CameraState.ERROR_CAMERA_FATAL_ERROR ->
                    "The camera stopped responding. Restart your phone and try again."
                else -> "The camera had a hiccup. Trying again…"
            }
        }
    }

    private val orientationListener = object : OrientationEventListener(appContext) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return
            captureRotation = surfaceRotationFor(orientation)
            imageCapture?.targetRotation = captureRotation
        }
    }

    fun start() {
        val pending = ProcessCameraProvider.getInstance(appContext)
        pending.addListener({
            if (released) return@addListener
            val ready = runCatching { pending.get() }
                .onFailure { Log.e(TAG, "Camera could not start", it) }
                .getOrNull()
            if (ready == null) {
                problem = "The camera could not start. Close the app and open it again."
                return@addListener
            }
            provider = ready
            val back = ready.has(CameraSelector.DEFAULT_BACK_CAMERA)
            val front = ready.has(CameraSelector.DEFAULT_FRONT_CAMERA)
            if (!back && !front) {
                problem = "No camera was found on this phone."
                return@addListener
            }
            canFlip = back && front
            isFront = !back
            // The photo is cropped to match the screen, so the screen size must be known first.
            previewView.doOnLayout { bind() }
        }, mainExecutor)
    }

    fun watchOrientation(on: Boolean) {
        if (on && orientationListener.canDetectOrientation()) {
            orientationListener.enable()
        } else {
            orientationListener.disable()
        }
    }

    fun release() {
        released = true
        orientationListener.disable()
        stopObserving()
        provider?.unbindAll()
        camera = null
        imageCapture = null
    }

    fun flip() {
        if (!canFlip) return
        isFront = !isFront
        bind()
    }

    fun cycleFlash() {
        flash = flash.next()
        imageCapture?.flashMode = flash.mode
    }

    fun pinch(factor: Float) {
        applyZoom(zoomAfterPinch(zoom, factor, minZoom, maxZoom))
    }

    fun resetZoom() = applyZoom(1f.coerceIn(minZoom, maxOf(minZoom, maxZoom)))

    private fun applyZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio)
    }

    /** Focuses and sets brightness at a tapped point. Returns false if the camera can't. */
    fun focusAt(x: Float, y: Float): Boolean {
        val active = camera ?: return false
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        ).setAutoCancelDuration(4, TimeUnit.SECONDS).build()
        if (!active.cameraInfo.isFocusMeteringSupported(action)) return false
        active.cameraControl.startFocusAndMetering(action)
        return true
    }

    /** Takes a photo. [onShutter] runs at the moment the picture is actually captured. */
    fun takePhoto(onShutter: () -> Unit) {
        val capture = imageCapture
        if (capture == null) {
            notice = Notice("The camera is still starting")
            return
        }
        if (photosInProgress >= MAX_PHOTOS_IN_PROGRESS) return
        photosInProgress++
        capture.takePicture(
            PhotoStore.newPhoto(appContext.contentResolver),
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onCaptureStarted() = onShutter()

                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    photosInProgress--
                    lastPhoto = output.savedUri
                    notice = Notice("Saved to gallery")
                }

                override fun onError(exception: ImageCaptureException) {
                    photosInProgress--
                    Log.e(TAG, "Photo failed", exception)
                    notice = Notice(
                        if (exception.imageCaptureError == ImageCapture.ERROR_FILE_IO) {
                            "Couldn't save. Is your storage full?"
                        } else {
                            "That photo didn't work. Try again."
                        },
                    )
                }
            },
        )
    }

    private fun bind() {
        val cameras = provider ?: return
        if (released) return
        val selector =
            if (isFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

        // First the best setup, then a plain one for phones that reject it.
        val bound = tryBind(cameras, selector, best = true) || tryBind(cameras, selector, best = false)
        if (!bound) problem = "This camera could not be opened. Close the app and try again."
    }

    private fun tryBind(
        cameras: ProcessCameraProvider,
        selector: CameraSelector,
        best: Boolean,
    ): Boolean = try {
        stopObserving()
        cameras.unbindAll()
        camera = null
        imageCapture = null

        val previewBuilder = Preview.Builder()
        val captureBuilder = ImageCapture.Builder()
            .setFlashMode(flash.mode)
            .setTargetRotation(captureRotation)
        if (best) {
            // 4:3 uses the whole sensor on nearly every phone.
            val resolution = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            previewBuilder.setResolutionSelector(resolution)
            captureBuilder
                .setResolutionSelector(resolution)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        }
        val preview = previewBuilder.build()
        val capture = captureBuilder.build()
        preview.setSurfaceProvider(previewView.surfaceProvider)

        val useCases = UseCaseGroup.Builder().addUseCase(preview).addUseCase(capture)
        if (previewView.width > 0 && previewView.height > 0) {
            // Makes the saved photo match exactly what is on screen.
            val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
            useCases.setViewPort(
                ViewPort.Builder(Rational(previewView.width, previewView.height), rotation).build(),
            )
        }

        val active = cameras.bindToLifecycle(owner, selector, useCases.build())
        camera = active
        imageCapture = capture
        hasFlash = active.cameraInfo.hasFlashUnit()
        problem = null
        zoomSource = active.cameraInfo.zoomState.also { it.observe(owner, zoomObserver) }
        stateSource = active.cameraInfo.cameraState.also { it.observe(owner, stateObserver) }
        true
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "Camera setup rejected (best=$best)", e)
        false
    } catch (e: IllegalStateException) {
        Log.w(TAG, "Camera setup failed (best=$best)", e)
        false
    }

    private fun stopObserving() {
        zoomSource?.removeObserver(zoomObserver)
        stateSource?.removeObserver(stateObserver)
        zoomSource = null
        stateSource = null
    }

    private fun ProcessCameraProvider.has(selector: CameraSelector): Boolean =
        runCatching { hasCamera(selector) }.getOrDefault(false)
}
