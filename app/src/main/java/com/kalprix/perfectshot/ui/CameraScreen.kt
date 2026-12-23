package com.kalprix.perfectshot.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kalprix.perfectshot.R
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.camera.Flash
import com.kalprix.perfectshot.camera.PhotoStore
import com.kalprix.perfectshot.camera.zoomLabel
import com.kalprix.perfectshot.scene.Box as SceneBox
import com.kalprix.perfectshot.scene.PhotoMode
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.scene.Tracked
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A tap on the preview. A new object per tap, so tapping the same spot restarts the ring. */
private class FocusTap(val position: Offset)

@Composable
fun CameraScreen(onOpenReport: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // Android may restart the screen at any time; come back on the same camera.
    var onFront by rememberSaveable { mutableStateOf(false) }
    val camera = remember(owner) { CameraController(context, owner, onFront) }
    LaunchedEffect(camera.isFront) { onFront = camera.isFront }

    DisposableEffect(camera) {
        camera.start()
        onDispose { camera.release() }
    }
    LifecycleResumeEffect(camera) {
        camera.watchOrientation(true)
        onPauseOrDispose { camera.watchOrientation(false) }
    }

    var focusTap by remember { mutableStateOf<FocusTap?>(null) }
    val blink = remember { Animatable(0f) }

    LaunchedEffect(focusTap) {
        if (focusTap != null) {
            delay(1200)
            focusTap = null
        }
    }
    LaunchedEffect(camera.notice) {
        if (camera.notice != null) {
            delay(1800)
            camera.notice = null
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ink),
    ) {
        AndroidView(factory = { camera.view }, modifier = Modifier.fillMaxSize())

        // Touch layer: tap to focus, pinch to zoom.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(camera) {
                    detectTapGestures { position ->
                        if (camera.tap(position.x, position.y)) focusTap = FocusTap(position)
                    }
                }
                .pointerInput(camera) {
                    detectTransformGestures { _, _, zoomChange, _ ->
                        if (zoomChange != 1f) camera.pinch(zoomChange)
                    }
                },
        )

        SubjectOutline(camera.tracked)
        focusTap?.let { FocusRing(it.position) }

        // A brief dark blink confirms the moment of capture.
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = blink.value) },
        )

        SceneLabel(
            text = sceneText(camera.tracked.scene, camera.photoMode, camera.isDark),
            onLongPress = onOpenReport,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .safeDrawingPadding()
                .padding(top = 12.dp),
        )

        camera.problem?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp)
                    .background(Glass, RoundedCornerShape(20.dp))
                    .padding(24.dp),
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            NoticePill(camera.notice?.text)

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (camera.hasFlash) {
                    FlashButton(camera.flash, onClick = camera::cycleFlash)
                }
                val zoomText = zoomLabel(camera.zoom)
                Pill(
                    description = if (camera.autoZoom) {
                        "Automatic zoom, $zoomText"
                    } else {
                        "Zoom $zoomText. Tap for automatic zoom."
                    },
                    onClick = camera::resumeAutoZoom,
                ) {
                    if (camera.autoZoom) Text("Auto", color = Accent)
                    Text(zoomText, color = Color.White)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LastPhoto(camera.lastPhoto, onOpen = { openPhoto(context, it) })

                ShutterButton(
                    saving = camera.photosInProgress > 0,
                    onClick = {
                        camera.takePhoto(
                            onShutter = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                scope.launch {
                                    blink.snapTo(0.7f)
                                    blink.animateTo(0f, tween(180))
                                }
                            },
                        )
                    },
                )

                if (camera.canFlip) {
                    RoundButton("Switch camera", onClick = camera::flip) {
                        Icon(painterResource(R.drawable.ic_flip), null, tint = Color.White)
                    }
                } else {
                    Spacer(Modifier.size(56.dp))
                }
            }
        }
    }
}

@Composable
private fun ShutterButton(saving: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .size(84.dp)
            .clip(CircleShape)
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Take photo" },
        contentAlignment = Alignment.Center,
    ) {
        if (saving) {
            CircularProgressIndicator(Modifier.size(84.dp), color = Accent, strokeWidth = 4.dp)
        } else {
            Box(
                Modifier
                    .size(84.dp)
                    .border(4.dp, Accent, CircleShape),
            )
        }
        Box(
            Modifier
                .size(if (pressed) 58.dp else 66.dp)
                .background(Color.White, CircleShape),
        )
    }
}

