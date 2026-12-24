package com.kalprix.perfectshot.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kalprix.perfectshot.camera.ToolMask
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.GridStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Lines to compose by. They are drawn on the screen only, so photos never contain them. */
@Composable
fun Guides(settings: CameraSettings, tilt: () -> Float?, turn: Int) {
    Canvas(Modifier.fillMaxSize()) {
        val soft = Color.White.copy(alpha = 0.55f)
        val thin = 1.dp.toPx()
        fun across(part: Float) = line(soft, 0f, part, 1f, part, thin)
        fun down(part: Float) = line(soft, part, 0f, part, 1f, thin)
        when (settings.grid) {
            GridStyle.NONE -> Unit
            GridStyle.THIRDS -> listOf(1 / 3f, 2 / 3f).forEach { across(it); down(it) }
            GridStyle.GOLDEN -> listOf(0.382f, 0.618f).forEach { across(it); down(it) }
            GridStyle.DIAGONAL -> {
                line(soft, 0f, 0f, 1f, 1f, thin)
                line(soft, 1f, 0f, 0f, 1f, thin)
            }
        }
        if (settings.symmetry) {
            // The fold runs up the picture as you see it, with matching marks on both sides.
            val upright = turn % 180 == 0
            for (part in listOf(0.25f, 0.5f, 0.75f)) {
                val width = if (part == 0.5f) thin * 2 else thin
                val colour = if (part == 0.5f) Accent.copy(alpha = 0.8f) else soft
                if (upright) line(colour, part, 0f, part, 1f, width) else line(colour, 0f, part, 1f, part, width)
            }
        }
        if (settings.centreMark) {
            val arm = 14.dp.toPx()
            drawLine(Color.White, center - Offset(arm, 0f), center + Offset(arm, 0f), thin * 1.5f)
            drawLine(Color.White, center - Offset(0f, arm), center + Offset(0f, arm), thin * 1.5f)
        }
    }
    if (settings.level) HorizonLevel(tilt, turn)
}

/** Zebra, clipping and focus peaking in video, as a layer that recordings never contain. */
@Composable
fun ToolLayer(mask: ToolMask) {
    val picture = remember(mask) {
        Bitmap.createBitmap(mask.colours, mask.columns, mask.rows, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Canvas(Modifier.fillMaxSize()) {
        drawImage(
            picture,
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            filterQuality = FilterQuality.None,
        )
    }
}

/** On its own, so that only this small part redraws as the phone moves. */
@Composable
private fun HorizonLevel(read: () -> Float?, turn: Int) {
    val tilt = read()
    if (tilt != null) {
        val level = abs(tilt) < 1f
        val words = if (level) "Level" else String.format(Locale.US, "Tilted %.0f degrees", abs(tilt))
        Canvas(
            Modifier
                .size(170.dp)
                .semantics { contentDescription = words },
        ) {
            val colour = if (level) Accent else Color.White
            val half = size.width / 2
            fun spoke(degrees: Float, from: Float, to: Float, alpha: Float) {
                val r = Math.toRadians(degrees.toDouble())
                val way = Offset(cos(r).toFloat(), sin(r).toFloat())
                for (side in listOf(-1f, 1f)) {
                    drawLine(colour.copy(alpha = alpha), center + way * (from * side), center + way * (to * side), 2.5.dp.toPx(), StrokeCap.Round)
                }
            }
            // The short outer marks are the phone; the long line is the real horizon.
            spoke(turn.toFloat(), half * 0.8f, half, 0.6f)
            spoke(turn + tilt, half * 0.15f, half * 0.72f, 1f)
        }
    }
}

private fun DrawScope.line(colour: Color, x0: Float, y0: Float, x1: Float, y1: Float, width: Float) =
    drawLine(colour, Offset(x0 * size.width, y0 * size.height), Offset(x1 * size.width, y1 * size.height), width)
