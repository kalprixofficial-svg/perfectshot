package com.kalprix.perfectshot.ui

import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import android.view.WindowManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kalprix.perfectshot.R
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.camera.zoomLabel
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.ColourProfile
import com.kalprix.perfectshot.settings.FlashChoice
import com.kalprix.perfectshot.settings.GridStyle
import com.kalprix.perfectshot.settings.Peaking
import com.kalprix.perfectshot.settings.PhotoFormat
import com.kalprix.perfectshot.settings.PhotoShape
import com.kalprix.perfectshot.settings.PhotoStyle
import com.kalprix.perfectshot.settings.SettingsStore
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.settings.WhiteBalance
import com.kalprix.perfectshot.video.timeText
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val DIM_AFTER_MS = 20_000L

/** A tap on the preview. A new object per tap, so tapping the same spot restarts the ring. */
private class FocusTap(val position: Offset)

enum class Panel { FLASH, EXPOSURE, FOCUS, COLOUR, SHAPE, ISO, SHUTTER, PRO_FOCUS, PRO_WB, METER, GUIDES, LOOK, VIDEO, SOUND, ASSIST, STYLE }

@Composable
fun CameraScreen(saved: CameraSettings, onOpenSettings: () -> Unit, onOpenReport: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = LocalActivity.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val camera = remember(owner) { CameraController(context, owner, activity?.window, saved) }
    val store = remember { SettingsStore(context) }
    LaunchedEffect(camera.settings) { store.save(camera.settings) }

    DisposableEffect(camera) {
        camera.start()
        onDispose { camera.release() }
    }
    LifecycleResumeEffect(camera) {
        camera.watchPhone(true)
        onPauseOrDispose { camera.watchPhone(false) }
    }

    var focusTap by remember { mutableStateOf<FocusTap?>(null) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var askForSound by remember { mutableStateOf(false) }
    val blink = remember { Animatable(0f) }
    val turn by animateFloatAsState(camera.turn.toFloat(), tween(220), label = "turn")

    LaunchedEffect(focusTap) {
        if (focusTap != null) {
            delay(1200)
            focusTap = null
        }
    }
    LaunchedEffect(camera.notice) {
        if (camera.notice != null) {
            delay(if (camera.notice?.important == true) 9000 else 2200)
            camera.notice = null
        }
    }
    BackHandler(enabled = panel != null) { panel = null }

    // Long recordings rest the screen, which saves battery and heat.
    var dimmed by remember { mutableStateOf(false) }
    val mayDim = camera.recordedSeconds != null && camera.video.kind == VideoKind.LONG
    LaunchedEffect(mayDim, dimmed, panel) {
        if (!mayDim) dimmed = false
        if (mayDim && !dimmed && panel == null) {
            delay(DIM_AFTER_MS)
            dimmed = true
        }
    }
    DisposableEffect(dimmed) {
        fun brightness(value: Float) = activity?.window?.run { attributes = attributes.apply { screenBrightness = value } }
        if (dimmed) brightness(0.01f)
        onDispose { if (dimmed) brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
    }

    val shape = if (camera.isVideo) PhotoShape.SIXTEEN_NINE else camera.settings.shape
    val ratio = shape.ratio
    val belowTopBar = shape == PhotoShape.FOUR_THREE || shape == PhotoShape.SQUARE
    val recording = camera.recordedSeconds
    val shoot = {
        camera.takePhoto(
            onShutter = {
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                scope.launch {
                    blink.snapTo(0.7f)
                    blink.animateTo(0f, tween(180))
                }
            },
        )
    }
    DisposableEffect(camera) {
        camera.onMoment = shoot
        onDispose { camera.onMoment = null }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ink),
    ) {
        // The picture, and everything drawn on it. Its edges are the edges of the photo.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .then(if (belowTopBar) Modifier.statusBarsPadding().padding(top = 54.dp) else Modifier)
                .then(if (ratio == null) Modifier.fillMaxSize() else Modifier.aspectRatio(ratio))
                .clipToBounds(),
        ) {
            AndroidView(factory = { camera.view }, modifier = Modifier.fillMaxSize())

            // Touch layer: tap to focus, pinch to zoom.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(camera) {
                        detectTapGestures { position ->
                            if (panel != null) {
                                panel = null
                            } else if (camera.tap(position.x, position.y)) {
                                focusTap = FocusTap(position)
                            }
                        }
                    }
                    .pointerInput(camera) {
                        detectTransformGestures { _, _, zoomChange, _ ->
                            if (zoomChange != 1f) camera.pinch(zoomChange)
                        }
                    }
                    .semantics { contentDescription = "Live picture, ${shape.label}" },
            )

            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Guides(camera.settings, { camera.tilt }, camera.turn)
            }
            camera.toolMask?.let { ToolLayer(it) }
            if (camera.motionCrop == 1f) SubjectOutline(camera.tracked)
            if (camera.isPro && camera.settings.histogram) {
                Histogram({ camera.histogram }, turn, Modifier.align(Alignment.TopStart).padding(10.dp))
            }
            if (panel == null) FramingArrow(camera.tip?.move, turn, Modifier.align(Alignment.Center))
            focusTap?.let { FocusRing(it.position) }

            // A brief dark blink confirms the moment of capture.
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(Color.Black, alpha = blink.value) },
            )
        }

        TopBar(
            camera,
            turn,
            onOpenSettings,
            onOpenReport,
            onPro = {
                panel = null
                camera.setPro(it)
            },
            onAssist = { panel = if (panel == Panel.ASSIST) null else Panel.ASSIST },
            assistOpen = panel == Panel.ASSIST,
            Modifier.align(Alignment.TopCenter),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NoticePill(camera.notice?.text ?: if (camera.autoCapture && panel == null && camera.waitingFor.isNotEmpty()) "Auto-capture is waiting for ${camera.waitingFor}" else null)
            if (panel == null && recording == null) TipBar(camera) { panel = Panel.ASSIST }
            if (camera.turn == 0) panel?.let { ControlPanel(it, camera, Modifier.padding(horizontal = 14.dp)) }
            ZoomRow(camera, turn)
            run {
                val open: (Panel) -> Unit = { panel = if (panel == it) null else it }
                if (camera.handsOff) {
                    SlowRow(camera, panel, turn, open)
                } else if (camera.isPro) {
                    ProRow(camera, panel, turn, open)
                    CompositionLocalProvider(LocalQuickWidth provides if (camera.isVideo) 62.dp else 66.dp) {
                        ProToolsRow(camera, panel, turn, open)
                    }
                } else {
                    CompositionLocalProvider(LocalQuickWidth provides if (camera.isVideo) 66.dp else 60.dp) {
                        QuickRow(camera, panel, turn, open)
                    }
                }
                // Keeps its place while recording, so that no button jumps.
                if (recording != null) {
                    Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                        if (camera.isPro && panel != Panel.SOUND && !camera.video.kind.silent) SoundMeter({ camera.soundLevel }, Modifier.width(220.dp))
                    }
                } else {
                    ModeRow(camera) {
                        panel = null
                        camera.setMode(it)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LastPhoto(camera.lastPhoto, turn, onOpen = { openPhoto(context, it) })
                ShutterButton(
                    video = camera.isVideo,
                    recording = recording != null || camera.longLeft != null,
                    saving = camera.photosInProgress > 0,
                    onHold = {
                        panel = null
                        camera.startBurst { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                    }.takeIf { camera.canBurst && recording == null },
                    onRelease = camera::stopBurst,
                    onClick = {
                        panel = null
                        when {
                            camera.longLeft != null -> camera.finishLong()
                            !camera.isVideo -> shoot()
                            recording == null && !camera.video.kind.silent && !camera.hasSoundPermission() && !silentVideoChosen -> askForSound = true
                            else -> camera.toggleRecording()
                        }
                    },
                )
                if (recording != null) {
                    RoundButton(if (camera.isPaused) "Resume recording" else "Pause recording", onClick = camera::togglePause) {
                        Icon(
                            painterResource(if (camera.isPaused) R.drawable.ic_resume else R.drawable.ic_pause),
                            null,
                            Modifier.rotate(turn),
                            tint = Color.White,
                        )
                    }
                } else if (camera.canFlip) {
                    RoundButton("Switch camera", onClick = camera::flip) {
                        Icon(painterResource(R.drawable.ic_flip), null, Modifier.rotate(turn), tint = Color.White)
                    }
                } else {
                    Spacer(Modifier.size(56.dp))
                }
            }
        }

        // Held sideways, the panel turns with the phone and sits in the middle.
        if (camera.turn != 0) {
            panel?.let { ControlPanel(it, camera, Modifier.align(Alignment.Center).turned(camera.turn)) }
        }
        camera.problem?.let { message ->
            ProblemCard(message, onRetry = camera::retry, Modifier.align(Alignment.Center).turned(camera.turn))
        }
        if (dimmed) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .clickable { dimmed = false }
                    .semantics { contentDescription = "Screen dimmed, still recording. Tap to wake." },
                contentAlignment = Alignment.Center,
            ) {
                Text("Still recording\nTap to wake", color = Color.White.copy(alpha = 0.5f), textAlign = TextAlign.Center, modifier = Modifier.rotate(turn))
            }
        }
        if (askForSound) {
            SoundCard(
                modifier = Modifier.align(Alignment.Center).turned(camera.turn),
                onDecided = {
                    askForSound = false
                    silentVideoChosen = !camera.hasSoundPermission()
                    camera.toggleRecording()
                },
                onClose = { askForSound = false },
            )
        }
    }
}

