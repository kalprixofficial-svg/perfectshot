package com.kalprix.perfectshot.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.settings.FlashChoice
import com.kalprix.perfectshot.settings.GridStyle
import com.kalprix.perfectshot.settings.PhotoFormat
import com.kalprix.perfectshot.settings.PhotoShape
import com.kalprix.perfectshot.settings.WhiteBalance
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

fun evText(ev: Float): String {
    val value = String.format(Locale.US, "%.1f", ev).replace("-0.0", "0.0")
    return if (ev > 0.04f) "+$value" else value
}

/** The one panel that can be open. What a lens can't do is greyed out, with the reason. */
@Composable
fun ControlPanel(panel: Panel, camera: CameraController, modifier: Modifier = Modifier) {
    PanelCard(modifier) {
        when (panel) {
            Panel.FLASH -> FlashPanel(camera)
            Panel.EXPOSURE -> ExposurePanel(camera)
            Panel.FOCUS -> FocusPanel(camera)
            Panel.COLOUR -> ColourPanel(camera)
            Panel.SHAPE -> ShapePanel(camera)
            Panel.ISO -> IsoPanel(camera)
            Panel.SHUTTER -> ShutterPanel(camera)
            Panel.PRO_FOCUS -> ProFocusPanel(camera)
            Panel.PRO_WB -> ProColourPanel(camera)
            Panel.METER -> MeterPanel(camera)
            Panel.GUIDES -> GuidesPanel(camera)
            Panel.LOOK -> LookPanel(camera)
            Panel.VIDEO -> VideoPanel(camera)
            Panel.SOUND -> SoundPanel(camera)
            Panel.ASSIST -> AssistPanel(camera)
            Panel.STYLE -> StylePanel(camera)
        }
    }
}

@Composable
private fun PanelCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .background(Color(0xF217171A), RoundedCornerShape(22.dp))
            // Swallows touches, so nothing behind the panel is pressed by accident.
            .pointerInput(Unit) { detectTapGestures { } }
            .heightIn(max = 420.dp)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
fun Choices(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
fun Reason(text: String) {
    Text(text, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall)
}

@Composable
fun Title(text: String, enabled: Boolean = true) {
    Text(text, color = Color.White.copy(alpha = if (enabled) 1f else 0.4f), style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun FlashPanel(camera: CameraController) {
    val hasLight = camera.hasFlash
    val screenLight = !hasLight && camera.isFront
    val photo = !camera.isVideo
    val byHand = camera.isPro && camera.shot.held
    Choices {
        FlashChoice.entries.forEach { choice ->
            Chip(
                choice.label,
                selected = !camera.torch && if (photo) camera.settings.flash == choice && (!byHand || choice == FlashChoice.OFF) else choice == FlashChoice.OFF,
                enabled = if (photo && !byHand) hasLight || screenLight else choice == FlashChoice.OFF,
                onClick = { if (photo) camera.setFlash(choice) else camera.switchTorch(false) },
                description = "Flash ${choice.label}",
            )
        }
        Chip("Torch", selected = camera.torch, enabled = hasLight, onClick = { camera.switchTorch(true) })
    }
    when {
        byHand -> Reason("The flash needs automatic ISO and shutter. The torch works with any setting.")
        screenLight && photo -> Reason("This side has no flash, so the screen lights up instead. There is no torch.")
        !hasLight -> Reason("This lens has no light.")
        !photo -> Reason("Video uses the torch, because a flash is too short.")
    }

    val redEye = hasLight && photo && !byHand
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Title("Red-eye reduction", redEye)
            Reason(if (redEye) "Shines the light for a second before the photo" else if (byHand) "Needs the flash" else "Needs a flash")
        }
        Switch(
            checked = camera.settings.redEye && redEye,
            enabled = redEye,
            onCheckedChange = camera::setRedEye,
            modifier = Modifier.semantics { contentDescription = "Red-eye reduction" },
        )
    }

    val levels = camera.lens?.torchLevels ?: 1
    Title("Torch brightness", levels > 1 && hasLight)
    if (levels > 1 && hasLight) {
        Slider(
            value = camera.torchLevel.toFloat(),
            onValueChange = { camera.changeTorchLevel(it.roundToInt().coerceIn(1, levels)) },
            valueRange = 1f..levels.toFloat(),
            enabled = camera.torch,
        )
    } else {
        Reason(
            when {
                !hasLight -> "Needs a flash"
                Build.VERSION.SDK_INT < 33 -> "Needs Android 13 or later"
                else -> "This phone's torch only turns on and off"
            },
        )
    }
    Title("Flash power", enabled = false)
    Reason(if (Build.VERSION.SDK_INT < 35) "Needs Android 15 or later" else "Not in this app yet")
}

@Composable
private fun ExposurePanel(camera: CameraController) {
    val range = camera.evRange
    val able = camera.evWorks
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Title("Brightness " + (camera.manualEv?.let(::evText) ?: "Auto"), able)
            Reason(if (able) "Darker or brighter than the camera would choose" else if (range.endInclusive > range.start) "Has no effect while ISO and shutter are both fixed" else "This lens has no exposure compensation")
        }
        Chip("Auto", selected = camera.manualEv == null, enabled = able, onClick = { camera.changeEv(null) }, description = "Automatic exposure")
    }
    val step = camera.lens?.evStep ?: 0f
    // Keeps to a useful range; phones may offer extremes that only give black or white pictures.
    val low = maxOf(range.start, -3f)
    val high = minOf(range.endInclusive, 3f)
    Slider(
        value = camera.manualEv ?: 0f,
        onValueChange = { value -> if (step > 0) camera.changeEv((value / step).roundToInt() * step) },
        valueRange = if (able) low..high else 0f..1f,
        enabled = able,
        modifier = Modifier.semantics { contentDescription = "Exposure slider" },
    )
}

