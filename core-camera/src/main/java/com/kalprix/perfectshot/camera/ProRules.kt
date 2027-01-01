package com.kalprix.perfectshot.camera

import com.kalprix.perfectshot.scene.Box
import com.kalprix.perfectshot.scene.LightMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Metering(val label: String) { SUBJECT("Subject"), MATRIX("Matrix"), CENTRE("Centre"), SPOT("Spot") }

enum class FocusWay(val label: String) { CONTINUOUS("Continuous"), SINGLE("Single"), MACRO("Macro"), MANUAL("Manual") }

/** Everything set by hand in Professional Mode. Null means the camera decides. */
data class ManualShot(
    val iso: Int? = null,
    val shutterNs: Long? = null,
    /** In dioptres (1 / metres), used when [focusWay] is MANUAL. */
    val focus: Float = 0f,
    val focusWay: FocusWay = FocusWay.CONTINUOUS,
    val kelvin: Int? = null,
    /** Minus is greener, plus is pinker. */
    val tint: Int = 0,
    val metering: Metering = Metering.SUBJECT,
    val exposureLock: Boolean = false,
) {
    val fullyManual get() = iso != null && shutterNs != null
    val halfManual get() = (iso != null) != (shutterNs != null)
    val anyManualExposure get() = iso != null || shutterNs != null
    /** True whenever ISO and shutter are no longer the camera's to choose, by hand or by lock. */
    val held get() = anyManualExposure || exposureLock
}

private val ISO_STOPS = listOf(
    50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200,
    4000, 5000, 6400, 8000, 10000, 12800, 16000, 20000, 25600,
)

private val SHUTTER_STOPS_NS: List<Long> = listOf(
    64000, 50000, 40000, 32000, 25000, 20000, 16000, 12800, 10000, 8000, 6400, 5000, 4000, 3200, 2500,
    2000, 1600, 1250, 1000, 800, 640, 500, 400, 320, 250, 200, 160, 125, 100, 80, 60, 50, 40, 30, 25,
    20, 15, 13, 10, 8, 6, 5, 4,
).map { 1_000_000_000L / it } + listOf(
    .3, .4, .5, .6, .8, 1.0, 1.3, 1.6, 2.0, 2.5, 3.2, 4.0, 5.0, 6.0, 8.0, 10.0, 13.0, 15.0, 20.0, 25.0, 30.0,
).map { (it * 1e9).toLong() }

/** The usual third-of-a-stop steps that this lens can really do, plus its own limits. */
fun isoStops(range: IntRange): List<Int> =
    (ISO_STOPS.filter { it in range } + range.first + range.last).distinct().sorted()

fun shutterStops(range: LongRange): List<Long> = SHUTTER_STOPS_NS.filter { it in range }

fun <T : Number> List<T>.nearestIndex(value: Number): Int =
    indices.minByOrNull { abs(log2(this[it].toDouble() / max(value.toDouble(), 1e-9))) } ?: 0

/** The live view can't wait for a slow shutter, so it uses a faster one and a higher ISO. */
const val PREVIEW_LONGEST_NS = 66_000_000L

fun previewExposure(iso: Int, ns: Long, isoRange: IntRange): Pair<Int, Long> {
    if (ns <= PREVIEW_LONGEST_NS) return iso to ns
    val wanted = iso.toDouble() * ns / PREVIEW_LONGEST_NS
    return min(wanted, isoRange.last.toDouble()).toInt().coerceIn(isoRange) to PREVIEW_LONGEST_NS
}

/** How many stops [b] is brighter than [a]. */
fun stopsBetween(a: Pair<Int, Long>, b: Pair<Int, Long>): Float =
    log2((b.first.toDouble() * b.second) / (a.first.toDouble() * a.second)).toFloat()

/** Average brightness, weighted the way the chosen metering mode asks. */
fun measured(light: LightMap, metering: Metering, subject: Box?, spot: Pair<Float, Float>?): Float = when (metering) {
    Metering.MATRIX -> light.mean
    Metering.CENTRE -> light.meanIn(Box(.25f, .25f, .75f, .75f)) * .75f + light.mean * .25f
    Metering.SPOT -> light.meanIn(Box.around(spot?.first ?: .5f, spot?.second ?: .5f, .1f))
    Metering.SUBJECT -> if (subject == null) light.mean else light.meanIn(subject) * .7f + light.mean * .3f
}

/** How far a brightness of 0 to 255 is from a normal exposure, in stops. Plus is too bright. */
fun meterStops(brightness: Float): Float {
    fun real(v: Float) = (max(v, 1f) / 255f).pow(2.2f)
    return log2(real(brightness) / real(118f)).coerceIn(-5f, 5f)
}

/**
 * With only ISO or only shutter set by hand, moves the other one towards a correct exposure.
 * [error] is the meter reading minus the exposure compensation asked for.
 */
