package com.kalprix.perfectshot.camera

import android.view.Surface
import java.util.Locale

/**
 * Converts how the phone is being held (degrees clockwise from upright) into the rotation
 * CameraX needs so that sideways photos are saved the right way up.
 */
fun surfaceRotationFor(degrees: Int): Int = when (degrees) {
    in 45..134 -> Surface.ROTATION_270
    in 135..224 -> Surface.ROTATION_180
    in 225..314 -> Surface.ROTATION_90
    else -> Surface.ROTATION_0
}

/** The zoom after a pinch, kept inside what this phone's camera supports. */
fun zoomAfterPinch(current: Float, pinch: Float, min: Float, max: Float): Float =
    (current * pinch).coerceIn(min, maxOf(min, max))

fun zoomLabel(ratio: Float): String = String.format(Locale.US, "%.1fx", ratio)
