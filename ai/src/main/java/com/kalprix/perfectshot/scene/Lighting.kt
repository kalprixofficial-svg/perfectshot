package com.kalprix.perfectshot.scene

/**
 * The eye nearer the camera. [eyes] are places in the upright picture and [turnedRight] how far the
 * face looks towards the right of it, in degrees. Turning that way brings the left one closer.
 */
fun nearestEye(eyes: List<Pair<Float, Float>>, turnedRight: Float): Pair<Float, Float>? = when {
    eyes.isEmpty() -> null
    turnedRight >= 0 -> eyes.minBy { it.first }
    else -> eyes.maxBy { it.first }
}

enum class Lighting(val label: String) {
    BRIGHT("Bright light"),
    NORMAL("Even light"),
    LOW("Low light"),
    BACKLIT("Light from behind"),
    MIXED("Mixed light"),
    GOLDEN("Golden light"),
}

/** How much of the picture's near-grey surfaces look orange and how much look blue. */
data class ColourCast(val warm: Float, val cool: Float)

/**
 * Names the light from what the camera measures. [ev] is the scene's brightness: about 3 is a dim
 * room, 7 an office, 14 daylight. [kelvin] is the camera's own estimate of the light's colour.
 */
fun nameLight(
    light: LightMap,
    face: Box?,
    dark: Boolean,
    ev: Float?,
    kelvin: Int?,
    cast: ColourCast?,
    hour: Int,
): Lighting {
    val backlit = if (face != null) {
        light.meanIn(face) < 90 && light.mean - light.meanIn(face) > 35
    } else {
        light.highlights > 0.12f && light.shadows > 0.3f
    }
    return when {
        dark -> Lighting.LOW
        backlit -> Lighting.BACKLIT
        // Indoor lamps are as orange as a low sun but far dimmer; the clock rules out midday.
        ev != null && kelvin != null && ev in 8.5f..13.5f && kelvin in 2500..4800 && (hour in 5..8 || hour in 16..19) ->
            Lighting.GOLDEN
        // Outdoors, sunlit and shaded surfaces differ naturally, so this is only judged indoors.
        cast != null && cast.warm > 0.12f && cast.cool > 0.12f && (ev == null || ev < 9.5f) -> Lighting.MIXED
        ev != null && ev >= 11f -> Lighting.BRIGHT
        else -> Lighting.NORMAL
    }
}

/**
 * Picks the moment for automatic capture: everything still, eyes open, and a smile if one comes
 * soon. After a photo it waits for the moment to pass, so one pose gives one photo.
 */
class MomentPolicy {
    private var goodSince: Long? = null
    private var armed = true
    private var endedSince: Long? = null
    private var firedAt: Long? = null
    private var shotBox: Box? = null

    fun reset() {
        goodSince = null
        endedSince = null
        firedAt = null
        shotBox = null
        armed = true
    }

    /** Why it is waiting, for the screen. */
    var waitingFor = ""
        private set

    /** [handSpeed] is how fast the phone turns, in degrees a second. Returns true to take the photo now. */
    fun update(seen: Tracked, handSpeed: Double, now: Long): Boolean {
        val people = seen.scene == Scene.PERSON || seen.scene == Scene.GROUP
        val box = seen.box
        val obstacle = when {
            seen.scene == Scene.OTHER -> "a subject"
            !seen.scene.isView && box == null -> "a subject"
            box != null && box.cutOff() -> "the whole subject"
            handSpeed > STILL_HAND -> "a still hand"
            seen.moving || seen.speed > 0.15f -> "the subject to settle"
            people && seen.faces.any { (it.eyesOpen ?: 1f) < 0.5f } -> "open eyes"
            else -> null
        }
        if (!armed) {
            waitingFor = "the next moment"
            val before = shotBox
            val changed = obstacle == "a subject" || obstacle == "the subject to settle" ||
                (box != null && before != null && box.overlap(before) < 0.5f)
            if (!changed) endedSince = null
            val since = if (changed) endedSince ?: now.also { endedSince = it } else now
            if (now - (firedAt ?: 0) < GAP_MS || now - since < 400) return false
            armed = true
            goodSince = null
        }
        if (obstacle != null) {
            goodSince = null
            waitingFor = obstacle
            return false
        }
        val held = now - (goodSince ?: now.also { goodSince = it })
        val smiling = people && seen.faces.isNotEmpty() && seen.faces.all { (it.smile ?: 0f) > 0.6f }
        waitingFor = if (people && !smiling) "a smile" else "a still moment"
        if (held < if (smiling) 500 else if (people) 2500 else 1200) return false
        armed = false
        firedAt = now
        endedSince = null
        shotBox = box
        return true
    }

    companion object {
        const val GAP_MS = 4000L

        /** A careful hand drifts a degree or two a second; faster than this starts to blur indoors. */
        const val STILL_HAND = 5.0
    }
}

/** True when part of it lies outside the picture. */
fun Box.cutOff() = left < 0.005f || top < 0.005f || right > 0.995f || bottom > 0.995f

/** Turns a place on the screen to how the user sees it, with the phone turned [held] degrees clockwise. */
fun Box.seenWhenHeld(held: Int): Box {
    val (ax, ay) = turn(left, top, held)
    val (bx, by) = turn(right, bottom, held)
    return Box(minOf(ax, bx), minOf(ay, by), maxOf(ax, bx), maxOf(ay, by))
}
