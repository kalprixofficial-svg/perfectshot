package com.kalprix.perfectshot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kalprix.perfectshot.R
import com.kalprix.perfectshot.audio.SoundLevel
import com.kalprix.perfectshot.audio.toDb
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.settings.GAIN_RANGE
import com.kalprix.perfectshot.settings.MicChoice
import com.kalprix.perfectshot.settings.SoundSettings
import com.kalprix.perfectshot.settings.SoundShape
import com.kalprix.perfectshot.settings.Strength
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private fun gainText(gain: Int) = if (gain > 0) "+$gain dB" else "$gain dB"

@Composable
fun SoundButton(camera: CameraController, open: Panel?, turn: Float, onOpen: (Panel) -> Unit) {
    val sound = camera.settings.sound
    val changed = sound != SoundSettings()
    QuickButton(
        "Sound",
        R.drawable.ic_mic,
        if (sound.gain != 0) gainText(sound.gain) else if (changed) "Custom" else "Sound",
        active = open == Panel.SOUND || changed,
        turn = turn,
    ) { onOpen(Panel.SOUND) }
}

private fun soundWords(level: SoundLevel?): String {
    if (level == null) return "Sound level: not listening"
    val loudest = toDb(max(level.left, level.right)).roundToInt()
    return when {
        level.overloaded -> "Sound level: too loud for the microphone"
        loudest <= -60 -> "Sound level: silent"
        else -> "Sound level: $loudest dB"
    }
}

/** One bar for each side, from -60 dB to the maximum. */
@Composable
fun SoundMeter(read: () -> SoundLevel?, modifier: Modifier = Modifier) {
    val latest by rememberUpdatedState(read)
    var spoken by remember { mutableStateOf<SoundLevel?>(null) }
    // The words change more calmly than the bars, so a screen reader can keep up.
    LaunchedEffect(Unit) {
        while (true) {
            spoken = latest()
            delay(1000)
        }
    }
    val words = soundWords(spoken)
    Canvas(
        modifier
            .background(Glass, CircleShape)
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .height(14.dp)
            .fillMaxWidth()
            .semantics { contentDescription = words },
    ) {
        // Read only while drawing, so that a moving bar never rebuilds the screen around it.
        val level = read()
        val sides = if (level?.stereo == true) listOf(level.left, level.right) else listOf(level?.left ?: 0f)
        val gap = 2.dp.toPx()
        val tall = (size.height - gap * (sides.size - 1)) / sides.size
        val round = CornerRadius(tall / 2)
        sides.forEachIndexed { i, side ->
            val top = i * (tall + gap)
            val db = toDb(side)
            val part = ((db + 60) / 60).coerceIn(0f, 1f)
            drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(0f, top), Size(size.width, tall), round)
            val colour = if (level?.overloaded == true || db > -1.5f) RecordRed else if (db > -9f) Accent else Color.White
            if (part > 0) drawRoundRect(colour, Offset(0f, top), Size(size.width * part, tall), round)
        }
    }
}

/** Everything about sound. What this phone can't do is greyed out, with the reason. */
@Composable
fun SoundPanel(camera: CameraController) {
    DisposableEffect(camera) {
        camera.showSound(true)
        onDispose { camera.showSound(false) }
    }
    val sound = camera.settings.sound
    val free = camera.recordedSeconds == null
    val able = camera.effectsAdjustable

    if (camera.hasSoundPermission()) {
        SoundMeter({ camera.soundLevel })
        val overloaded by remember(camera) { derivedStateOf { camera.soundLevel?.overloaded == true } }
        if (overloaded) Reason("Too loud for the microphone itself. Move further away.")
    } else {
        Reason("The microphone isn't allowed yet. Press record once and allow it.")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Title("Gain ${gainText(sound.gain)}", able)
        Slider(
            enabled = able,
            value = sound.gain.toFloat(),
            onValueChange = { moved -> camera.setSound { it.copy(gain = moved.roundToInt()) } },
            valueRange = GAIN_RANGE.first.toFloat()..GAIN_RANGE.last.toFloat(),
            modifier = Modifier.weight(1f).padding(start = 14.dp).semantics { contentDescription = "Gain slider" },
        )
    }

    if (!able) Reason("To change effects while recording, turn at least one on before you start")

    Title("Wind reduction", able)
    Choices {
        Strength.entries.forEach { each ->
            Chip(each.label, selected = sound.wind == each, enabled = able, onClick = { camera.setSound { it.copy(wind = each) } }, description = "Wind reduction ${each.label}")
        }
    }
    Title("Noise reduction", able)
    Choices {
        Strength.entries.forEach { each ->
            Chip(each.label, selected = sound.clean == each, enabled = able, onClick = { camera.setSound { it.copy(clean = each) } }, description = "Noise reduction ${each.label}")
        }
    }
    Reason("Wind lowers deep rumble. Noise lowers steady sounds such as fans.")

    Title("More", able)
    val spatial = camera.ownMicChannels >= 4
    Choices {
        Chip("Clear voice", selected = sound.voice, enabled = able, onClick = { camera.setSound { it.copy(voice = !it.voice) } })
        Chip("Follow zoom", selected = sound.zoom, enabled = able, onClick = { camera.setSound { it.copy(zoom = !it.zoom) } })
        Chip("Spatial", selected = false, enabled = false, onClick = {})
    }
    Reason(
        if (spatial) "Spatial sound isn't built into this app yet" else "Spatial sound needs four or more microphone channels. This phone offers apps ${camera.ownMicChannels}.",
    )

    Title("Microphone", free)
    Choices {
        MicChoice.entries.forEach { mic ->
            val here = mic == MicChoice.AUTO || mic in camera.micsConnected
            Chip(mic.label, selected = sound.mic == mic, enabled = free && here, onClick = { camera.setSound { it.copy(mic = mic) } }, description = "Microphone ${mic.label}")
        }
    }
    val away = MicChoice.entries.filter { it != MicChoice.AUTO && it !in camera.micsConnected }
    Reason(
        if (!free) {
            "Stop recording to change the microphone or channels"
        } else {
            "Using: ${camera.micInUse.label}." + if (away.isEmpty()) "" else " Not connected: ${away.joinToString { it.label }}."
        },
    )

    Title("Channels", free)
    val two = camera.micChannels != 1
    Choices {
        SoundShape.entries.forEach { shape ->
            Chip(shape.label, selected = if (two) sound.shape == shape else shape == SoundShape.MONO, enabled = free && (two || shape == SoundShape.MONO), onClick = { camera.setSound { it.copy(shape = shape) } }, description = "Channels ${shape.label}")
        }
    }
    Reason(if (two) "Mic 1 and Mic 2 are the two sides of the stereo sound" else "This microphone gives one channel only")
}