/** Remembers "record without sound" until the app closes, so the question isn't repeated. */
private var silentVideoChosen by mutableStateOf(false)

@Composable
private fun TopBar(
    camera: CameraController,
    turn: Float,
    onOpenSettings: () -> Unit,
    onOpenReport: () -> Unit,
    onPro: (Boolean) -> Unit,
    onAssist: () -> Unit,
    assistOpen: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp)
            .height(54.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val seconds = camera.recordedSeconds
        if (seconds == null) {
            RoundButton("Settings", size = 48.dp, onClick = onOpenSettings) {
                Icon(painterResource(R.drawable.ic_settings), null, Modifier.rotate(turn), tint = Color.White)
            }
            val able = !camera.handsOff && !camera.video.kind.lapse || !camera.isVideo
            if (able) RoundButton("AI Assistant", size = 48.dp, onClick = onAssist) {
                Icon(
                    painterResource(R.drawable.ic_assist), null, Modifier.rotate(turn),
                    tint = if (assistOpen || camera.autoCapture || camera.applied != null) Accent else Color.White,
                )
            }
            if (camera.isPro && !camera.handsOff) ExposureMeter(camera.meter) else SceneLabel(
                text = if (camera.isVideo) {
                    "${camera.video.kind.label.replace("Standard", "Video")} · ${timeText(camera.videoSecondsLeft)} left"
                } else {
                    val scene = sceneText(camera.tracked, camera.photoMode, camera.isDark)
                    when {
                        camera.longLeft != null -> "${camera.longLeft} s left"
                        camera.burstCount > 0 -> "Burst ${camera.burstCount}"
                        camera.style == PhotoStyle.AUTO -> scene
                        camera.style == PhotoStyle.MACRO && camera.focusedCm != null -> "Macro · about ${camera.focusedCm} cm"
                        camera.tracked.scene == Scene.OTHER -> camera.style.label
                        else -> "${camera.style.label} · $scene"
                    }
                },
                onLongPress = onOpenReport,
                modifier = Modifier.weight(1f, fill = false).padding(horizontal = 6.dp),
                resting = camera.tripod,
            )
        } else {
            Spacer(Modifier.size(48.dp))
            val time = String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
            Text(
                (if (camera.isPaused) "Paused " else "") + time + (camera.filmedSeconds?.let { " → $it s of video" } ?: " · ${timeText(camera.videoSecondsLeft)} left"),
                color = Color.White,
                modifier = Modifier
                    .background(RecordRed, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { contentDescription = (if (camera.isPaused) "Paused " else "Recording ") + time },
            )
        }
        if (seconds == null) {
            Chip(
                "Pro",
                selected = camera.isPro,
                onClick = { onPro(!camera.isPro) },
                modifier = Modifier.rotate(turn),
                description = if (camera.isPro) "Switch to Simple Mode" else "Switch to Professional Mode",
            )
        } else {
            Spacer(Modifier.size(48.dp))
        }
    }
}

