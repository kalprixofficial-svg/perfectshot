package com.kalprix.perfectshot.assistant

import com.kalprix.perfectshot.camera.FocusWay
import com.kalprix.perfectshot.camera.ManualShot
import com.kalprix.perfectshot.camera.isoStops
import com.kalprix.perfectshot.camera.nearestIndex
import com.kalprix.perfectshot.camera.shutterStops
import com.kalprix.perfectshot.camera.zoomLabel
import com.kalprix.perfectshot.capability.shutterText
import com.kalprix.perfectshot.scene.Box
import com.kalprix.perfectshot.scene.Lighting
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.scene.Tracked
import com.kalprix.perfectshot.scene.ZoomLimits
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.WhiteBalance
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * The assistant's rules. The detection models only say what is in the picture; every number here
 * is worked out from what the sensor measures and what the lens can do, so it can be tested.
 */

/** What the camera sees and measures at this moment. Null means it isn't known. */
data class Sight(
    val seen: Tracked = Tracked(Scene.OTHER, null, chosenByUser = false, isPoint = false),
    /** Where the subject is, the way the user sees it with the phone held as it is. */
    val box: Box? = null,
    val dark: Boolean = false,
    val lighting: Lighting = Lighting.NORMAL,
    /** Shares of the picture that are washed out and nearly black, and its average from 0 to 255. */
    val highlights: Float? = null,
    val shadows: Float? = null,
    val mean: Float? = null,
    /** The scene's true brightness in EV, allowing for a picture that is too light or too dark. */
    val ev: Float? = null,
    val kelvin: Int? = null,
    val tilt: Float? = null,
    val tripod: Boolean = false,
    val focusDioptres: Float? = null,
    val shutterNs: Long? = null,
    val zoom: Float = 1f,
)

/** What the lens in use can do. */
data class Gear(
    val iso: IntRange? = null,
    val shutterNs: LongRange? = null,
    val aperture: Float = 1.8f,
    val manualExposure: Boolean = false,
    val manualColour: Boolean = false,
    val closestFocus: Float = 0f,
    val equivalentMm: Float = 26f,
    val flash: Boolean = false,
    val zoom: ZoomLimits = ZoomLimits(1f, 1f),
    val colours: Set<WhiteBalance> = emptySet(),
    val ev: ClosedFloatingPointRange<Float> = 0f..0f,
    val looks: Boolean = true,
    val lockFocus: Boolean = false,
    /** Why Cinematic can't be used, or null if it can. */
    val noCinematic: String? = null,
    val fastestVideo: Int = 30,
    val upright: Boolean = true,
)

/** Everything a recommendation may change, so that it can be put back exactly. */
data class Setup(val settings: CameraSettings, val shot: ManualShot, val ev: Float? = null, val zoom: Float? = null)

/** A finished recommendation. [changed] and [skipped] are sentences for the user. */
data class Outcome(val setup: Setup, val changed: List<String>, val skipped: List<String> = emptyList())

/** One setting to use now, and why. */
data class Advice(val name: String, val value: String, val why: String)

/** ISO and shutter that expose the scene correctly, staying near what is wanted where the light allows. */
fun planExposure(ev: Float?, gear: Gear, idealNs: Long, slowestNs: Long, highestIso: Int): Pair<Int, Long>? {
    val isoRange = gear.iso ?: return null
    val times = gear.shutterNs ?: return null
    if (ev == null || !gear.manualExposure) return null
    fun isoFor(ns: Double) = 100.0 * gear.aperture * gear.aperture / (ns / 1e9 * 2.0.pow(ev.toDouble()))
    var ns = idealNs.toDouble()
    val needed = isoFor(ns)
    val highest = min(highestIso, isoRange.last)
    if (needed > highest) ns = min(max(slowestNs, idealNs).toDouble(), ns * needed / highest)
    if (needed < isoRange.first) ns *= needed / isoRange.first
    val stops = shutterStops(times).ifEmpty { return null }
    val shutter = stops[stops.nearestIndex(ns)]
    val isos = isoStops(isoRange)
    return isos[isos.nearestIndex(isoFor(shutter.toDouble()))] to shutter
}

