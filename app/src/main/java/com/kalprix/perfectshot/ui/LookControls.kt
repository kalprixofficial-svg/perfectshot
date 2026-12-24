package com.kalprix.perfectshot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

/** Colour looks. The live view and the saved photo go through the same colour program. */
@Composable
fun LookPanel(camera: CameraController) {
    val look = camera.settings.look
    val able = camera.looksWork
    val mono = look.profile == ColourProfile.MONO || look.profile == ColourProfile.MONO_STRONG
    Choices {
        ColourProfile.entries.forEach { profile ->
            Chip(
                profile.label,
                selected = able && look.profile == profile,
                enabled = able,
                onClick = { camera.setLook(look.copy(profile = profile)) },
                description = "Look ${profile.label}",
            )
        }
    }
    if (!able) {
        Reason("This phone's graphics chip can't run colour looks")
        return
    }
    Amount("Contrast", look.contrast) { camera.setLook(look.copy(contrast = it)) }
    Amount("Saturation", look.saturation, enabled = !mono) { camera.setLook(look.copy(saturation = it)) }
    Amount("Highlights", look.highlights) { camera.setLook(look.copy(highlights = it)) }
    Amount("Shadows", look.shadows) { camera.setLook(look.copy(shadows = it)) }
    Amount("Sharpness", look.sharpness, from = 0) { camera.setLook(look.copy(sharpness = it)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f)) { Reason("Saved into JPEG and HEIC. RAW files keep the original.") }
        Chip("Reset", selected = false, enabled = !look.untouched, onClick = { camera.setLook(Look()) }, description = "Reset look")
    }
}

@Composable
private fun Amount(name: String, value: Int, from: Int = -100, enabled: Boolean = true, onChange: (Int) -> Unit) {
    val colour = Color.White.copy(alpha = if (enabled) 1f else 0.35f)
    Row(Modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = colour, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(84.dp))
        Slider(
            value = value.toFloat(),
            onValueChange = { moved ->
                // Settles on zero when close, since that is the most wanted place.
                val whole = moved.roundToInt()
                onChange(if (whole in -4..4) 0 else whole)
            },
            valueRange = from.toFloat()..100f,
            enabled = enabled,
            modifier = Modifier.weight(1f).semantics { contentDescription = "$name slider" },
        )
        Text(
            if (value > 0) "+$value" else "$value",
            color = colour,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.End,
            modifier = Modifier.width(44.dp),
        )
    }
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
