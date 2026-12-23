package com.kalprix.perfectshot.scene

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A rectangle in screen terms: 0,0 is the top left of the live view and 1,1 the bottom right. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    val area get() = max(0f, width) * max(0f, height)

    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom

    fun union(o: Box) =
        Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))

    fun clipped() = Box(
        left.coerceIn(0f, 1f), top.coerceIn(0f, 1f), right.coerceIn(0f, 1f), bottom.coerceIn(0f, 1f),
    )

    /** How much two boxes overlap: 0 is not at all, 1 is identical. */
    fun overlap(o: Box): Float {
        val shared = max(0f, min(right, o.right) - max(left, o.left)) *
            max(0f, min(bottom, o.bottom) - max(top, o.top))
        val total = area + o.area - shared
        return if (total <= 0f) 0f else shared / total
    }

    /** Distance from the middle of the screen to the farthest edge of this box. */
    fun reach() = max(max(abs(left - .5f), abs(right - .5f)), max(abs(top - .5f), abs(bottom - .5f)))

    companion object {
        fun around(x: Float, y: Float, size: Float) =
            Box(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
    }
}

/** Turns a unit-square position clockwise by 0, 90, 180 or 270 degrees. */
internal fun turn(x: Float, y: Float, degrees: Int): Pair<Float, Float> =
    when (((degrees % 360) + 360) % 360) {
        90 -> (1 - y) to x
        180 -> (1 - x) to (1 - y)
        270 -> y to (1 - x)
        else -> x to y
    }

/**
 * Converts between the camera's raw image and what is on screen.
 *
 * [crop] is the part of the raw image that is visible, as fractions of it. [screenTurn] is the
 * clockwise turn from raw image to screen, and [uprightTurn] the turn that makes the picture
 * upright for the detectors, which differs when the phone is held sideways.
 */
class FrameMapper(
    private val crop: Box,
    private val screenTurn: Int,
    private val uprightTurn: Int,
    private val mirrored: Boolean,
) {
    fun uprightToScreen(box: Box): Box {
        val (ax, ay) = uprightToScreen(box.left, box.top)
        val (bx, by) = uprightToScreen(box.right, box.bottom)
        return Box(min(ax, bx), min(ay, by), max(ax, bx), max(ay, by))
    }

    private fun uprightToScreen(x: Float, y: Float): Pair<Float, Float> {
        val (rawX, rawY) = turn(x, y, -uprightTurn)
        val (sx, sy) = turn(
            (rawX - crop.left) / crop.width,
            (rawY - crop.top) / crop.height,
            screenTurn,
        )
        return (if (mirrored) 1 - sx else sx) to sy
    }

    /** Where a screen position sits in the raw image, as fractions of it. */
    fun screenToRaw(x: Float, y: Float): Pair<Float, Float> {
        val (cx, cy) = turn(if (mirrored) 1 - x else x, y, -screenTurn)
        return (crop.left + cx * crop.width) to (crop.top + cy * crop.height)
    }
}

/** Brightness samples (0 to 255) spread evenly over the visible picture. */
class LightMap(private val columns: Int, private val rows: Int, private val values: IntArray) {
    val mean: Float = values.average().toFloat()
    val highlights: Float = values.count { it >= 248 } / values.size.toFloat()
    val shadows: Float = values.count { it <= 30 } / values.size.toFloat()

    fun meanIn(box: Box): Float {
        val b = box.clipped()
        val x0 = (b.left * columns).toInt().coerceIn(0, columns - 1)
        val x1 = (b.right * columns).toInt().coerceIn(x0, columns - 1)
        val y0 = (b.top * rows).toInt().coerceIn(0, rows - 1)
        val y1 = (b.bottom * rows).toInt().coerceIn(y0, rows - 1)
        var sum = 0
        for (y in y0..y1) for (x in x0..x1) sum += values[y * columns + x]
        return sum / ((x1 - x0 + 1) * (y1 - y0 + 1)).toFloat()
    }
}
