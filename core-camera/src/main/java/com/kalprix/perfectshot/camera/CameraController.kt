package com.kalprix.perfectshot.camera

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CaptureResult
import android.os.BatteryManager
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.graphics.ImageFormat
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraInfo
import android.util.Range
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import com.kalprix.perfectshot.processing.SteadyPlan
import com.kalprix.perfectshot.processing.Steadier
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.video.LapseClock
import com.kalprix.perfectshot.video.cinematicExposure
import com.kalprix.perfectshot.video.filmingSeconds
import com.kalprix.perfectshot.video.tripodExposure
import androidx.camera.video.HighSpeedVideoSessionConfig
import com.kalprix.perfectshot.capability.CameraCapabilities
import com.kalprix.perfectshot.capability.CapabilityReader
import com.kalprix.perfectshot.capability.PhotoSize
import com.kalprix.perfectshot.scene.LightMap
import com.kalprix.perfectshot.processing.LiveEffect
import com.kalprix.perfectshot.processing.LiveTools
import com.kalprix.perfectshot.processing.Edit
import com.kalprix.perfectshot.processing.LongStack
import com.kalprix.perfectshot.processing.PhotoFinisher
import com.kalprix.perfectshot.processing.ToneWish
import com.kalprix.perfectshot.processing.planStack
import com.kalprix.perfectshot.assistant.planExposure
import com.kalprix.perfectshot.settings.PhotoStyle
import com.kalprix.perfectshot.settings.Strictness
import com.kalprix.perfectshot.assistant.Area
import com.kalprix.perfectshot.assistant.Gear
import com.kalprix.perfectshot.assistant.Goal
import com.kalprix.perfectshot.assistant.Outcome
import com.kalprix.perfectshot.assistant.Preset
import com.kalprix.perfectshot.assistant.Sight
import com.kalprix.perfectshot.assistant.Tip
import com.kalprix.perfectshot.assistant.TipGate
import com.kalprix.perfectshot.assistant.Setup as AssistantSetup
import com.kalprix.perfectshot.assistant.plan
import com.kalprix.perfectshot.assistant.tips
import com.kalprix.perfectshot.scene.Box
import com.kalprix.perfectshot.scene.ColourCast
import com.kalprix.perfectshot.scene.Lighting
import com.kalprix.perfectshot.scene.MomentPolicy
import com.kalprix.perfectshot.scene.nameLight
import com.kalprix.perfectshot.scene.seenWhenHeld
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
import com.kalprix.perfectshot.settings.Look
import com.kalprix.perfectshot.settings.Peaking
import com.kalprix.perfectshot.settings.PhotoFormat
import com.kalprix.perfectshot.settings.PhotoShape
import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.MicChoice
import com.kalprix.perfectshot.settings.SoundSettings
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize
import com.kalprix.perfectshot.settings.WhiteBalance
import com.kalprix.perfectshot.audio.Microphones
import com.kalprix.perfectshot.audio.SoundDesk
import com.kalprix.perfectshot.audio.SoundLevel
import com.kalprix.perfectshot.video.Pace
import com.kalprix.perfectshot.video.SoundPlan
import com.kalprix.perfectshot.video.VideoOffer
import com.kalprix.perfectshot.video.VideoRecorder
import com.kalprix.perfectshot.video.bitRate
import com.kalprix.perfectshot.video.secondsLeft
import java.io.File
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "PerfectShot"
private const val LEVEL_CROP = 1.65f
private const val CALM_SPEED = 1.5
private const val TRIPOD_LONGEST_NS = 1_000_000_000L
private const val FILM_SHUTTER_NS = 1_000_000_000L / 48
private const val MAX_PHOTOS_IN_PROGRESS = 3

/** More than this in one burst is nearly always a finger left on the button. */
private const val BURST_MOST = 60
private const val SPECIAL_PHOTO_TIMEOUT_MS = 15_000L

/** A one-line message for the screen. Each one is a new object, so repeats still show. */
/** Turning the phone faster than this, in degrees a second, moves the whole picture. */
private const val SWEEPING = 10.0

class Notice(val text: String, val important: Boolean = false)