/** Android lets apps set very little during slow motion, so only what works is shown. */
@Composable
private fun SlowRow(camera: CameraController, open: Panel?, turn: Float, onOpen: (Panel) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        QuickButton(
            "Flash",
            if (camera.torch) R.drawable.ic_flash_on else R.drawable.ic_flash_off,
            if (camera.torch) "Torch" else "Off",
            active = open == Panel.FLASH || camera.torch,
            turn = turn,
        ) { onOpen(Panel.FLASH) }
        VideoButton(camera, open, turn, onOpen)
    }
}

/** The controls that Professional Mode needs less often. */
@Composable
private fun ProToolsRow(camera: CameraController, open: Panel?, turn: Float, onOpen: (Panel) -> Unit) {
    // Six buttons are too wide for the smallest phones, so there the row can be slid.
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(if (camera.isVideo) 4.dp else 6.dp),
    ) {
        val hand = camera.shot.held
        val flash = if (hand) FlashChoice.OFF else camera.settings.flash
        QuickButton(
            "Flash",
            if (!camera.torch && flash == FlashChoice.OFF) R.drawable.ic_flash_off else R.drawable.ic_flash_on,
            if (camera.torch) "Torch" else if (camera.isVideo) "Off" else flash.label,
            active = open == Panel.FLASH || camera.torch,
            turn = turn,
        ) { onOpen(Panel.FLASH) }
        QuickButton(
            "Metering",
            R.drawable.ic_exposure,
            if (camera.shot.exposureLock) "Locked" else camera.shot.metering.label,
            active = open == Panel.METER || camera.shot.exposureLock,
            turn = turn,
        ) { onOpen(Panel.METER) }
        if (camera.isVideo) {
            VideoButton(camera, open, turn, onOpen)
            if (!camera.video.kind.silent) SoundButton(camera, open, turn, onOpen)
        } else QuickButton(
            "Picture",
            R.drawable.ic_shape,
            camera.settings.shape.label + when (camera.format) {
                PhotoFormat.JPEG -> ""
                PhotoFormat.HEIC -> " H"
                else -> " R"
            },
            active = open == Panel.SHAPE,
            turn = turn,
        ) { onOpen(Panel.SHAPE) }
        val guides = camera.settings.run { grid != GridStyle.NONE || centreMark || symmetry || level || histogram || zebra > 0 || clipping || peaking != Peaking.OFF }
        QuickButton(
            "Guides",
            R.drawable.ic_grid,
            if (guides) "On" else "Off",
            active = open == Panel.GUIDES || guides,
            turn = turn,
        ) { onOpen(Panel.GUIDES) }
        val look = camera.settings.look
        QuickButton(
            "Look",
            R.drawable.ic_colour,
            if (look.profile == ColourProfile.STANDARD && !look.untouched) "Custom" else look.profile.label.substringBefore(' '),
            active = open == Panel.LOOK || !look.untouched,
            turn = turn,
        ) { onOpen(Panel.LOOK) }
    }
}

