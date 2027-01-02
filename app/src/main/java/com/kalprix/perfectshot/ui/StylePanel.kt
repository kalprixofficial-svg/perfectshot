package com.kalprix.perfectshot.ui

import androidx.compose.runtime.Composable
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.settings.PhotoStyle
import com.kalprix.perfectshot.settings.Strictness

/** The kinds of photo, with what each does in one sentence. */
@Composable
fun StylePanel(camera: CameraController) {
    val style = camera.settings.style
    Choices {
        PhotoStyle.entries.forEach { each ->
            Chip(each.label, selected = each == style, onClick = { camera.setStyle(each) }, description = "${each.label} photo")
        }
    }
    Reason(style.about)
    when (style) {
        PhotoStyle.LONG -> LongChoices(camera)
        PhotoStyle.NIGHT, PhotoStyle.HDR ->
            if (!camera.canSetExposure) Reason("This lens doesn't let apps set the exposure, so the effect is weaker")
        PhotoStyle.ACTION ->
            if (!camera.canSetExposure) Reason("This lens doesn't let apps set the shutter, so movement may still blur")
        PhotoStyle.MACRO -> {
            val closest = camera.gear.closestFocus
            Reason(if (closest > 0) "This lens focuses from about ${Math.round(100 / closest)} cm" else "This lens has a fixed focus, so it can't go close")
        }
        PhotoStyle.FOOD -> if (!camera.looksWork) Reason("Live colours can't run on this phone")
        PhotoStyle.AUTO -> Unit
    }
}

@Composable
private fun LongChoices(camera: CameraController) {
    val settings = camera.settings
    Title("How long")
    Choices {
        listOf(1, 2, 4, 8, 15, 30, 60, 120).forEach { seconds ->
            Chip(
                if (seconds < 60) "$seconds s" else "${seconds / 60} min",
                selected = settings.longSeconds == seconds,
                onClick = { camera.setLong(seconds = seconds) },
                description = "Long exposure of $seconds seconds",
            )
        }
    }
    Title("Movement")
    Choices {
        Chip("Smooth", selected = !settings.longTrails, onClick = { camera.setLong(trails = false) })
        Chip("Light trails", selected = settings.longTrails, onClick = { camera.setLong(trails = true) })
    }
    Reason(
        if (settings.longTrails) {
            "Lights leave lines. Best at night, with cars or sparklers."
        } else {
            "Water and crowds turn soft. In the dark it is one real exposure when the sensor allows it; otherwise many photos are added up."
        },
    )
}

/** The camera's own cleaning and sharpening, in Professional Mode. */
@Composable
fun CameraProcessing(camera: CameraController) {
    Title("Noise reduction")
    Strengths("Noise reduction", camera.settings.noiseReduction, camera.noiseChoices, camera::setNoiseReduction)
    Title("Sharpening")
    Strengths("Sharpening", camera.settings.sharpening, camera.sharpeningChoices, camera::setSharpening)
    Reason(
        if (camera.noiseChoices.size < 2 && camera.sharpeningChoices.size < 2) {
            "This lens doesn't let apps change these"
        } else {
            "Done by the camera itself. Less keeps fine texture but shows more grain. RAW files are never changed."
        },
    )
}

@Composable
private fun Strengths(name: String, now: Strictness, offered: Set<Strictness>, onChoose: (Strictness) -> Unit) {
    Choices {
        Strictness.entries.forEach { each ->
            Chip(each.label, selected = now == each, enabled = each in offered, onClick = { onChoose(each) }, description = "$name ${each.label}")
        }
    }
}
