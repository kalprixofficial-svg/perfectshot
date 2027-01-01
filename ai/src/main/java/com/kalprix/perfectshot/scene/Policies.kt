package com.kalprix.perfectshot.scene

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min

/** When to refocus. Refocusing on every frame would make the picture pulse. */
class FocusPolicy {
    sealed interface Action {
        data object None : Action
        data object Release : Action
        data class At(val x: Float, val y: Float) : Action
    }

    private var focused: Box? = null
    private var focusedX = 0f
    private var focusedY = 0f
    private var focusedAt = 0L
    private var lostAt: Long? = null

    fun reset() {
        focused = null
        lostAt = null
        focusedAt = 0L
    }

    /** Call when the user has focused by hand, so it is not immediately overridden. */
    fun userFocused(box: Box, now: Long) {
        focused = box
        focusedX = box.centerX
        focusedY = box.centerY
        focusedAt = now
        lostAt = null
    }

    /** [eye] is where focus belongs on a face; otherwise the middle of [box]. */
    fun update(box: Box?, now: Long, eye: Pair<Float, Float>? = null): Action {
        val last = focused
        if (box == null) {
            if (last == null) return Action.None
            val since = lostAt ?: now.also { lostAt = it }
            if (now - since < 1500) return Action.None
            focused = null
            return Action.Release
        }
        lostAt = null
        val x = eye?.first ?: box.centerX
        val y = eye?.second ?: box.centerY
        // An eye is a small target, so focus follows it more closely.
        val slack = if (eye != null) 0.07f else 0.12f
        val changed = last == null ||
            abs(x - focusedX) > slack ||
            abs(y - focusedY) > slack ||
            abs(ln(max(box.height, .01f) / max(last.height, .01f))) > 0.35f
        if (!changed || (last != null && now - focusedAt < 1200)) return Action.None
        focused = box
        focusedX = x
        focusedY = y
        focusedAt = now
        return Action.At(x.coerceIn(0.02f, .98f), y.coerceIn(0.02f, .98f))
    }
}

/**
 * Small brightness corrections on top of the camera's own metering: darker when bright areas
 * such as sky are washing out, brighter when a face is in shadow against a bright background.
 */
class ExposurePolicy {
    var value = 0f
        private set
    private var changedAt = 0L

    fun reset() {
        value = 0f
        changedAt = 0L
    }

    fun update(scene: Scene, box: Box?, light: LightMap, now: Long): Float {
        if (now - changedAt < 600) return value
        val people = scene == Scene.PERSON || scene == Scene.GROUP
        val face = if (people && box != null) light.meanIn(box) else null
        val backlit = face != null && face < 80 && light.mean - face > 35
        val washedOut = light.highlights > 0.06f && scene != Scene.DOCUMENT
        val step = 1 / 3f
        val next = when {
            backlit -> value + step
            washedOut && (face == null || face > 105) -> value - step
            value < 0 && (light.highlights < 0.01f || scene == Scene.DOCUMENT) -> min(0f, value + step)
            value > 0 && (face == null || face > 125) -> max(0f, value - step)
            else -> value
        }.coerceIn(-1f, 1f)
        if (next != value) {
            value = next
            changedAt = now
        }
        return value
    }
}

/** How far the zoom may go by itself. [lenses] are the zoom levels where a real lens starts. */
data class ZoomLimits(val min: Float, val max: Float, val lenses: List<Float> = listOf(1f)) {
    /** Keeps digital zoom to at most twice the best real lens. */
    fun allow(wanted: Float): Float {
        val target = wanted.coerceIn(max(1f, min), max(1f, max))
        val lens = lenses.filter { it <= target * 1.001f }.maxOrNull() ?: 1f
        return min(target, max(1f, lens) * 2f).coerceIn(min, max(min, max))
    }
}

/** Chooses a zoom that frames the subject, and waits for the picture to settle before moving. */
class ZoomPolicy {
    private var pending = 0f
    private var pendingSince = 0L