fun fillIn(shot: ManualShot, now: Pair<Int, Long>, error: Float, isoRange: IntRange, shutterRange: LongRange, longestNs: Long = PREVIEW_LONGEST_NS): Pair<Int, Long> {
    val (iso, ns) = now
    val steer = if (abs(error) < 0.12f) 1.0 else 2.0.pow(-error * 0.5)
    return when {
        shot.iso != null -> {
            // Slower than this would blur in the hand.
            val longest = min(shutterRange.last, longestNs)
            shot.iso to (ns * steer).toLong().coerceIn(shutterRange.first, longest)
        }
        shot.shutterNs != null -> (iso * steer).roundToInt().coerceIn(isoRange) to shot.shutterNs
        else -> now
    }
}

/** How the sensor sees colour under two known lights, from the phone maker's own calibration. */
data class ColourCalibration(val first: List<Float>, val firstKelvin: Float, val second: List<Float>, val secondKelvin: Float)

/** Red, green and blue strengths that make a light of [kelvin] look white. The lowest is 1. */
fun colourGains(kelvin: Int, tint: Int, calibration: ColourCalibration): Triple<Float, Float, Float> {
    val (x, y) = lightColour(kelvin, tint)
    val white = doubleArrayOf(x / y, 1.0, (1 - x - y) / y)
    // Blend the two calibrations by where this light falls between them.
    val a = 1.0 / calibration.firstKelvin
    val b = 1.0 / calibration.secondKelvin
    val share = if (a == b) 0.0 else ((1.0 / kelvin - b) / (a - b)).coerceIn(0.0, 1.0)
    val matrix = calibration.first.zip(calibration.second) { p, q -> p * share + q * (1 - share) }
    val seen = (0..2).map { row -> max((0..2).sumOf { matrix[row * 3 + it] * white[it] }, 1e-4) }
    val gains = seen.map { seen[1] / it }
    val lowest = gains.min()
    return Triple((gains[0] / lowest).toFloat(), (gains[1] / lowest).toFloat(), (gains[2] / lowest).toFloat())
}

/** Works backwards from the camera's own colour balance to the light it must be seeing. */
fun kelvinFrom(red: Float, blue: Float, calibration: ColourCalibration): Int? {
    if (red <= 0 || blue <= 0) return null
    val seen = log2(red / blue)
    return (2000..10000 step 100).minByOrNull { kelvin ->
        val (r, _, b) = colourGains(kelvin, 0, calibration)
        abs(log2(r / b) - seen)
    }
}

/** The colour of a light, as standard x and y coordinates (Kim et al. approximation). */
internal fun lightColour(kelvin: Int, tint: Int): Pair<Double, Double> {
    fun plain(t: Double): Pair<Double, Double> {
        val x = if (t < 4000) {
            -0.2661239e9 / t.pow(3) - 0.2343589e6 / t.pow(2) + 0.8776956e3 / t + 0.179910
        } else {
            -3.0258469e9 / t.pow(3) + 2.1070379e6 / t.pow(2) + 0.2226347e3 / t + 0.240390
        }
        val y = when {
            t < 2222 -> -1.1063814 * x.pow(3) - 1.34811020 * x.pow(2) + 2.18555832 * x - 0.20219683
            t < 4000 -> -0.9549476 * x.pow(3) - 1.37418593 * x.pow(2) + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x.pow(3) - 5.87338670 * x.pow(2) + 3.75112997 * x - 0.37001483
        }
        return x to y
    }
    val t = kelvin.toDouble().coerceIn(1700.0, 24000.0)
    if (tint == 0) return plain(t)
    // Tint moves sideways from the line of natural lights, towards green or pink.
    fun flat(p: Pair<Double, Double>): Pair<Double, Double> {
        val d = -2 * p.first + 12 * p.second + 3
        return 4 * p.first / d to 6 * p.second / d
    }
    val here = flat(plain(t))
    val near = flat(plain(t * 1.01))
    val du = near.first - here.first
    val dv = near.second - here.second
    val length = hypot(du, dv)
    val shift = tint / 3000.0
    // Allowing for a greener light makes the picture pinker. Green lies towards higher v.
    var sideU = -dv / length
    var sideV = du / length
    if (sideV < 0) { sideU = -sideU; sideV = -sideV }
    val u = here.first + sideU * shift
    val v = here.second + sideV * shift
    val d = 2 * u - 8 * v + 4
    return 3 * u / d to 2 * v / d
}

fun distanceText(dioptres: Float): String {
    if (dioptres < 0.05f) return "Far"
    val cm = 100 / dioptres
    return if (cm >= 100) "${(cm / 10).roundToInt() / 10f} m".replace(".0 m", " m") else "${cm.roundToInt()} cm"
}

/**
 * How far the horizon is from level, in degrees, or null when the phone points too far up or down
 * to say. Works whichever way round the phone is held.
 */
fun tiltDegrees(x: Float, y: Float, z: Float): Float? {
    if (hypot(x, y) < 3.5f) return null
    val angle = Math.toDegrees(atan2(x, y).toDouble()).toFloat()
    return angle - (angle / 90).roundToInt() * 90
}
