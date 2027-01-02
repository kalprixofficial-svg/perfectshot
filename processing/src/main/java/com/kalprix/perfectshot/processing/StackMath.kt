package com.kalprix.perfectshot.processing

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/*
 * Lines up several photos of the same scene and works out how to brighten the result. This is the
 * part that needs no graphics chip, so it can be tested anywhere.
 */

/** A small black and white copy of a photo, from 0 to 255. */
class Grey(val width: Int, val height: Int, val light: ByteArray) {
    fun at(x: Int, y: Int) = light[y * width + x].toInt() and 0xFF

    fun half(): Grey {
        val w = width / 2
        val h = height / 2
        val small = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            small[y * w + x] =
                ((at(x * 2, y * 2) + at(x * 2 + 1, y * 2) + at(x * 2, y * 2 + 1) + at(x * 2 + 1, y * 2 + 1) + 2) / 4).toByte()
        }
        return Grey(w, h, small)
    }

    /** How much fine detail it holds. Shake lowers it, so the highest of several is the sharpest. */
    fun detail(): Double {
        var sum = 0.0
        var count = 0
        for (y in 1 until height - 1 step 2) for (x in 1 until width - 1 step 2) {
            val edge = 4 * at(x, y) - at(x - 1, y) - at(x + 1, y) - at(x, y - 1) - at(x, y + 1)
            sum += edge * edge
            count++
        }
        return if (count == 0) 0.0 else sum / count
    }

    companion object {
        fun from(pixels: IntArray, width: Int, height: Int) = Grey(
            width, height,
            ByteArray(width * height) {
                val p = pixels[it]
                ((54 * (p shr 16 and 0xFF) + 183 * (p shr 8 and 0xFF) + 19 * (p and 0xFF)) shr 8).toByte()
            },
        )
    }
}

/**
 * Where each part of one photo is found in another. The nodes form a net with [columns] x [rows]
 * gaps, and the shifts are fractions of the picture's width and height.
 */
class Shifts(val columns: Int, val rows: Int, val x: FloatArray, val y: FloatArray, /** Typical difference left, 0 to 1. */ val noise: Float) {
    companion object {
        fun none(columns: Int = 1, rows: Int = 1) =
            Shifts(columns, rows, FloatArray((columns + 1) * (rows + 1)), FloatArray((columns + 1) * (rows + 1)), 0f)
    }
}

/** Finds how [other] has moved against [base], first as a whole and then for each part. */
class Aligner(base: Grey, private val columns: Int = 16, private val rows: Int = 12) {
    private val levels = pyramid(base)

    private fun pyramid(full: Grey): List<Grey> {
        val all = mutableListOf(full)
        while (all.size < 5 && min(all.last().width, all.last().height) >= 96) all += all.last().half()
        return all
    }

