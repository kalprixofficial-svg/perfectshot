package com.kalprix.perfectshot.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.kalprix.perfectshot.assistant.Goal
import com.kalprix.perfectshot.assistant.Move
import com.kalprix.perfectshot.assistant.Preset
import com.kalprix.perfectshot.assistant.Tip
import com.kalprix.perfectshot.assistant.fitting
import com.kalprix.perfectshot.assistant.goalFrom
import com.kalprix.perfectshot.assistant.recommend
import com.kalprix.perfectshot.camera.Applied
import com.kalprix.perfectshot.camera.CameraController
import kotlinx.coroutines.delay

/** Everything the assistant offers, in one place. */
@Composable
fun AssistPanel(camera: CameraController) {
    camera.applied?.let { last ->
        Title("${last.name}: what changed")
        last.changed.forEach { Text(it, color = Color.White, style = MaterialTheme.typography.bodyMedium) }
        if (last.skipped.isNotEmpty()) {
            Reason("Not done")
            last.skipped.forEach { Reason(it) }
        }
        Choices { Chip("Undo", selected = false, onClick = camera::undo, description = "Undo ${last.name}") }
    }
    if (camera.byUser.isNotEmpty()) {
        Choices { Chip("Return to Auto", selected = false, onClick = camera::returnToAuto) }
        Reason("Some settings are set by hand, so the assistant leaves those alone.")
    }

    Title("What do you want?")
    var words by rememberSaveable { mutableStateOf("") }
    var unknown by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = words,
        onValueChange = {
            words = it.take(80)
            unknown = false
        },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Describe the photo you want" },
        placeholder = { Text("For example: freeze motion") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(
            onDone = {
                val goal = goalFrom(words)
                unknown = goal == null && words.isNotBlank()
                focus.clearFocus()
                if (goal != null) {
                    camera.apply(goal)
                    words = ""
                }
            },
        ),
    )
    if (unknown) Reason("I don't know that one yet. Try one of these:")
    Choices {
        Goal.entries.forEach { goal ->
            Chip(goal.label, selected = camera.applied?.name == goal.label, onClick = { camera.apply(goal) })
        }
    }

    Title("Presets")
    val best = fitting(camera.sight, camera.isVideo)
    if (best != null) Reason("${best.label} fits what the camera sees now.")
    Choices {
        Preset.entries.sortedByDescending { it == best }.forEach { preset ->
            Chip(
                preset.label,
                selected = camera.applied?.name == preset.label,
                onClick = { camera.apply(preset) },
                description = "${preset.label} preset",
            )
        }
    }

    Title("Best settings here")
    val sight = camera.sight
    Reason("${sceneText(sight.seen, camera.photoMode, sight.dark)}, ${sight.lighting.label.lowercase()}")
    recommend(sight, camera.gear, camera.isVideo, camera.video.fps).forEach { advice ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${advice.name} ${advice.value}", color = Color.White, modifier = Modifier.weight(0.45f), style = MaterialTheme.typography.bodyMedium)
            Text(advice.why, color = Color.White.copy(alpha = 0.65f), modifier = Modifier.weight(0.55f), style = MaterialTheme.typography.bodySmall)
        }
    }

    if (!camera.isVideo) {
        Toggle("Auto-capture", "Takes the photo itself when your subject is still, eyes are open and, if it can, smiling", camera.autoCapture, camera::captureByItself)
    }
    Toggle("Tips", "Shows one short suggestion at a time on the main screen", camera.settings.tips, camera::setTips)
}

@Composable
private fun Toggle(name: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Title(name)
            Reason(about)
        }
        Switch(on, onChange, Modifier.semantics { contentDescription = name })
    }
}

/** The one tip on screen, or for a few seconds what the last recommendation did. */
@Composable
fun TipBar(camera: CameraController, modifier: Modifier = Modifier, onDetails: () -> Unit) {
    var fresh by remember { mutableStateOf<Applied?>(null) }
    LaunchedEffect(camera.applied?.before) {
        fresh = camera.applied
        delay(8000)
        fresh = null
    }
    val done = camera.applied?.takeIf { fresh != null }
    val tip = camera.tip
    // Remembers the last words so they stay readable while fading out.
    var shown by remember { mutableStateOf<Tip?>(null) }
    LaunchedEffect(tip) { if (tip != null) shown = tip }
    if (done != null) {
        Bar("${done.name}: ${done.changed.size} changes" + if (done.skipped.isEmpty()) "" else ", ${done.skipped.size} not possible", modifier) {
            Chip("Undo", selected = false, onClick = camera::undo)
            Chip("Details", selected = true, onClick = onDetails)
        }
        return
    }
    AnimatedVisibility(visible = tip != null, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        (tip ?: shown)?.let {
            Bar(it.text) {
                Chip("Dismiss", selected = false, onClick = camera::dismissTip, description = "Dismiss tip")
                if (it.backToAuto) {
                    Chip("Return to Auto", selected = true, onClick = camera::applyTip)
                } else if (it.apply != null) {
                    Chip("Apply", selected = true, onClick = camera::applyTip, description = "Apply tip")
                }
            }
        }
    }
}

@Composable
private fun Bar(text: String, modifier: Modifier = Modifier, buttons: @Composable () -> Unit) {
    Row(
        modifier
            .padding(horizontal = 14.dp)
            .widthIn(max = 440.dp)
            .background(Color(0xE617171A), RoundedCornerShape(20.dp))
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = "Tip: $text"
                liveRegion = LiveRegionMode.Polite
            },
        )
        buttons()
    }
}

/** A large arrow showing which way to point the phone, while the tip about it is on screen. */
@Composable
fun FramingArrow(move: Move?, turn: Float, modifier: Modifier = Modifier) {
    val angle = when (move) {
        Move.LEFT -> 180f
        Move.RIGHT -> 0f
        Move.UP -> -90f
        Move.DOWN -> 90f
        else -> return
    }
    Canvas(
        modifier.size(220.dp).rotate(turn).semantics { contentDescription = "Point the phone ${move.name.lowercase()}" },
    ) {
        rotate(angle) {
            val tip = Offset(size.width * 0.95f, size.height / 2)
            val arm = 16.dp.toPx()
            val arrow = Path().apply {
                moveTo(tip.x - arm * 2.4f, tip.y)
                lineTo(tip.x, tip.y)
                moveTo(tip.x - arm, tip.y - arm)
                lineTo(tip.x, tip.y)
                lineTo(tip.x - arm, tip.y + arm)
            }
            drawPath(arrow, Color.Black.copy(alpha = 0.4f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(arrow, Accent, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
