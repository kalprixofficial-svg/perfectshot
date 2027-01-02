package com.kalprix.perfectshot.capability

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as M
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import com.kalprix.perfectshot.camera.ColourCalibration
import com.kalprix.perfectshot.camera.cameraMode
import com.kalprix.perfectshot.settings.Strictness
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks the phone what its cameras can do. A question that fails counts as "not supported". */
class CapabilityReader(context: Context) {
    private val context = context.applicationContext
    private val manager = this.context.getSystemService(CameraManager::class.java)

    /** Just the lenses, which is quick enough to do each time the camera starts. */
    suspend fun readLenses(): List<CameraCapabilities> = withContext(Dispatchers.IO) { lenses() }

    private fun lenses(): List<CameraCapabilities> {
        val listed = ask(emptyArray<String>()) { manager.cameraIdList }
        val lenses = mutableListOf<CameraCapabilities>()
        for (id in listed) ask(null) { lens(id, listed = true) }?.let(lenses::add)
        for (parent in lenses.toList()) for (id in parent.physicalIds) {
            if (lenses.none { it.id == id }) {
                ask(null) { lens(id, listed = false, parentId = parent.id) }?.let(lenses::add)
            }
        }
        // Some makers leave extra lenses out of the list but still describe them.
        for (id in (0..15).map(Int::toString)) {
            if (lenses.none { it.id == id }) {
                ask(null, quiet = true) { lens(id, listed = false) }?.let(lenses::add)
            }
        }
        return lenses
    }

    suspend fun read(): DeviceCapabilities = withContext(Dispatchers.IO) {
        DeviceCapabilities(
            phone = "${Build.MANUFACTURER} ${Build.MODEL}",
            android = Build.VERSION.RELEASE,
            sdk = Build.VERSION.SDK_INT,
            lenses = lenses(),
            together = if (Build.VERSION.SDK_INT >= 30) {
                ask(emptyList()) { manager.concurrentCameraIds.map { it.toSet() } }
            } else {
                emptyList()
            },
            vendorModesBack = vendorModes(CameraSelector.DEFAULT_BACK_CAMERA),
            vendorModesFront = vendorModes(CameraSelector.DEFAULT_FRONT_CAMERA),
            videoEncoders = ask(emptyList()) { encoders() },
            sensors = sensors(),
            microphones = ask(emptyList()) { microphones() },
        )
    }

    private inline fun <T> ask(otherwise: T, quiet: Boolean = false, question: () -> T): T = try {
        question()
    } catch (e: Exception) {
        if (!quiet) Log.w("PerfectShot", "The phone could not answer a capability question", e)
        otherwise
    }