    fun find(other: Grey): Shifts {
        val theirs = pyramid(other)
        val top = levels.lastIndex
        val nodes = (columns + 1) * (rows + 1)

        // The whole picture at once, at the smallest size, where a big movement is a few dots.
        val a = levels[top]
        val b = theirs[top]
        val reach = max(6, a.width / 8)
        var best = Double.MAX_VALUE
        var gx = 0
        var gy = 0
        for (dy in -reach..reach) for (dx in -reach..reach) {
            val cost = difference(a, b, 0, 0, a.width, a.height, dx, dy, 2) + 0.01 * (abs(dx) + abs(dy))
            if (cost < best) {
                best = cost
                gx = dx
                gy = dy
            }
        }

        var xs = IntArray(nodes) { gx }
        var ys = IntArray(nodes) { gy }
        val fineX = FloatArray(nodes)
        val fineY = FloatArray(nodes)
        val left = FloatArray(nodes)
        for (level in top downTo 0) {
            val one = levels[level]
            val two = theirs[level]
            if (level < top) {
                xs = IntArray(nodes) { xs[it] * 2 }
                ys = IntArray(nodes) { ys[it] * 2 }
            }
            // Turning the phone moves the corners more than the middle, so the first look is wider.
            val around = if (level >= top - 1) 4 else 2
            val halfW = max(12, one.width / columns * 3 / 4)
            val halfH = max(12, one.height / rows * 3 / 4)
            val newX = IntArray(nodes)
            val newY = IntArray(nodes)
            for (row in 0..rows) for (column in 0..columns) {
                val node = row * (columns + 1) + column
                val cx = one.width * column / columns
                val cy = one.height * row / rows
                val x0 = (cx - halfW).coerceIn(0, one.width - 1)
                val x1 = (cx + halfW).coerceIn(1, one.width)
                val y0 = (cy - halfH).coerceIn(0, one.height - 1)
                val y1 = (cy + halfH).coerceIn(1, one.height)
                val step = if (level == 0) 2 else 1
                var lowest = Double.MAX_VALUE
                var bx = xs[node]
                var by = ys[node]
                fun cost(dx: Int, dy: Int) = difference(one, two, x0, y0, x1, y1, dx, dy, step)
                // A plain wall matches anywhere, so without a clear gain over the noise it stays put.
                // The fewer dots there are, the more chance alone can favour a wrong place.
                val dots = (x1 - x0) * (y1 - y0) / (step * step).toDouble()
                val pull = 0.06 + 2 * min(40.0, cost(xs[node], ys[node])) / sqrt(dots)
                for (dy in -around..around) for (dx in -around..around) {
                    val c = cost(xs[node] + dx, ys[node] + dy) + pull * (abs(dx) + abs(dy))
                    if (c < lowest) {
                        lowest = c
                        bx = xs[node] + dx
                        by = ys[node] + dy
                    }
                }
                newX[node] = bx
                newY[node] = by
                if (level == 0) {
                    val middle = cost(bx, by)
                    left[node] = middle.toFloat()
                    fineX[node] = bx + between(cost(bx - 1, by), middle, cost(bx + 1, by))
                    fineY[node] = by + between(cost(bx, by - 1), middle, cost(bx, by + 1))
                }
            }
            xs = newX
            ys = newY
        }
        val full = levels[0]
        val noise = left.copyOf().also { it.sort() }[nodes / 2] / 255f
        return Shifts(
            columns, rows,
            calm(fineX).let { s -> FloatArray(nodes) { s[it] / full.width } },
            calm(fineY).let { s -> FloatArray(nodes) { s[it] / full.height } },
            noise,
        )
    }

    /** The bottom of a curve through three costs, which finds movements smaller than one dot. */
    private fun between(before: Double, here: Double, after: Double): Float {
        val bend = before - 2 * here + after
        return if (bend < 0.2) 0f else ((before - after) / (2 * bend)).toFloat().coerceIn(-0.5f, 0.5f)
    }

    /** Replaces each shift by the middle one of its neighbours, so one bad match can't bend the picture. */
    private fun calm(shift: FloatArray): FloatArray {
        val near = FloatArray(9)
        return FloatArray(shift.size) { node ->
            val row = node / (columns + 1)
            val column = node % (columns + 1)
            var count = 0
            for (r in max(0, row - 1)..min(rows, row + 1)) for (c in max(0, column - 1)..min(columns, column + 1)) {
                near[count++] = shift[r * (columns + 1) + c]
            }
            near.sort(0, count)
            if (count % 2 == 1) near[count / 2] else (near[count / 2] + near[count / 2 - 1]) / 2
        }
    }

    private fun difference(a: Grey, b: Grey, x0: Int, y0: Int, x1: Int, y1: Int, dx: Int, dy: Int, step: Int): Double {
        val left = max(x0, -dx)
        val right = min(x1, b.width - dx)
        val top = max(y0, -dy)
        val bottom = min(y1, b.height - dy)
        // Too little in common to judge.
        if ((right - left) * 2 < x1 - x0 || (bottom - top) * 2 < y1 - y0) return 1e6
        var sum = 0L
        var count = 0
        var y = top
        while (y < bottom) {
            var p = y * a.width + left
            var q = (y + dy) * b.width + left + dx
            var x = left
            while (x < right) {
                sum += abs((a.light[p].toInt() and 0xFF) - (b.light[q].toInt() and 0xFF))
                count++
                x += step
                p += step
                q += step
            }
            y += step
        }
        return if (count == 0) 1e6 else sum.toDouble() / count
    }
}

/**
 * How to brighten a merged photo. [stops] is how much darker than wanted it was taken. [lift] asks
 * for a dark scene to be made easier to see.
 */
data class ToneWish(val stops: Float, val lift: Boolean)

/** Numbers for the brightening shader. Light is counted in stops, with 0 for white. */
class TonePlan(
    val stops: Float,
    /** The brightest large area after brightening; everything up to it is fitted under white. */
    val top: Float,
    /** A small map, [width] x [height] pairs, that tells broad light from fine detail. */
    val width: Int,
    val height: Int,
    val map: FloatArray,
)

