package com.kalprix.perfectshot.settings

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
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
    }
}
