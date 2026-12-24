package com.kalprix.perfectshot

import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.settings.SettingsStore
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks stage 1 against what is really saved and shown. Needs Android 14 or later. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class StageOneTest : PhoneTest() {
    private val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    private fun starting(words: String) = By.desc(Pattern.compile("$words.*"))

    private fun app(name: String, use: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                assertTrue(appears(By.desc("Switch camera")))
                Thread.sleep(3000)
                use()
            } catch (e: Throwable) {
                picture("failed-$name")
                throw e
            }
        }
    }

    @Test
    fun savedPhotosHaveTheChosenShape() = app("shapes") {
        for ((shape, wanted) in listOf("4:3" to 3 / 4f, "16:9" to 9 / 16f, "1:1" to 1f, "Full" to null)) {
            tapOn(starting("Shape: "))
            tapOn(By.desc("Shape $shape"))
            tapOn(starting("Shape: "))
            Thread.sleep(4000)
            picture("s1-shape-${shape.replace(':', '-')}")
            takePhoto()
            val (width, height) = newestPhotoSize()
            Log.i("PerfectShotTest", "Shape $shape saved as $width x $height")
            val ratio = wanted ?: (phone.displayWidth / phone.displayHeight.toFloat())
            assertEquals("Shape $shape", ratio, width / height.toFloat(), 0.03f)
        }
    }

    @Test
    fun quickControlsReallyChangeTheCamera() = app("quick") {
        tapOn(By.desc("Switch camera")) // The virtual front camera is the more capable one.
        Thread.sleep(4000)
        tapOn(starting("Exposure: "))
        val slider = phone.findObject(By.desc("Exposure slider")).visibleBounds
        phone.click(slider.left + slider.width() * 5 / 6, slider.centerY())
        assertTrue("Exposure did not change", appears(By.desc(Pattern.compile("Exposure: \\+.*")), 10))
        picture("s1-exposure")
        tapOn(starting("Colour: "))
        tapOn(By.desc("Colour Tungsten"))
        Thread.sleep(3000)
        picture("s1-colour")
        assertTrue(appears(By.desc("Colour: Tungsten"), 10))
        tapOn(starting("Focus: "))
        tapOn(By.desc("Lock focus"))
        assertTrue("Focus did not lock", appears(By.desc("Focus: Locked"), 10))
        assertFalse(phone.hasObject(By.text(Pattern.compile(".*not applied.*"))))
        tapOn(starting("Flash: "))
        picture("s1-flash-front")
        tapOn(By.desc("Flash On"))
        tapOn(starting("Flash: "))
        takePhoto()

        tapOn(starting("Flash: "))
        tapOn(By.desc("Red-eye reduction"))
        tapOn(starting("Flash: "))
        takePhoto() // The light comes on first, so this takes a second longer.
    }

    @Test
    fun screenLightsUpWhenThereIsNoFrontFlash() {
        CameraController.testNoFlash = true
        try {
            app("screen-flash") {
                tapOn(By.desc("Switch camera"))
                Thread.sleep(3000)
                tapOn(starting("Flash: "))
                assertTrue(appears(By.text(Pattern.compile(".*the screen lights up.*")), 10))
                picture("s1-no-flash")
                tapOn(By.desc("Flash On"))
                tapOn(starting("Flash: "))
                takePhoto()
                takePhoto() // The screen must be back to normal and ready again.
                picture("s1-after-screen-flash")
            }
        } finally {
            CameraController.testNoFlash = false
        }
    }

    @Test
    fun recordsVideoAndKeepsItWhenInterrupted() = app("video") {
        tapOn(By.desc("Video mode"))
        Thread.sleep(3000)
        picture("s1-video")
        var before = count(videos)
        tapOn(By.desc("Record video"))
        assertTrue("Did not start", appears(starting("Recording 00:0[3-9]"), 60))
        picture("s1-recording")
        tapOn(By.desc("Stop recording"))
        assertTrue("Did not stop", appears(By.desc("Record video"), 30))
        Thread.sleep(1500)
        assertEquals("Videos saved", before + 1, count(videos))
        checkVideo()

        // Leaving the app in the middle must keep what was recorded so far.
        before = count(videos)
        tapOn(By.desc("Record video"))
        assertTrue(appears(starting("Recording 00:0[3-9]"), 60))
        phone.pressHome()
        Thread.sleep(6000)
        assertEquals("Interrupted videos saved", before + 1, count(videos))
        checkVideo()
    }

    private fun checkVideo() {
        val info = MediaMetadataRetriever()
        info.setDataSource(instrumentation.targetContext, newest(videos))
        fun number(key: Int) = info.extractMetadata(key)?.toInt() ?: 0
        val length = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
        val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val sound = info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        Log.i("PerfectShotTest", "Video saved: $length ms, $width x $height, sound $sound")
        assertTrue("Only $length ms", length > 1500)
        assertEquals("yes", sound)
        assertEquals(16 / 9f, maxOf(width, height) / minOf(width, height).toFloat(), 0.03f)
    }

    @Test
    fun respondsToHeat() = app("heat") {
        try {
            phone.executeShellCommand("cmd thermalservice override-status 3")
            assertTrue("No message", appears(By.text(Pattern.compile("Your phone is hot.*")), 10))
            picture("s1-hot")
            tapOn(By.desc("Video mode"))
            Thread.sleep(3000)
            tapOn(By.desc("Record video"))
            assertTrue(appears(starting("Recording 00:0[2-9]"), 60))
            phone.executeShellCommand("cmd thermalservice override-status 4")
            assertTrue("Kept recording", appears(By.desc("Record video"), 30))
        } finally {
            phone.executeShellCommand("cmd thermalservice reset")
        }
    }

    @Test
    fun settingsSurviveARestart() {
        app("save") {
            tapOn(starting("Shape: "))
            tapOn(By.desc("Shape 1:1"))
            tapOn(By.desc("Switch camera"))
            Thread.sleep(3000)
        }
        SettingsStore.session = null // As if the app had been closed: only the saved file is left.
        app("restore") {
            assertTrue("Shape was forgotten", appears(By.desc("Shape: 1:1"), 10))
            tapOn(By.desc("Settings"))
            picture("s1-settings")
            tapOn(By.text("Reset"))
            tapOn(By.text("Tap again to reset"))
            tapOn(By.text("Back"))
            assertTrue("Reset did not work", appears(By.desc("Shape: 4:3"), 20))
        }
    }

    @Test
    fun controlsTurnWhenHeldSideways() {
        CameraController.testTurn = 90
        try {
            app("sideways") {
                tapOn(starting("Shape: "))
                Thread.sleep(3000)
                picture("s1-sideways")
                tapOn(By.desc("Shape 1:1"))
                assertTrue("The turned panel can't be used", appears(By.desc("Shape: 1:1"), 10))
            }
        } finally {
            CameraController.testTurn = null
        }
    }
}
