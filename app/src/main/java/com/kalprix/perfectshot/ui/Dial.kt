package com.kalprix.perfectshot.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** A camera-style dial. Drag to turn it, or tap a mark; each step clicks softly. */
@Composable
fun Dial(name: String, labels: List<String>, index: Int, enabled: Boolean = true, onIndex: (Int) -> Unit) {
    if (labels.isEmpty()) return
    val view = LocalView.current
    val current by rememberUpdatedState(index.coerceIn(labels.indices))
    val report by rememberUpdatedState(onIndex)
    val last by rememberUpdatedState(labels.lastIndex)
    var place by remember { mutableFloatStateOf(current.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    // Follows changes made elsewhere, such as the camera choosing a value, unless being turned.
    LaunchedEffect(current, dragging) { if (!dragging) place = current.toFloat() }

    fun turnTo(target: Float) {
        val before = place.roundToInt()
        place = target.coerceIn(0f, last.toFloat())
        val after = place.roundToInt()
        if (after != before || after != current) {
            if (after != before) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            report(after)
        }
    }

    val shown = labels[place.roundToInt().coerceIn(labels.indices)]
    Column(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "$name dial"
                stateDescription = shown
                progressBarRangeInfo = ProgressBarRangeInfo(place, 0f..last.toFloat())
                if (enabled) setProgress { turnTo(it); true }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val gap = 13.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { change, amount ->
                    change.consume()
                    turnTo(place - amount / gap)
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val gap = 13.dp.toPx()
                detectTapGestures { turnTo((place + (it.x - size.width / 2f) / gap).roundToInt().toFloat()) }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            shown,
            color = if (enabled) Color.White else Color.White.copy(alpha = 0.35f),
            style = MaterialTheme.typography.titleLarge,
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(44.dp),
        ) {
            val gap = 13.dp.toPx()
            val middle = size.width / 2
            val reach = (middle / gap).toInt() + 1
            val centre = place.roundToInt()
            for (i in (centre - reach)..(centre + reach)) {
                if (i !in labels.indices) continue
                val x = middle + (i - place) * gap
                val fade = (1 - abs(x - middle) / middle).coerceIn(0f, 1f) * if (enabled) 1f else 0.35f
                val tall = if (i % 3 == 0) 20.dp.toPx() else 12.dp.toPx()
                drawLine(
                    Color.White.copy(alpha = 0.75f * fade),
                    Offset(x, size.height / 2 - tall / 2),
                    Offset(x, size.height / 2 + tall / 2),
                    1.5.dp.toPx(),
                    StrokeCap.Round,
                )
            }
            drawLine(
                if (enabled) Accent else Color.Gray,
                Offset(middle, 4.dp.toPx()),
                Offset(middle, size.height - 4.dp.toPx()),
                3.dp.toPx(),
                StrokeCap.Round,
            )
        }
    }
}
