package com.kalprix.perfectshot.camera

import com.kalprix.perfectshot.capability.CameraCapabilities
import com.kalprix.perfectshot.settings.FlashChoice
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A zoom button. [cameraId] is set when the phone offers that lens as a separate camera, which
 * then has to be opened, instead of switching lens by itself while zooming.
 */
data class ZoomStop(val ratio: Float, val digital: Boolean = false, val cameraId: String? = null) {
    val label: String
        get() {
            val tenths = (ratio * 10).roundToInt()
            return if (tenths % 10 == 0) "${tenths / 10}x" else String.format(Locale.US, "%.1fx", tenths / 10f)
        }
}

/** The buttons this phone deserves: its real lenses, plus digital steps up to twice the best one. */
fun zoomStops(front: Boolean, lenses: List<CameraCapabilities>): List<ZoomStop> {
    val side = lenses.filter { it.front == front }
    val main = side.firstOrNull { it.listed && it.parentId == null } ?: return listOf(ZoomStop(1f))
    val reference = main.equivalentMm
    fun CameraCapabilities.ratio(): Float? {
        val own = equivalentMm
        return if (own == null || reference == null || reference <= 0) null else own / reference
    }
    val inside = side.filter { it.parentId == main.id }.mapNotNull { it.ratio() }
        .map { if (it < 1) maxOf(it, main.zoom.start) else it }
        .filter { it in main.zoom && abs(it - 1) > 0.15f }
        .map { ZoomStop(it) }
    val separate = side.filter { it.listed && it.parentId == null && it.id != main.id }
        .mapNotNull { lens -> lens.ratio()?.let { ZoomStop(it, cameraId = lens.id) } }
        .filter { it.ratio in 0.3f..15f && abs(it.ratio - 1) > 0.15f }
    val real = listOf(ZoomStop(1f)) + inside + separate
    val best = (listOf(1f) + inside.map { it.ratio }).max()
    val digital = listOf(2f, 3f, 5f)
        .filter { it <= main.zoom.endInclusive && it <= best * 2 }
        .map { ZoomStop(it, digital = true) }
    // A real lens wins over a digital step that is nearly the same.
    return (real + digital).fold(emptyList<ZoomStop>()) { kept, next ->
        if (kept.any { abs(it.ratio / next.ratio - 1) < 0.15f }) kept else kept + next
    }.sortedBy { it.ratio }
}

enum class Light { NONE, FLASH, FLASH_IF_NEEDED, SCREEN }

/** Which light to use. A front camera without a flash lights up the screen instead. */
fun chooseLight(choice: FlashChoice, hasFlash: Boolean, front: Boolean, dark: Boolean, torch: Boolean): Light = when {
    torch || choice == FlashChoice.OFF -> Light.NONE
    hasFlash -> if (choice == FlashChoice.ON) Light.FLASH else Light.FLASH_IF_NEEDED
    front && (choice == FlashChoice.ON || dark) -> Light.SCREEN
    else -> Light.NONE
}

/** What to give up as the phone heats up: scene analysis first, recording only at the very end. */
data class HeatPlan(val analysisGapMs: Long?, val stopRecording: Boolean, val message: String?)

/** [status] is Android's own scale, from 0 (cool) to 6 (shutting down). */
fun heatPlan(status: Int): HeatPlan = when {
    status >= 4 -> HeatPlan(null, true, "Your phone is very hot. Automatic features are paused.")
    status == 3 -> HeatPlan(1000, false, "Your phone is hot, so automatic features are slower.")
    status == 2 -> HeatPlan(250, false, "Your phone is warm, so automatic features are a little slower.")
    else -> HeatPlan(90, false, null)
}

/**
 * How far to turn the buttons so they read upright, in degrees. [held] is how far the phone is
 * turned clockwise. It only changes once the phone is clearly past the corner, so it can't dither.
 */
fun nextTurn(current: Int, held: Int): Int {
    val centre = (360 - current) % 360
    val away = abs(((held - centre + 540) % 360) - 180)
    if (away < 60) return current
    val nearest = ((held + 45) / 90 * 90) % 360
    return when (val turn = (360 - nearest) % 360) {
        270 -> -90
        else -> turn
    }
}

const val PHOTO_SPACE_BYTES = 50L * 1024 * 1024
const val VIDEO_SPACE_BYTES = 300L * 1024 * 1024
const val VIDEO_STOP_BYTES = 150L * 1024 * 1024