@Composable
private fun FocusPanel(camera: CameraController) {
    val able = camera.canLockFocus
    Choices {
        Chip("Follow subject", selected = !camera.focusLocked, enabled = able, onClick = { camera.lockFocus(false) })
        Chip("Lock", selected = camera.focusLocked, enabled = able, onClick = { camera.lockFocus(true) }, description = "Lock focus")
    }
    Reason(
        when {
            !able -> "This lens cannot focus on a chosen spot"
            camera.focusLocked -> "Focus is held. Tap the picture to move it."
            else -> "Focuses on the subject, or wherever you tap"
        },
    )
}

@Composable
fun ColourPanel(camera: CameraController, byKelvin: Boolean = false) {
    val chosen = camera.settings.whiteBalance.takeIf(camera::offers) ?: WhiteBalance.AUTO
    Choices {
        WhiteBalance.entries.forEach { choice ->
            Chip(
                choice.label,
                selected = choice == chosen && !byKelvin,
                enabled = choice == WhiteBalance.AUTO || camera.offers(choice),
                onClick = { camera.setWhiteBalance(choice) },
                description = "Colour ${choice.label}",
            )
        }
    }
    val missing = WhiteBalance.entries.filter { it != WhiteBalance.AUTO && !camera.offers(it) }
    Reason(
        if (missing.isEmpty()) {
            "Pick the light you are in, so white looks white"
        } else {
            "This lens does not offer ${missing.joinToString { it.label }}"
        },
    )
}