@Composable
private fun FlashButton(flash: Flash, onClick: () -> Unit) {
    Pill(description = "Flash ${flash.label}. Tap to change.", onClick = onClick) {
        val icon = if (flash == Flash.OFF) R.drawable.ic_flash_off else R.drawable.ic_flash_on
        val tint = if (flash == Flash.ON) Accent else Color.White
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
        Text(flash.label, color = tint)
    }
}

@Composable
private fun Pill(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(Glass)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .heightIn(min = 48.dp)
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun RoundButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(Glass)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun LastPhoto(uri: Uri?, onOpen: (Uri) -> Unit) {
    val context = LocalContext.current
    val thumbnail by produceState<Bitmap?>(initialValue = null, uri) {
        value = uri?.let { PhotoStore.thumbnail(context, it) }
    }
    if (uri == null) {
        Spacer(Modifier.size(56.dp))
        return
    }
    RoundButton("Open last photo", onClick = { onOpen(uri) }) {
        thumbnail?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun NoticePill(text: String?) {
    // Remembers the last words so they stay readable while fading out.
    var shown by remember { mutableStateOf("") }
    LaunchedEffect(text) { if (text != null) shown = text }
    AnimatedVisibility(visible = text != null, enter = fadeIn(), exit = fadeOut()) {
        Text(
            text = text ?: shown,
            color = Color.White,
            modifier = Modifier
                .background(Glass, CircleShape)
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

private fun sceneText(scene: Scene, mode: PhotoMode, dark: Boolean): String {
    val extra = when {
        mode == PhotoMode.NIGHT -> "Night"
        mode == PhotoMode.HDR -> "HDR"
        dark -> "Low light"
        else -> null
    }
    return when {
        extra == null -> scene.label
        scene == Scene.OTHER -> extra
        else -> "${scene.label} · $extra"
    }
}

@Composable
private fun SceneLabel(text: String, onLongPress: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.White,
        modifier = modifier
            .clip(CircleShape)
            .background(Glass)
            // Holding the label opens the hidden device report.
            .combinedClickable(
                interactionSource = null,
                indication = null,
                onLongClickLabel = "Open device report",
                onLongClick = onLongPress,
                onClick = {},
            )
            .semantics { contentDescription = "Scene: $text" }
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** Four corner marks around the subject, gliding along as it moves. */
@Composable
private fun SubjectOutline(tracked: Tracked) {
    // A tapped empty spot has no edges to outline; the focus ring already marks it.
    val target = tracked.box?.takeUnless { tracked.isPoint }?.clipped()
    var last by remember { mutableStateOf<SceneBox?>(null) }
    LaunchedEffect(target) { if (target != null) last = target }
    val box = target ?: last ?: return

    val motion = tween<Float>(140, easing = LinearEasing)
    val left by animateFloatAsState(box.left, motion, label = "left")
    val top by animateFloatAsState(box.top, motion, label = "top")
    val right by animateFloatAsState(box.right, motion, label = "right")
    val bottom by animateFloatAsState(box.bottom, motion, label = "bottom")
    val visible by animateFloatAsState(if (target != null) 1f else 0f, tween(200), label = "outline")

    Canvas(Modifier.fillMaxSize()) {
        val x0 = left * size.width
        val x1 = right * size.width
        val y0 = top * size.height
        val y1 = bottom * size.height
        val arm = minOf(26.dp.toPx(), (x1 - x0) / 3, (y1 - y0) / 3)
        val color = if (tracked.chosenByUser) Accent else Color.White
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            val path = Path().apply {
                moveTo(x + dx, y)
                lineTo(x, y)
                lineTo(x, y + dy)
            }
            drawPath(
                path,
                color,
                alpha = visible,
                style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        corner(x0, y0, arm, arm)
        corner(x1, y0, -arm, arm)
        corner(x0, y1, arm, -arm)
        corner(x1, y1, -arm, -arm)
    }
}

@Composable
private fun FocusRing(position: Offset) {
    val size = 72.dp
    Box(
        Modifier
            .offset {
                val half = size.toPx() / 2
                IntOffset((position.x - half).roundToInt(), (position.y - half).roundToInt())
            }
            .size(size)
            .border(2.dp, Accent, CircleShape),
    )
}

private fun openPhoto(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "image/jpeg")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No gallery app installed; the photo is still saved.
    }
}