/** A recommendation in use, with what came before it so that it can be undone. */
class Applied(val name: String, val changed: List<String>, val skipped: List<String>, val before: AssistantSetup)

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
    private val desk = SoundDesk()
    private val microphones = Microphones(appContext)
    private var meterJob: Job? = null
    private var soundPanelOpen = false
    var micsConnected by mutableStateOf<Set<MicChoice>>(emptySet())
        private set
    /** The microphone that will be, or is being, used. */
    var micInUse by mutableStateOf(MicChoice.BUILT_IN)
        private set
    var soundLevel by mutableStateOf<SoundLevel?>(null)
        private set
    /** Channels that the microphone really gives, once it has been listened to. */
    var micChannels by mutableStateOf<Int?>(null)
        private set
    val ownMicChannels: Int by lazy { microphones.ownChannels() }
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
    private val tipGate = TipGate()
    private val moment = MomentPolicy()
    private var consulting: Job? = null
    private var light: LightMap? = null
    private var cast: ColourCast? = null
    private var chasing = false
    private var zoomByHand = false
    /** A zoom that a recommendation asked for, kept through camera restarts. */
    private var presetZoom: Float? = null
    private var checkApplied = false

    /** The one suggestion on screen, if any. */
    var tip by mutableStateOf<Tip?>(null)
        private set
    /** What the assistant sees and measures, refreshed a few times a second. */
    var sight by mutableStateOf(Sight())
        private set
    /** The last goal, preset or tip that was applied. */
    var applied by mutableStateOf<Applied?>(null)
        private set
    /** Takes photos by itself at good moments. Always starts off. */
    var autoCapture by mutableStateOf(false)
        private set
    /** What automatic capture is waiting for. */
    var waitingFor by mutableStateOf("")
        private set
    /** Called to take a photo by itself, so the screen can blink as it does for the button. */
    var onMoment: (() -> Unit)? = null
    private var glide: Job? = null
    private var glideEndedAt = 0L
    private var specialPhoto: Job? = null
    private var inSpecialMode = false
    private var redEyePhoto: Job? = null
    private var storageWatch: Job? = null
    private var stopReason: String? = null
    private var levelShownAt = 0L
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
    val isPro: Boolean get() = settings.pro
    /** What this lens can do for video. */
    var videoOffer by mutableStateOf(VideoOffer())
        private set
    /** The video that will really be recorded: what was chosen, fitted to this lens. */
    val video: VideoSettings get() = videoOffer.fit(settings.video, byHand = byHand && shot.held)
    private val kind: VideoKind get() = if (isVideo) settings.video.kind else VideoKind.STANDARD
    private val cinematic: Boolean get() = kind == VideoKind.CINEMATIC
    /** Whether the app, rather than the camera, sets the exposure. Cinematic does so in Simple Mode as well. */
    private val byHand: Boolean get() = isPro || cinematic
    /** Slow motion leaves everything to the camera: Android allows apps no fine control there. */
    val handsOff: Boolean get() = kind.highSpeed
    /** How much the app's own steadying trims off: 1 is nothing. */
    var motionCrop by mutableFloatStateOf(1f)
        private set
    private val motion = MotionSensor(appContext)
    private var steadier: Steadier? = null
    private var steadierLens = 1f
    /** True while the phone rests on something firm. */
    var tripod by mutableStateOf(false)
        private set
    private var calmWatch: Job? = null
    private var calmPhoto: Job? = null
    private var filmClock: Job? = null
    /** Length of the video that a time-lapse or slow motion has made so far. */
    var filmedSeconds by mutableStateOf<Int?>(null)
        private set

    fun obstacle(kind: VideoKind): String? = videoOffer.obstacle(kind, looksWork)
    val canLevel: Boolean get() = motion.works && looksWork && !kind.highSpeed
    val isPaused: Boolean get() = paused
    private var paused by mutableStateOf(false)
    /** Seconds of video that still fit in storage. */
    var videoSecondsLeft by mutableLongStateOf(0L)
        private set
    /** What is set by hand in Professional Mode. Kept while in Simple Mode, ready to return to. */
    val shot: ManualShot
        get() = if (!cinematic) {
            ownShot
        } else {
            val base = if (isPro) ownShot else ManualShot()
            base.copy(shutterNs = base.shutterNs ?: FILM_SHUTTER_NS)
        }
    private var ownShot by mutableStateOf(sessionShot)
    /** False in Cinematic while the app looks after the film shutter. */
    val shutterByHand: Boolean get() = isPro && ownShot.shutterNs != null
    /** ISO and shutter in use at this moment, whoever chose them. */
    var liveExposure by mutableStateOf<Pair<Int, Long>?>(null)
        private set
    var liveFocus by mutableStateOf<Float?>(null)
        private set
    /** Stops above or below a normal exposure, or null when it can't be measured. */
    var meter by mutableStateOf<Float?>(null)
        private set
    /** Degrees from level, or null when unknown or not wanted. */
    var tilt by mutableStateOf<Float?>(null)
        private set
    var offersRaw by mutableStateOf(false)
        private set
    /** Whether the app can measure the picture, which automatic ISO or shutter needs. */
    var canMeasure by mutableStateOf(false)
        private set
    /** True while a slow shutter is open. */
    var exposing by mutableStateOf(false)
        private set
    /** Brightness spread of the live picture, or null while it is off or can't be measured. */
    /** Zebra, clipping and peaking to lay over the screen in video. */
    var toolMask by mutableStateOf<ToolMask?>(null)
        private set
    var histogram by mutableStateOf<FloatArray?>(null)
        private set
    /** Whether looks and on-screen tools can run on this phone's graphics chip. */
    var looksWork by mutableStateOf(true)
        private set
    private val finisher = PhotoFinisher(appContext)
    val canMakeHeic: Boolean get() = PhotoFinisher.canMakeHeic
    private var chosenExposure: Pair<Int, Long>? = null
    private var spot: Pair<Float, Float>? = null
    private var filledAt = 0L
    private var liveValues: Job? = null
    private val levelSensor = LevelSensor(appContext) { new ->
        // Half-degree steps are all the eye can use, and save a lot of redrawing.
        val rounded = new?.let { (it * 2).roundToInt() / 2f }
        if (rounded != tilt) tilt = rounded
    }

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
    var autoZoom by mutableStateOf(!saved.pro)
        private set

    private val zoomObserver = Observer<ZoomState> {
        zoom = it.zoomRatio * (extraLens?.ratio ?: 1f)
        steadier?.focal = steadierLens.toDouble() * it.zoomRatio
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
            if (!recorder.isRecording) {
                videoCapture?.targetRotation = captureRotation
                steadier?.held = held
            }
            val shown = 90 * (previewView.display?.rotation ?: 0)
            if (testTurn == null) turn = nextTurn(turn, (orientation + shown) % 360)
        }
    }

    /** How far clockwise the phone is held, in quarter turns. */
    private val held: Int get() = (360 - 90 * captureRotation) % 360

    /** The sensors run for steadying video, and for noticing a calm hand or a tripod in photos. */
    private fun watchMotion() {
        val forPhotos = watching && !isVideo
        motion.watch(watching && (steadier != null || forPhotos))
        calmWatch?.cancel()
        tripod = false
        if (!forPhotos || !motion.works) return
        calmWatch = owner.lifecycleScope.launch {
            while (true) {
                delay(400)
                // Even a careful hand wanders by more than this in two seconds.
                val spread = motion.log.spread(2_000_000_000L) ?: continue
                tripod = spread < if (tripod) 0.35 else 0.12
            }
        }
    }

    fun start() {
        finisher.rescue()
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
        watching = on
        if (on) microphones.watch(::micsChanged) else microphones.stopWatching()
        updateMics()
        updateListening()
        updateLevel()
        watchMotion()
        consultOften(on)
        // CameraX ends a recording by itself when the app is left; a time-lapse needs telling.
        if (!on && kind.lapse && recorder.isRecording) recorder.stop()
        if (on) refreshLastPhoto()
        if (on && orientationListener.canDetectOrientation()) {
            orientationListener.enable()
        } else {
            orientationListener.disable()
        }
    }

    private var watching = false

    private fun updateLevel() {
        val wanted = watching && (settings.level || settings.tips)
        levelSensor.watch(wanted)
        if (!wanted) tilt = null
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
            plan.message?.let { notice = Notice(it, important = true) }
            if (plan.analysisGapMs == null) forgetScene()
            if (plan.stopRecording && recorder.isRecording) {
                stopReason = "Your phone is too hot"
                recorder.stop()
            }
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
        desk.stopListening()
        meterJob?.cancel()
        calmWatch?.cancel()
        calmPhoto?.cancel()
        filmClock?.cancel()
        motion.watch(false)
        LiveEffect.steady(null)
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
        get() = exposing || specialPhoto?.isActive == true || redEyePhoto?.isActive == true || calmPhoto?.isActive == true ||
            merging?.isActive == true || longLeft != null || burst?.isActive == true || recorder.isRecording

    fun flip() {
        if (!canFlip || busy) return
        settings = settings.copy(front = !isFront)
        torch = false
        changeCamera()
    }

    private fun changeCamera(lens: ZoomStop? = null) {
        extraLens = lens
        presetZoom = null
        zoomByHand = lens != null
        applied = null
        autoZoom = lens == null && !isPro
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
        autoCapture = false
        presetZoom = null
        autoZoom = mode == CameraMode.PHOTO && !isPro && extraLens == null
        updateMics()
        updateListening()
        watchMotion()
        // Usually the picture changes shape as well, which sets the camera up again by itself.
        boundSize = null
        previewView.postDelayed({ sizeChanged() }, 80)
    }

    fun setVideo(change: (VideoSettings) -> VideoSettings) {
        if (busy) return
        settings = settings.copy(video = change(settings.video))
        if (isVideo) bind()
    }

    /** Simple Mode records sound just as it comes. */
    private val sound: SoundSettings get() = if (isPro) settings.sound else SoundSettings()

    fun setSound(change: (SoundSettings) -> SoundSettings) {
        val before = settings.sound
        val after = change(before)
        val rebuild = after.mic != before.mic || after.shape != before.shape
        // The kind of file and its microphone can't change halfway through.
        if (rebuild && busy) return
        settings = settings.copy(sound = after)
        desk.tuning = sound
        if (rebuild) {
            micChannels = null
            updateMics()
            if (isVideo) bind()
            updateListening()
        }
    }

    /** The sound panel shows the level, so the microphone listens while it is open. */
    fun showSound(open: Boolean) {
        soundPanelOpen = open
        if (!open) syncSound()
        updateListening()
    }

    /** Whether the present setup runs sound through the app's own processing. */
    private var processing = false

    /** Sound effects can only be changed during a recording that was started with one of them on. */
    var effectsAdjustable by mutableStateOf(true)
        private set

    /** Brings in the sound processing only once an effect is wanted, or takes it out again. */
    private fun syncSound() {
        if (isVideo && !recorder.isRecording && videoCapture != null && processing != sound.changesSound) bind()
    }

    private fun updateListening() {
        val wanted = soundPanelOpen && watching && !released && isPro && isVideo && hasSoundPermission()
        if (!recorder.isRecording) {
            if (wanted) desk.listen(microphones.source(micInUse)) else desk.stopListening()
        }
        val metering = wanted || (recorder.isRecording && isPro)
        if (!metering) {
            meterJob?.cancel()
            meterJob = null
            soundLevel = null
        } else if (meterJob?.isActive != true) {
            meterJob = owner.lifecycleScope.launch {
                while (true) {
                    desk.zoom = zoom
                    if (processing || !recorder.isRecording) soundLevel = desk.level()
                    desk.channelsIn?.let { micChannels = it }
                    delay(120)
                }
            }
        }
    }

    private fun updateMics() {
        micsConnected = microphones.connected()
        micInUse = microphones.pick(sound.mic)
        microphones.useBluetooth(watching && isVideo && micInUse == MicChoice.BLUETOOTH)
    }

    private fun micsChanged() {
        val before = micInUse
        updateMics()
        if (micInUse == before || !isVideo) return
        if (recorder.isRecording) {
            notice = Notice("A microphone was connected or removed. Check the sound after this video.", important = true)
        } else {
            bind()
            updateListening()
        }
    }

    /** The slowest shutter for video is one whole frame. */
    val shutterRange: LongRange?
        get() = lens?.shutterNs?.let { if (isVideo) it.first..minOf(it.last, 1_000_000_000L / video.fps) else it }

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
        remember(ManualShot())
        autoCapture = false
        updateLevel()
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
        // A flash needs the camera's own exposure, so it is off once that is set by hand.
        val noFlash = inSpecialMode || (isPro && shot.held)
        val light = if (noFlash) Light.NONE else chooseLight(settings.flash, hasFlash, isFront, isDark, torch)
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
        if (byHand && shot.anyManualExposure) return // The app's own metering uses it instead.
        applyExposure(active, ev ?: 0f)
        if (ev != null) {
            val wanted = active.cameraInfo.exposureState.exposureCompensationIndex
            confirm("Exposure") { it.evIndex?.let { got -> got == wanted } }
        }
    }

    fun offers(choice: WhiteBalance) = !handsOff && choice.label in lens?.whiteBalance.orEmpty()

    fun setWhiteBalance(choice: WhiteBalance) {
        if (!offers(choice)) return
        settings = settings.copy(whiteBalance = choice)
        remember(shot.copy(kelvin = null))
        askCamera()
        confirm("Colour setting") { it.whiteBalance?.let { got -> got == choice.cameraMode() } }
    }

    private fun remember(new: ManualShot) {
        if (cinematic && !isPro) return
        // The film shutter belongs to the mode, not to the user's own settings.
        val own = if (cinematic && new.shutterNs == FILM_SHUTTER_NS) new.copy(shutterNs = null) else new
        ownShot = own
        sessionShot = own
    }

    /** Switches between Simple and Professional. Hand-set values wait for the next visit. */
    fun setPro(on: Boolean) {
        if (busy || on == settings.pro) return
        settings = settings.copy(pro = on)
        presetZoom = null
        zoomByHand = false
        autoZoom = !on
        bind()
    }

    /** Exposure compensation does nothing once both ISO and shutter are set by hand. */
    /** The kind of photo in use. Professional Mode and video have their own ways. */
    val style: PhotoStyle get() = if (isPro || isVideo) PhotoStyle.AUTO else settings.style

    fun setStyle(style: PhotoStyle) {
        if (busy || style == settings.style) return
        settings = settings.copy(style = style)
        autoZoom = style != PhotoStyle.MACRO && extraLens == null
        zoomByHand = false
        presetZoom = if (style == PhotoStyle.MACRO) 2f else null
        bind()
    }

    fun setLong(seconds: Int = settings.longSeconds, trails: Boolean = settings.longTrails) {
        if (!busy) settings = settings.copy(longSeconds = seconds, longTrails = trails)
    }

    /** How near the lens is focused, for Macro. Null when the phone doesn't say. */
    var focusedCm by mutableStateOf<Int?>(null)
        private set

    val noiseChoices: Set<Strictness> get() = lens?.noiseChoices ?: setOf(Strictness.AUTO)
    val sharpeningChoices: Set<Strictness> get() = lens?.sharpeningChoices ?: setOf(Strictness.AUTO)

    fun setNoiseReduction(how: Strictness) {
        settings = settings.copy(noiseReduction = how)
        askCamera()
        how.cameraMode()?.let { wanted -> confirm("Noise reduction") { it.noiseReduction?.equals(wanted) } }
    }

    fun setSharpening(how: Strictness) {
        settings = settings.copy(sharpening = how)
        askCamera()
        how.cameraMode()?.let { wanted -> confirm("Sharpening") { it.sharpening?.equals(wanted) } }
    }

    val evWorks: Boolean get() = evRange.endInclusive > evRange.start && !handsOff && !(byHand && (shot.fullyManual || shot.exposureLock))

    val canSetExposure: Boolean get() = !handsOff && lens.let { it != null && it.manualSensor && it.iso != null && it.shutterNs != null }

    fun setIso(iso: Int?) = setExposure(shot.copy(iso = iso, exposureLock = false), "ISO")

    fun setShutter(ns: Long?) = setExposure(shot.copy(shutterNs = ns, exposureLock = false), "Shutter speed")

    private fun setExposure(new: ManualShot, name: String) {
        if (!canSetExposure || exposing) return
        val now = chosenExposure ?: readback?.let { back ->
            if (back.iso != null && back.shutterNs != null) back.iso to back.shutterNs else null
        } ?: (400 to 16_666_666L)
        remember(new)
        chosenExposure = if (new.anyManualExposure) (new.iso ?: now.first) to (new.shutterNs ?: now.second) else null
        // Compensation belongs to the camera's own exposure; the app now measures instead.
        camera?.let { applyExposure(it, if (new.anyManualExposure) 0f else manualEv ?: 0f) }
        askCamera()
        if (new.halfManual && !canMeasure) {
            notice = Notice(if (isVideo) "The other value stays fixed on this phone" else "The other value stays fixed while saving RAW + JPEG")
        }
        confirmExposure(name)
    }

    private fun confirmExposure(name: String) {
        val range = lens?.iso ?: return
        confirm(name) { back ->
            val asked = chosenExposure?.let { previewExposure(it.first, it.second, range) } ?: return@confirm null
            if (back.iso == null || back.shutterNs == null) return@confirm null
            // The other value may still be moving, so only the one set by hand is checked.
            val isoRight = shot.iso == null || abs(back.iso - asked.first) <= asked.first * 0.1
            val shutterRight = shot.shutterNs == null || abs(back.shutterNs - asked.second) <= asked.second * 0.1
            isoRight && shutterRight
        }
    }

    val canLockExposure: Boolean get() = lens?.exposureLock == true && !shot.anyManualExposure

    /** Holds the very ISO and shutter in use now, which works even where a camera's own lock doesn't. */
    fun lockExposure(on: Boolean) {
        val active = camera ?: return
        if (!on) {
            if (!shot.exposureLock) return
            remember(shot.copy(exposureLock = false))
            chosenExposure = null
            applyExposure(active, manualEv ?: 0f)
            askCamera()
            return
        }
        if (!canLockExposure || exposing) return
        val now = readback
        remember(shot.copy(exposureLock = true))
        if (canSetExposure && now?.iso != null && now.shutterNs != null) {
            chosenExposure = now.iso to now.shutterNs
            askCamera()
            confirm("Exposure lock") { back ->
                val asked = chosenExposure
                if (asked == null || back.iso == null || back.shutterNs == null) return@confirm null
                abs(back.iso - asked.first) <= asked.first * 0.1 && abs(back.shutterNs - asked.second) <= asked.second * 0.1
            }
        } else {
            chosenExposure = null
            askCamera()
            confirm("Exposure lock") { it.exposureLocked }
        }
    }

    fun setMetering(metering: Metering) {
        remember(shot.copy(metering = metering))
        spot = null
        aim()
    }

    val canSetFocus: Boolean get() = !handsOff && lens?.manualFocus == true

    fun offers(way: FocusWay): Boolean = when (way) {
        FocusWay.CONTINUOUS, FocusWay.SINGLE -> canLockFocus
        FocusWay.MACRO -> canLockFocus && "Macro" in lens?.focusModes.orEmpty()
        FocusWay.MANUAL -> canSetFocus
    }

    fun setFocusWay(way: FocusWay) {
        if (!offers(way)) return
        // Manual focus starts from wherever the lens is now.
        val start = if (way == FocusWay.MANUAL) readback?.focusDistance ?: shot.focus else shot.focus
        remember(shot.copy(focusWay = way, focus = start))
        focusLocked = false
        focusPolicy.reset()
        askCamera()
        when (way) {
            FocusWay.SINGLE, FocusWay.MACRO -> {
                focusAt(previewView.width / 2f, previewView.height / 2f, hold = true)
                if (way == FocusWay.MACRO) {
                    confirm("Macro focus") { it.focusMode?.let { mode -> mode == CaptureResult.CONTROL_AF_MODE_MACRO } }
                }
            }
            FocusWay.CONTINUOUS, FocusWay.MANUAL -> aim()
        }
    }

    fun setFocus(dioptres: Float) {
        if (!canSetFocus) return
        val closest = lens?.closestFocus ?: return
        remember(shot.copy(focusWay = FocusWay.MANUAL, focus = dioptres.coerceIn(0f, closest)))
        askCamera()
        confirm("Manual focus") { it.focusDistance?.let { got -> abs(got - shot.focus) <= closest * 0.08f } }
    }

    val canSetKelvin: Boolean get() = !handsOff && lens.let { it != null && it.manualColour && it.colour != null }

    /** Sets the colour of the light by hand; null goes back to automatic or the chosen preset. */
    fun setKelvin(kelvin: Int?, tint: Int = shot.tint) {
        if (!canSetKelvin) return
        remember(shot.copy(kelvin = kelvin, tint = tint))
        askCamera()
        val asked = gains() ?: return
        confirm("Colour temperature") {
            it.gains?.let { got -> abs(got.red - asked.red) < .2f && abs(got.blue - asked.blue) < .2f }
        }
    }

    private fun gains(): RggbChannelVector? {
        val kelvin = shot.kelvin ?: return null
        val calibration = lens?.colour ?: return null
        val (red, green, blue) = colourGains(kelvin, shot.tint, calibration)
        return RggbChannelVector(red, green, green, blue)
    }

    /** Sends every hand-set value to the camera. [stillShutter] uses the true shutter speed. */
    private fun askCamera(stillShutter: Boolean = false, still: Pair<Int, Long>? = null) {
        val active = camera ?: return
        if (inSpecialMode || handsOff) return
        val preset = settings.whiteBalance.takeIf(::offers) ?: WhiteBalance.AUTO
        if (!byHand) {
            active.cameraControl.ask(
                DirectRequest(
                    whiteBalance = preset, exposure = still, fps = videoFps(), optical = videoOptical(),
                    macroFocus = style == PhotoStyle.MACRO && offers(FocusWay.MACRO),
                ),
            )
            return
        }
        val isoRange = lens?.iso
        val exposure = chosenExposure.takeIf { shot.held && canSetExposure && isoRange != null }?.let { (iso, ns) ->
            if (stillShutter) iso to ns else previewExposure(iso, ns, isoRange!!)
        }
        // Keeps the maker's own colour tuning, taken from what the camera last used.
        val gains = if (canSetKelvin) gains() else null
        if (gains != null && colourTransform == null) colourTransform = readback?.colourTransform
        active.cameraControl.ask(
            DirectRequest(
                whiteBalance = preset,
                gains = gains,
                colourTransform = colourTransform,
                exposure = exposure,
                exposureLock = shot.exposureLock && exposure == null,
                focusDistance = shot.focus.takeIf { shot.focusWay == FocusWay.MANUAL && canSetFocus },
                macroFocus = shot.focusWay == FocusWay.MACRO && offers(FocusWay.MACRO),
                fps = videoFps(),
                optical = videoOptical(),
                noiseReduction = settings.noiseReduction.takeIf { isPro && !isVideo && it in noiseChoices } ?: Strictness.AUTO,
                sharpening = settings.sharpening.takeIf { isPro && !isVideo && it in sharpeningChoices } ?: Strictness.AUTO,
            ),
        )
    }

    private fun videoFps(): Int? {
        if (!isVideo || handsOff) return null
        val plan = video
        val pace = videoOffer.pace(plan.size, plan.fps)
        return plan.fps.takeIf { pace == Pace.STEADY || (byHand && shot.held) }
    }

    private fun videoOptical(): Boolean? = when {
        isVideo -> if (videoOffer.optical) video.steady.optical else null
        lens?.opticalStabilisation == true && settings.antiShake -> true
        else -> null
    }

    private var colourTransform: ColorSpaceTransform? = null

    /** Sizes to choose from; the first is the largest. */
    val sizes: List<PhotoSize> get() = lens?.jpegSizes.orEmpty()
    val chosenSize: PhotoSize? get() = sizes.firstOrNull { it.megapixels == settings.megapixels } ?: sizes.firstOrNull()

    fun setSize(size: PhotoSize) {
        if (busy) return
        settings = settings.copy(megapixels = if (size == sizes.firstOrNull()) 0 else size.megapixels)
        if (!isVideo) bind()
    }

    /** What is really being saved now: RAW needs Professional Mode and a lens that offers it. */
    val format: PhotoFormat get() = settings.format.takeIf { isPro && offers(it) } ?: PhotoFormat.JPEG

    fun offers(format: PhotoFormat): Boolean = when (format) {
        PhotoFormat.JPEG -> true
        PhotoFormat.HEIC -> canMakeHeic
        PhotoFormat.RAW, PhotoFormat.RAW_JPEG -> offersRaw
    }

    /** The look in use: Simple Mode always gives the camera's own picture. */
    private val look: Look get() = if (!looksWork) Look() else if (isPro) settings.look else style.look

    /** Drawing every frame costs a lot, so video only does it once a look or steadying asks for it. */
    private var drawing = false

    fun setLook(look: Look) {
        if (isVideo && !drawing && !look.untouched) {
            if (busy) {
                if (notice == null) notice = Notice("To change the look while recording, start with one on")
                return
            }
            settings = settings.copy(look = look)
            bind()
            return
        }
        settings = settings.copy(look = look)
        showLook()
    }

    private val liveTools: LiveTools
        get() = LiveTools(
            zebraFrom = settings.zebra.takeIf { it > 0 }?.let { it / 100f },
            clipping = settings.clipping,
            peakingAbove = when (settings.peaking) {
                Peaking.OFF -> null
                Peaking.LOW -> 0.30f
                Peaking.HIGH -> 0.14f
            },
        )

    private fun showLook() {
        // In video the file gets whatever is drawn here, so the tools go on a separate layer instead.
        LiveEffect.show(look, if (isVideo || !isPro) LiveTools() else liveTools)
        if (!isVideo || !liveTools.any) toolMask = null
        if (!settings.histogram) histogram = null
    }

    fun setFormat(format: PhotoFormat) {
        if (busy || !isPro || format == settings.format || !offers(format)) return
        val before = this.format
        settings = settings.copy(format = format)
        // HEIC is made from the camera's JPEG, so only RAW needs a different camera setup.
        val raw = setOf(PhotoFormat.RAW, PhotoFormat.RAW_JPEG)
        if (before in raw || format in raw) bind()
    }

    fun setGuides(change: (CameraSettings) -> CameraSettings) {
        settings = change(settings)
        updateLevel()
        showLook()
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
    private fun confirm(name: String, afterMs: Long = 700, check: (Readback) -> Boolean?) {
        checks[name]?.cancel()
        checks[name] = owner.lifecycleScope.launch {
            var answer: Boolean? = null
            // Cameras take a moment to obey, and slow phones longer, so give it a fair chance.
            for (attempt in 0 until 10) {
                delay(if (attempt == 0) afterMs else 400)
                answer = readback?.let(check)
                if (answer == true) break
            }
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
        zoomByHand = true
        presetZoom = null
        glideTo(stop.ratio.coerceIn(minZoom, maxOf(minZoom, maxZoom)))
    }

    /** Pinching takes over from auto zoom. */
    fun pinch(factor: Float) {
        autoZoom = false
        zoomByHand = true
        presetZoom = null
        glide?.cancel()
        val base = extraLens?.ratio ?: 1f
        applyZoom(zoomAfterPinch(zoom / base, factor, minZoom, maxZoom))
    }

    /** Hands zoom back to the app, starting from the normal view. */
    fun resumeAutoZoom() {
        if (busy) return
        if (extraLens != null) changeCamera()
        autoZoom = true
        zoomByHand = false
        presetZoom = null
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

    /** Points metering where the chosen mode wants it, without moving focus. */
    private fun aim() {
        val active = camera ?: return
        val width = previewView.width.toFloat()
        val height = previewView.height.toFloat()
        val area = when (shot.metering) {
            Metering.CENTRE -> previewView.meteringPointFactory.createPoint(width / 2, height / 2, 0.5f)
            Metering.SPOT -> {
                val (x, y) = spot ?: (.5f to .5f)
                previewView.meteringPointFactory.createPoint(x * width, y * height, 0.08f)
            }
            Metering.SUBJECT, Metering.MATRIX -> null
        }
        focusPolicy.reset()
        if (!isPro || area == null) {
            active.cameraControl.cancelFocusAndMetering()
            return
        }
        val action = FocusMeteringAction.Builder(area, FocusMeteringAction.FLAG_AE).disableAutoCancel().build()
        if (active.cameraInfo.isFocusMeteringSupported(action)) active.cameraControl.startFocusAndMetering(action)
    }

    /** The user tapped the picture: make whatever is there the subject. */
    fun tap(touchX: Float, touchY: Float): Boolean {
        val width = previewView.width.toFloat()
        val height = previewView.height.toFloat()
        if (width <= 0 || height <= 0 || handsOff) return false
        // Steadying shows only the middle of what the camera sees.
        val x = width / 2 + (touchX - width / 2) / motionCrop
        val y = height / 2 + (touchY - height / 2) / motionCrop
        val now = SystemClock.elapsedRealtime()
        if (isPro) {
            spot = x / width to y / height
            when (shot.focusWay) {
                FocusWay.MANUAL -> {
                    if (shot.metering == Metering.SPOT) aim() else notice = Notice("Focus is set by hand")
                    return shot.metering == Metering.SPOT
                }
                FocusWay.SINGLE, FocusWay.MACRO -> return focusAt(x, y, hold = true)
                FocusWay.CONTINUOUS -> Unit
            }
        }
        if (focusLocked) return focusAt(x, y, hold = true)
        val found = analysis != null && tracker.tap(x / width, y / height, now)
        if (analysis != null && (!isVideo || found)) {
            focusPolicy.userFocused(Box.around(x / width, y / height, 0.2f), now)
        }
        // With no scene analysis the focus lets go by itself, as nothing else would release it.
        return focusAt(x, y, hold = analysis != null && (!isVideo || found))
    }

    /** Focuses and sets brightness at a point. Returns false if this camera can't. */
    private fun focusAt(x: Float, y: Float, hold: Boolean, face: Box? = null): Boolean {
        val active = camera ?: return false
        // An eye needs a small focus area; brightness still comes from the whole face.
        val point = if (face == null) {
            previewView.meteringPointFactory.createPoint(x, y)
        } else {
            previewView.meteringPointFactory.createPoint(x, y, 0.07f)
        }
        val metering = if (isPro) shot.metering else Metering.SUBJECT
        val flags = if (metering == Metering.SUBJECT && face == null) {
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        } else {
            FocusMeteringAction.FLAG_AF
        }
        val action = FocusMeteringAction.Builder(point, flags).apply {
            val factory = previewView.meteringPointFactory
            if (metering == Metering.SUBJECT && face != null) {
                addPoint(factory.createPoint(face.centerX * previewView.width, face.centerY * previewView.height), FocusMeteringAction.FLAG_AE)
            }
            if (metering == Metering.CENTRE) {
                addPoint(factory.createPoint(previewView.width / 2f, previewView.height / 2f, 0.5f), FocusMeteringAction.FLAG_AE)
            }
            if (metering == Metering.SPOT) addPoint(factory.createPoint(x, y, 0.08f), FocusMeteringAction.FLAG_AE)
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
        val raw = tracker.update(frame.detections, now, frame.fresh)
        // Sweeping the phone across a still scene makes everything seem to move.
        val seen = if (raw.moving && motion.speed() > SWEEPING) raw.copy(moving = false) else raw
        tracked = seen
        light = frame.light
        cast = frame.cast
        histogram = frame.histogram
        toolMask = frame.tools.takeIf { isVideo && isPro && motionCrop == 1f }
        isDark = darkSense.update(if (chosenExposure != null) trueBrightness() else readback?.sceneBrightness, frame.light)
        // The maker's night and HDR modes ignore manual settings, so any of those rules them out.
        val userChose = manualEv != null || focusLocked || torch || settings.whiteBalance != WhiteBalance.AUTO
        photoMode = choosePhotoMode(
            seen.scene, isDark, frame.light,
            flashForcedOn = settings.flash == FlashChoice.ON,
            hasNight = hasNight && !userChose && style == PhotoStyle.AUTO,
            hasHdr = hasHdr && !userChose && style == PhotoStyle.AUTO,
        )

        if (isPro) photoMode = PhotoMode.NORMAL
        if (byHand) measure(seen, frame.light, now)
        // In video the camera's own continuous focus is smoother than refocusing again and again.
        // Something the user tapped is followed there too.
        val chase = isVideo && !handsOff && (tracker.following || chasing)
        if (tracker.following) chasing = chase
        val follow = (!isVideo || chase) && !focusLocked && (!isPro || shot.focusWay == FocusWay.CONTINUOUS)
        if (follow) when (val focus = focusPolicy.update(seen.box.takeIf { !isVideo || tracker.following }, now, seen.eye)) {
            is FocusPolicy.Action.At ->
                focusAt(focus.x * previewView.width, focus.y * previewView.height, hold = true, face = seen.box.takeIf { seen.eye != null })
            FocusPolicy.Action.Release -> {
                chasing = false
                aim()
            }
            FocusPolicy.Action.None -> Unit
        }

        if (manualEv == null && !byHand) {
            applyExposure(active, exposurePolicy.update(seen.scene, seen.box, frame.light, now))
        }

        if (autoZoom) {
            val moving = glide?.isActive == true || now - glideEndedAt < 400
            zoomPolicy.update(seen, zoom, ZoomLimits(minZoom, maxZoom, lenses), isDark, moving, now)
                ?.let(::glideTo)
        }

        if (autoCapture && !isVideo && !busy && photosInProgress == 0) {
            val good = moment.update(seen, motion.speed(), now)
            waitingFor = moment.waitingFor
            if (good) {
                Log.i(TAG, "Automatic photo of ${seen.scene}")
                onMoment?.invoke()
            }
        }
    }

    /** The scene's brightness in EV. With settings made by hand the picture itself says how far off they are. */
    private fun trueBrightness(): Float? {
        val metered = readback?.sceneBrightness ?: return null
        val exposure = camera?.cameraInfo?.exposureState ?: return metered
        return if (chosenExposure != null) {
            light?.let { metered + meterStops(it.mean) }
        } else {
            metered + exposure.exposureCompensationIndex * exposure.exposureCompensationStep.toFloat()
        }
    }

    /** What is set by hand, which the assistant leaves alone until "Return to Auto". */
    val byUser: Set<Area>
        get() = buildSet {
            if (manualEv != null || (isPro && ownShot.held)) add(Area.EXPOSURE)
            if (settings.whiteBalance != WhiteBalance.AUTO || (isPro && ownShot.kelvin != null)) add(Area.COLOUR)
            if (focusLocked || (isPro && ownShot.focusWay != FocusWay.CONTINUOUS)) add(Area.FOCUS)
            if (zoomByHand || presetZoom != null) add(Area.ZOOM)
        }

    val gear: Gear
        get() {
            val lens = lens ?: return Gear()
            return Gear(
                iso = lens.iso, shutterNs = lens.shutterNs, aperture = lens.apertures.firstOrNull() ?: 1.8f,
                manualExposure = lens.manualSensor && lens.iso != null && lens.shutterNs != null,
                manualColour = lens.manualColour && lens.colour != null,
                closestFocus = lens.closestFocus ?: 0f,
                equivalentMm = lens.equivalentMm ?: 26f,
                flash = hasFlash,
                zoom = ZoomLimits(minZoom, maxZoom, lenses),
                colours = WhiteBalance.entries.filter { it.label in lens.whiteBalance }.toSet(),
                ev = lens.ev,
                looks = looksWork,
                lockFocus = canLockFocus,
                noCinematic = when {
                    !lens.manualSensor -> "this lens doesn't let apps set the shutter"
                    lens.paces.none { 24 in it } -> "this lens doesn't offer apps 24 FPS"
                    else -> null
                },
                fastestVideo = lens.videos.filter { !it.highSpeed && it.fps >= 25 }.maxOfOrNull { it.height } ?: 1080,
                upright = held == 0,
            )
        }

    private fun look(): Sight {
        val light = light
        val face = tracked.box?.takeIf { tracked.scene == Scene.PERSON || tracked.scene == Scene.GROUP }
        val colour = lens?.colour
        val gains = readback?.gains
        val kelvin = if (colour == null || gains == null || Area.COLOUR in byUser) null else kelvinFrom(gains.red, gains.blue, colour)
        val ev = trueBrightness()
        return Sight(
            seen = tracked,
            box = tracked.box?.seenWhenHeld(held),
            dark = isDark,
            lighting = light?.let { nameLight(it, face, isDark, ev, kelvin, cast, Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) } ?: Lighting.NORMAL,
            highlights = light?.highlights,
            shadows = light?.shadows,
            mean = light?.mean,
            ev = ev,
            kelvin = kelvin,
            tilt = tilt,
            tripod = tripod,
            focusDioptres = readback?.focusDistance,
            shutterNs = readback?.shutterNs,
            zoom = zoom,
        )
    }

    /** Thinks about three times a second, and less often when the phone is hot. */
    private fun consultOften(on: Boolean) {
        consulting?.cancel()
        tipGate.clear()
        tip = null
        if (!on) return
        consulting = owner.lifecycleScope.launch {
            while (true) {
                val gap = heat.analysisGapMs
                delay(maxOf(300L, gap ?: 2000L))
                if (camera == null || gap == null || busy || handsOff || kind.lapse) {
                    tipGate.clear()
                    tip = null
                    continue
                }
                sight = look()
                focusedCm = readback?.focusDistance?.takeIf { style == PhotoStyle.MACRO && it > 0.5f }?.let { (100 / it).roundToInt() }
                if (!settings.tips || testNoTips) {
                    tip = null
                    continue
                }
                val hand = byUser
                val wanted = tips(sight, gear, setupNow(), hand).filter { it.key != "zoom" || !autoZoom }
                tip = tipGate.update(wanted, SystemClock.elapsedRealtime())
            }
        }
    }

    private fun setupNow() = AssistantSetup(settings, ownShot, manualEv, if (autoZoom) null else zoom)

    fun setTips(on: Boolean) {
        settings = settings.copy(tips = on)
        updateLevel()
        tipGate.clear()
        tip = null
    }

    /** Turns automatic capture on or off. */
    fun captureByItself(on: Boolean) {
        autoCapture = on && !isVideo
        moment.reset()
        waitingFor = ""
    }

    fun dismissTip() {
        tipGate.close(SystemClock.elapsedRealtime())
        tip = null
    }

    fun applyTip() {
        val chosen = tip ?: return
        if (busy) return
        dismissTip()
        if (chosen.backToAuto) returnToAuto() else chosen.apply?.let { apply("Tip", it()) }
    }

    fun apply(goal: Goal) = apply(goal.label, plan(goal, setupNow(), look(), gear))

    fun apply(preset: Preset) = apply(preset.label, plan(preset, setupNow(), look(), gear))

    private fun apply(name: String, outcome: Outcome) {
        if (busy) return
        val before = setupNow()
        Log.i(TAG, "Applying $name: ${outcome.changed} skipped ${outcome.skipped}")
        use(outcome.setup)
        applied = Applied(name, outcome.changed, outcome.skipped, before)
    }

    /** Puts everything back as it was before the last recommendation. */
    fun undo() {
        val last = applied ?: return
        if (busy) return
        use(last.before)
        applied = null
        notice = Notice("Undone")
    }

    /** Hands exposure, colour, focus and zoom back to the app. */
    fun returnToAuto() {
        if (busy) return
        use(AssistantSetup(settings.copy(whiteBalance = WhiteBalance.AUTO), ManualShot(), null, null))
        applied = null
        notice = Notice("Back to automatic")
    }

    private fun use(setup: AssistantSetup) {
        val old = settings
        val new = setup.settings.copy(front = old.front)
        glide?.cancel()
        val changesMode = new.mode != old.mode
        if (changesMode) {
            torch = false
            autoCapture = false
        }
        settings = new
        ownShot = setup.shot
        sessionShot = setup.shot
        presetZoom = setup.zoom
        zoomByHand = false
        autoZoom = setup.zoom == null && !isPro && !isVideo && extraLens == null
        updateLevel()
        val restart = changesMode || new.pro != old.pro || new.shape != old.shape || new.look != old.look || new.style != old.style ||
            new.format != old.format || new.megapixels != old.megapixels || (isVideo && (new.video != old.video || new.sound != old.sound))
        if (extraLens != null && setup.zoom != null) extraLens = null
        checkApplied = true
        if (changesMode) {
            updateMics()
            updateListening()
            watchMotion()
        }
        if (restart) {
            manualEv = setup.ev
            boundSize = null
            previewView.postDelayed({ sizeChanged() }, 80)
            return
        }
        if (focusLocked) lockFocus(false)
        restoreManualValues()
        changeEv(setup.ev)
        prepareLight()
        setup.zoom?.let { glideTo(it.coerceIn(minZoom, maxOf(minZoom, maxZoom))) }
            ?: if (autoZoom) zoomPolicy.reset() else glideTo(1f.coerceIn(minZoom, maxOf(minZoom, maxZoom)))
        checkWhatWasApplied()
    }

    /** Compares what was asked with what the camera reports, and adds anything this lens refused. */
    private fun checkWhatWasApplied() {
        if (!checkApplied) return
        checkApplied = false
        if (byHand && shot.anyManualExposure && chosenExposure != null) confirmExposure("Exposure")
        val last = applied ?: return
        val got = video
        val asked = settings.video
        if (isVideo && (got.size != asked.size || got.fps != asked.fps)) {
            applied = Applied(
                last.name, last.changed,
                last.skipped + "${asked.size.label} at ${asked.fps} FPS isn't available here, so it's ${got.size.label} at ${got.fps}", last.before,
            )
        }
    }

    /** Reads the exposure meter, and moves whichever of ISO and shutter is still automatic. */
    private fun measure(seen: Tracked, light: LightMap, now: Long) {
        val isoRange = lens?.iso
        var reading = meterStops(measured(light, shot.metering, seen.box, spot))
        val chosen = chosenExposure
        if (chosen != null && isoRange != null && !exposing) {
            // The live view may use a stand-in exposure; allow for what the photo will really get.
            reading += stopsBetween(previewExposure(chosen.first, chosen.second, isoRange), chosen)
            val shutterRange = shutterRange
            if (shot.halfManual && shutterRange != null && now - filledAt > 220) {
                filledAt = now
                val error = reading - (manualEv ?: 0f)
                val next = if (cinematic && shot.iso == null && shot.shutterNs == FILM_SHUTTER_NS) {
                    cinematicExposure(chosen, error, isoRange, shutterRange, 24)
                } else {
                    fillIn(shot, chosen, error, isoRange, shutterRange, if (tripod) TRIPOD_LONGEST_NS else PREVIEW_LONGEST_NS)
                }
                if (next != chosen) {
                    chosenExposure = next
                    askCamera()
                }
            }
        }
        meter = reading
    }

    /** Keeps the numbers on screen up to date, a few times a second. */
    private fun showLiveValues() {
        liveValues?.cancel()
        if (!isPro) return
        liveValues = owner.lifecycleScope.launch {
            while (true) {
                val back = readback
                liveExposure = chosenExposure
                    ?: if (back?.iso != null && back.shutterNs != null) back.iso to back.shutterNs else null
                liveFocus = back?.focusDistance
                delay(250)
            }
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
        if (merges || style == PhotoStyle.LONG) {
            if (photosInProgress > 0) return
            val vendor = if (style == PhotoStyle.NIGHT) PhotoMode.NIGHT else PhotoMode.HDR
            when {
                style == PhotoStyle.LONG -> takeLong(onShutter)
                if (style == PhotoStyle.NIGHT) hasNight else hasHdr -> takeSpecialPhoto(vendor, onShutter)
                else -> takeMerged(onShutter)
            }
            return
        }
        val mode = photoMode
        val flashWillFire = settings.flash == FlashChoice.ON || (settings.flash == FlashChoice.AUTO && isDark)
        if (settings.redEye && hasFlash && flashWillFire && !(isPro && shot.held) && !torch && photosInProgress == 0) {
            takeRedEyePhoto(onShutter)
        } else if (mode != PhotoMode.NORMAL && photosInProgress == 0) {
            takeSpecialPhoto(mode, onShutter)
        } else {
            whenCalm { takeNow(onShutter) }
        }
    }

    private val merges: Boolean get() = style == PhotoStyle.NIGHT || style == PhotoStyle.HDR

    private var merging: Job? = null
    private var burst: Job? = null
    private var endLong = false
    private var endBurst = false

    /** Seconds left of a long exposure, or null when none is running. */
    var longLeft by mutableStateOf<Int?>(null)
        private set
    /** Photos taken in the burst under way, or 0. */
    var burstCount by mutableIntStateOf(0)
        private set

    /** Takes one photo into a private file. False if the camera failed or went away. */
    private suspend fun shootInto(file: File, onStarted: () -> Unit = {}): Boolean = suspendCancellableCoroutine { waiting ->
        val capture = imageCapture
        if (capture == null) {
            waiting.resume(false)
            return@suspendCancellableCoroutine
        }
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(), mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onCaptureStarted() = onStarted()
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    if (waiting.isActive) waiting.resume(true)
                }
                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "A photo for merging failed", exception)
                    if (waiting.isActive) waiting.resume(false)
                }
            },
        )
    }

    /** The exposure an ordinary photo would get, leaving out what the app holds back for bright skies. */
    private fun neutralExposure(): Pair<Int, Long>? {
        val iso = readback?.iso ?: return null
        val ns = readback?.shutterNs ?: return null
        val state = camera?.cameraInfo?.exposureState
        val held = if (manualEv != null || state == null) 0f else state.exposureCompensationIndex * state.exposureCompensationStep.toFloat()
        return iso to (ns / 2.0.pow(held.toDouble())).toLong()
    }

    /** Night and HDR: several photos in a row, lined up and merged afterwards. */
    private fun takeMerged(onShutter: () -> Unit) {
        val night = style == PhotoStyle.NIGHT
        val name = style.label
        val light = light
        val people = tracked.moving || tracked.scene in setOf(Scene.PERSON, Scene.GROUP, Scene.PET)
        val isoRange = lens?.iso
        val times = lens?.shutterNs
        val metered = neutralExposure()
        val highlights = light?.highlights ?: 0f
        val under = if (night) 0f else (1f + highlights * 7).coerceAtMost(2.3f)
        val frames = if (!night) 5 else if (tripod) 6 else 8
        val plan = if (!canSetExposure || isoRange == null || times == null || metered == null) null else {
            val slowest = when {
                !night -> 20_000_000L
                tripod && !people -> 500_000_000L
                people -> 40_000_000L
                else -> 83_000_000L
            }
            planStack(metered.first, metered.second, isoRange, times, under, slowest, frames)
        }
        Log.i(TAG, "Merging for $name: metered $metered, $plan")
        photosInProgress++
        exposing = true
        notice = Notice("Hold still")
        merging = owner.lifecycleScope.launch {
            val stamp = PhotoStore.newStamp()
            val files = mutableListOf<File>()
            var stops = plan?.stopsUnder ?: 0f
            try {
                imageCapture?.flashMode = ImageCapture.FLASH_MODE_OFF
                if (plan != null) {
                    askCamera(still = plan.iso to plan.ns)
                } else if (!night) {
                    // Without direct control, ask the camera's own metering for less light and let it settle.
                    camera?.let { applyExposure(it, -1.3f) }
                    delay(700)
                    stops = 1.3f
                }
                for (i in 0 until frames) {
                    val file = finisher.frameFile(stamp, i)
                    val good = withTimeoutOrNull(8000) { shootInto(file) { if (i == 0) onShutter() } } == true
                    if (good) files += file else {
                        file.delete()
                        break
                    }
                }
            } finally {
                exposing = false
                if (camera != null) {
                    askCamera()
                    prepareLight()
                    if (plan == null && !night) camera?.let { applyExposure(it, manualEv ?: 0f) }
                }
            }
            if (files.isEmpty()) {
                photosInProgress--
                notice = Notice("That photo didn't work. Try again.")
                return@launch
            }
            notice = Notice("Merging ${files.size} photos. You can move now.")
            finisher.finishStack(files, stamp, look, name, ToneWish(stops, lift = night)) { done ->
                photosInProgress--
                done.uri?.let { lastPhoto = it }
                notice = Notice(done.problem ?: if (done.uri == null) "Couldn't save. Is your storage full?" else "$name photo saved to gallery")
            }
        }
    }

    /** One real exposure when the light allows it, and otherwise many photos added up. */
    private fun takeLong(onShutter: () -> Unit) {
        val seconds = settings.longSeconds
        val total = seconds * 1_000_000_000L
        val gear = gear
        val ev = trueBrightness()
        val single = planExposure(ev, gear, total, total, gear.iso?.first ?: 100)
        if (single != null && single.second >= total * 0.7 && !settings.longTrails) {
            takeNow(onShutter, still = single)
            return
        }
        val each = planExposure(ev, gear, minOf(500_000_000L, total / 2), 1_000_000_000L, gear.iso?.first ?: 100)
        Log.i(TAG, "Long exposure: $seconds s, each photo $each")
        photosInProgress++
        exposing = true
        endLong = false
        longLeft = seconds
        if (!tripod) notice = Notice("Rest the phone on something firm, or everything will blur", important = true)
        owner.lifecycleScope.launch {
            val stamp = PhotoStore.newStamp()
            val stack = LongStack(settings.longTrails)
            val first = finisher.newFile(stamp)
            var count = 0
            try {
                imageCapture?.flashMode = ImageCapture.FLASH_MODE_OFF
                if (each != null) askCamera(still = each)
                val began = SystemClock.elapsedRealtime()
                while (!endLong && SystemClock.elapsedRealtime() - began < seconds * 1000L) {
                    val file = if (count == 0) first else finisher.frameFile(stamp, count)
                    val good = withTimeoutOrNull(8000) { shootInto(file) { if (count == 0) onShutter() } } == true
                    if (!good) {
                        file.delete()
                        break
                    }
                    stack.add(file, keep = count == 0)
                    count++
                    longLeft = (seconds - (SystemClock.elapsedRealtime() - began) / 1000).toInt().coerceAtLeast(0)
                    while (stack.waiting > 2) delay(20)
                }
            } finally {
                exposing = false
                longLeft = null
                if (camera != null) {
                    askCamera()
                    prepareLight()
                }
            }
            if (count == 0) {
                stack.close()
                photosInProgress--
                notice = Notice("That photo didn't work. Try again.")
                return@launch
            }
            notice = Notice("Merging $count photos")
            finisher.finish(first, look, heic = false, Edit("Long Exposure, $count photos merged", stack::finish)) { done ->
                stack.close()
                photosInProgress--
                done.uri?.let { lastPhoto = it }
                notice = Notice(done.problem ?: if (done.uri == null) "Couldn't save. Is your storage full?" else "Long exposure of $count photos saved")
            }
        }
    }

    /** Ends a long exposure early and keeps what it has. */
    fun finishLong() {
        endLong = true
    }

    /** True when holding the shutter takes one photo after another. */
    val canBurst: Boolean get() = !isVideo && !merges && style != PhotoStyle.LONG && !(isPro && (shot.held || format != PhotoFormat.JPEG))

    /** Takes photos until [stopBurst], as fast as the camera can. */
    fun startBurst(onShutter: () -> Unit) {
        if (busy || !canBurst || imageCapture == null || photosInProgress > 0) return
        burstCount = 0
        endBurst = false
        burst = owner.lifecycleScope.launch {
            val began = SystemClock.elapsedRealtime()
            var failed = false
            while (!endBurst && !failed && burstCount < BURST_MOST && PhotoStore.freeBytes() > PHOTO_SPACE_BYTES) {
                // Looks are added afterwards; don't let too many wait for that.
                while (photosInProgress >= 6) delay(30)
                val caught = CompletableDeferred<Boolean>()
                takeNow(onShutter, onCaught = { caught.complete(it) }, quiet = true)
                if (withTimeoutOrNull(8000) { caught.await() } == true) burstCount++ else failed = true
            }
            Log.i(TAG, "Burst: $burstCount photos in ${SystemClock.elapsedRealtime() - began} ms")
        }
        burst?.invokeOnCompletion {
            val taken = burstCount
            burstCount = 0
            if (taken > 0 && !released) mainExecutor.execute { notice = Notice("$taken photos saved to gallery") }
        }
    }

    fun stopBurst() {
        endBurst = true
    }

    /** With a slow shutter, waits up to a third of a second for the hand to be stiller. */
    private fun whenCalm(shoot: () -> Unit) {
        val slow = (readback?.shutterNs ?: 0) > 12_000_000L
        if (!settings.antiShake || !slow || tripod || !motion.works || motion.speed() < CALM_SPEED) return shoot()
        calmPhoto = owner.lifecycleScope.launch {
            val before = motion.speed()
            val until = SystemClock.elapsedRealtime() + 350
            while (motion.speed() > CALM_SPEED && SystemClock.elapsedRealtime() < until) delay(15)
            Log.i(TAG, "Anti-shake: turning at $before, took it at ${motion.speed()} degrees a second")
            calmPhoto = null
            shoot()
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
        if (!kind.silent) syncSound()
        val video = videoCapture
        if (if (kind.lapse) camera == null else video == null) {
            notice = Notice("The camera is still starting")
            return
        }
        if (PhotoStore.freeBytes() < VIDEO_SPACE_BYTES) {
            notice = Notice("Not enough storage to record. Free some space first.")
            return
        }
        if (batteryIsEmpty()) {
            notice = Notice("The battery is too low to record. Plug in your phone first.", important = true)
            return
        }
        if (heat.stopRecording) {
            notice = Notice("Your phone is too hot to record. Let it cool first.")
            return
        }
        stopReason = null
        recordedSeconds = 0
        desk.stopListening()
        desk.zoom = zoom
        desk.behindMs = 0
        desk.tooSlow = false
        effectsAdjustable = processing
        val finished = finished@{ saved: Uri? ->
            filmClock?.cancel()
            filmedSeconds = null
            recordedSeconds = null
            paused = false
            effectsAdjustable = true
            val behind = desk.behindMs
            Log.i(TAG, "Recording done, processed: $processing, sound behind by $behind ms")
            storageWatch?.cancel()
            measureSpace()
            if (saved != null) lastPhoto = saved
            val anotherMic = microphones.pick(sound.mic) != micInUse
            if (anotherMic) micsChanged() else updateListening()
            val why = stopReason
            stopReason = null
            notice = when {
                saved == null -> Notice("That video could not be saved", important = true)
                processing && !kind.silent && behind > 1000 -> Notice(
                    "Video saved, but your phone was too busy: the last ${(behind + 500) / 1000} seconds have no sound. Turn sound effects off to avoid this.",
                    important = true,
                )
                desk.tooSlow -> Notice("Video saved. Your phone was too busy for the sound effects, so part of the sound is plain.", important = true)
                why != null -> Notice("$why, so recording stopped. Your video is saved.", important = true)
                else -> Notice("Video saved to gallery")
            }
            if (saved != null && !kind.silent && !processing) checkSound(saved)
        }
        steadier?.reset()
        if (kind.lapse) {
            if (!startLapse(finished)) {
                recordedSeconds = null
                notice = Notice("This phone can't record a time-lapse at this size", important = true)
                return
            }
        } else recorder.start(
            checkNotNull(video),
            withSound = !kind.silent,
            onSeconds = { if (recorder.isRecording && !kind.highSpeed) recordedSeconds = it },
            onLevel = { loud ->
                // This comes with every tiny piece of sound, far more often than a meter needs redrawing.
                val now = SystemClock.elapsedRealtime()
                if (!processing && isPro && recorder.isRecording && now - levelShownAt >= 120) {
                    levelShownAt = now
                    val level = loud.toFloat()
                    soundLevel = SoundLevel(level, level)
                }
            },
            onPaused = { paused = it },
            onFinished = finished,
        )
        if (kind.highSpeed) countFilming { it * this.video.fps / 30 }
        updateListening()
        if (!kind.silent) checkMic()
        storageWatch = owner.lifecycleScope.launch {
            var reason: String? = null
            while (reason == null) {
                measureSpace()
                delay(2000)
                reason = when {
                    PhotoStore.freeBytes() <= VIDEO_STOP_BYTES -> "Storage is almost full"
                    batteryIsEmpty() -> "The battery is almost empty"
                    else -> null
                }
            }
            stopReason = reason
            recorder.stop()
        }
    }

    /** A phone that is far too busy can lose the end of the sound, and nobody should find out too late. */
    private fun checkSound(video: Uri) {
        owner.lifecycleScope.launch {
            val missing = withContext(Dispatchers.IO) { recorder.missingSoundMs(video) }
            Log.i(TAG, "Sound is shorter than the picture by $missing ms")
            if (missing > 1500 && !recorder.isRecording) {
                notice = Notice("Video saved, but your phone was too busy: about ${(missing + 500) / 1000} seconds have no sound", important = true)
            }
        }
    }

    /** Counts real time while filming, for modes whose video has its own idea of time. */
    private fun countFilming(filmed: (Int) -> Int) {
        filmClock?.cancel()
        filmClock = owner.lifecycleScope.launch {
            var ms = 0L
            var last = SystemClock.elapsedRealtime()
            while (recorder.isRecording) {
                delay(200)
                val now = SystemClock.elapsedRealtime()
                if (!paused) ms += now - last
                last = now
                recordedSeconds = (ms / 1000).toInt()
                filmedSeconds = filmed((ms / 1000).toInt())
            }
        }
    }

    private fun startLapse(finished: (Uri?) -> Unit): Boolean {
        val plan = video
        val short = plan.size.height
        val long = short * 16 / 9
        // The live view of a front camera is a mirror, so turning it back changes its direction as well.
        val turn = if (isFront) (360 - held) % 360 else held
        val surface = recorder.startLapse(short, long, bitRate(plan), turn, onStop = {
            LiveEffect.stopFilming { mainExecutor.execute { recorder.finishLapse(finished) } }
        }) ?: return false
        val clock = LapseClock(plan.speed)
        var last = 0L
        var skipped = 0L
        LiveEffect.film(surface, short, long, mirrored = isFront) { ns ->
            if (paused && last > 0) skipped += ns - last
            last = ns
            if (paused) null else clock.take(ns - skipped)
        }
        countFilming { (clock.filmedNs / 1_000_000_000L).toInt() }
        return true
    }

    /** Android has the last word on which microphone is used, so this looks at what it chose. */
    private fun checkMic() {
        val wanted = micInUse
        owner.lifecycleScope.launch {
            delay(2500)
            if (!recorder.isRecording || !hasSoundPermission()) return@launch
            val real = microphones.inUse(microphones.source(wanted))
            Log.i(TAG, "Microphone: wanted $wanted, using $real")
            if (real != null && real != wanted) {
                notice = Notice("Android is using the ${real.label} microphone, not ${wanted.label}", important = true)
            }
        }
    }

    fun togglePause() {
        if (kind.lapse) paused = !paused else if (paused) recorder.resume() else recorder.pause()
    }

    private fun measureSpace() {
        videoSecondsLeft = filmingSeconds(video, secondsLeft(PhotoStore.freeBytes(), VIDEO_STOP_BYTES, bitRate(video)))
    }

    private fun batteryIsEmpty(): Boolean {
        val state = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val level = state.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        return level in 0..2 && state.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0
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

    /**
     * [still] is an exposure for this photo alone. [onCaught] is called as soon as the camera is free
     * for the next photo, and [quiet] leaves out the message about saving.
     */
    private fun takeNow(
        onShutter: () -> Unit, still: Pair<Int, Long>? = null, quiet: Boolean = false, onCaught: (Boolean) -> Unit = {}, onDone: () -> Unit = {},
    ) {
        val capture = imageCapture
        if (capture == null) {
            onCaught(false)
            onDone()
            return
        }
        prepareLight()
        Log.i(TAG, "Taking photo: flash mode ${capture.flashMode}")
        photosInProgress++
        val back = readback
        val range = lens?.iso
        val longest = lens?.shutterNs?.last
        val rested = if (
            !isPro && tripod && isDark && canSetExposure && !torch && capture.flashMode == ImageCapture.FLASH_MODE_OFF &&
            back?.iso != null && back.shutterNs != null && range != null && longest != null
        ) {
            tripodExposure(back.iso, back.shutterNs, range, longest)
        } else {
            null
        }
        if (rested != null) Log.i(TAG, "On a tripod: $rested instead of ${back?.iso} ${back?.shutterNs}")
        // Action freezes movement as far as the light allows; the live picture stays automatic.
        val fast = if (style != PhotoStyle.ACTION || !canSetExposure || torch) null else {
            planExposure(trueBrightness()?.minus(manualEv ?: 0f), gear, 1_000_000L, 4_000_000L, 3200)?.also { capture.flashMode = ImageCapture.FLASH_MODE_OFF }
        }
        if (still != null) capture.flashMode = ImageCapture.FLASH_MODE_OFF
        val special = still ?: fast ?: rested
        if (fast != null) Log.i(TAG, "Action: $fast instead of ${back?.iso} ${back?.shutterNs}")
        val slow = special ?: chosenExposure?.takeIf { isPro && shot.held && it.second > PREVIEW_LONGEST_NS }
        if (slow != null) {
            exposing = true
            val seconds = slow.second / 1e9
            // The camera starts a fresh exposure, so the wait can be about twice the shutter time.
            if (seconds >= 1) notice = Notice("Keep still, up to ${(seconds * 2 + 1).roundToInt()} seconds")
            askCamera(stillShutter = true, still = special)
        }
        val format = format
        val look = look
        // Looks and HEIC are added afterwards, from a private copy that is kept until all is well.
        val finishing = format != PhotoFormat.RAW && (!look.untouched || format == PhotoFormat.HEIC)
        val stamp = PhotoStore.newStamp()
        val rough = if (finishing) finisher.newFile(stamp) else null
        var filesLeft = if (format == PhotoFormat.RAW_JPEG) 2 else 1

        fun shutterClosed() {
            if (slow != null) {
                exposing = false
                askCamera()
                if (special != null) prepareLight()
            }
        }

        fun finish(uri: Uri?, message: String) {
            photosInProgress--
            if (uri != null) lastPhoto = uri
            if (!quiet || uri == null) notice = Notice(message)
            onDone()
        }

        val good = if (format == PhotoFormat.JPEG) "Saved to gallery" else "${format.label} saved to gallery"
        var shown: Uri? = null
        val saved = object : ImageCapture.OnImageSavedCallback {
            override fun onCaptureStarted() = onShutter()

            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                // With RAW + JPEG this runs once for each file; the JPEG is the one to show.
                val raw = output.imageFormat == ImageFormat.RAW_SENSOR
                if (!raw || format == PhotoFormat.RAW) shown = output.savedUri
                if (--filesLeft > 0) return
                shutterClosed()
                onCaught(true)
                if (rough == null) {
                    finish(shown, good)
                    return
                }
                finisher.finish(rough, look, heic = format == PhotoFormat.HEIC) { done ->
                    finish(done.uri, done.problem ?: if (done.uri == null) "Couldn't save. Is your storage full?" else good)
                }
            }

            override fun onError(exception: ImageCaptureException) {
                Log.e(TAG, "Photo failed", exception)
                if (filesLeft <= 0) return
                filesLeft = 0
                shutterClosed()
                onCaught(false)
                rough?.delete()
                finish(
                    null,
                    if (exception.imageCaptureError == ImageCapture.ERROR_FILE_IO) {
                        "Couldn't save. Is your storage full?"
                    } else {
                        "That photo didn't work. Try again."
                    },
                )
            }
        }
        val resolver = appContext.contentResolver
        val picture = if (rough != null) {
            ImageCapture.OutputFileOptions.Builder(rough).build()
        } else {
            PhotoStore.newPhoto(resolver, raw = format == PhotoFormat.RAW, stamp = stamp)
        }
        if (format == PhotoFormat.RAW_JPEG) {
            val raw = PhotoStore.newPhoto(resolver, raw = true, stamp = stamp)
            capture.takePicture(raw, picture, mainExecutor, saved)
        } else {
            capture.takePicture(picture, mainExecutor, saved)
        }
    }

    private enum class Setup { FULL, NO_ANALYSIS, BASIC, VIDEO_FULL, VIDEO_LOOKING, VIDEO_EFFECT, VIDEO, VIDEO_PLAIN, SLOW, LAPSE_FULL, LAPSE }

    private fun bind() {
        val cameras = provider ?: return
        if (released) return
        // The best setup first, then simpler ones for phones that reject it.
        boundSize = Size(previewView.width, previewView.height)
        val bound = if (isVideo) {
            readOffer(cameras.getCameraInfo(selector()))
            leaveImpossibleKind()
            val wanted = videoSetups()
            val done = wanted.any { tryBind(cameras, it) }
            val standard = done || (settings.video.kind != VideoKind.STANDARD && run {
                notice = Notice("This phone refused ${settings.video.kind.label}, so it's on Standard", important = true)
                settings = settings.copy(video = settings.video.copy(kind = VideoKind.STANDARD))
                videoSetups().any { tryBind(cameras, it) }
            })
            standard || plainVideo { tryBind(cameras, Setup.VIDEO_PLAIN) }
        } else {
            val setups = listOf(Setup.FULL, Setup.NO_ANALYSIS, Setup.BASIC)
            setups.any { tryBind(cameras, it) } || dropRaw { setups.any { tryBind(cameras, it) } }
        }
        if (!bound) problem = "This camera could not be opened."
    }

    /** The best way first, for what the chosen mode needs. */
    private fun videoSetups(): List<Setup> {
        val plan = video
        val own = plan.kind.moving || plan.horizon
        val draw = own || !look.untouched
        return when {
            plan.kind.highSpeed -> listOf(Setup.SLOW)
            plan.kind.lapse -> if (isPro) listOf(Setup.LAPSE_FULL, Setup.LAPSE) else listOf(Setup.LAPSE)
            plan.kind == VideoKind.CINEMATIC -> listOf(if (draw) Setup.VIDEO_FULL else Setup.VIDEO_LOOKING)
            // Long recordings skip scene analysis to stay cool, unless the exposure depends on it.
            plan.kind == VideoKind.LONG && !(isPro && shot.halfManual) ->
                if (draw) listOf(Setup.VIDEO_EFFECT, Setup.VIDEO) else listOf(Setup.VIDEO)
            isPro && draw -> listOf(Setup.VIDEO_FULL, Setup.VIDEO_EFFECT, Setup.VIDEO)
            isPro -> listOf(Setup.VIDEO_LOOKING, Setup.VIDEO)
            own -> listOf(Setup.VIDEO_EFFECT)
            else -> listOf(Setup.VIDEO)
        }
    }

    private fun readOffer(info: CameraInfo) {
        lens = allLenses.firstOrNull { it.id == info.cameraId() }
        val (sizes, electronic) = recorder.abilities(info)
        val slowSizes = recorder.highSpeedSizes(info)
        videoOffer = lens.let { lens ->
            fun size(height: Int) = VideoSize.entries.firstOrNull { it.height == height }
            VideoOffer(
                fastest = VideoSize.entries.mapNotNull { size ->
                    lens?.videos?.filter { !it.highSpeed && it.height == size.height }?.maxOfOrNull { it.fps }?.let { size to it }
                }.toMap(),
                ranges = lens?.paces.orEmpty(),
                sizes = sizes,
                manual = lens?.manualSensor == true,
                optical = lens?.opticalStabilisation == true,
                electronic = electronic,
                slow = lens?.videos.orEmpty().filter { it.highSpeed }
                    .mapNotNull { mode -> size(mode.height)?.takeIf { it in slowSizes }?.let { it to mode.fps } },
                motionSensors = motion.works,
            )
        }
        Log.i(TAG, "Slow motion: camera ${lens?.videos.orEmpty().filter { it.highSpeed }}, recorder $slowSizes")
    }

    /** Switching lens can take away what a mode needs. */
    private fun leaveImpossibleKind() {
        val chosen = settings.video.kind
        val why = obstacle(chosen) ?: return
        notice = Notice("${chosen.label} is off: $why", important = true)
        settings = settings.copy(video = settings.video.copy(kind = VideoKind.STANDARD))
    }

    /** If the phone refuses the chosen video, goes back to the ordinary kind and says so. */
    private fun plainVideo(again: () -> Boolean): Boolean {
        val refused = video
        settings = settings.copy(video = VideoSettings(steady = Steady.OFF))
        if (!again()) return false
        notice = Notice("This phone refused ${refused.size.label} at ${refused.fps} with those settings, so it's on basic video", important = true)
        return true
    }

    /** If the phone can't start with RAW, goes back to JPEG and says so. */
    private fun dropRaw(again: () -> Boolean): Boolean {
        if (format != PhotoFormat.RAW && format != PhotoFormat.RAW_JPEG) return false
        notice = Notice("This phone can't start with ${settings.format.label}, so it's back to JPEG")
        settings = settings.copy(format = PhotoFormat.JPEG)
        return again()
    }

    private fun tryBind(cameras: ProcessCameraProvider, setup: Setup): Boolean = attempt("$setup") {
        clearCamera(cameras)
        when (setup) {
            Setup.VIDEO_FULL -> return@attempt bindVideo(cameras, looking = true, effect = true, plain = false)
            Setup.VIDEO_LOOKING -> return@attempt bindVideo(cameras, looking = true, effect = false, plain = false)
            Setup.VIDEO_EFFECT -> return@attempt bindVideo(cameras, looking = false, effect = true, plain = false)
            Setup.VIDEO -> return@attempt bindVideo(cameras, looking = false, effect = false, plain = false)
            Setup.VIDEO_PLAIN -> return@attempt bindVideo(cameras, looking = false, effect = false, plain = true)
            Setup.SLOW -> return@attempt bindSlow(cameras)
            Setup.LAPSE_FULL -> return@attempt bindLapse(cameras, look = true)
            Setup.LAPSE -> return@attempt bindLapse(cameras, look = false)
            else -> Unit
        }
        val info = cameras.getCameraInfo(selector())
        lens = allLenses.firstOrNull { it.id == info.cameraId() }
        offersRaw = ImageCapture.OUTPUT_FORMAT_RAW in
            ImageCapture.getImageCaptureCapabilities(info).supportedOutputFormats
        val previewBuilder = Preview.Builder().watchResults(::onResult)
        val captureBuilder = ImageCapture.Builder()
            .setTargetRotation(captureRotation)
        check(setup != Setup.BASIC || format == PhotoFormat.JPEG || format == PhotoFormat.HEIC) { "The simplest setup has no RAW" }
        if (setup != Setup.BASIC) {
            // 4:3 uses the whole sensor on nearly every phone.
            val resolution = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            previewBuilder.setResolutionSelector(resolution)
            val size = chosenSize?.takeIf { settings.megapixels > 0 }
            captureBuilder.setResolutionSelector(
                if (size == null) {
                    resolution
                } else {
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(size.width, size.height),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                            ),
                        )
                        .build()
                },
            )
            if (isPro) {
                // Takes the photo at once with the values as set, instead of measuring again first.
                captureBuilder.setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(100)
                when (format) {
                    PhotoFormat.JPEG, PhotoFormat.HEIC -> Unit
                    PhotoFormat.RAW -> captureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW)
                    PhotoFormat.RAW_JPEG -> captureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
                }
            } else if (style == PhotoStyle.ACTION || merges || style == PhotoStyle.LONG) {
                // Several photos in a row, or one at the right instant: no measuring again before each.
                captureBuilder.setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(97)
            } else {
                captureBuilder.setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            }
        }
        val preview = previewBuilder.build()
        val capture = captureBuilder.build()
        preview.setSurfaceProvider(previewView.surfaceProvider)

        val useCases = group().addUseCase(preview).addUseCase(capture)
        if (looksWork && (isPro || !look.untouched)) {
            showLook()
            useCases.addEffect(newEffect(video = false))
        }
        val looking = if (setup == Setup.FULL) buildAnalysis(wide = false) else null
        looking?.let(useCases::addUseCase)

        val active = cameras.bindToLifecycle(owner, selector(), useCases.build())
        if (looking != null) startLooking(active, looking)
        useCamera(active, capture)
    }

    private fun newEffect(video: Boolean) = LiveEffect.create(video) { problem ->
        Log.e(TAG, "Live looks are not possible here", problem)
        mainExecutor.execute {
            if (!looksWork || released) return@execute
            looksWork = false
            notice = Notice("Colour looks can't run on this phone")
            bind()
        }
    }

    private fun startLooking(active: Camera, looking: ImageAnalysis) {
        val scene = SceneAnalyzer(
            mirrored = isFront,
            gapMs = { heat.analysisGapMs },
            detectGapMs = { if (isVideo && tracker.following) 250 else if (recorder.isRecording) 1000 else if (isVideo) 500 else 0 },
            wantHistogram = { settings.histogram && settings.pro },
            wantTools = { liveTools.takeIf { isVideo && isPro && it.any && motionCrop == 1f } },
            uprightTurn = { active.cameraInfo.getSensorRotationDegrees(captureRotation) },
            onFrame = { frame ->
                mainExecutor.execute { if (analysis === looking) onFrame(frame) }
            },
        )
        analysis = looking
        looking.setAnalyzer(SubjectDetector.thread, scene)
    }

    private fun soundPlan(): SoundPlan {
        updateMics()
        desk.tuning = sound
        processing = sound.changesSound
        return SoundPlan(microphones.source(micInUse), sound.shape, stereo = isPro, desk = desk.takeIf { processing })
    }

    /** Prepares the app's own steadying, if this video wants it. */
    private fun setUpSteadying(plan: VideoSettings) {
        val steady = when {
            plan.kind == VideoKind.ACTION -> SteadyPlan(smooth = 0.6, level = plan.horizon, crop = if (plan.horizon) LEVEL_CROP else 1.4f)
            plan.kind == VideoKind.HYPERLAPSE ->
                SteadyPlan(smooth = (plan.speed * 0.35).coerceIn(2.0, 20.0), level = plan.horizon, crop = if (plan.horizon) LEVEL_CROP else 1.4f)
            plan.horizon -> SteadyPlan(smooth = null, level = true, crop = LEVEL_CROP)
            else -> null
        }
        val lens = lens
        steadier = steady?.let { Steadier(it, motion.log, isFront) }?.also {
            steadierLens = testLens ?: if (lens?.focalMm != null && lens.sensorMm != null) lens.focalMm / lens.sensorMm.first else 0.75f
            it.focal = steadierLens.toDouble()
            it.held = held
        }
        motionCrop = steady?.crop ?: 1f
        LiveEffect.steady(steadier)
        watchMotion()
        Log.i(TAG, "Steadying: $steady, lens $steadierLens, held $held")
    }

    /** Only a time-lapse is made from the live view itself, so only that needs it [large]. */
    private fun widePreview(large: Boolean): Preview = Preview.Builder()
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .apply {
                    if (large) {
                        setResolutionStrategy(
                            ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                        )
                    }
                }
                .build(),
        )
        .watchResults(::onResult)
        .build()

    private fun onResult(new: Readback) {
        readback = new
        // Movement counts in the middle of the exposure, halfway down the picture.
        steadier?.middleNs = ((new.shutterNs ?: 0) + (new.sweepNs ?: 15_000_000L)) / 2 + testDelayNs
    }

    /** Time-lapses take their frames from the live view, so nothing is recorded here yet. */
    private fun bindLapse(cameras: ProcessCameraProvider, look: Boolean) {
        val preview = widePreview(large = true)
        preview.setSurfaceProvider(previewView.surfaceProvider)
        val useCases = UseCaseGroup.Builder().addUseCase(preview)
        val looking = if (look) buildAnalysis(wide = true) else null
        looking?.let(useCases::addUseCase)
        setUpSteadying(video)
        showLook()
        useCases.addEffect(newEffect(video = false))
        val active = cameras.bindToLifecycle(owner, selector(), useCases.build())
        if (looking != null) startLooking(active, looking)
        useCamera(active, null)
        measureSpace()
    }

    /** Slow motion films with the camera's own fast frames and saves them at 30 a second. */
    private fun bindSlow(cameras: ProcessCameraProvider) {
        val plan = video
        val preview = Preview.Builder().watchResults(::onResult).build()
        preview.setSurfaceProvider(previewView.surfaceProvider)
        val capture = recorder.newSlowUseCase(plan)
        capture.targetRotation = captureRotation
        val pace = Range(plan.fps, plan.fps)
        val able = cameras.getCameraInfo(selector()).getSupportedFrameRateRanges(HighSpeedVideoSessionConfig(capture, preview))
        Log.i(TAG, "Slow motion at ${plan.size.label}: wanted $pace, offered $able")
        require(pace in able) { "Not offered: $pace" }
        val active = cameras.bindToLifecycle(
            owner, selector(), HighSpeedVideoSessionConfig(capture, preview, pace, isSlowMotionEnabled = true),
        )
        videoCapture = capture
        useCamera(active, null)
        measureSpace()
        confirm("${plan.fps} FPS", afterMs = 2000) { back ->
            back.frameNs?.let { ns -> abs(1e9 / ns - plan.fps) < plan.fps * 0.05 }
        }
    }

    /**
     * With [effect], recordings get the colour look and the app's steadying. With [looking], the
     * picture is also measured for the meter.
     */
    private fun bindVideo(cameras: ProcessCameraProvider, looking: Boolean, effect: Boolean, plain: Boolean) {
        val plan = video
        val holds = !plain && videoOffer.pace(plan.size, plan.fps) == Pace.STEADY
        Log.i(TAG, "Video plan: $plan, holds rate: $holds, offer: $videoOffer")

        val preview = widePreview(large = false)
        preview.setSurfaceProvider(previewView.surfaceProvider)
        val capture = recorder.newUseCase(plan, holds, soundPlan())
        capture.targetRotation = captureRotation
        val useCases = UseCaseGroup.Builder().addUseCase(preview).addUseCase(capture)
        val analysis = if (looking) buildAnalysis(wide = true) else null
        analysis?.let(useCases::addUseCase)
        val own = plan.kind.moving || plan.horizon
        require(!own || (effect && looksWork)) { "Steadying needs the live effect" }
        if (effect && looksWork) {
            setUpSteadying(plan)
            showLook()
            useCases.addEffect(newEffect(video = true))
            drawing = true
        }
        val active = cameras.bindToLifecycle(owner, selector(), useCases.build())
        videoCapture = capture
        if (analysis != null) startLooking(active, analysis)
        useCamera(active, null)
        measureSpace()
        if (plan.steady.optical) {
            confirm("Optical stabilisation", afterMs = 2000) {
                it.optical?.let { mode -> mode == CaptureResult.LENS_OPTICAL_STABILIZATION_MODE_ON }
            }
        }
        if (plan.steady.electronic) {
            confirm("Electronic stabilisation", afterMs = 2000) {
                it.electronic?.let { mode -> mode != CaptureResult.CONTROL_VIDEO_STABILIZATION_MODE_OFF }
            }
        }
        if (videoFps() != null) {
            confirm("${plan.fps} FPS", afterMs = 2000) {
                it.frameNs?.let { ns -> abs(1e9 / ns - plan.fps) < plan.fps * 0.05 }
            }
        }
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

    private fun buildAnalysis(wide: Boolean): ImageAnalysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(
                    if (wide) {
                        AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                    } else {
                        AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                    },
                )
                .setResolutionStrategy(
                    ResolutionStrategy(
                        if (wide) Size(640, 360) else Size(640, 480),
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
        canMeasure = analysis != null
        if (analysis == null) histogram = null
        if (analysis == null || !isVideo) toolMask = null
        meter = null
        restoreManualValues()
        if (!handsOff && !(byHand && shot.anyManualExposure)) manualEv?.let { applyExposure(active, it) }
        showLiveValues()
        problem = null
        presetZoom?.let { wanted ->
            val range = active.cameraInfo.zoomState.value
            applyZoom(wanted.coerceIn(range?.minZoomRatio ?: 1f, maxOf(range?.minZoomRatio ?: 1f, range?.maxZoomRatio ?: 1f)))
        }
        zoomSource = active.cameraInfo.zoomState.also { it.observe(owner, zoomObserver) }
        stateSource = active.cameraInfo.cameraState.also { it.observe(owner, stateObserver) }
        val range = active.cameraInfo.zoomState.value
        Log.i(
            TAG,
            "Camera ready: id=$id front=$isFront mode=${settings.mode} stops=${stops.map { it.label }} zoom=${range?.minZoomRatio}..${range?.maxZoomRatio} " +
                "lenses=$lenses flash=$hasFlash analysis=${analysis != null}",
        )
    }

    /** After a restart, asks again for everything set by hand, within what this lens can do. */
    private fun restoreManualValues() {
        val isoRange = lens?.iso
        val shutterRange = shutterRange
        if (byHand) {
            // A lock belongs to the moment it was made, so it does not survive a restart.
            var fitted = shot.copy(exposureLock = false)
            if (!canSetExposure || isoRange == null || shutterRange == null) {
                fitted = fitted.copy(iso = null, shutterNs = null)
            } else {
                fitted = fitted.copy(
                    iso = fitted.iso?.coerceIn(isoRange),
                    shutterNs = fitted.shutterNs?.coerceIn(shutterRange),
                )
            }
            if (!canSetKelvin) fitted = fitted.copy(kelvin = null)
            if (!offers(fitted.focusWay)) fitted = fitted.copy(focusWay = FocusWay.CONTINUOUS)
            remember(fitted)
            val last = liveExposure ?: (400 to 16_666_666L)
            chosenExposure = if (fitted.anyManualExposure) {
                (fitted.iso ?: last.first) to (fitted.shutterNs ?: last.second)
            } else {
                null
            }
        } else {
            chosenExposure = null
        }
        askCamera()
        if (isPro && (shot.metering == Metering.CENTRE || shot.metering == Metering.SPOT)) aim()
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
        exposing = false
        colourTransform = null
        steadier = null
        drawing = false
        motionCrop = 1f
        LiveEffect.steady(null)
        watchMotion()
        liveValues?.cancel()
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
        light = null
        cast = null
        chasing = false
        moment.reset()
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
        /** Hand-set values, kept while the app runs so that visiting Settings doesn't lose them. */
        private var sessionShot = ManualShot()

        @VisibleForTesting
        fun forgetManualValues() {
            sessionShot = ManualShot()
        }

        /** Automated tests set this to see the app as if the phone were held sideways. */
        @VisibleForTesting
        var testTurn: Int? = null

        /** The virtual camera misreports its lens and its timing; tests put the measured ones here. */
        @VisibleForTesting
        var testLens: Float? = null

        @VisibleForTesting
        @Volatile
        var testDelayNs = 0L

        /** Automated tests set this to act like a front camera without a flash. */
        @VisibleForTesting
        var testNoFlash = false

        /** Keeps tips out of the way of tests about other things. */
        @VisibleForTesting
        var testNoTips = false
    }
}