@Composable
private fun ShapePanel(camera: CameraController) {
    val photo = !camera.isVideo
    Choices {
        PhotoShape.entries.forEach { shape ->
            Chip(
                shape.label,
                selected = if (photo) camera.settings.shape == shape else shape == PhotoShape.SIXTEEN_NINE,
                enabled = photo,
                onClick = { camera.setShape(shape) },
                description = "Shape ${shape.label}",
            )
        }
    }
    Reason(
        when {
            !photo -> "Video records in 16:9"
            camera.settings.shape == PhotoShape.FOUR_THREE -> "4:3 keeps everything the camera sees"
            else -> "Trims the photo to match what is on screen"
        },
    )
    if (!photo) return

    val sizes = camera.sizes
    if (sizes.isNotEmpty()) {
        Title("Size")
        Choices {
            sizes.take(5).forEach { size ->
                Chip(
                    "${size.megapixels} MP",
                    selected = size == camera.chosenSize,
                    onClick = { camera.setSize(size) },
                    description = "Size ${size.megapixels} megapixels",
                )
            }
        }
        camera.chosenSize?.let { Reason("${it.width} x ${it.height} in 4:3. Other shapes trim this.") }
    }

    if (camera.isPro) {
        Title("File")
        Choices {
            PhotoFormat.entries.forEach { format ->
                Chip(
                    format.label,
                    selected = camera.format == format,
                    enabled = camera.offers(format),
                    onClick = { camera.setFormat(format) },
                    description = "File ${format.label}",
                )
            }
        }
        Reason(
            when {
                !camera.offersRaw -> "This lens does not give apps RAW data"
                !camera.canMakeHeic -> "This phone cannot make HEIC files"
                camera.format == PhotoFormat.HEIC -> "HEIC looks the same in a smaller file. A few older apps can't open it."
                camera.format == PhotoFormat.JPEG -> "RAW keeps everything for editing later, in a much larger file"
                else -> "RAW is saved as DNG and always keeps the full 4:3 picture"
            },
        )
    }

    if (camera.isPro) CameraProcessing(camera)
    if (!camera.isPro) GuidesPanel(camera) // Professional Mode has its own button for these.
}

@Composable
fun GuidesPanel(camera: CameraController) {
    val settings = camera.settings
    Title("Grid")
    Choices {
        GridStyle.entries.forEach { grid ->
            Chip(grid.label, selected = settings.grid == grid, onClick = { camera.setGuides { it.copy(grid = grid) } }, description = "Grid ${grid.label}")
        }
    }
    Title("Guides")
    Choices {
        Chip("Centre", selected = settings.centreMark, onClick = { camera.setGuides { it.copy(centreMark = !it.centreMark) } }, description = "Centre mark")
        Chip("Symmetry", selected = settings.symmetry, onClick = { camera.setGuides { it.copy(symmetry = !it.symmetry) } }, description = "Symmetry guide")
        Chip("Level", selected = settings.level, onClick = { camera.setGuides { it.copy(level = !it.level) } }, description = "Horizon level")
    }
    if (camera.isPro) LiveToolChoices(camera)
    Reason("Guides are only on screen, never in your photos")
}

@Composable
fun ProblemCard(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    PanelCard(modifier.padding(24.dp)) {
        Text(message, color = Color.White, style = MaterialTheme.typography.titleMedium)
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Try again") }
    }
}

/** Explains why sound needs permission before Android asks. */
@Composable
fun SoundCard(onDecided: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var blocked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        blocked = !allowed && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
        if (allowed) onDecided()
    }
    BackHandler(onBack = onClose)
    PanelCard(modifier.padding(24.dp)) {
        Text("Record sound with your video?", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Reason(
            if (blocked) {
                "The microphone is switched off for this app. Turn it on in settings under Permissions."
            } else {
                "PerfectShot needs the microphone for that. It is only used while you record, and videos stay on your phone."
            },
        )
        Button(
            onClick = {
                if (blocked) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                    onClose()
                } else {
                    ask.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text(if (blocked) "Open settings" else "Record with sound") }
        OutlinedButton(onClick = onDecided, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Record without sound")
        }
    }
}

/** Turns a whole panel, swapping its width and height so that it still fits and can be touched. */
fun Modifier.turned(degrees: Int): Modifier = when (degrees) {
    0 -> this
    180 -> rotate(180f)
    else -> layout { measurable, space ->
        val placed = measurable.measure(
            Constraints(maxWidth = space.maxHeight, maxHeight = space.maxWidth),
        )
        layout(placed.height, placed.width) {
            placed.placeWithLayer((placed.height - placed.width) / 2, (placed.width - placed.height) / 2) {
                rotationZ = degrees.toFloat()
            }
        }
    }
}