    private fun lens(id: String, listed: Boolean, parentId: String? = null): CameraCapabilities {
        val c = manager.getCameraCharacteristics(id)
        val abilities = c.get(C.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
        val step = c.get(C.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        val ev = c.get(C.CONTROL_AE_COMPENSATION_RANGE)
        val sensor = c.get(C.SENSOR_INFO_PHYSICAL_SIZE)
        val stabilisers = c.get(C.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toSet().orEmpty()
        val oldZoom = c.get(C.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        val zoom = if (Build.VERSION.SDK_INT >= 30) c.get(C.CONTROL_ZOOM_RATIO_RANGE) else null
        return CameraCapabilities(
            id = id,
            parentId = parentId,
            listed = listed,
            front = c.get(C.LENS_FACING) == M.LENS_FACING_FRONT,
            level = when (c.get(C.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                M.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "Legacy (basic)"
                M.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "Limited"
                M.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "Full"
                M.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "Level 3 (best)"
                M.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "External"
                else -> "Unknown"
            },
            focalMm = c.get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull(),
            sensorMm = sensor?.let { it.width to it.height },
            iso = c.get(C.SENSOR_INFO_SENSITIVITY_RANGE)?.let { it.lower..it.upper },
            shutterNs = c.get(C.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { it.lower..it.upper },
            apertures = c.get(C.LENS_INFO_AVAILABLE_APERTURES)?.toList().orEmpty(),
            closestFocus = c.get(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            focusCalibrated = c.get(C.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)
                .let { it != null && it != M.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED },
            zoom = if (zoom != null) zoom.lower..zoom.upper else 1f..oldZoom,
            manualSensor = M.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in abilities,
            manualColour = M.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in abilities,
            raw = M.REQUEST_AVAILABLE_CAPABILITIES_RAW in abilities,
            physicalIds = if (Build.VERSION.SDK_INT >= 28) c.physicalCameraIds else emptySet(),
            whiteBalance = names(
                c.get(C.CONTROL_AWB_AVAILABLE_MODES),
                M.CONTROL_AWB_MODE_AUTO to "Auto",
                M.CONTROL_AWB_MODE_DAYLIGHT to "Daylight",
                M.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT to "Cloudy",
                M.CONTROL_AWB_MODE_SHADE to "Shade",
                M.CONTROL_AWB_MODE_INCANDESCENT to "Tungsten",
                M.CONTROL_AWB_MODE_FLUORESCENT to "Fluorescent",
            ),
            focusModes = names(
                c.get(C.CONTROL_AF_AVAILABLE_MODES),
                M.CONTROL_AF_MODE_OFF to "Manual",
                M.CONTROL_AF_MODE_AUTO to "Single",
                M.CONTROL_AF_MODE_CONTINUOUS_PICTURE to "Continuous photo",
                M.CONTROL_AF_MODE_CONTINUOUS_VIDEO to "Continuous video",
                M.CONTROL_AF_MODE_MACRO to "Macro",
            ),
            ev = if (ev != null) ev.lower * step..ev.upper * step else 0f..0f,
            evStep = step,
            focusAreas = c.get(C.CONTROL_MAX_REGIONS_AF) ?: 0,
            meteringAreas = c.get(C.CONTROL_MAX_REGIONS_AE) ?: 0,
            exposureLock = c.get(C.CONTROL_AE_LOCK_AVAILABLE) == true,
            whiteBalanceLock = c.get(C.CONTROL_AWB_LOCK_AVAILABLE) == true,
            exposurePriority = if (Build.VERSION.SDK_INT >= 36) {
                names(
                    c.get(C.CONTROL_AE_AVAILABLE_PRIORITY_MODES),
                    M.CONTROL_AE_PRIORITY_MODE_SENSOR_SENSITIVITY_PRIORITY to "ISO",
                    M.CONTROL_AE_PRIORITY_MODE_SENSOR_EXPOSURE_TIME_PRIORITY to "Shutter",
                )
            } else {
                emptyList()
            },
            toneCurve = c.get(C.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.contains(M.TONEMAP_MODE_CONTRAST_CURVE) == true,
            photos = photos(c),
            videos = videos(c),
            hdrVideo = if (Build.VERSION.SDK_INT >= 33) hdr(c) else emptyList(),
            opticalStabilisation = c.get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                ?.contains(M.LENS_OPTICAL_STABILIZATION_MODE_ON) == true,
            videoStabilisation = M.CONTROL_VIDEO_STABILIZATION_MODE_ON in stabilisers,
            previewStabilisation = Build.VERSION.SDK_INT >= 33 &&
                M.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION in stabilisers,
            flash = c.get(C.FLASH_INFO_AVAILABLE) == true,
            torchLevels = if (Build.VERSION.SDK_INT >= 33) c.get(C.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1 else 1,
            noiseReduction = c.get(C.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.size ?: 0,
            sharpening = c.get(C.EDGE_AVAILABLE_EDGE_MODES)?.size ?: 0,
            // Both lists use the same numbers: 0 off, 1 fast, 2 high quality.
            noiseChoices = strengths(c.get(C.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)),
            sharpeningChoices = strengths(c.get(C.EDGE_AVAILABLE_EDGE_MODES)),
            lensCorrection = Build.VERSION.SDK_INT >= 28 &&
                c.get(C.DISTORTION_CORRECTION_AVAILABLE_MODES)?.any { it != M.DISTORTION_CORRECTION_MODE_OFF } == true,
            faceDetection = c.get(C.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
                ?.any { it != M.STATISTICS_FACE_DETECT_MODE_OFF } == true,
            colour = ask(null) { colour(c) },
            paces = c.get(C.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().map { it.lower..it.upper },
        )
    }

    /** The maker's colour calibration, which cameras with RAW support must provide. */
    private fun colour(c: C): ColourCalibration? {
        fun matrix(key: C.Key<ColorSpaceTransform>): List<Float>? = c.get(key)?.let { m ->
            (0..8).map { m.getElement(it % 3, it / 3).toFloat() }
        }
        fun kelvin(light: Int?): Float? = when (light) {
            M.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A, M.SENSOR_REFERENCE_ILLUMINANT1_TUNGSTEN -> 2856f
            M.SENSOR_REFERENCE_ILLUMINANT1_ISO_STUDIO_TUNGSTEN -> 3200f
            M.SENSOR_REFERENCE_ILLUMINANT1_D50 -> 5003f
            M.SENSOR_REFERENCE_ILLUMINANT1_D55, M.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT -> 5503f
            M.SENSOR_REFERENCE_ILLUMINANT1_D65 -> 6504f
            M.SENSOR_REFERENCE_ILLUMINANT1_D75 -> 7504f
            else -> null
        }
        val first = matrix(C.SENSOR_COLOR_TRANSFORM1) ?: return null
        val firstKelvin = kelvin(c.get(C.SENSOR_REFERENCE_ILLUMINANT1)) ?: 5503f
        val second = matrix(C.SENSOR_COLOR_TRANSFORM2)
        val secondKelvin = kelvin(c.get(C.SENSOR_REFERENCE_ILLUMINANT2)?.toInt())
        return if (second != null && secondKelvin != null) {
            ColourCalibration(first, firstKelvin, second, secondKelvin)
        } else {
            ColourCalibration(first, firstKelvin, first, firstKelvin)
        }
    }

    private fun names(modes: IntArray?, vararg known: Pair<Int, String>): List<String> =
        known.filter { (mode, _) -> modes?.contains(mode) == true }.map { it.second }

    private fun photos(c: C): List<PhotoSize> {
        val formats = buildList {
            add(ImageFormat.JPEG to "JPEG")
            if (Build.VERSION.SDK_INT >= 29) add(ImageFormat.HEIC to "HEIC")
            add(ImageFormat.RAW_SENSOR to "RAW")
        }
        val normal = c.get(C.SCALER_STREAM_CONFIGURATION_MAP)
        val full = if (Build.VERSION.SDK_INT >= 31) {
            c.get(C.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
        } else {
            null
        }
        return formats.flatMap { (format, name) ->
            val usual: List<Size> = normal?.getOutputSizes(format).orEmpty().toList() +
                normal?.getHighResolutionOutputSizes(format).orEmpty().toList()
            val extra: List<Size> = full?.getOutputSizes(format).orEmpty().toList()
            usual.map { PhotoSize(it.width, it.height, name) } +
                extra.map { PhotoSize(it.width, it.height, name, fullSensorMode = true) }
        }.distinct()
    }

    private fun videos(c: C): List<VideoMode> {
        val map = c.get(C.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        val wanted = setOf(1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 2160, 7680 to 4320)
        val ranges = c.get(C.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        val normal = map.getOutputSizes(MediaRecorder::class.java).orEmpty()
            .filter { (it.width to it.height) in wanted }
            .flatMap { size ->
                val shortest = map.getOutputMinFrameDuration(MediaRecorder::class.java, size)
                val fastest = if (shortest > 0) (1e9 / shortest).roundToInt() else 30
                listOf(24, 25, 30, 50, 60)
                    .filter { fps -> fps <= fastest && ranges.any { it.contains(fps) } }
                    .map { VideoMode(size.width, size.height, it) }
            }
        val fast = map.highSpeedVideoSizes.orEmpty()
            .filter { (it.width to it.height) in wanted }
            .flatMap { size ->
                map.getHighSpeedVideoFpsRangesFor(size).map { it.upper }.distinct()
                    .map { VideoMode(size.width, size.height, it, highSpeed = true) }
            }
        return (normal + fast).sortedWith(compareBy({ it.height }, { it.fps }))
    }

    @androidx.annotation.RequiresApi(33)
    private fun hdr(c: C): List<String> {
        val profiles = c.get(C.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles.orEmpty()
        return listOf(
            DynamicRangeProfiles.HLG10 to "HLG",
            DynamicRangeProfiles.HDR10 to "HDR10",
            DynamicRangeProfiles.HDR10_PLUS to "HDR10+",
            DynamicRangeProfiles.DOLBY_VISION_10B_HDR_REF to "Dolby Vision",
        ).filter { it.first in profiles }.map { it.second }
    }

    private fun vendorModes(selector: CameraSelector): List<String> = ask(emptyList()) {
        val provider = ProcessCameraProvider.getInstance(context).get()
        val extensions = ExtensionsManager.getInstanceAsync(context, provider).get()
        listOf(
            ExtensionMode.NIGHT to "Night",
            ExtensionMode.HDR to "HDR",
            ExtensionMode.BOKEH to "Portrait blur",
            ExtensionMode.FACE_RETOUCH to "Face retouch",
            ExtensionMode.AUTO to "Auto",
        ).filter { extensions.isExtensionAvailable(selector, it.first) }.map { it.second }
    }

    private fun encoders(): List<String> {
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
        return listOf(
            MediaFormat.MIMETYPE_VIDEO_AVC to "H.264",
            MediaFormat.MIMETYPE_VIDEO_HEVC to "HEVC",
            "video/av01" to "AV1",
        ).mapNotNull { (type, name) ->
            val able = all.filter { type in it.supportedTypes && it.isRealHardware() }
            if (able.isEmpty()) return@mapNotNull null
            val best = listOf(
                VideoMode(7680, 4320, 30), VideoMode(3840, 2160, 60), VideoMode(3840, 2160, 30),
                VideoMode(1920, 1080, 60), VideoMode(1920, 1080, 30),
            ).firstOrNull { mode ->
                able.any {
                    it.getCapabilitiesForType(type).videoCapabilities
                        ?.areSizeAndRateSupported(mode.width, mode.height, mode.fps.toDouble()) == true
                }
            }
            "$name up to ${best?.let { "${it.name} ${it.fps}" } ?: "small sizes"}"
        }
    }

    private fun MediaCodecInfo.isRealHardware() = Build.VERSION.SDK_INT < 29 || isHardwareAccelerated

    private fun sensors(): List<String> {
        val sensors = context.getSystemService(SensorManager::class.java)
        return listOf(
            Sensor.TYPE_GYROSCOPE to "gyroscope",
            Sensor.TYPE_ACCELEROMETER to "accelerometer",
            Sensor.TYPE_GRAVITY to "gravity",
            Sensor.TYPE_ROTATION_VECTOR to "rotation",
            Sensor.TYPE_LIGHT to "light",
        ).filter { sensors.getDefaultSensor(it.first) != null }.map { it.second }
    }

    private fun microphones(): List<String> {
        val audio = context.getSystemService(AudioManager::class.java)
        return audio.getDevices(AudioManager.GET_DEVICES_INPUTS).mapNotNull { mic ->
            val kind = when (mic.type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> "built-in"
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired headset"
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
                else -> return@mapNotNull null
            }
            val channels = mic.channelCounts.maxOrNull()
            kind + if (channels != null) " ($channels channels)" else ""
        }.distinct()
    }
}

private fun strengths(modes: IntArray?): Set<Strictness> =
    Strictness.entries.filter { it == Strictness.AUTO || it.cameraMode() in (modes ?: IntArray(0)).toList() }.toSet()