private fun perSecond(n: Int) = 1_000_000_000L / n

/** The slowest shutter most hands can hold still: one over the focal length, as film photographers say. */
fun steadyShutter(gear: Gear, zoom: Float, tripod: Boolean): Long =
    if (tripod) 500_000_000L else (1e9 / (gear.equivalentMm * max(zoom, 1f))).toLong().coerceAtMost(perSecond(25))

/** What to set for this scene: shown on request, with one sentence for each. */
fun recommend(s: Sight, gear: Gear, isVideo: Boolean, fps: Int): List<Advice> = buildList {
    val scene = s.seen.scene
    val steady = steadyShutter(gear, s.zoom, s.tripod)
    val people = scene == Scene.PERSON || scene == Scene.GROUP
    val (ideal, why) = when {
        isVideo -> perSecond(fps * 2) to "half the frame time makes movement look natural"
        s.seen.moving -> perSecond(1000) to "the subject is moving, so a fast shutter keeps it sharp"
        scene == Scene.PET -> perSecond(320) to "animals rarely stay still"
        people -> perSecond(125) to "people always move a little"
        s.tripod -> perSecond(8) to "the phone is resting, so a slow shutter gives a cleaner photo"
        else -> min(steady, perSecond(60)) to "fast enough for a hand-held photo"
    }
    val slowest = when {
        isVideo -> ideal
        s.seen.moving -> perSecond(250)
        people || scene == Scene.PET -> perSecond(50)
        else -> steady
    }
    planExposure(s.ev, gear, ideal, slowest, if (s.tripod && !people) 200 else 1600)?.let { (iso, ns) ->
        add(Advice("Shutter", shutterText(ns), when {
            ns > ideal * 1.3 -> "as slow as is safe, because there is little light"
            ns < ideal * 0.77 -> "faster than it needs to be, because there is plenty of light"
            else -> why
        }))
        add(Advice("ISO", "$iso", if (iso > 800) "high, because there is little light" else "low, for a clean picture"))
    }
    if (s.kelvin != null) {
        val golden = s.lighting == Lighting.GOLDEN
        val kelvin = if (golden) 5600 else s.kelvin.coerceIn(2500, 8000) / 100 * 100
        add(Advice("White balance", "$kelvin K", if (golden) "daylight colour keeps the golden glow" else "matches the light here"))
    }
    add(
        when {
            s.seen.moving -> Advice("Focus", "Continuous", "it follows the moving subject")
            s.seen.eye != null -> Advice("Focus", "Continuous", "it stays on the nearest eye")
            scene.stillLife -> Advice("Focus", if (gear.lockFocus) "Single" else "Auto", "the subject keeps still, so focus can stay put")
            else -> Advice("Focus", "Continuous", "it adapts when you move")
        },
    )
    val zoom = goodZoom(scene, gear)
    add(Advice("Zoom", zoomLabel(zoom).replace(".0x", "x"), when {
        zoom > 1.01f -> "a little distance gives natural shapes; step back to fit it in"
        scene == Scene.LANDSCAPE || scene == Scene.ARCHITECTURE -> "the widest sharp view"
        else -> "the lens's own view is the sharpest"
    }))
}

private val Scene.stillLife get() = this == Scene.FOOD || this == Scene.PRODUCT || this == Scene.DOCUMENT

private fun goodZoom(scene: Scene, gear: Gear): Float = when (scene) {
    Scene.PERSON, Scene.PRODUCT, Scene.FOOD -> gear.zoom.allow(2f)
    Scene.LANDSCAPE, Scene.ARCHITECTURE -> gear.zoom.lenses.min().coerceIn(gear.zoom.min, 1f)
    else -> 1f
}

/** Puts a recommendation together step by step, leaving out what the lens can't do and saying so. */
internal class Builder(start: Setup, private val sight: Sight, private val gear: Gear) {
    var settings = start.settings
    private var shot = start.shot
    private var ev = start.ev
    private var zoom = start.zoom
    private val changed = mutableListOf<String>()
    private val skipped = mutableListOf<String>()

    fun say(text: String) { changed += text }
    fun skip(text: String) { skipped += text }

