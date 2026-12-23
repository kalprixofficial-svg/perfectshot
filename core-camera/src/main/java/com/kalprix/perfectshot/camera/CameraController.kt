package com.kalprix.perfectshot.camera

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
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
import androidx.lifecycle.lifecycleScope
import com.kalprix.perfectshot.scene.Box
import com.kalprix.perfectshot.scene.DarkSense
import com.kalprix.perfectshot.scene.ExposurePolicy
import com.kalprix.perfectshot.scene.FocusPolicy
import com.kalprix.perfectshot.scene.PhotoMode
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.scene.SubjectDetector
import com.kalprix.perfectshot.scene.SubjectTracker
import com.kalprix.perfectshot.scene.Tracked
import com.kalprix.perfectshot.scene.ZoomLimits
import com.kalprix.perfectshot.scene.ZoomPolicy
import com.kalprix.perfectshot.scene.choosePhotoMode
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "PerfectShot"
private const val MAX_PHOTOS_IN_PROGRESS = 3
private const val SPECIAL_PHOTO_TIMEOUT_MS = 15_000L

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
    startOnFront: Boolean,
) {
    private val previewView = PreviewView(context).apply {
        scaleType = PreviewView.ScaleType.FILL_CENTER
        keepScreenOn = true
    }

    /** The live picture, for the screen to show. */
    val view: View get() = previewView

    private val appContext = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var zoomSource: LiveData<ZoomState>? = null
    private var stateSource: LiveData<CameraState>? = null
    @Volatile private var captureRotation = Surface.ROTATION_0
    private var minZoom = 1f
    private var maxZoom = 1f
    private var released = false

    // Scene understanding. The policies decide; this class carries the decisions out.
    private var analysis: ImageAnalysis? = null
    private var extensions: ExtensionsManager? = null
    private var lenses = listOf(1f)
    private var hasNight = false
    private var hasHdr = false
    @Volatile private var brightness: Float? = null
    private val tracker = SubjectTracker()
    private val focusPolicy = FocusPolicy()
    private val exposurePolicy = ExposurePolicy()
    private val zoomPolicy = ZoomPolicy()
    private val darkSense = DarkSense()
    private var glide: Job? = null
    private var glideEndedAt = 0L
    private var specialPhoto: Job? = null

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
    var isFront by mutableStateOf(startOnFront)
        private set
    var lastPhoto by mutableStateOf<Uri?>(null)
        private set
    var photosInProgress by mutableIntStateOf(0)
        private set
    var tracked by mutableStateOf(Tracked(Scene.OTHER, null, chosenByUser = false, isPoint = false))
        private set
    var photoMode by mutableStateOf(PhotoMode.NORMAL)
        private set
    var isDark by mutableStateOf(false)
        private set
    /** False after a pinch, until the user taps the zoom button or switches camera. */
    var autoZoom by mutableStateOf(true)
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
            if (!canFlip) isFront = front
            // The photo is cropped to match the screen, so the screen size must be known first.
            previewView.doOnLayout { bind() }
            loadExtensions(ready)
        }, mainExecutor)
    }

    /** Night and HDR modes come from the phone's maker, so many phones have none. */
    private fun loadExtensions(cameras: ProcessCameraProvider) {
        val pending = ExtensionsManager.getInstanceAsync(appContext, cameras)
        pending.addListener({
            extensions = runCatching { pending.get() }
                .onFailure { Log.w(TAG, "No night or HDR support", it) }
                .getOrNull()
            checkSpecialModes()
        }, mainExecutor)
    }

    /** Asked once per camera, because the question is slow to answer. */
    private fun checkSpecialModes() {
        hasNight = supports(ExtensionMode.NIGHT)
        hasHdr = supports(ExtensionMode.HDR)
        Log.i(TAG, "Special modes: front=$isFront night=$hasNight hdr=$hasHdr")
    }

    private fun supports(mode: Int): Boolean = runCatching {
        extensions?.isExtensionAvailable(selector(), mode) == true
    }.getOrDefault(false)

    private fun selector() =
        if (isFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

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
        glide?.cancel()
        specialPhoto?.cancel()
        stopObserving()
        stopAnalysis()
        provider?.unbindAll()
        camera = null
        imageCapture = null
    }

    fun flip() {
        if (!canFlip || specialPhoto?.isActive == true) return
        isFront = !isFront
        autoZoom = true
        tracker.reset()
        darkSense.reset()
        brightness = null
        checkSpecialModes()
        bind()
    }

    fun cycleFlash() {
        flash = flash.next()
        imageCapture?.flashMode = flash.mode
    }

    /** Pinching takes over from auto zoom. */
    fun pinch(factor: Float) {
        autoZoom = false
        glide?.cancel()
        applyZoom(zoomAfterPinch(zoom, factor, minZoom, maxZoom))
    }

    /** Hands zoom back to the app, starting from the normal view. */
    fun resumeAutoZoom() {
        autoZoom = true
        zoomPolicy.reset()
        glideTo(1f.coerceIn(minZoom, maxOf(minZoom, maxZoom)))
    }

    private fun applyZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio)
    }

    /** Moves the zoom smoothly, quickly at first and then easing in. */
    private fun glideTo(target: Float) {
        Log.i(TAG, "Zoom $zoom to $target for ${tracked.scene}")
        glide?.cancel()
        glide = owner.lifecycleScope.launch {
            var ratio = zoom
            while (abs(ratio / target - 1) > 0.004f) {
                ratio *= (target / ratio).pow(0.12f)
                applyZoom(ratio)
                delay(24)
            }
            applyZoom(target)
            glideEndedAt = SystemClock.elapsedRealtime()
        }
    }

    /** The user tapped the picture: make whatever is there the subject. */
    fun tap(x: Float, y: Float): Boolean {
        val width = previewView.width.toFloat()
        val height = previewView.height.toFloat()
        if (width <= 0 || height <= 0) return false
        val now = SystemClock.elapsedRealtime()
        if (analysis != null) {
            tracker.tap(x / width, y / height, now)
            focusPolicy.userFocused(Box.around(x / width, y / height, 0.2f), now)
        }
        // With no scene analysis the focus lets go by itself, as nothing else would release it.
        return focusAt(x, y, hold = analysis != null)
    }

    /** Focuses and sets brightness at a point. Returns false if this camera can't. */
    private fun focusAt(x: Float, y: Float, hold: Boolean): Boolean {
        val active = camera ?: return false
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        ).apply {
            if (hold) disableAutoCancel() else setAutoCancelDuration(4, TimeUnit.SECONDS)
        }.build()
        if (!active.cameraInfo.isFocusMeteringSupported(action)) return false
        active.cameraControl.startFocusAndMetering(action)
        return true
    }

    /** One look at the scene has arrived; adjust the camera to suit it. */
    private fun onFrame(frame: SceneFrame) {
        val active = camera
        if (released || active == null || analysis == null) return
        val now = SystemClock.elapsedRealtime()
        val seen = tracker.update(frame.detections, now)
        tracked = seen
        isDark = darkSense.update(brightness, frame.light)
        photoMode = choosePhotoMode(
            seen.scene, isDark, frame.light,
            flashForcedOn = flash == Flash.ON && hasFlash,
            hasNight = hasNight,
            hasHdr = hasHdr,
        )

        when (val focus = focusPolicy.update(seen.box, now)) {
            is FocusPolicy.Action.At ->
                focusAt(focus.x * previewView.width, focus.y * previewView.height, hold = true)
            FocusPolicy.Action.Release -> active.cameraControl.cancelFocusAndMetering()
            FocusPolicy.Action.None -> Unit
        }

        applyExposure(active, exposurePolicy.update(seen.scene, seen.box, frame.light, now))

        if (autoZoom) {
            val moving = glide?.isActive == true || now - glideEndedAt < 400
            zoomPolicy.update(seen, zoom, ZoomLimits(minZoom, maxZoom, lenses), isDark, moving, now)
                ?.let(::glideTo)
        }
    }

    private fun applyExposure(active: Camera, ev: Float) {
        val state = active.cameraInfo.exposureState
        if (!state.isExposureCompensationSupported) return
        val step = state.exposureCompensationStep.toFloat()
        if (step <= 0) return
        val range = state.exposureCompensationRange
        val index = (ev / step).roundToInt().coerceIn(range.lower, range.upper)
        if (index != state.exposureCompensationIndex) {
            active.cameraControl.setExposureCompensationIndex(index)
        }
    }

    /** Takes a photo. [onShutter] runs at the moment the picture is actually captured. */
    fun takePhoto(onShutter: () -> Unit) {
        if (specialPhoto?.isActive == true) return
        if (imageCapture == null) {
            notice = Notice("The camera is still starting")
            return
        }
        if (photosInProgress >= MAX_PHOTOS_IN_PROGRESS) return
        val mode = photoMode
        if (mode != PhotoMode.NORMAL && photosInProgress == 0) {
            takeSpecialPhoto(mode, onShutter)
        } else {
            takeNow(onShutter)
        }
    }

    /**
     * Night and HDR can't run while the scene is being analysed, so the camera switches to them
     * just for this photo and then switches back.
     */
    private fun takeSpecialPhoto(mode: PhotoMode, onShutter: () -> Unit) {
        val cameras = provider ?: return takeNow(onShutter)
        val zoomBefore = zoom
        glide?.cancel()
        if (!tryBindSpecial(cameras, mode)) {
            bind()
            applyZoom(zoomBefore)
            takeNow(onShutter)
            return
        }
        applyZoom(zoomBefore)
        if (mode == PhotoMode.NIGHT) notice = Notice("Hold steady")
        var finished = false
        specialPhoto = owner.lifecycleScope.launch {
            delay(600) // Let brightness and focus settle in the new mode.
            takeNow(onShutter) { finished = true }
            val giveUpAt = SystemClock.elapsedRealtime() + SPECIAL_PHOTO_TIMEOUT_MS
            while (!finished && SystemClock.elapsedRealtime() < giveUpAt) delay(50)
            if (released) return@launch
            bind()
            applyZoom(zoomBefore)
        }
    }

    private fun takeNow(onShutter: () -> Unit, onDone: () -> Unit = {}) {
        val capture = imageCapture
        if (capture == null) {
            onDone()
            return
        }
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
                    onDone()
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
                    onDone()
                }
            },
        )
    }

    private enum class Setup { FULL, NO_ANALYSIS, BASIC }

    private fun bind() {
        val cameras = provider ?: return
        if (released) return
        // The best setup first, then simpler ones for phones that reject it.
        val bound = Setup.entries.any { tryBind(cameras, it) }
        if (!bound) problem = "This camera could not be opened. Close the app and try again."
    }

    private fun tryBind(cameras: ProcessCameraProvider, setup: Setup): Boolean = attempt("$setup") {
        clearCamera(cameras)
        val previewBuilder = Preview.Builder().watchBrightness { brightness = it }
        val captureBuilder = ImageCapture.Builder()
            .setFlashMode(flash.mode)
            .setTargetRotation(captureRotation)
        if (setup != Setup.BASIC) {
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

        val useCases = group().addUseCase(preview).addUseCase(capture)
        val looking = if (setup == Setup.FULL) buildAnalysis() else null
        looking?.let(useCases::addUseCase)

        val active = cameras.bindToLifecycle(owner, selector(), useCases.build())
        if (looking != null) {
            val scene = SceneAnalyzer(
                mirrored = isFront,
                uprightTurn = { active.cameraInfo.getSensorRotationDegrees(captureRotation) },
                onFrame = { frame ->
                    mainExecutor.execute { if (analysis === looking) onFrame(frame) }
                },
            )
            analysis = looking
            looking.setAnalyzer(SubjectDetector.thread, scene)
        }
        lenses = realLenses(appContext, active.cameraInfo)
        useCamera(active, capture)
    }

    private fun tryBindSpecial(cameras: ProcessCameraProvider, mode: PhotoMode): Boolean =
        attempt("$mode") {
            val manager = checkNotNull(extensions)
            val special = manager.getExtensionEnabledCameraSelector(
                selector(),
                if (mode == PhotoMode.NIGHT) ExtensionMode.NIGHT else ExtensionMode.HDR,
            )
            clearCamera(cameras)
            val preview = Preview.Builder().build()
            val capture = ImageCapture.Builder().setTargetRotation(captureRotation).build()
            preview.setSurfaceProvider(previewView.surfaceProvider)
            val useCases = group().addUseCase(preview).addUseCase(capture).build()
            useCamera(cameras.bindToLifecycle(owner, special, useCases), capture)
        }

    private inline fun attempt(name: String, block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "Camera setup $name rejected", e)
        false
    } catch (e: IllegalStateException) {
        Log.w(TAG, "Camera setup $name failed", e)
        false
    } catch (e: UnsupportedOperationException) {
        Log.w(TAG, "Camera setup $name unsupported", e)
        false
    }

    /** Makes the saved photo, and what the detectors see, match exactly what is on screen. */
    private fun group(): UseCaseGroup.Builder {
        val builder = UseCaseGroup.Builder()
        if (previewView.width > 0 && previewView.height > 0) {
            val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
            builder.setViewPort(
                ViewPort.Builder(Rational(previewView.width, previewView.height), rotation).build(),
            )
        }
        return builder
    }

    private fun buildAnalysis(): ImageAnalysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(640, 480),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                )
                .build(),
        )
        .build()

    private fun useCamera(active: Camera, capture: ImageCapture) {
        camera = active
        imageCapture = capture
        hasFlash = active.cameraInfo.hasFlashUnit()
        problem = null
        zoomSource = active.cameraInfo.zoomState.also { it.observe(owner, zoomObserver) }
        stateSource = active.cameraInfo.cameraState.also { it.observe(owner, stateObserver) }
        val range = active.cameraInfo.zoomState.value
        Log.i(
            TAG,
            "Camera ready: front=$isFront zoom=${range?.minZoomRatio}..${range?.maxZoomRatio} " +
                "lenses=$lenses flash=$hasFlash analysis=${analysis != null}",
        )
    }

    private fun clearCamera(cameras: ProcessCameraProvider) {
        glide?.cancel()
        stopObserving()
        stopAnalysis()
        cameras.unbindAll()
        camera = null
        imageCapture = null
        focusPolicy.reset()
        exposurePolicy.reset()
        zoomPolicy.reset()
    }

    private fun stopAnalysis() {
        analysis?.clearAnalyzer()
        analysis = null
        tracked = Tracked(Scene.OTHER, null, chosenByUser = false, isPoint = false)
        photoMode = PhotoMode.NORMAL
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