    fun reset() {
        pending = 0f
    }

    /** Returns a zoom to glide to, or null to stay put. */
    fun update(tracked: Tracked, zoom: Float, limits: ZoomLimits, dark: Boolean, moving: Boolean, now: Long): Float? {
        if (moving || tracked.isPoint) {
            pending = 0f
            return null
        }
        val box = tracked.box
        val framed = if (box == null) null else frame(tracked.scene, box)
        // Zooming in makes dark pictures much noisier, so stay wide there.
        val wanted = limits.allow(if (framed == null || dark) 1f else zoom * framed)
        // With nothing to frame, go all the way back rather than stopping just short of the full view.
        if (abs(ln(wanted / zoom)) < ln(if (framed == null) 1.02f else 1.15f)) {
            pending = 0f
            return null
        }
        if (pending == 0f || abs(ln(wanted / pending)) > ln(1.2f)) {
            pending = wanted
            pendingSince = now
            return null
        }
        val patience = when {
            box == null -> 2000L
            tracked.scene == Scene.PRODUCT -> 1000L
            else -> 600L
        }
        if (now - pendingSince < patience) return null
        pending = 0f
        return wanted
    }

    companion object {
        /** How much closer to go so that the subject fills a pleasing share of the picture. */
        fun frame(scene: Scene, box: Box): Float? {
            val (goodWidth, goodHeight) = when (scene) {
                Scene.PERSON -> 0.5f to 0.18f // The box is only the face; leave room for the body.
                Scene.GROUP -> 0.75f to 0.5f
                Scene.PET -> 0.75f to 0.55f
                Scene.FOOD -> 0.8f to 0.6f
                Scene.PRODUCT -> 0.7f to 0.55f
                Scene.DOCUMENT -> 0.9f to 0.8f
                Scene.LANDSCAPE, Scene.ARCHITECTURE, Scene.OTHER -> return null
            }
            val closer = min(goodWidth / max(box.width, .01f), goodHeight / max(box.height, .01f))
            // Zoom works around the middle, so never push an off-centre subject out of frame.
            val beforeCutOff = 0.47f / max(box.reach(), .01f)
            return min(closer, max(beforeCutOff, min(1f, closer)))
        }
    }
}

/** Remembers whether it is dark, with a gap between "dark" and "bright" so it can't flicker. */
class DarkSense {
    var dark = false
        private set

    fun reset() {
        dark = false
    }

    /** [sceneBrightness] is in EV: about 3 is a dim room at night, 7 an office, 14 daylight. */
    fun update(sceneBrightness: Float?, light: LightMap): Boolean {
        dark = if (sceneBrightness != null) {
            if (dark) sceneBrightness < 4f else sceneBrightness < 3f
        } else {
            if (dark) light.mean < 60 else light.mean < 40
        }
        return dark
    }
}

fun sceneBrightness(aperture: Float, seconds: Double, iso: Float): Float? =
    if (aperture <= 0 || seconds <= 0 || iso <= 0) {
        null
    } else {
        (log2(aperture * aperture / seconds) - log2(iso / 100.0)).toFloat()
    }

enum class PhotoMode { NORMAL, NIGHT, HDR }

/**
 * Night and HDR photos need the camera to restart for about a second, so HDR is only used when
 * nothing in the picture is likely to move.
 */
fun choosePhotoMode(
    scene: Scene,
    dark: Boolean,
    light: LightMap,
    flashForcedOn: Boolean,
    hasNight: Boolean,
    hasHdr: Boolean,
): PhotoMode {
    val moves = scene == Scene.PERSON || scene == Scene.GROUP || scene == Scene.PET
    val harsh = light.highlights > 0.05f && light.shadows > 0.2f
    return when {
        flashForcedOn -> PhotoMode.NORMAL
        dark && hasNight -> PhotoMode.NIGHT
        !dark && harsh && !moves && hasHdr -> PhotoMode.HDR
        else -> PhotoMode.NORMAL
    }
}
