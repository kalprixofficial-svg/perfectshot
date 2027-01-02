package com.kalprix.perfectshot.settings

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.first

enum class CameraMode(val label: String) { PHOTO("Photo"), VIDEO("Video") }

enum class FlashChoice(val label: String) { AUTO("Auto"), ON("On"), OFF("Off") }

/** The shape of the picture. [ratio] is width / height with the phone upright. */
enum class PhotoShape(val label: String, val ratio: Float?) {
    FOUR_THREE("4:3", 3 / 4f),
    SIXTEEN_NINE("16:9", 9 / 16f),
    SQUARE("1:1", 1f),
    FULL("Full", null),
}

/** Labels match the names in the phone's capability report. */
enum class WhiteBalance(val label: String) {
    AUTO("Auto"),
    DAYLIGHT("Daylight"),
    CLOUDY("Cloudy"),
    SHADE("Shade"),
    TUNGSTEN("Tungsten"),
    FLUORESCENT("Fluorescent"),
}

enum class PhotoFormat(val label: String) { JPEG("JPEG"), RAW("RAW"), RAW_JPEG("RAW + JPEG"), HEIC("HEIC") }

enum class GridStyle(val label: String) { NONE("Off"), THIRDS("Thirds"), GOLDEN("Golden ratio"), DIAGONAL("Diagonal") }

/**
 * What is remembered between uses. Exposure, focus lock, zoom and torch are left out on purpose:
 * they suit one scene, and would spoil the next photo if they came back tomorrow.
 */
data class CameraSettings(
    val remember: Boolean = true,
    val front: Boolean = false,
    val mode: CameraMode = CameraMode.PHOTO,
    val flash: FlashChoice = FlashChoice.AUTO,
    val redEye: Boolean = false,
    val shape: PhotoShape = PhotoShape.FOUR_THREE,
    val whiteBalance: WhiteBalance = WhiteBalance.AUTO,
    val pro: Boolean = false,
    /** Photo size in megapixels, or 0 for the largest the lens offers. */
    val megapixels: Int = 0,
    val format: PhotoFormat = PhotoFormat.JPEG,
    val grid: GridStyle = GridStyle.NONE,
    val centreMark: Boolean = false,
    val symmetry: Boolean = false,
    val level: Boolean = false,
    val look: Look = Look(),
    val histogram: Boolean = false,
    /** Brightness from which zebra stripes show, in percent, or 0 for off. */
    val zebra: Int = 0,
    val clipping: Boolean = false,
    val peaking: Peaking = Peaking.OFF,
    val video: VideoSettings = VideoSettings(),
    val sound: SoundSettings = SoundSettings(),
    /** Waits a moment for a calmer hand when a photo needs a slow shutter. */
    val antiShake: Boolean = true,
    /** Shows one short suggestion at a time on the main screen. */
    val tips: Boolean = true,
    /** Not remembered after the app closes: tomorrow's first photo shouldn't be a long exposure. */
    val style: PhotoStyle = PhotoStyle.AUTO,
    val longSeconds: Int = 4,
    val longTrails: Boolean = false,
    val noiseReduction: Strictness = Strictness.AUTO,
    val sharpening: Strictness = Strictness.AUTO,
)

private val Context.store by preferencesDataStore("camera")

class SettingsStore(context: Context) {
    private val store = context.applicationContext.store

