package com.kalprix.perfectshot.ui

import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberUpdatedState
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kalprix.perfectshot.camera.PhotoStore
import com.kalprix.perfectshot.scene.Box as SceneBox
import com.kalprix.perfectshot.scene.PhotoMode
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.scene.Tracked
import kotlin.math.roundToInt

val RecordRed = Color(0xFFFF4B3E)

@Composable
fun ShutterButton(
    video: Boolean, recording: Boolean, saving: Boolean,
    /** Called when the button is held, or null when holding does nothing special. */
    onHold: (() -> Unit)? = null, onRelease: () -> Unit = {}, onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val name = when {
        recording -> if (video) "Stop recording" else "Finish photo"
        video -> "Record video"
        else -> "Take photo"
    }
    var held by remember { mutableStateOf(false) }
    val hold by rememberUpdatedState(onHold)
    LaunchedEffect(pressed) {
        if (pressed) {
            held = false
            delay(450)
            hold?.let {
                held = true
                it()
            }
        } else if (held) {
            onRelease()
        }
    }
    Box(
        modifier = Modifier
            .size(84.dp)
            .clip(CircleShape)
            // Letting go after a burst must not take one more photo.
            .clickable(interaction, indication = null, role = Role.Button, onClick = { if (held) held = false else onClick() })
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        if (saving) {
            CircularProgressIndicator(Modifier.size(84.dp), color = Accent, strokeWidth = 4.dp)
        } else {
            Box(
                Modifier
                    .size(84.dp)
                    .border(4.dp, if (video) Color.White else Accent, CircleShape),
            )
        }
        val size by animateDpAsState(if (recording) 34.dp else if (pressed) 58.dp else 66.dp, label = "shutter")
        Box(
            Modifier
                .size(size)
                .background(
                    if (video) RecordRed else Color.White,
                    if (recording) RoundedCornerShape(8.dp) else CircleShape,
                ),
        )
    }
}

/** A small rounded button holding a word or a number. */
@Composable
fun Chip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String = text,
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .background(if (selected) Accent else Glass)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
                if (!enabled) disabled()
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = when {
                !enabled -> Color.White.copy(alpha = 0.35f)
                selected -> Ink
                else -> Color.White
            },
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

/** Rows with six buttons make them a little narrower. */
val LocalQuickWidth = compositionLocalOf { 66.dp }

/** One of the quick controls: an icon with its present value underneath. */
@Composable
fun QuickButton(name: String, icon: Int, value: String, active: Boolean, turn: Float, onClick: () -> Unit) {
    val tint = if (active) Accent else Color.White
    Column(
        modifier = Modifier
            .size(width = LocalQuickWidth.current, height = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Glass)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$name: $value" }
            .rotate(turn),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = tint)
        Text(value, color = tint, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
fun RoundButton(description: String, size: Dp = 56.dp, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Glass)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun LastPhoto(uri: Uri?, turn: Float, onOpen: (Uri) -> Unit) {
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
                modifier = Modifier
                    .fillMaxSize()
                    .rotate(turn),
            )
        }
    }
}

@Composable
fun NoticePill(text: String?, modifier: Modifier = Modifier) {
    // Remembers the last words so they stay readable while fading out.
    var shown by remember { mutableStateOf("") }
    LaunchedEffect(text) { if (text != null) shown = text }
    AnimatedVisibility(visible = text != null, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(
            text = text ?: shown,
            color = Color.White,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .background(Glass, RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp),
            textAlign = TextAlign.Center,
        )
    }
}

fun sceneText(seen: Tracked, mode: PhotoMode, dark: Boolean): String {
    val scene = seen.scene
    val extra = when {
        seen.moving -> "Action"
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
fun SceneLabel(text: String, onLongPress: () -> Unit, modifier: Modifier = Modifier, resting: Boolean = false) {
    Text(
        // "Steady" means the phone rests on something firm, so slower shutters are possible.
        text = if (resting) "$text · Steady" else text,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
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
fun SubjectOutline(tracked: Tracked) {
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
        tracked.eye?.takeIf { target != null }?.let { (x, y) ->
            drawCircle(Accent, 5.dp.toPx(), Offset(x * size.width, y * size.height), style = Stroke(2.dp.toPx()))
        }
    }
}

@Composable
fun FocusRing(position: Offset) {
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

fun openPhoto(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, context.contentResolver.getType(uri) ?: "image/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No gallery app installed; the photo is still saved.
    }
}
