package com.kalprix.perfectshot.processing

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A turn in space. Here it always takes directions on the phone to directions in the world. */
data class Turn(val w: Double, val x: Double, val y: Double, val z: Double) {
    operator fun times(o: Turn) = Turn(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
    )

    val back get() = Turn(w, -x, -y, -z)

    /** In degrees. */
    val angle get() = Math.toDegrees(2 * acos(min(1.0, abs(w))))

    fun unit(): Turn {
        val n = sqrt(w * w + x * x + y * y + z * z)
        return if (n < 1e-9) NONE else Turn(w / n, x / n, y / n, z / n)
    }

    /** Part of the way from here to [o]: 0 stays, 1 arrives. */
    fun towards(o: Turn, part: Double): Turn {
        var dot = w * o.w + x * o.x + y * o.y + z * o.z
        val sign = if (dot < 0) -1.0 else 1.0
        dot = abs(dot)
        val (a, b) = if (dot > 0.9995) {
            1 - part to part
        } else {
            val angle = acos(dot)
            sin((1 - part) * angle) / sin(angle) to sin(part * angle) / sin(angle)
        }
        return Turn(w * a + o.w * b * sign, x * a + o.x * b * sign, y * a + o.y * b * sign, z * a + o.z * b * sign).unit()
    }

    /** The nine numbers of the matrix, row by row. */
    fun rows() = doubleArrayOf(
        1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y),
        2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x),
        2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y),
    )

    companion object {
        val NONE = Turn(1.0, 0.0, 0.0, 0.0)

        /** Counter-clockwise about an axis, seen with the axis pointing at you. */
        fun about(x: Double, y: Double, z: Double, degrees: Double): Turn {
            val half = Math.toRadians(degrees) / 2
            return Turn(cos(half), x * sin(half), y * sin(half), z * sin(half))
        }
    }
}

/** The last couple of seconds of how the phone was held, from its motion sensors. */
class MotionLog {
    private val times = LongArray(SIZE)
    private val turns = arrayOfNulls<Turn>(SIZE)
    private var count = 0L

    @Synchronized
    fun add(timeNs: Long, turn: Turn) {
        if (count > 0 && timeNs <= times[((count - 1) % SIZE).toInt()]) return
        val at = (count % SIZE).toInt()
        times[at] = timeNs
        turns[at] = turn
        count++
    }

    @Synchronized
    fun clear() {
        count = 0
    }

    /** How the phone was held at a moment, or null if that isn't known. */
    @Synchronized
    fun at(timeNs: Long): Turn? {
        if (count == 0L) return null
        var newer = count - 1
        if (timeNs >= time(newer)) return if (timeNs - time(newer) < 300_000_000L) turn(newer) else null
        val oldest = maxOf(0, count - SIZE)
        while (newer > oldest) {
            val older = newer - 1
            if (time(older) <= timeNs) {
                val part = (timeNs - time(older)).toDouble() / (time(newer) - time(older))
                return turn(older).towards(turn(newer), part)
            }
            newer = older
        }
        return null
    }

    /** The biggest turn away from now within the last [ns], or null if it hasn't watched that long. */
    @Synchronized
    fun spread(ns: Long): Double? {
        if (count < 2) return null
        val last = turn(count - 1)
        val since = time(count - 1) - ns
        var most = 0.0
        var i = count - 1
        val oldest = maxOf(0, count - SIZE)
        while (i > oldest) {
            i--
            most = maxOf(most, (last.back * turn(i)).angle)
            if (time(i) <= since) return most
        }
        return null
    }

    private fun time(i: Long) = times[(i % SIZE).toInt()]
    private fun turn(i: Long) = turns[(i % SIZE).toInt()]!!

    private companion object { const val SIZE = 1024 }
}

/** How a mode wants the picture steadied. */
data class SteadyPlan(
    /** Seconds over which movement is smoothed out, or null to leave movement alone. */
    val smooth: Double?,
    val level: Boolean,
    /** How much is cut off the edges to make room: 1.4 keeps the middle 1/1.4 of the width. */
    val crop: Float,
)

/**
 * Works out, for each frame, how to turn the picture so that it looks as if the phone had moved
 * smoothly, or had been held level. Positions are in the upright picture, 0 to 1, upwards.
 */
class Steadier(val plan: SteadyPlan, private val log: MotionLog, private val front: Boolean) {
    /** Focal length compared with the long side of the picture, zoom included. */
    @Volatile var focal = 0.8
    /** Width compared with height, of the upright picture. */
    @Volatile var shape = 9.0 / 16
    /** Which way is up for the video, in degrees clockwise that the phone is held. */
    @Volatile var held = 0
    /** From the time a frame carries to the middle of its exposure. */
    @Volatile var middleNs = 0L