@Composable
private fun ZoomRow(camera: CameraController, turn: Float) {
    val zoomText = zoomLabel(camera.zoom)
    // The button nearest below the present zoom shows the exact figure.
    val current = camera.stops.lastOrNull { it.ratio <= camera.zoom * 1.02f } ?: camera.stops.first()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!camera.isVideo) {
            Chip(
                text = "Auto",
                selected = camera.autoZoom,
                onClick = camera::resumeAutoZoom,
                modifier = Modifier.rotate(turn),
                description = if (camera.autoZoom) {
                    "Automatic zoom, $zoomText"
                } else {
                    "Zoom $zoomText. Tap for automatic zoom."
                },
            )
        }
        camera.stops.forEach { stop ->
            val here = stop == current
            Chip(
                text = if (here) zoomText.replace(".0x", "x") else stop.label,
                selected = here && (!camera.autoZoom || camera.isVideo),
                onClick = { camera.goTo(stop) },
                modifier = Modifier.rotate(turn),
                description = "Go to ${stop.label}" + if (stop.digital) ", digital" else "",
            )
        }
    }
}

@Composable
private fun QuickRow(camera: CameraController, open: Panel?, turn: Float, onOpen: (Panel) -> Unit) {
    val settings = camera.settings
    Row(horizontalArrangement = Arrangement.spacedBy(if (camera.isVideo) 6.dp else 4.dp)) {
        if (!camera.isVideo) QuickButton(
            "Photo style",
            R.drawable.ic_modes,
            settings.style.label.substringBefore(' '),
            active = open == Panel.STYLE || settings.style != PhotoStyle.AUTO,
            turn = turn,
        ) { onOpen(Panel.STYLE) }
        val flashOff = !camera.torch && (settings.flash == FlashChoice.OFF || camera.isVideo)
        QuickButton(
            "Flash",
            if (flashOff) R.drawable.ic_flash_off else R.drawable.ic_flash_on,
            when {
                camera.torch -> "Torch"
                camera.isVideo -> "Off"
                else -> settings.flash.label
            },
            active = open == Panel.FLASH || camera.torch,
            turn = turn,
        ) { onOpen(Panel.FLASH) }
        QuickButton(
            "Exposure",
            R.drawable.ic_exposure,
            camera.manualEv?.let(::evText) ?: "Auto",
            active = open == Panel.EXPOSURE || camera.manualEv != null,
            turn = turn,
        ) { onOpen(Panel.EXPOSURE) }
        QuickButton(
            "Focus",
            R.drawable.ic_focus,
            if (camera.focusLocked) "Locked" else "Auto",
            active = open == Panel.FOCUS || camera.focusLocked,
            turn = turn,
        ) { onOpen(Panel.FOCUS) }
        val colour = settings.whiteBalance.takeIf(camera::offers) ?: WhiteBalance.AUTO
        QuickButton(
            "Colour",
            R.drawable.ic_colour,
            colour.label.take(8),
            active = open == Panel.COLOUR || colour != WhiteBalance.AUTO,
            turn = turn,
        ) { onOpen(Panel.COLOUR) }
        if (camera.isVideo) VideoButton(camera, open, turn, onOpen) else QuickButton(
            "Shape",
            R.drawable.ic_shape,
            settings.shape.label,
            active = open == Panel.SHAPE,
            turn = turn,
        ) { onOpen(Panel.SHAPE) }
    }
}

@Composable
private fun ModeRow(camera: CameraController, onChoose: (CameraMode) -> Unit) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(Glass),
    ) {
        CameraMode.entries.forEach { mode ->
            Text(
                mode.label,
                color = if (mode == camera.settings.mode) Accent else Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .clickable(role = Role.Tab) { onChoose(mode) }
                    .semantics {
                        contentDescription = "${mode.label} mode"
                        selected = mode == camera.settings.mode
                    }
                    .padding(horizontal = 22.dp, vertical = 14.dp),
            )
        }
    }
}
