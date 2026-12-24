package com.kalprix.perfectshot.camera

import android.content.Context
import android.hardware.camera2.CaptureResult
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.view.Window
import androidx.annotation.VisibleForTesting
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
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import com.kalprix.perfectshot.capability.CameraCapabilities
import com.kalprix.perfectshot.capability.CapabilityReader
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
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.FlashChoice
import com.kalprix.perfectshot.settings.PhotoShape
import com.kalprix.perfectshot.settings.WhiteBalance
import com.kalprix.perfectshot.video.VideoRecorder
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
    /** Needed to light up the screen as a flash. */
    window: Window?,
    saved: CameraSettings,
) {
    private var boundSize: Size? = null
    private val previewView = PreviewView(context).apply {
        scaleType = PreviewView.ScaleType.FILL_CENTER
        keepScreenOn = true
        setScreenFlashWindow(window)
        // The photo is cropped to match the picture on screen, so a new size needs a new setup.
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (width > 0 && height > 0 && Size(width, height) != boundSize) post { sizeChanged() }
        }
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
    @Volatile private var readback: Readback? = null
    private val recorder = VideoRecorder(appContext)
    private var videoCapture: VideoCapture<Recorder>? = null
    private var allLenses: List<CameraCapabilities> = emptyList()
    /** Set while using a lens that the phone offers as a separate camera. */
    private var extraLens: ZoomStop? = null
    @Volatile private var heat = heatPlan(0)
    private val power = appContext.getSystemService(PowerManager::class.java)
    private var heatListener: Any? = null
    private val tracker = SubjectTracker()
    private val focusPolicy = FocusPolicy()
    private val exposurePolicy = ExposurePolicy()
    private val zoomPolicy = ZoomPolicy()
    private val darkSense = DarkSense()
    private var glide: Job? = null
    private var glideEndedAt = 0L
    private var specialPhoto: Job? = null
    private var inSpecialMode = false
    private var redEyePhoto: Job? = null
    private var storageWatch: Job? = null
    private var checks = mutableMapOf<String, Job>()

    /** The choices that are remembered. Change them only through the functions below. */
    var settings by mutableStateOf(saved)
        private set
    val isFront: Boolean get() = settings.front
    val isVideo: Boolean get() = settings.mode == CameraMode.VIDEO

    /** What the lens in use can do. All controls on screen are based on this. */
    var lens by mutableStateOf<CameraCapabilities?>(null)
        private set
    var stops by mutableStateOf(listOf(ZoomStop(1f)))
        private set
    /** The user's own brightness correction, or null while the app decides. */
    var manualEv by mutableStateOf<Float?>(null)
        private set
    var focusLocked by mutableStateOf(false)
        private set
    var torch by mutableStateOf(false)
        private set
    var torchLevel by mutableIntStateOf(1)
        private set
    /** Seconds recorded so far, or null when not recording. */
    var recordedSeconds by mutableStateOf<Int?>(null)
        private set
    /** How far to turn buttons so they read upright. */
    var turn by mutableIntStateOf(testTurn ?: 0)
        private set

    /** Set when the camera can't be used at all right now; null when everything is fine. */
    var problem by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<Notice?>(null)
    var zoom by mutableFloatStateOf(1f)
        private set
    var hasFlash by mutableStateOf(false)
        private set
    var canFlip by mutableStateOf(false)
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
        zoom = it.zoomRatio * (extraLens?.ratio ?: 1f)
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
            // Turning the phone during a recording must not turn the video.
            if (!recorder.isRecording) videoCapture?.targetRotation = captureRotation
            val shown = 90 * (previewView.display?.rotation ?: 0)
            if (testTurn == null) turn = nextTurn(turn, (orientation + shown) % 360)
        }
    }

    fun start() {
        owner.lifecycleScope.launch {
            allLenses = CapabilityReader(appContext).readLenses()
            openCameras()
        }
    }

    private fun openCameras() {
        val pending = ProcessCameraProvider.getInstance(appContext)
        pending.addListener({
            if (released) return@addListener
            val ready = runCatching { pending.get() }
                .onFailure { Log.e(TAG, "Camera could not start", it) }
                .getOrNull()
            if (ready == null) {
                problem = "The camera could not start."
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
            if (!canFlip) settings = settings.copy(front = front)
            sizeChanged()
            loadExtensions(ready)
        }, mainExecutor)
    }

    /** The user asked to try again after a problem. */
    fun retry() {
        problem = null
        if (provider == null) openCameras() else bind()
    }

    private fun sizeChanged() {
        val size = Size(previewView.width, previewView.height)
        if (released || provider == null || size.width <= 0 || size.height <= 0 || size == boundSize) return
        if (recorder.isRecording) return
        bind()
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

    private fun selector(): CameraSelector {
        val extra = extraLens?.cameraId
        return when {
            extra != null -> selectorFor(extra)
            isFront -> CameraSelector.DEFAULT_FRONT_CAMERA
            else -> CameraSelector.DEFAULT_BACK_CAMERA
        }
    }

    /** Runs only while the app is on screen, so nothing drains the battery in the background. */
    fun watchPhone(on: Boolean) {
        watchHeat(on)
        if (on) refreshLastPhoto()
        if (on && orientationListener.canDetectOrientation()) {
            orientationListener.enable()
        } else {
            orientationListener.disable()
        }
    }

    private fun watchHeat(on: Boolean) {
        val power = power
        if (Build.VERSION.SDK_INT < 29 || power == null) return
        (heatListener as? PowerManager.OnThermalStatusChangedListener)?.let(power::removeThermalStatusListener)
        heatListener = null
        if (!on) return
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            val plan = heatPlan(status)
            if (plan == heat) return@OnThermalStatusChangedListener
            Log.i(TAG, "Heat level $status")
            heat = plan
            plan.message?.let { notice = Notice(it) }
            if (plan.analysisGapMs == null) forgetScene()
            if (plan.stopRecording && recorder.isRecording) recorder.stop()
        }
        power.addThermalStatusListener(mainExecutor, listener)
        heatListener = listener
    }

    /** Finds the last shot again, because it may have been deleted in the gallery meanwhile. */
    private fun refreshLastPhoto() {
        owner.lifecycleScope.launch {
            val newest = PhotoStore.latest(appContext)
            if (!released && photosInProgress == 0) lastPhoto = newest
        }
    }

    fun release() {
        released = true
        recorder.stop()
        watchPhone(false)
        redEyePhoto?.cancel()
        storageWatch?.cancel()
        checks.values.forEach(Job::cancel)
        glide?.cancel()
        specialPhoto?.cancel()
        stopObserving()
        stopAnalysis()
        provider?.unbindAll()
        camera = null
        imageCapture = null
    }

    /** True while a photo or recording is under way that a camera change would ruin. */
    private val busy: Boolean
        get() = specialPhoto?.isActive == true || redEyePhoto?.isActive == true || recorder.isRecording

    fun flip() {
        if (!canFlip || busy) return
        settings = settings.copy(front = !isFront)
        torch = false
        changeCamera()
    }

    private fun changeCamera(lens: ZoomStop? = null) {
        extraLens = lens
        autoZoom = lens == null
        manualEv = null
        tracker.reset()
        darkSense.reset()
        readback = null
        checkSpecialModes()
        bind()
    }

    fun setMode(mode: CameraMode) {
        if (busy || mode == settings.mode) return
        settings = settings.copy(mode = mode)
        torch = false
        // Usually the picture changes shape as well, which sets the camera up again by itself.
        boundSize = null
        previewView.postDelayed({ sizeChanged() }, 80)
    }

    fun setShape(shape: PhotoShape) {
        if (!busy) settings = settings.copy(shape = shape)
    }

    fun setFlash(choice: FlashChoice) {
        if (torch) switchTorch(false)
        settings = settings.copy(flash = choice)
        prepareLight()
    }

    fun setRedEye(on: Boolean) {
        settings = settings.copy(redEye = on)
    }

    fun setRemember(on: Boolean) {
        settings = settings.copy(remember = on)
    }

    /** Back to how the app was when first installed. */
    fun resetSettings() {
        if (busy) return
        settings = CameraSettings(front = !canFlip && isFront)
        torch = false
        changeCamera()
    }

    fun switchTorch(on: Boolean) {
        if (!hasFlash) return
        torch = on
        camera?.cameraControl?.enableTorch(on)
        prepareLight()
    }

    fun changeTorchLevel(level: Int) {
        torchLevel = level
        camera?.cameraControl?.setTorchStrengthLevel(level)
    }

    /** Tells the camera which light to use for the next photo. */
    private fun prepareLight() {
        val capture = imageCapture ?: return
        // Night and HDR photos gather light over time; a flash would spoil them.
        val light = if (inSpecialMode) Light.NONE else chooseLight(settings.flash, hasFlash, isFront, isDark, torch)
        if (light == Light.SCREEN) capture.screenFlash = previewView.screenFlash
        capture.flashMode = when (light) {
            Light.NONE -> ImageCapture.FLASH_MODE_OFF
            Light.FLASH -> ImageCapture.FLASH_MODE_ON
            Light.FLASH_IF_NEEDED -> ImageCapture.FLASH_MODE_AUTO
            Light.SCREEN -> ImageCapture.FLASH_MODE_SCREEN
        }
    }

    val evRange: ClosedFloatingPointRange<Float> get() = lens?.ev ?: 0f..0f

    /** Sets brightness by hand; null hands it back to the app. */
    fun changeEv(ev: Float?) {
        manualEv = ev
        val active = camera ?: return
        if (ev == null) exposurePolicy.reset()
        applyExposure(active, ev ?: 0f)
        if (ev != null) {
            val wanted = active.cameraInfo.exposureState.exposureCompensationIndex
            confirm("Exposure") { it.evIndex?.let { got -> got == wanted } }
        }
    }

    fun offers(choice: WhiteBalance) = choice.label in lens?.whiteBalance.orEmpty()

    fun setWhiteBalance(choice: WhiteBalance) {
        if (!offers(choice)) return
        settings = settings.copy(whiteBalance = choice)
        camera?.cameraControl?.setWhiteBalance(choice)
        confirm("Colour setting") { it.whiteBalance?.let { got -> got == choice.cameraMode() } }
    }

    val canLockFocus: Boolean get() = (lens?.focusAreas ?: 0) > 0

    /** Holds focus where it is until released, whatever moves in the picture. */
    fun lockFocus(on: Boolean) {
        val active = camera ?: return
        if (!on) {
            focusLocked = false
            focusPolicy.reset()
            active.cameraControl.cancelFocusAndMetering()
            return
        }
        val box = tracked.box ?: Box.around(.5f, .5f, .2f)
        focusLocked = focusAt(box.centerX * previewView.width, box.centerY * previewView.height, hold = true)
        if (focusLocked) {
            confirm("Focus lock", afterMs = 2500) {
                it.focusState?.let { state ->
                    state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                        state == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
                }
            }
        }
    }

    /** Reads back what the camera really did, and says so if a setting was ignored. */
    private fun confirm(name: String, afterMs: Long = 1500, check: (Readback) -> Boolean?) {
        checks[name]?.cancel()
        checks[name] = owner.lifecycleScope.launch {
            delay(afterMs)
            val answer = readback?.let(check)
            Log.i(TAG, "Confirmed $name: $answer")
            if (answer == false) notice = Notice("$name was not applied by this phone")
        }
    }

    /** A zoom button. Some lenses are separate cameras, which takes a moment to open. */
    fun goTo(stop: ZoomStop) {
        if (busy && (stop.cameraId != extraLens?.cameraId)) return
        glide?.cancel()
        if (stop.cameraId != null) {
            if (extraLens != stop) changeCamera(stop)
            return
        }
        if (extraLens != null) changeCamera()
        autoZoom = false
        glideTo(stop.ratio.coerceIn(minZoom, maxOf(minZoom, maxZoom)))
    }

    /** Pinching takes over from auto zoom. */
    fun pinch(factor: Float) {
        autoZoom = false
        glide?.cancel()
        val base = extraLens?.ratio ?: 1f
        applyZoom(zoomAfterPinch(zoom / base, factor, minZoom, maxZoom))
    }

    /** Hands zoom back to the app, starting from the normal view. */
    fun resumeAutoZoom() {
        if (busy) return
        if (extraLens != null) changeCamera()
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
        if (focusLocked) return focusAt(x, y, hold = true)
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
        if (released || active == null || analysis == null || heat.analysisGapMs == null) return
        val now = SystemClock.elapsedRealtime()
        val seen = tracker.update(frame.detections, now)
        tracked = seen
        isDark = darkSense.update(readback?.sceneBrightness, frame.light)
        // The maker's night and HDR modes ignore manual settings, so any of those rules them out.
        val byHand = manualEv != null || focusLocked || torch || settings.whiteBalance != WhiteBalance.AUTO
        photoMode = choosePhotoMode(
            seen.scene, isDark, frame.light,
            flashForcedOn = settings.flash == FlashChoice.ON,
            hasNight = hasNight && !byHand,
            hasHdr = hasHdr && !byHand,
        )

        if (!focusLocked) when (val focus = focusPolicy.update(seen.box, now)) {
            is FocusPolicy.Action.At ->
                focusAt(focus.x * previewView.width, focus.y * previewView.height, hold = true)
            FocusPolicy.Action.Release -> active.cameraControl.cancelFocusAndMetering()
            FocusPolicy.Action.None -> Unit
        }

        if (manualEv == null) {
            applyExposure(active, exposurePolicy.update(seen.scene, seen.box, frame.light, now))
        }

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
        if (busy) return
        if (PhotoStore.freeBytes() < PHOTO_SPACE_BYTES) {
            notice = Notice("Your storage is full. Free some space first.")
            return
        }
        if (imageCapture == null) {
            notice = Notice("The camera is still starting")
            return
        }
        if (photosInProgress >= MAX_PHOTOS_IN_PROGRESS) return
        val mode = photoMode
        val flashWillFire = settings.flash == FlashChoice.ON || (settings.flash == FlashChoice.AUTO && isDark)
        if (settings.redEye && hasFlash && flashWillFire && !torch && photosInProgress == 0) {
            takeRedEyePhoto(onShutter)
        } else if (mode != PhotoMode.NORMAL && photosInProgress == 0) {
            takeSpecialPhoto(mode, onShutter)
        } else {
            takeNow(onShutter)
        }
    }

    /** Shines the light for a moment first: pupils shrink, and small pupils don't glow red. */
    private fun takeRedEyePhoto(onShutter: () -> Unit) {
        notice = Notice("Look at the light")
        redEyePhoto = owner.lifecycleScope.launch {
            try {
                camera?.cameraControl?.enableTorch(true)
                delay(900)
            } finally {
                camera?.cameraControl?.enableTorch(false)
            }
            delay(200)
            takeNow(onShutter)
        }
    }

    /** Starts or stops a video. */
    fun toggleRecording() {
        if (recorder.isRecording) {
            recorder.stop()
            return
        }
        val video = videoCapture
        if (video == null) {
            notice = Notice("The camera is still starting")
            return
        }
        if (PhotoStore.freeBytes() < VIDEO_SPACE_BYTES) {
            notice = Notice("Not enough storage to record. Free some space first.")
            return
        }
        if (heat.stopRecording) {
            notice = Notice("Your phone is too hot to record. Let it cool first.")
            return
        }
        recordedSeconds = 0
        recorder.start(
            video,
            onSeconds = { if (recorder.isRecording) recordedSeconds = it },
            onFinished = { saved ->
                recordedSeconds = null
                storageWatch?.cancel()
                if (saved != null) lastPhoto = saved
                notice = Notice(if (saved != null) "Video saved to gallery" else "That video could not be saved")
            },
        )
        storageWatch = owner.lifecycleScope.launch {
            while (PhotoStore.freeBytes() > VIDEO_STOP_BYTES) delay(2000)
            notice = Notice("Storage is almost full, so recording stopped")
            recorder.stop()
        }
    }

    fun hasSoundPermission() = recorder.hasSoundPermission()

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
            applyZoom(zoomBefore / (extraLens?.ratio ?: 1f))
            takeNow(onShutter)
            return
        }
        applyZoom(zoomBefore / (extraLens?.ratio ?: 1f))
        if (mode == PhotoMode.NIGHT) notice = Notice("Hold steady")
        var finished = false
        specialPhoto = owner.lifecycleScope.launch {
            delay(600) // Let brightness and focus settle in the new mode.
            takeNow(onShutter) { finished = true }
            val giveUpAt = SystemClock.elapsedRealtime() + SPECIAL_PHOTO_TIMEOUT_MS
            while (!finished && SystemClock.elapsedRealtime() < giveUpAt) delay(50)
            if (released) return@launch
            bind()
            applyZoom(zoomBefore / (extraLens?.ratio ?: 1f))
        }
    }

    private fun takeNow(onShutter: () -> Unit, onDone: () -> Unit = {}) {
        val capture = imageCapture
        if (capture == null) {
            onDone()
            return
        }
        prepareLight()
        Log.i(TAG, "Taking photo: flash mode ${capture.flashMode}")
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

    private enum class Setup { FULL, NO_ANALYSIS, BASIC, VIDEO }

    private fun bind() {
        val cameras = provider ?: return
        if (released) return
        // The best setup first, then simpler ones for phones that reject it.
        boundSize = Size(previewView.width, previewView.height)
        val bound = if (isVideo) {
            tryBind(cameras, Setup.VIDEO)
        } else {
            listOf(Setup.FULL, Setup.NO_ANALYSIS, Setup.BASIC).any { tryBind(cameras, it) }
        }
        if (!bound) problem = "This camera could not be opened."
    }

    private fun tryBind(cameras: ProcessCameraProvider, setup: Setup): Boolean = attempt("$setup") {
        clearCamera(cameras)
        if (setup == Setup.VIDEO) {
            bindVideo(cameras)
            return@attempt
        }
        val previewBuilder = Preview.Builder().watchResults { readback = it }
        val captureBuilder = ImageCapture.Builder()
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
                gapMs = { heat.analysisGapMs },
                uprightTurn = { active.cameraInfo.getSensorRotationDegrees(captureRotation) },
                onFrame = { frame ->
                    mainExecutor.execute { if (analysis === looking) onFrame(frame) }
                },
            )
            analysis = looking
            looking.setAnalyzer(SubjectDetector.thread, scene)
        }
        useCamera(active, capture)
    }

    private fun bindVideo(cameras: ProcessCameraProvider) {
        val preview = Preview.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .build(),
            )
            .watchResults { readback = it }
            .build()
        preview.setSurfaceProvider(previewView.surfaceProvider)
        val video = recorder.newUseCase()
        video.targetRotation = captureRotation
        val active = cameras.bindToLifecycle(owner, selector(), preview, video)
        videoCapture = video
        useCamera(active, null)
    }

    private fun tryBindSpecial(cameras: ProcessCameraProvider, mode: PhotoMode): Boolean =
        attempt("$mode") {
            val manager = checkNotNull(extensions)
            val special = manager.getExtensionEnabledCameraSelector(
                selector(),
                if (mode == PhotoMode.NIGHT) ExtensionMode.NIGHT else ExtensionMode.HDR,
            )
            clearCamera(cameras)
            inSpecialMode = true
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

    private fun useCamera(active: Camera, capture: ImageCapture?) {
        camera = active
        imageCapture = capture
        hasFlash = active.cameraInfo.hasFlashUnit() && !testNoFlash
        lenses = realLenses(appContext, active.cameraInfo)
        val id = active.cameraInfo.cameraId()
        lens = allLenses.firstOrNull { it.id == id }
        stops = zoomStops(isFront, allLenses)
        prepareLight()
        if (torch && hasFlash) active.cameraControl.enableTorch(true)
        if (settings.whiteBalance != WhiteBalance.AUTO && offers(settings.whiteBalance)) {
            active.cameraControl.setWhiteBalance(settings.whiteBalance)
        }
        manualEv?.let { applyExposure(active, it) }
        problem = null
        zoomSource = active.cameraInfo.zoomState.also { it.observe(owner, zoomObserver) }
        stateSource = active.cameraInfo.cameraState.also { it.observe(owner, stateObserver) }
        val range = active.cameraInfo.zoomState.value
        Log.i(
            TAG,
            "Camera ready: id=$id front=$isFront mode=${settings.mode} stops=${stops.map { it.label }} zoom=${range?.minZoomRatio}..${range?.maxZoomRatio} " +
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
        videoCapture = null
        inSpecialMode = false
        focusLocked = false
        focusPolicy.reset()
        exposurePolicy.reset()
        zoomPolicy.reset()
    }

    private fun stopAnalysis() {
        analysis?.clearAnalyzer()
        analysis = null
        forgetScene()
    }

    private fun forgetScene() {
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

    companion object {
        /** Automated tests set this to see the app as if the phone were held sideways. */
        @VisibleForTesting
        var testTurn: Int? = null

        /** Automated tests set this to act like a front camera without a flash. */
        @VisibleForTesting
        var testNoFlash = false
    }
}
