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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kalprix.perfectshot.R
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.camera.Flash
import com.kalprix.perfectshot.camera.zoomLabel
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.FlashChoice
import com.kalprix.perfectshot.settings.PhotoShape
import com.kalprix.perfectshot.settings.SettingsStore
import com.kalprix.perfectshot.settings.WhiteBalance
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A tap on the preview. A new object per tap, so tapping the same spot restarts the ring. */
private class FocusTap(val position: Offset)

enum class Panel { FLASH, EXPOSURE, FOCUS, COLOUR, SHAPE }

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
            delay(2200)
            camera.notice = null
        }
    }
    BackHandler(enabled = panel != null) { panel = null }

    val shape = if (camera.isVideo) PhotoShape.SIXTEEN_NINE else camera.settings.shape
    val ratio = shape.ratio
    val belowTopBar = shape == PhotoShape.FOUR_THREE || shape == PhotoShape.SQUARE
    val recording = camera.recordedSeconds

    Box(
        Modifier
            .fillMaxSize()
            .background(Ink),
    ) {
        // The picture, and everything drawn on it. Its edges are the edges of the photo.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .then(if (belowTopBar) Modifier.statusBarsPadding().padding(top = 60.dp) else Modifier)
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

            SubjectOutline(camera.tracked)
            focusTap?.let { FocusRing(it.position) }

            // A brief dark blink confirms the moment of capture.
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(Color.Black, alpha = blink.value) },
            )
        }

        TopBar(camera, turn, onOpenSettings, onOpenReport, Modifier.align(Alignment.TopCenter))

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NoticePill(camera.notice?.text)
            if (camera.turn == 0) panel?.let { ControlPanel(it, camera, Modifier.padding(horizontal = 14.dp)) }
            ZoomRow(camera, turn)
            if (recording == null) {
                QuickRow(camera, panel, turn) { panel = if (panel == it) null else it }
                ModeRow(camera) {
                    panel = null
                    camera.setMode(it)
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
                    recording = recording != null,
                    saving = camera.photosInProgress > 0,
                    onClick = {
                        panel = null
                        when {
                            !camera.isVideo -> camera.takePhoto(
                                onShutter = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    scope.launch {
                                        blink.snapTo(0.7f)
                                        blink.animateTo(0f, tween(180))
                                    }
                                },
                            )
                            recording == null && !camera.hasSoundPermission() && !silentVideoChosen -> askForSound = true
                            else -> camera.toggleRecording()
                        }
                    },
                )
                if (camera.canFlip && recording == null) {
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
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp)
            .height(60.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val seconds = camera.recordedSeconds
        if (seconds == null) {
            RoundButton("Settings", size = 48.dp, onClick = onOpenSettings) {
                Icon(painterResource(R.drawable.ic_settings), null, Modifier.rotate(turn), tint = Color.White)
            }
            SceneLabel(
                text = if (camera.isVideo) {
                    CameraMode.VIDEO.label
                } else {
                    sceneText(camera.tracked.scene, camera.photoMode, camera.isDark)
                },
                onLongPress = onOpenReport,
            )
        } else {
            Spacer(Modifier.size(48.dp))
            val time = String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
            Text(
                time,
                color = Color.White,
                modifier = Modifier
                    .background(RecordRed, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { contentDescription = "Recording $time" },
            )
        }
        Spacer(Modifier.size(48.dp))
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
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
        QuickButton(
            "Shape",
            R.drawable.ic_shape,
            if (camera.isVideo) "16:9" else settings.shape.label,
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
