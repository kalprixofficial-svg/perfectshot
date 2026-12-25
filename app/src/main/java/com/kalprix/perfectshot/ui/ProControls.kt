package com.kalprix.perfectshot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.camera.FocusWay
import com.kalprix.perfectshot.camera.Metering
import com.kalprix.perfectshot.camera.distanceText
import com.kalprix.perfectshot.camera.isoStops
import com.kalprix.perfectshot.camera.nearestIndex
import com.kalprix.perfectshot.camera.shutterStops
import com.kalprix.perfectshot.capability.shutterText
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.settings.WhiteBalance
import kotlin.math.abs
import kotlin.math.roundToInt

private const val KELVIN_START = 2000
private const val KELVIN_STEP = 100
private val KELVINS = (KELVIN_START..10000 step KELVIN_STEP).toList()
private val KELVIN_LABELS = KELVINS.map { "$it K" }
private val TINT_LABELS = (-50..50 step 2).map { if (it > 0) "+$it" else "$it" }

private fun shortShutter(ns: Long) = shutterText(ns).removeSuffix(" s").let { if ('/' in it) it else "${it}s" }

/** The five main controls. A value in the accent colour was set by hand. */
@Composable
fun ProRow(camera: CameraController, open: Panel?, turn: Float, onOpen: (Panel) -> Unit) {
    val shot = camera.shot
    val live = camera.liveExposure
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ProCell("ISO", live?.first?.toString() ?: "–", shot.iso != null, open == Panel.ISO, turn) { onOpen(Panel.ISO) }
        ProCell("S", live?.second?.let(::shortShutter) ?: "–", shot.shutterNs != null, open == Panel.SHUTTER, turn, "Shutter") { onOpen(Panel.SHUTTER) }
        ProCell("EV", if (camera.evWorks) evText(camera.manualEv ?: 0f) else "–", camera.manualEv != null && camera.evWorks, open == Panel.EXPOSURE, turn) { onOpen(Panel.EXPOSURE) }
        ProCell(
            "F",
            if (shot.focusWay == FocusWay.MANUAL) distanceText(shot.focus) else if (camera.canLockFocus) shot.focusWay.label.take(6).replace("Contin", "Auto") else "Fixed",
            shot.focusWay != FocusWay.CONTINUOUS,
            open == Panel.PRO_FOCUS,
            turn,
            "Focus",
        ) { onOpen(Panel.PRO_FOCUS) }
        val preset = camera.settings.whiteBalance.takeIf(camera::offers) ?: WhiteBalance.AUTO
        ProCell(
            "WB",
            shot.kelvin?.let { "${it}K" } ?: preset.label.take(8),
            shot.kelvin != null || preset != WhiteBalance.AUTO,
            open == Panel.PRO_WB,
            turn,
            "White balance",
        ) { onOpen(Panel.PRO_WB) }
    }
}

