package com.kalprix.perfectshot.camera

import com.kalprix.perfectshot.processing.LiveTools
import kotlin.math.hypot

/**
 * Marks for the screen while recording. In video, the screen and the file share one picture, so
 * anything drawn on that picture would end up in the file. These are laid over the screen instead.
 */
class ToolMask(val columns: Int, val rows: Int, val colours: IntArray) {
    companion object {
        const val STRIPE = 0xE6141414.toInt()
        const val BRIGHT = 0xFFFF1A59.toInt()
        const val DARK = 0xFF1A59FF.toInt()
        const val EDGE = 0xFFFF261A.toInt()

        /** [light] gives brightness from 0 to 255 at a raw pixel; [place] finds the raw pixel of a cell. */
        fun of(columns: Int, rows: Int, tools: LiveTools, place: (Int, Int) -> Pair<Int, Int>, light: (Int, Int) -> Int): ToolMask {
            val colours = IntArray(columns * rows)
            for (row in 0 until rows) for (column in 0 until columns) {
                val (x, y) = place(column, row)
                val here = light(x, y)
                var colour = 0
                val peaking = tools.peakingAbove
                if (peaking != null) {
                    val edge = hypot((light(x + 1, y) - light(x - 1, y)) / 255f, (light(x, y + 1) - light(x, y - 1)) / 255f)
                    // These pixels are larger than the screen's, so ordinary edges look steeper.
                    if (edge > peaking * 1.3f) colour = EDGE
                }
                if (here / 255f >= (tools.zebraFrom ?: 2f) && (row + column) % 5 < 2) colour = STRIPE
                if (tools.clipping) {
                    if (here >= 251) colour = BRIGHT else if (here <= 5) colour = DARK
                }
                colours[row * columns + column] = colour
            }
            return ToolMask(columns, rows, colours)
        }
    }
}
