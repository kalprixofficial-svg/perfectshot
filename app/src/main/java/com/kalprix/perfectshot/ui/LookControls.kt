package com.kalprix.perfectshot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.settings.ColourProfile
import com.kalprix.perfectshot.settings.Look
import com.kalprix.perfectshot.settings.Peaking
import kotlin.math.roundToInt
import kotlin.math.sqrt

private enum class Part(val label: String) {
    CONTRAST("Contrast"),
    SATURATION("Saturation"),
    HIGHLIGHTS("Highlights"),
    SHADOWS("Shadows"),
    SHARPNESS("Sharpness"),
}

private fun Look.value(part: Part): Int = when (part) {
    Part.CONTRAST -> contrast
    Part.SATURATION -> saturation
    Part.HIGHLIGHTS -> highlights
    Part.SHADOWS -> shadows
    Part.SHARPNESS -> sharpness
}

private fun Look.with(part: Part, value: Int): Look = when (part) {
    Part.CONTRAST -> copy(contrast = value)
    Part.SATURATION -> copy(saturation = value)
    Part.HIGHLIGHTS -> copy(highlights = value)
    Part.SHADOWS -> copy(shadows = value)
    Part.SHARPNESS -> copy(sharpness = value)
}

/**
 * Colour looks. The live view and the saved photo go through the same colour program. Kept low,
 * with one slider at a time, so the picture being adjusted stays in view.
 */
@Composable
fun LookPanel(camera: CameraController) {
    val look = camera.settings.look
    if (!camera.looksWork) {
        Title("Colour looks", enabled = false)
        Reason("This phone's graphics chip can't run these")
        return
    }
    val mono = look.profile == ColourProfile.MONO || look.profile == ColourProfile.MONO_STRONG
    var part by remember { mutableStateOf(Part.CONTRAST) }
    if (mono && part == Part.SATURATION) part = Part.CONTRAST
    OneRow {
        ColourProfile.entries.forEach { profile ->
            Chip(
                profile.label,
                selected = look.profile == profile,
                onClick = { camera.setLook(look.copy(profile = profile)) },
                description = "Look ${profile.label}",
            )
        }
    }
    OneRow {
        Part.entries.forEach { each ->
            val value = look.value(each)
            Chip(
                each.label + if (value == 0) "" else if (value > 0) " +$value" else " $value",
                selected = part == each,
                enabled = each != Part.SATURATION || !mono,
                onClick = { part = each },
                description = "Adjust ${each.label}",
            )
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = look.value(part).toFloat(),
            onValueChange = { moved ->
                // Settles on zero when close, since that is the most wanted place.
                val whole = moved.roundToInt()
                camera.setLook(look.with(part, if (whole in -4..4) 0 else whole))
            },
            valueRange = (if (part == Part.SHARPNESS) 0f else -100f)..100f,
            modifier = Modifier.weight(1f).semantics { contentDescription = "${part.label} slider" },
        )
        Row(Modifier.padding(start = 10.dp)) {
            Chip("Reset", selected = false, enabled = !look.untouched, onClick = { camera.setLook(Look()) }, description = "Reset look")
        }
    }
    Reason("Saved into JPEG and HEIC. RAW files keep the original.")
}

@Composable
private fun OneRow(content: @Composable () -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** Histogram, zebra, clipping warnings and focus peaking. */
@Composable
fun LiveToolChoices(camera: CameraController) {
    val settings = camera.settings
    val able = camera.looksWork
    Title("Exposure tools")
    Choices {
        Chip("Histogram", selected = settings.histogram && camera.canMeasure, enabled = camera.canMeasure, onClick = { camera.setGuides { it.copy(histogram = !it.histogram) } })
        Chip("Zebra", selected = able && settings.zebra > 0, enabled = able, onClick = { camera.setGuides { it.copy(zebra = if (it.zebra > 0) 0 else 95) } })
        Chip("Clipping", selected = able && settings.clipping, enabled = able, onClick = { camera.setGuides { it.copy(clipping = !it.clipping) } })
    }
    if (!camera.canMeasure) Reason("The histogram can't run together with RAW + JPEG on this phone")
    if (able && settings.zebra > 0) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = settings.zebra.toFloat(),
                onValueChange = { value -> camera.setGuides { it.copy(zebra = value.roundToInt()) } },
                valueRange = 60f..100f,
                modifier = Modifier.weight(1f).semantics { contentDescription = "Zebra slider" },
            )
            Text("${settings.zebra}%", color = Color.White, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End, modifier = Modifier.width(52.dp))
        }
        Reason("Stripes cover anything at least this bright. Skin is often near 70%.")
    }
    if (able && settings.clipping) Reason("Pink has lost all bright detail; blue has lost all dark detail")
    Title("Focus peaking", able)
    Choices {
        Peaking.entries.forEach { level ->
            Chip(level.label, selected = able && settings.peaking == level, enabled = able, onClick = { camera.setGuides { it.copy(peaking = level) } }, description = "Peaking ${level.label}")
        }
    }
    Reason(if (able) "Marks sharp edges in red, which helps with manual focus" else "This phone's graphics chip can't run these")
}

/** Dark tones on the left, bright on the right. */
@Composable
fun Histogram(read: () -> FloatArray?, turn: Float, modifier: Modifier = Modifier) {
    val levels = read()
    Canvas(
        modifier
            .rotate(turn)
            .size(width = 118.dp, height = 58.dp)
            .background(Glass, RoundedCornerShape(10.dp))
            .padding(6.dp)
            .semantics { contentDescription = if (levels == null) "Histogram waiting" else "Histogram" },
    ) {
        if (levels == null) return@Canvas
        // The square root keeps small amounts visible beside large ones.
        val tallest = sqrt(levels.max()).coerceAtLeast(0.01f)
        val bar = size.width / levels.size
        levels.forEachIndexed { i, share ->
            val tall = sqrt(share) / tallest * size.height
            val edge = (i == 0 || i == levels.lastIndex) && share > 0.01f
            drawRect(
                if (edge) RecordRed else Color.White.copy(alpha = 0.85f),
                Offset(i * bar, size.height - tall),
                Size(bar * 0.9f, tall),
            )
        }
    }
}