@Composable
private fun ProCell(short: String, value: String, byHand: Boolean, open: Boolean, turn: Float, name: String = short, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .size(width = 66.dp, height = 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (open) Color(0xFF2A2A2E) else Glass)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$name: $value" + if (byHand) ", set by hand" else "" }
            .rotate(turn),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(short, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
        Text(value, color = if (byHand) Accent else Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** From three stops too dark, through a normal exposure in the middle, to three too bright. */
@Composable
fun ExposureMeter(stops: Float?, modifier: Modifier = Modifier) {
    val words = when {
        stops == null -> "Exposure meter unavailable"
        abs(stops) < 0.3f -> "Exposure meter: normal"
        stops > 0 -> "Exposure meter: ${evText(stops)}, too bright"
        else -> "Exposure meter: ${evText(stops)}, too dark"
    }
    Row(
        modifier
            .background(Glass, CircleShape)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = words },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.size(width = 118.dp, height = 22.dp)) {
            fun x(stop: Float) = size.width * (stop + 3) / 6
            for (i in -9..9) {
                val whole = i % 3 == 0
                val tall = (if (i == 0) 16 else if (whole) 11 else 6).dp.toPx()
                drawLine(
                    Color.White.copy(alpha = if (whole) 0.8f else 0.4f),
                    Offset(x(i / 3f), size.height - tall),
                    Offset(x(i / 3f), size.height),
                    1.5.dp.toPx(),
                )
            }
            if (stops != null) {
                val at = x(stops.coerceIn(-3f, 3f))
                drawLine(if (abs(stops) > 2) RecordRed else Accent, Offset(at, 0f), Offset(at, size.height), 3.5.dp.toPx(), StrokeCap.Round)
            }
        }
        Text(stops?.let(::evText) ?: "–", color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Heading(title: String, reason: String, auto: Boolean, enabled: Boolean, onAuto: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Title(title, enabled)
            Reason(reason)
        }
        Chip("Auto", selected = auto && enabled, enabled = enabled, onClick = onAuto, description = "$title automatic")
    }
}

@Composable
fun IsoPanel(camera: CameraController) {
    val range = camera.lens?.iso
    val able = camera.canSetExposure && range != null
    val stops = if (range != null) isoStops(range) else listOf(100)
    val now = camera.shot.iso ?: camera.liveExposure?.first ?: stops.first()
    Heading(
        "ISO",
        if (able) "Higher is brighter, but grainier" else "This lens does not let apps set ISO",
        auto = camera.shot.iso == null,
        enabled = able,
    ) { camera.setIso(null) }
    Dial("ISO", stops.map { "$it" }, stops.nearestIndex(now), able) { camera.setIso(stops[it]) }
}

@Composable
fun ShutterPanel(camera: CameraController) {
    val range = camera.shutterRange
    val able = camera.canSetExposure && range != null
    val stops = if (range != null) shutterStops(range) else listOf(10_000_000L)
    val now = camera.shot.shutterNs ?: camera.liveExposure?.second ?: stops.first()
    val slow = (camera.shot.shutterNs ?: 0) > 66_000_000L
    Heading(
        "Shutter speed",
        when {
            !able -> "This lens does not let apps set shutter speed"
            camera.isVideo && camera.video.kind == VideoKind.CINEMATIC -> "Auto keeps 1/48 for film-like movement, faster only in strong light"
            camera.isVideo -> "For natural movement, use about 1/${camera.video.fps * 2}"
            camera.tripod && camera.shot.shutterNs == null -> "The phone is resting firmly, so Auto may go up to 1 second"
            slow -> "Rest the phone on something. The live view shows an estimate."
            else -> "Fast freezes movement; slow lets in more light"
        },
        auto = camera.shot.shutterNs == null,
        enabled = able,
    ) { camera.setShutter(null) }
    Dial("Shutter", stops.map(::shutterText), stops.nearestIndex(now), able) { camera.setShutter(stops[it]) }
}

@Composable
fun ProFocusPanel(camera: CameraController) {
    val shot = camera.shot
    val able = FocusWay.entries.any(camera::offers)
    Choices {
        FocusWay.entries.forEach { way ->
            Chip(way.label, selected = able && shot.focusWay == way, enabled = camera.offers(way), onClick = { camera.setFocusWay(way) }, description = "${way.label} focus")
        }
    }
    val closest = camera.lens?.closestFocus ?: 0f
    val manual = shot.focusWay == FocusWay.MANUAL
    Reason(
        when {
            !able -> "This lens has fixed focus"
            manual -> "From far away to about ${distanceText(closest)}"
            shot.focusWay == FocusWay.CONTINUOUS -> "Follows the subject, or wherever you tap"
            shot.focusWay == FocusWay.SINGLE -> "Focuses once and stays locked. Tap to focus again."
            else -> "Looks for close things first. Tap the subject."
        },
    )
    if (camera.canSetFocus) {
        val steps = 100
        val value = if (manual) shot.focus else camera.liveFocus ?: 0f
        Dial(
            "Focus",
            (0..steps).map { distanceText(closest * it / steps) },
            (value / closest * steps).roundToInt().coerceIn(0, steps),
        ) { camera.setFocus(closest * it / steps) }
    }
}

@Composable
fun ProColourPanel(camera: CameraController) {
    val shot = camera.shot
    ColourPanel(camera, byKelvin = shot.kelvin != null)
    val able = camera.canSetKelvin
    val kelvin = shot.kelvin
    Title("Colour temperature", able)
    if (!able) {
        Reason("This lens does not let apps set colour directly")
        return
    }
    Reason("Match the number to the light: candle 2000, bulb 2800, sun 5500, shade 7500")
    Dial(
        "Kelvin",
        KELVIN_LABELS,
        ((kelvin ?: 5500) - KELVIN_START) / KELVIN_STEP,
    ) { camera.setKelvin(KELVINS[it]) }
    Title("Tint", kelvin != null)
    Dial("Tint", TINT_LABELS, (shot.tint + 50) / 2, enabled = kelvin != null) { camera.setKelvin(kelvin, it * 2 - 50) }
    Reason(if (kelvin == null) "Set a colour temperature first" else "Minus is greener, plus is pinker")
}

@Composable
fun MeterPanel(camera: CameraController) {
    val shot = camera.shot
    val able = (camera.lens?.meteringAreas ?: 0) > 0 || shot.anyManualExposure
    Title("Measure light from", able)
    Choices {
        Metering.entries.forEach { way ->
            Chip(way.label, selected = shot.metering == way, enabled = able || way == Metering.MATRIX, onClick = { camera.setMetering(way) }, description = "Meter ${way.label}")
        }
    }
    Reason(
        when {
            !able -> "This lens always measures the whole picture"
            shot.metering == Metering.SUBJECT -> "Mostly the subject"
            shot.metering == Metering.MATRIX -> "The whole picture evenly"
            shot.metering == Metering.CENTRE -> "Mostly the middle"
            else -> "A small spot. Tap the picture to move it."
        },
    )
    val lockable = camera.canLockExposure
    Title("Exposure lock", lockable)
    Choices {
        Chip("Off", selected = !shot.exposureLock, enabled = lockable, onClick = { camera.lockExposure(false) }, description = "Exposure lock off")
        Chip("Locked", selected = shot.exposureLock && lockable, enabled = lockable, onClick = { camera.lockExposure(true) }, description = "Exposure lock on")
    }
    if (!lockable) Reason(if (shot.anyManualExposure) "Not needed once ISO or shutter is set by hand" else "This lens cannot lock exposure")
    Title("Aperture", enabled = false)
    val apertures = camera.lens?.apertures.orEmpty()
    Reason(apertures.firstOrNull()?.let { "Fixed at f/$it by this lens" } ?: "Fixed by this lens")
}