const val KNEE = -1.5f

/** The new brightness, in stops, of a broad area that had [x]. */
fun toneCurve(x: Float, top: Float): Float {
    val lifted = if (x < -4f) x + 0.4f * min(1f, (-4f - x) / 3f) else x
    if (lifted <= KNEE || top <= 0.02f) return lifted
    val u = lifted - KNEE
    val from = top - KNEE
    val to = -0.03f - KNEE
    val bend = (from - to) / (from * to)
    return KNEE + u / (1 + bend * u)
}

/** Studies a small copy of the merged photo and plans its brightening. */
fun planTone(small: Grey, wish: ToneWish): TonePlan {
    val count = small.width * small.height
    val dark = FloatArray(count) { stopsOf((small.light[it].toInt() and 0xFF) / 255f) }
    val sorted = dark.copyOf().also { it.sort() }
    var stops = wish.stops
    if (wish.lift) {
        // Half way to an ordinary brightness: it should still look like night.
        val middle = sorted[count / 2] + stops
        stops += ((-2.6f - middle) * 0.5f).coerceIn(0f, 1.6f)
    }
    val light = FloatArray(count) { dark[it] + stops }
    // A guided filter: near a strong edge the map follows it, elsewhere it averages the area.
    val reach = max(2, small.width / 14)
    val mean = blur(light, small.width, small.height, reach)
    val square = blur(FloatArray(count) { light[it] * light[it] }, small.width, small.height, reach)
    val a = FloatArray(count)
    val b = FloatArray(count)
    for (i in 0 until count) {
        val spread = max(0f, square[i] - mean[i] * mean[i])
        a[i] = spread / (spread + 0.35f)
        b[i] = mean[i] * (1 - a[i])
    }
    val smoothA = blur(a, small.width, small.height, reach)
    val smoothB = blur(b, small.width, small.height, reach)
    val broad = FloatArray(count) { smoothA[it] * light[it] + smoothB[it] }.also { it.sort() }
    return TonePlan(
        stops, broad[(count * 0.995f).toInt().coerceAtMost(count - 1)].coerceIn(0f, max(0f, stops)),
        small.width, small.height, FloatArray(count * 2) { if (it % 2 == 0) smoothA[it / 2] else smoothB[it / 2] },
    )
}

/** A screen value as stops below white. */
fun stopsOf(value: Float): Float = (ln(value.toDouble().pow(2.2) + 1e-4) / ln(2.0)).toFloat()

private fun blur(v: FloatArray, w: Int, h: Int, reach: Int): FloatArray {
    fun pass(from: FloatArray, along: Int, lines: Int, step: Int, lineStep: Int): FloatArray {
        val out = FloatArray(from.size)
        for (line in 0 until lines) {
            val start = line * lineStep
            var sum = 0f
            var n = 0
            for (i in 0..min(reach, along - 1)) {
                sum += from[start + i * step]
                n++
            }
            for (i in 0 until along) {
                out[start + i * step] = sum / n
                if (i + reach + 1 < along) {
                    sum += from[start + (i + reach + 1) * step]
                    n++
                }
                if (i - reach >= 0) {
                    sum -= from[start + (i - reach) * step]
                    n--
                }
            }
        }
        return out
    }
    return pass(pass(v, w, h, 1, w), h, w, w, 1)
}

/** How many photos to take, and how, to merge into one. */
data class StackPlan(val frames: Int, val iso: Int, val ns: Long, val stopsUnder: Float)

/**
 * Exposures for merging. [iso] and [ns] are what the camera's own metering chose. Each photo gets
 * [stopsUnder] less light than that; the shutter may go as slow as [slowest] to keep ISO down.
 */
fun planStack(iso: Int, ns: Long, isoRange: IntRange, times: LongRange, stopsUnder: Float, slowest: Long, frames: Int): StackPlan {
    val metered = iso.toDouble() * ns
    val wanted = metered / 2.0.pow(stopsUnder.toDouble())
    // The lowest ISO that the slowest allowed shutter makes possible.
    val longest = min(max(slowest, times.first), times.last)
    val bestIso = (wanted / longest).coerceIn(isoRange.first.toDouble(), isoRange.last.toDouble())
    val time = (wanted / bestIso).toLong().coerceIn(times.first, longest)
    val under = (ln(metered / (bestIso * time)) / ln(2.0)).toFloat()
    return StackPlan(frames, bestIso.toInt(), time, under)
}
