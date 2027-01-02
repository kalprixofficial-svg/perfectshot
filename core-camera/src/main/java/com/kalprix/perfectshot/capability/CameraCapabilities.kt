package com.kalprix.perfectshot.capability

import com.kalprix.perfectshot.camera.ColourCalibration
import com.kalprix.perfectshot.settings.Strictness
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Everything one lens can really do, as reported by the phone. Every control in the app reads
 * from this, so nothing is offered that the hardware doesn't have.
 */
data class CameraCapabilities(
    val id: String,
    /** Set when this lens is only reachable through another camera. */
    val parentId: String? = null,
    /** False when the lens exists but the phone doesn't offer it to other apps. */
    val listed: Boolean = true,
    val front: Boolean = false,
    val level: String = "Unknown",
    val focalMm: Float? = null,
    val sensorMm: Pair<Float, Float>? = null,
    val iso: IntRange? = null,
    val shutterNs: LongRange? = null,
    val apertures: List<Float> = emptyList(),
    /** Closest focus in dioptres (1 / metres). 0 means the lens can't move. */
    val closestFocus: Float? = null,
    val focusCalibrated: Boolean = false,
    val zoom: ClosedFloatingPointRange<Float> = 1f..1f,
    val manualSensor: Boolean = false,
    val manualColour: Boolean = false,
    val raw: Boolean = false,
    val physicalIds: Set<String> = emptySet(),
    val whiteBalance: List<String> = emptyList(),
    val focusModes: List<String> = emptyList(),
    val ev: ClosedFloatingPointRange<Float> = 0f..0f,
    val evStep: Float = 0f,
    val focusAreas: Int = 0,
    val meteringAreas: Int = 0,
    val exposureLock: Boolean = false,
    val whiteBalanceLock: Boolean = false,
    val exposurePriority: List<String> = emptyList(),
    val toneCurve: Boolean = false,
    val photos: List<PhotoSize> = emptyList(),
    val videos: List<VideoMode> = emptyList(),
    val hdrVideo: List<String> = emptyList(),
    val opticalStabilisation: Boolean = false,
    val videoStabilisation: Boolean = false,
    val previewStabilisation: Boolean = false,
    val flash: Boolean = false,
    val torchLevels: Int = 1,
    val noiseReduction: Int = 0,
    val sharpening: Int = 0,
    /** Which strengths the camera offers apps. */
    val noiseChoices: Set<Strictness> = setOf(Strictness.AUTO),
    val sharpeningChoices: Set<Strictness> = setOf(Strictness.AUTO),
    val lensCorrection: Boolean = false,
    val faceDetection: Boolean = false,
    val colour: ColourCalibration? = null,
    /** Frame rate ranges the camera can be held to. */
    val paces: List<IntRange> = emptyList(),
) {
    /** The focal length this would be on a full-size camera, which is how lenses are compared. */
    val equivalentMm: Float?
        get() {
            val (w, h) = sensorMm ?: return null
            val diagonal = hypot(w, h)
            return if (focalMm == null || diagonal <= 0) null else focalMm * 43.27f / diagonal
        }

    val manualFocus: Boolean get() = (closestFocus ?: 0f) > 0f && "Manual" in focusModes
    /** The full 4:3 sizes, largest first, one for each number of megapixels. */
    val jpegSizes: List<PhotoSize>
        get() = photos.filter { it.format == "JPEG" && !it.fullSensorMode && it.width * 3 == it.height * 4 && it.megapixels >= 2 }
            .sortedByDescending { it.pixels }.distinctBy { it.megapixels }

    val biggestJpeg: PhotoSize? get() = photos.filter { it.format == "JPEG" }.maxByOrNull { it.pixels }
}

data class PhotoSize(val width: Int, val height: Int, val format: String, val fullSensorMode: Boolean = false) {
    val pixels: Long get() = width.toLong() * height
    val megapixels: Int get() = (pixels / 1e6).roundToInt()
}

data class VideoMode(val width: Int, val height: Int, val fps: Int, val highSpeed: Boolean = false) {
    val name: String
        get() = when (height) {
            4320 -> "8K"
            2160 -> "4K"
            1440 -> "2K"
            else -> "${height}p"
        }
}

/** Whether a feature works on this lens, with a plain reason when it doesn't. */
data class Verdict(val feature: String, val name: String, val supported: Boolean, val detail: String)

/** Names lenses by comparing them with the main lens on the same side of the phone. */
fun lensName(lens: CameraCapabilities, all: List<CameraCapabilities>): String {
    val side = all.filter { it.front == lens.front }
    // Phones put their main camera first.
    val main = side.firstOrNull { it.listed && it.parentId == null } ?: lens
    val own = lens.equivalentMm
    val reference = main.equivalentMm
    val kind = when {
        lens.id == main.id || own == null || reference == null -> "Main"
        own / reference < 0.8f -> "Ultra-wide"
        own / reference > 1.5f -> "Telephoto"
        else -> "Extra"
    }
    return if (!lens.front) kind else if (kind == "Main") "Front" else "Front $kind".lowercase().replaceFirstChar(Char::uppercase)
}

