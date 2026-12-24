package com.kalprix.perfectshot.ui

import androidx.compose.runtime.Composable
import com.kalprix.perfectshot.R
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.VideoCodec
import com.kalprix.perfectshot.settings.VideoQuality
import com.kalprix.perfectshot.settings.VideoSize
import com.kalprix.perfectshot.video.FRAME_RATES
import com.kalprix.perfectshot.video.Pace
import com.kalprix.perfectshot.video.bitRate
import com.kalprix.perfectshot.video.timeText
import kotlin.math.roundToInt

@Composable
fun VideoButton(camera: CameraController, open: Panel?, turn: Float, onOpen: (Panel) -> Unit) {
    val video = camera.video
    QuickButton(
        "Video",
        R.drawable.ic_shape,
        "${video.size.label} ${video.fps}",
        active = open == Panel.VIDEO,
        turn = turn,
    ) { onOpen(Panel.VIDEO) }
}

/** Only combinations this lens can record can be picked; the rest are greyed out with the reason. */
@Composable
fun VideoPanel(camera: CameraController) {
    val video = camera.video
    val offer = camera.videoOffer
    val free = camera.recordedSeconds == null
    if (!free) Reason("Stop recording to change these")

    Title("Size", free)
    Choices {
        VideoSize.entries.forEach { size ->
            Chip(size.label, selected = video.size == size, enabled = free && offer.has(video.codec, size), onClick = { camera.setVideo { it.copy(size = size) } }, description = "Video ${size.label}")
        }
    }
    val missing = VideoSize.entries.filter { !offer.has(video.codec, it) }
    if (missing.isNotEmpty()) Reason("This lens does not offer apps ${missing.joinToString { it.label }}")

    Title("Frames per second", free)
    val byHand = camera.isPro && camera.shot.held
    fun holds(pace: Pace) = pace == Pace.STEADY || (pace == Pace.BY_HAND && byHand)
    Choices {
        FRAME_RATES.forEach { fps ->
            Chip("$fps", selected = video.fps == fps, enabled = free && holds(offer.pace(video.size, fps)), onClick = { camera.setVideo { it.copy(fps = fps) } }, description = "$fps frames per second")
        }
    }
    val never = FRAME_RATES.filter { offer.pace(video.size, it) == Pace.NO }
    val needsHand = FRAME_RATES.filter { offer.pace(video.size, it) == Pace.BY_HAND }
    if (needsHand.isNotEmpty() && !byHand) {
        Reason("${needsHand.joinToString(" and ")} only hold steady here once ISO or shutter is set by hand, in Pro")
    }
    if (never.isNotEmpty()) Reason("This lens does not offer apps ${never.joinToString()} at ${video.size.label}")

    Title("Stabilisation", free)
    Choices {
        Steady.entries.forEach { steady ->
            Chip(steady.label, selected = video.steady == steady, enabled = free && offer.has(steady), onClick = { camera.setVideo { it.copy(steady = steady) } }, description = "Stabilisation ${steady.label}")
        }
    }
    Reason(
        when {
            !offer.optical && !offer.electronic -> "This lens offers apps no stabilisation"
            !offer.optical -> "This lens has no optical stabilisation"
            !offer.electronic -> "Electronic stabilisation is not offered to apps on this lens"
            else -> "Optical moves the lens; electronic trims the edges; hybrid does both"
        },
    )

    if (camera.isPro) {
        Title("Codec", free)
        Choices {
            VideoCodec.entries.forEach { codec ->
                Chip(codec.label, selected = video.codec == codec, enabled = free && VideoSize.entries.any { offer.has(codec, it) }, onClick = { camera.setVideo { it.copy(codec = codec) } }, description = "Codec ${codec.label}")
            }
        }
        val none = VideoCodec.entries.filter { codec -> VideoSize.entries.none { offer.has(codec, it) } }
        Reason(
            if (none.isNotEmpty()) {
                "This phone cannot record ${none.joinToString { it.label }}"
            } else {
                "HEVC and AV1 make smaller files. H.264 plays everywhere."
            },
        )
        Title("Quality", free)
        Choices {
            VideoQuality.entries.forEach { quality ->
                Chip(quality.label, selected = video.quality == quality, enabled = free, onClick = { camera.setVideo { it.copy(quality = quality) } }, description = "Quality ${quality.label}")
            }
        }
    }
    Reason("About ${(bitRate(video) / 1e6).roundToInt()} Mbps. Room for ${timeText(camera.videoSecondsLeft)}.")
}