    /** Settings from earlier in this run of the app, or else from the last time it was used. */
    suspend fun load(): CameraSettings = session ?: try {
        val saved = store.data.first()
        val remember = saved[REMEMBER] ?: true
        val found = if (!remember) {
            CameraSettings(remember = false)
        } else {
            val normal = CameraSettings()
            CameraSettings(
                front = saved[FRONT] ?: normal.front,
                mode = saved.choice(MODE, normal.mode),
                flash = saved.choice(FLASH, normal.flash),
                redEye = saved[RED_EYE] ?: normal.redEye,
                shape = saved.choice(SHAPE, normal.shape),
                whiteBalance = saved.choice(WHITE_BALANCE, normal.whiteBalance),
                pro = saved[PRO] ?: normal.pro,
                megapixels = saved[MEGAPIXELS] ?: normal.megapixels,
                format = saved.choice(FORMAT, normal.format),
                grid = saved.choice(GRID, normal.grid),
                centreMark = saved[CENTRE] ?: normal.centreMark,
                symmetry = saved[SYMMETRY] ?: normal.symmetry,
                level = saved[LEVEL] ?: normal.level,
                look = Look(
                    profile = saved.choice(PROFILE, ColourProfile.STANDARD),
                    contrast = saved[CONTRAST] ?: 0,
                    saturation = saved[SATURATION] ?: 0,
                    sharpness = saved[SHARPNESS] ?: 0,
                    highlights = saved[HIGHLIGHTS] ?: 0,
                    shadows = saved[SHADOWS] ?: 0,
                ),
                histogram = saved[HISTOGRAM] ?: normal.histogram,
                zebra = saved[ZEBRA] ?: normal.zebra,
                clipping = saved[CLIPPING] ?: normal.clipping,
                peaking = saved.choice(PEAKING, normal.peaking),
                video = VideoSettings(
                    size = saved.choice(VIDEO_SIZE, normal.video.size),
                    fps = saved[VIDEO_FPS] ?: normal.video.fps,
                    codec = saved.choice(VIDEO_CODEC, normal.video.codec),
                    quality = saved.choice(VIDEO_QUALITY, normal.video.quality),
                    steady = saved.choice(VIDEO_STEADY, normal.video.steady),
                    kind = saved.choice(VIDEO_KIND, normal.video.kind),
                    horizon = saved[HORIZON] ?: normal.video.horizon,
                    speed = saved[LAPSE_SPEED] ?: normal.video.speed,
                ),
                antiShake = saved[ANTI_SHAKE] ?: normal.antiShake,
                tips = saved[TIPS] ?: normal.tips,
                longSeconds = saved[LONG_SECONDS] ?: normal.longSeconds,
                longTrails = saved[LONG_TRAILS] ?: normal.longTrails,
                noiseReduction = saved.choice(NOISE, normal.noiseReduction),
                sharpening = saved.choice(SHARPENING, normal.sharpening),
                sound = SoundSettings(
                    mic = saved.choice(MIC, normal.sound.mic),
                    shape = saved.choice(SOUND_SHAPE, normal.sound.shape),
                    wind = saved.choice(WIND, normal.sound.wind),
                    clean = saved.choice(CLEAN, normal.sound.clean),
                    voice = saved[VOICE] ?: normal.sound.voice,
                    zoom = saved[SOUND_ZOOM] ?: normal.sound.zoom,
                    gain = saved[GAIN] ?: normal.sound.gain,
                ),
            )
        }
        found.also { session = it }
    } catch (e: IOException) {
        Log.w("PerfectShot", "Settings could not be read", e)
        CameraSettings()
    }

    suspend fun save(settings: CameraSettings) {
        session = settings
        try {
            store.edit {
                it[REMEMBER] = settings.remember
                it[FRONT] = settings.front
                it[MODE] = settings.mode.name
                it[FLASH] = settings.flash.name
                it[RED_EYE] = settings.redEye
                it[SHAPE] = settings.shape.name
                it[WHITE_BALANCE] = settings.whiteBalance.name
                it[PRO] = settings.pro
                it[MEGAPIXELS] = settings.megapixels
                it[FORMAT] = settings.format.name
                it[GRID] = settings.grid.name
                it[CENTRE] = settings.centreMark
                it[SYMMETRY] = settings.symmetry
                it[LEVEL] = settings.level
                it[PROFILE] = settings.look.profile.name
                it[CONTRAST] = settings.look.contrast
                it[SATURATION] = settings.look.saturation
                it[SHARPNESS] = settings.look.sharpness
                it[HIGHLIGHTS] = settings.look.highlights
                it[SHADOWS] = settings.look.shadows
                it[HISTOGRAM] = settings.histogram
                it[ZEBRA] = settings.zebra
                it[CLIPPING] = settings.clipping
                it[PEAKING] = settings.peaking.name
                it[VIDEO_SIZE] = settings.video.size.name
                it[VIDEO_FPS] = settings.video.fps
                it[VIDEO_CODEC] = settings.video.codec.name
                it[VIDEO_QUALITY] = settings.video.quality.name
                it[VIDEO_STEADY] = settings.video.steady.name
                it[VIDEO_KIND] = settings.video.kind.name
                it[HORIZON] = settings.video.horizon
                it[LAPSE_SPEED] = settings.video.speed
                it[ANTI_SHAKE] = settings.antiShake
                it[TIPS] = settings.tips
                it[LONG_SECONDS] = settings.longSeconds
                it[LONG_TRAILS] = settings.longTrails
                it[NOISE] = settings.noiseReduction.name
                it[SHARPENING] = settings.sharpening.name
                it[MIC] = settings.sound.mic.name
                it[SOUND_SHAPE] = settings.sound.shape.name
                it[WIND] = settings.sound.wind.name
                it[CLEAN] = settings.sound.clean.name
                it[VOICE] = settings.sound.voice
                it[SOUND_ZOOM] = settings.sound.zoom
                it[GAIN] = settings.sound.gain
            }
        } catch (e: IOException) {
            Log.w("PerfectShot", "Settings could not be saved", e)
        }
    }