    private var smoothed: Turn? = null
    private var lastNs = 0L

    fun reset() {
        smoothed = null
    }

    /** Nine numbers, column by column, from a place in the finished picture to one in the camera's. */
    fun matrix(frameNs: Long): FloatArray {
        val real = log.at(frameNs + middleNs)
        if (real == null) {
            smoothed = null
            return place(Turn.NONE)
        }
        val wanted = if (plan.level) real * levelling(real) else real
        var virtual = wanted
        val before = smoothed
        if (plan.smooth != null && before != null) {
            val seconds = ((frameNs - lastNs) / 1e9).coerceIn(0.0, 2.0)
            // Follows sooner when the room at the edges is running out, so it never hits them hard.
            val used = min(1.0, (wanted.back * before).angle / room())
            val pace = plan.smooth * (1 - 0.85 * used * used)
            virtual = before.towards(wanted, 1 - exp(-seconds / pace))
        }
        lastNs = frameNs
        val change = fit(real.back * virtual)
        smoothed = (real * change).unit()
        return place(change)
    }

    /** About how many degrees the picture can shift before its edge shows. */
    private fun room() = Math.toDegrees(atan2((1 - 1 / plan.crop) / 2 * shape, focal)).coerceAtLeast(0.5)

    /** The roll that brings the horizon level. Fades out when the phone points up or down. */
    private fun levelling(real: Turn): Turn {
        val m = real.rows()
        // World "up", seen from the phone.
        val x = m[6]
        val y = m[7]
        val sure = ((hypot(x, y) - 0.3) / 0.2).coerceIn(0.0, 1.0)
        if (sure == 0.0) return Turn.NONE
        val upX = -sin(held * PI / 180)
        val upY = cos(held * PI / 180)
        val roll = atan2(upX * y - upY * x, upX * x + upY * y)
        return Turn.about(0.0, 0.0, 1.0, Math.toDegrees(roll) * sure)
    }

    /** As much of a change as fits without showing anything beyond the camera's picture. */
    private fun fit(change: Turn): Turn {
        if (fits(change)) return change
        var good = 0.0
        var bad = 1.0
        repeat(10) {
            val half = (good + bad) / 2
            if (fits(Turn.NONE.towards(change, half))) good = half else bad = half
        }
        return Turn.NONE.towards(change, good)
    }

    private fun fits(change: Turn): Boolean {
        val h = place(change)
        for (u in 0..1) for (v in 0..1) {
            val z = h[2] * u + h[5] * v + h[8]
            if (z <= 0) return false
            val x = (h[0] * u + h[3] * v + h[6]) / z
            val y = (h[1] * u + h[4] * v + h[7]) / z
            if (x < 0 || x > 1 || y < 0 || y > 1) return false
        }
        return true
    }

    private fun place(change: Turn): FloatArray {
        val ahead = if (front) 1.0 else -1.0
        val m = change.rows()
        val a = shape / (plan.crop * focal)
        val b = 1 / (plan.crop * focal)
        // A place in the finished picture, as a direction from the steadied phone.
        val ray = doubleArrayOf(
            a, 0.0, -a / 2,
            0.0, b, -b / 2,
            0.0, 0.0, ahead,
        )
        val seen = multiply(m, ray)
        // That direction, as a place in the picture that the camera really took.
        val back = doubleArrayOf(
            focal / shape, 0.0, ahead / 2,
            0.0, focal, ahead / 2,
            0.0, 0.0, ahead,
        )
        val all = multiply(back, seen)
        return FloatArray(9) { all[it % 3 * 3 + it / 3].toFloat() }
    }

    private fun multiply(p: DoubleArray, q: DoubleArray) = DoubleArray(9) { i ->
        val row = i / 3 * 3
        val column = i % 3
        p[row] * q[column] + p[row + 1] * q[column + 3] + p[row + 2] * q[column + 6]
    }

    companion object {
        val STILL = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    }
}

/**
 * Frames carry the time by one of two clocks, depending on the phone: one stops while the phone
 * sleeps, and the motion sensors use the other. This gives the frame's time by the sensors' clock.
 */
fun sensorTime(frameNs: Long, realNs: Long, awakeNs: Long): Long {
    val byReal = realNs - frameNs
    val byAwake = awakeNs - frameNs
    val usual = 60_000_000L
    return if (abs(byReal - usual) <= abs(byAwake - usual)) frameNs else frameNs + (realNs - awakeNs)
}