fun shutterText(nanos: Long): String {
    val seconds = nanos / 1e9
    return if (seconds >= 0.3) "${((seconds * 10).roundToInt() / 10.0).toString().removeSuffix(".0")} s" else "1/${(1 / seconds).roundToInt()} s"
}

fun verdicts(lens: CameraCapabilities, sdk: Int): List<Verdict> = buildList {
    fun say(id: String, name: String, ok: Boolean, yes: String, no: String) =
        add(Verdict(id, name, ok, if (ok) yes else no))

    val iso = lens.iso
    val shutter = lens.shutterNs
    say("D1", "Manual ISO", lens.manualSensor && iso != null, "ISO ${iso?.first} to ${iso?.last}",
        "This lens does not let apps set ISO")
    say("D2", "Manual shutter", lens.manualSensor && shutter != null,
        shutter?.let { "${shutterText(it.first)} to ${shutterText(it.last)}" }.orEmpty(),
        "This lens does not let apps set shutter speed")
    say("D3", "Adjustable aperture", lens.apertures.size > 1, lens.apertures.joinToString { "f/$it" },
        lens.apertures.firstOrNull()?.let { "Fixed at f/$it by the hardware" } ?: "Fixed by the hardware")
    say("D4", "Exposure compensation", lens.ev.endInclusive > 0,
        "%.1f to +%.1f EV".format(java.util.Locale.US, lens.ev.start, lens.ev.endInclusive),
        "This lens has no exposure compensation")
    say("D5", "Exposure lock", lens.exposureLock, "Yes", "This lens cannot lock exposure")
    say("D6", "Metering areas", lens.meteringAreas > 0, "${lens.meteringAreas} area(s)",
        "This lens always meters the whole picture")
    say("D7", "Tone curve", lens.toneCurve, "In the camera itself", "Not in the camera; can be done in software")
    say("E2", "Manual focus", lens.manualFocus,
        lens.closestFocus?.let { "Down to about ${(100 / it).roundToInt()} cm" }.orEmpty(),
        if (lens.closestFocus == 0f) "This lens has fixed focus" else "This lens does not support manual focus")
    say("E3", "Touch to focus", lens.focusAreas > 0, "Yes", "This lens cannot focus on a chosen spot")
    say("F2", "White balance presets", lens.whiteBalance.size > 1, lens.whiteBalance.joinToString(),
        "Only automatic white balance")
    say("F3", "Manual colour temperature", lens.manualColour, "Yes", "This lens does not let apps set colour gains")
    val jpeg = lens.biggestJpeg
    say("H1", "High resolution (over 16 MP)", (jpeg?.megapixels ?: 0) > 16, "${jpeg?.megapixels} MP",
        "The largest photo offered to apps is ${jpeg?.megapixels ?: 0} MP")
    say("H3", "RAW photos", lens.raw, "Yes", "This lens does not give apps RAW data")
    val best = lens.videos.filter { !it.highSpeed }.maxWithOrNull(compareBy({ it.height }, { it.fps }))
    say("I1", "4K video", lens.videos.any { it.height == 2160 },
        "Up to ${lens.videos.filter { it.height == 2160 }.maxOfOrNull { it.fps }} FPS",
        "The largest video is ${best?.name ?: "unknown"}")
    val fast = lens.videos.filter { it.fps >= 120 }.maxWithOrNull(compareBy({ it.fps }, { it.height }))
    say("I2", "Slow motion (120+ FPS)", fast != null, "Up to ${fast?.fps} FPS at ${fast?.name}",
        "This lens offers apps no high-speed video")
    say("I6", "HDR video", lens.hdrVideo.isNotEmpty(), lens.hdrVideo.joinToString(),
        if (sdk < 33) "Needs Android 13 or later" else "This lens does not offer HDR video")
    say("J1", "Optical stabilisation", lens.opticalStabilisation, "Yes", "Not offered to apps on this lens")
    say("J2", "Electronic stabilisation", lens.videoStabilisation, "Yes", "Not offered to apps on this lens")
    say("M1", "Flash", lens.flash, "Yes", if (lens.front) "No front flash; the screen can light up instead" else "No flash on this lens")
    say("M2", "Torch brightness", lens.torchLevels > 1, "${lens.torchLevels} levels",
        when {
            !lens.flash -> "No flash on this lens"
            sdk < 33 -> "On and off only; brightness needs Android 13 or later"
            else -> "On and off only"
        })
}
