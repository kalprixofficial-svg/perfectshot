package com.kalprix.perfectshot.ui

import androidx.compose.runtime.Composable
import com.kalprix.perfectshot.R
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.VideoCodec
import com.kalprix.perfectshot.settings.LAPSE_SPEEDS
import com.kalprix.perfectshot.settings.VideoKind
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
        when (video.kind) {
            VideoKind.STANDARD -> "${video.size.label} ${video.fps}"
            VideoKind.CINEMATIC -> "Film 24"
            VideoKind.SLOW, VideoKind.SUPER_SLOW -> "Slow ${video.fps}"
            VideoKind.TIME_LAPSE -> "Lapse ${video.speed}x"
            VideoKind.HYPERLAPSE -> "Hyper ${video.speed}x"
            VideoKind.ACTION -> "Action"
            VideoKind.LONG -> "Long"
        },
        active = open == Panel.VIDEO || video.kind != VideoKind.STANDARD,
        turn = turn,
    ) { onOpen(Panel.VIDEO) }
}

/** Only combinations this lens can record can be picked; the rest are greyed out with the reason. */
@Composable
fun VideoPanel(camera: CameraController) {
    val video = camera.video
    val offer = camera.videoOffer
    val free = camera.recordedSeconds == null
    val kind = video.kind
    if (!free) Reason("Stop recording to change these")

    Title("Mode", free)
    val obstacles = VideoKind.entries.associateWith(camera::obstacle)
    Choices {
        VideoKind.entries.forEach { each ->
            Chip(each.label, selected = kind == each, enabled = free && obstacles[each] == null, onClick = { camera.setVideo { it.copy(kind = each) } }, description = "Mode ${each.label}")
        }
    }
    Reason(kind.about)
    obstacles.entries.filter { it.value != null }.groupBy({ it.value }, { it.key.label }).forEach { (why, modes) ->
        Reason("${modes.joinToString(" and ")}: $why")
    }

    if (kind.highSpeed) {
        Reason("Films ${video.fps} real frames a second at ${video.size.label}, and plays them ${video.fps / 30} times slower. The camera sets exposure, focus and colour by itself here.")
        Reason("Room for ${timeText(camera.videoSecondsLeft)} of filming")
        return
    }
    if (kind.lapse) {
        Title("Speed", free)
        Choices {
            LAPSE_SPEEDS.forEach { speed ->
                Chip("${speed}x", selected = video.speed == speed, enabled = free, onClick = { camera.setVideo { it.copy(speed = speed) } }, description = "Speed ${speed}x")
            }
        }
        Reason("${timeText(video.speed * 10L).replace("under 1 min", "${video.speed * 10} seconds")} of filming makes 10 seconds of video")
    }

    // Some modes set these themselves.
    val fullSize = kind == VideoKind.STANDARD || kind == VideoKind.CINEMATIC
    Title("Size", free)
    Choices {
        VideoSize.entries.forEach { size ->
            Chip(size.label, selected = video.size == size, enabled = free && offer.has(video.codec, size) && (fullSize || size.height <= 1080), onClick = { camera.setVideo { it.copy(size = size) } }, description = "Video ${size.label}")
        }
    }
    val missing = VideoSize.entries.filter { !offer.has(video.codec, it) }
    if (missing.isNotEmpty()) Reason("This lens does not offer apps ${missing.joinToString { it.label }}")
    if (!fullSize) Reason("${kind.label} goes up to 1080p")

    if (kind == VideoKind.CINEMATIC) {
        Reason("24 FPS with a 1/48 s shutter. In strong light the shutter has to be faster; a dark (ND) filter prevents that.")
    } else if (!kind.lapse) FrameRates(camera, free)

    Title("Horizon lock", free && camera.canLevel)
    Choices {
        Chip("Off", selected = !video.horizon, enabled = free && camera.canLevel, onClick = { camera.setVideo { it.copy(horizon = false) } }, description = "Horizon lock off")
        Chip("On", selected = video.horizon, enabled = free && camera.canLevel, onClick = { camera.setVideo { it.copy(horizon = true) } }, description = "Horizon lock on")
    }
    Reason(if (camera.canLevel) "Keeps the picture level up to about 25 degrees of tilt. Trims the edges a lot." else "This phone has no motion sensor for it")
    if (camera.motionCrop > 1f && camera.isPro) Reason("Zebra, clipping and peaking pause while the app steadies the picture")

    // The app's own steadying takes over completely, as two at once would fight each other.
    val own = kind.moving || video.horizon
    Title("Stabilisation", free)
    Choices {
        Steady.entries.forEach { steady ->
            Chip(steady.label, selected = video.steady == steady, enabled = free && !own && offer.has(steady) && !(kind.lapse && steady.electronic), onClick = { camera.setVideo { it.copy(steady = steady) } }, description = "Stabilisation ${steady.label}")
        }
    }
    Reason(
        when {
            own -> "The app steadies this video itself"
            kind.lapse -> "Time-lapses can only use optical stabilisation"
            !offer.optical && !offer.electronic -> "This lens offers apps no stabilisation"
            !offer.optical -> "This lens has no optical stabilisation"
            !offer.electronic -> "Electronic stabilisation is not offered to apps on this lens"
            else -> "Optical moves the lens; electronic trims the edges; hybrid does both"
        },
    )

    if (camera.isPro && !kind.lapse && kind != VideoKind.LONG) {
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
    Reason("About ${(bitRate(video) / 1e6).roundToInt()} Mbps. Room for ${timeText(camera.videoSecondsLeft)}${if (kind.lapse) " of filming" else ""}.")
}

@Composable
private fun FrameRates(camera: CameraController, free: Boolean) {
    val video = camera.video
    val offer = camera.videoOffer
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
}