    fun settings(text: String?, change: (CameraSettings) -> CameraSettings) {
        settings = change(settings)
        text?.let(::say)
    }

    /** Sets the shutter and leaves ISO automatic, so the exposure keeps up when the light changes. */
    fun shutter(idealNs: Long, slowestNs: Long, highestIso: Int, why: String) {
        if (!gear.manualExposure || gear.shutterNs == null) return skip("Shutter: this lens doesn't let apps set it")
        val plan = planExposure(sight.ev, gear, idealNs, slowestNs, highestIso)
        val ns = plan?.second ?: shutterStops(gear.shutterNs).let { it[it.nearestIndex(idealNs)] }
        shot = shot.copy(iso = null, shutterNs = ns, exposureLock = false)
        say("Shutter ${shutterText(ns)}: " + if (ns < idealNs * 0.77) "as slow as this bright light allows" else why)
        if (ns > idealNs * 1.3) skip("The ideal shutter is ${shutterText(idealNs)}, but there is too little light for it")
        else if ((plan?.first ?: 0) > highestIso) say("ISO rises to about ${plan?.first}, so expect some grain")
    }

    fun iso(iso: Int, why: String) {
        val range = gear.iso
        if (!gear.manualExposure || range == null) return skip("ISO: this lens doesn't let apps set it")
        val best = isoStops(range).let { it[it.nearestIndex(iso)] }
        shot = shot.copy(iso = best, exposureLock = false)
        say("ISO $best: $why")
    }

    fun both(pair: Pair<Int, Long>?, why: String) {
        if (pair == null) return skip("Exposure: this lens doesn't let apps set it")
        shot = shot.copy(iso = pair.first, shutterNs = pair.second, exposureLock = false)
        say("ISO ${pair.first} and ${shutterText(pair.second)}: $why")
    }

    fun brightness(value: Float, why: String) {
        if (gear.ev.start == gear.ev.endInclusive && !gear.manualExposure) return skip("Brightness: this lens has no adjustment")
        val fit = if (gear.ev.start < gear.ev.endInclusive) value.coerceIn(gear.ev) else value
        ev = fit
        say("Brightness ${if (fit > 0) "+" else ""}${(fit * 10).roundToInt() / 10f}: $why")
    }

    fun colour(kelvin: Int, instead: WhiteBalance, why: String) {
        when {
            gear.manualColour -> {
                shot = shot.copy(kelvin = kelvin, tint = 0)
                say("White balance $kelvin K: $why")
            }
            instead in gear.colours -> {
                settings = settings.copy(whiteBalance = instead)
                say("White balance ${instead.label}: $why")
            }
            else -> skip("White balance: this lens doesn't let apps set it")
        }
    }

    /** Works in Simple Mode as well. */
    fun colourChoice(choice: WhiteBalance, why: String) {
        if (choice !in gear.colours) return skip("White balance: this lens has no ${choice.label} setting")
        settings = settings.copy(whiteBalance = choice)
        shot = shot.copy(kelvin = null)
        say("White balance ${choice.label}: $why")
    }

    fun zoom(wanted: Float, why: String) {
        val best = gear.zoom.allow(wanted)
        zoom = best
        if (best < wanted * 0.95f) skip("Zoom: this lens goes to ${zoomLabel(best)} at good quality")
        if (best > 1.01f) say("Zoom ${zoomLabel(best).replace(".0x", "x")}: $why")
    }

    fun look(look: com.kalprix.perfectshot.settings.Look, why: String) {
        if (!gear.looks) return skip("Colour look: live effects can't run on this phone")
        settings = settings.copy(look = look)
        say(why)
    }

    fun focus(way: FocusWay, why: String) {
        if (!gear.lockFocus) return skip("Focus: this lens has a fixed focus")
        shot = shot.copy(focusWay = way)
        say("${way.label} focus: $why")
    }

    fun metering(metering: com.kalprix.perfectshot.camera.Metering) { shot = shot.copy(metering = metering) }

    fun done() = Outcome(Setup(settings, shot, ev, zoom), changed.toList(), skipped.toList())
}