    private inline fun <reified T : Enum<T>> Preferences.choice(key: Preferences.Key<String>, normal: T): T =
        enumValues<T>().firstOrNull { it.name == this[key] } ?: normal

    companion object {
        /** Kept while the app runs, so a restarted screen comes back exactly as it was. */
        @Volatile
        var session: CameraSettings? = null

        private val REMEMBER = booleanPreferencesKey("remember")
        private val FRONT = booleanPreferencesKey("front")
        private val MODE = stringPreferencesKey("mode")
        private val FLASH = stringPreferencesKey("flash")
        private val RED_EYE = booleanPreferencesKey("red_eye")
        private val SHAPE = stringPreferencesKey("shape")
        private val WHITE_BALANCE = stringPreferencesKey("white_balance")
        private val PRO = booleanPreferencesKey("pro")
        private val MEGAPIXELS = intPreferencesKey("megapixels")
        private val FORMAT = stringPreferencesKey("format")
        private val GRID = stringPreferencesKey("grid")
        private val CENTRE = booleanPreferencesKey("centre_mark")
        private val SYMMETRY = booleanPreferencesKey("symmetry")
        private val LEVEL = booleanPreferencesKey("level")
        private val PROFILE = stringPreferencesKey("profile")
        private val CONTRAST = intPreferencesKey("contrast")
        private val SATURATION = intPreferencesKey("saturation")
        private val SHARPNESS = intPreferencesKey("sharpness")
        private val HIGHLIGHTS = intPreferencesKey("highlights")
        private val SHADOWS = intPreferencesKey("shadows")
        private val HISTOGRAM = booleanPreferencesKey("histogram")
        private val ZEBRA = intPreferencesKey("zebra")
        private val CLIPPING = booleanPreferencesKey("clipping")
        private val PEAKING = stringPreferencesKey("peaking")
        private val VIDEO_SIZE = stringPreferencesKey("video_size")
        private val VIDEO_FPS = intPreferencesKey("video_fps")
        private val VIDEO_CODEC = stringPreferencesKey("video_codec")
        private val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        private val VIDEO_STEADY = stringPreferencesKey("video_steady")
        private val VIDEO_KIND = stringPreferencesKey("video_kind")
        private val HORIZON = booleanPreferencesKey("horizon")
        private val LAPSE_SPEED = intPreferencesKey("lapse_speed")
        private val ANTI_SHAKE = booleanPreferencesKey("anti_shake")
        private val TIPS = booleanPreferencesKey("tips")
        private val LONG_SECONDS = intPreferencesKey("long_seconds")
        private val LONG_TRAILS = booleanPreferencesKey("long_trails")
        private val NOISE = stringPreferencesKey("noise_reduction")
        private val SHARPENING = stringPreferencesKey("sharpening")
        private val MIC = stringPreferencesKey("mic")
        private val SOUND_SHAPE = stringPreferencesKey("sound_shape")
        private val WIND = stringPreferencesKey("wind")
        private val CLEAN = stringPreferencesKey("clean")
        private val VOICE = booleanPreferencesKey("voice")
        private val SOUND_ZOOM = booleanPreferencesKey("sound_zoom")
        private val GAIN = intPreferencesKey("gain")
    }
}
