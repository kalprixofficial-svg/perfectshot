package com.kalprix.perfectshot

import android.media.ExifInterface
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.SettingsStore
import java.util.regex.Pattern
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Takes each kind of photo the way a person would. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class StyleTest : PhoneTest() {
    private val photos = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private val front = CameraSettings(front = true)

    private fun starting(words: String) = By.desc(Pattern.compile("$words.*"))

    private fun app(name: String, settings: CameraSettings, use: () -> Unit) {
        SettingsStore.session = settings
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                assertTrue(appears(By.desc("AI Assistant")))
                Thread.sleep(3000)
                use()
            } catch (e: Throwable) {
                picture("failed-style-$name")
                throw e
            }
        }
    }

    private fun choose(style: String) {
        tapOn(starting("Photo style: "))
        tapOn(By.desc("$style photo"))
    }

    private fun exif(tag: String): String? = instrumentation.targetContext.contentResolver.openInputStream(newest(photos))!!
        .use { ExifInterface(it).getAttribute(tag) }

    /** Presses the shutter and returns how many new photos there are once things settle. */
    private fun shoot(wait: Int = 90): Int {
        val before = count(photos)
        tapOn(By.desc("Take photo"))
        val end = System.currentTimeMillis() + wait * 1000
        while (count(photos) == before && System.currentTimeMillis() < end) Thread.sleep(300)
        Thread.sleep(1500)
        return count(photos) - before
    }

    @Test
    fun nightAndHdrMergeSeveralPhotosIntoOne() = app("merge", front) {
        choose("Night")
        picture("50-night-panel")
        phone.pressBack()
        Thread.sleep(3000)
        assertTrue("Night saved nothing, or too much", shoot() == 1)
        var note = exif(ExifInterface.TAG_IMAGE_DESCRIPTION)
        Log.i("PerfectShotTest", "Night: $note, ${exif(ExifInterface.TAG_EXPOSURE_TIME)} s, ${newestPhotoSize()}")
        assertTrue("$note", note.orEmpty().startsWith("Night, ") && note.orEmpty().endsWith("photos merged"))
        picture("51-night-done")

        choose("HDR")
        phone.pressBack()
        Thread.sleep(3000)
        assertTrue("HDR saved nothing, or too much", shoot() == 1)
        note = exif(ExifInterface.TAG_IMAGE_DESCRIPTION)
        Log.i("PerfectShotTest", "HDR: $note, ${exif(ExifInterface.TAG_EXPOSURE_TIME)} s")
        assertTrue("$note", note == "HDR, 5 photos merged")
    }

    @Test
    fun longExposureAddsUpPhotos() = app("long", front) {
        choose("Long Exposure")
        tapOn(By.desc("Long exposure of 8 seconds"))
        picture("52-long-panel")
        phone.pressBack()
        Thread.sleep(3000)
        val before = count(photos)
        tapOn(By.desc("Take photo"))
        assertTrue("No way to stop", appears(By.desc("Finish photo"), 5))
        picture("53-long-running") // This screenshot counts as a picture too.
        val running = count(photos)
        val end = System.currentTimeMillis() + 90_000
        while (count(photos) == running && System.currentTimeMillis() < end) Thread.sleep(300)
        Thread.sleep(1500)
        assertTrue("$before $running ${count(photos)}", count(photos) == running + 1)
        val note = exif(ExifInterface.TAG_IMAGE_DESCRIPTION)
        Log.i("PerfectShotTest", "Long exposure: $note")
        val merged = Regex("Long Exposure, (\\d+) photos merged").find(note.orEmpty())?.groupValues?.get(1)?.toInt() ?: 0
        assertTrue("$note", merged >= 3)
    }

    @Test
    fun holdingTheShutterTakesABurst() = app("burst", CameraSettings()) {
        val before = count(photos)
        val button = phone.findObject(By.desc("Take photo")).visibleCenter
        // 800 steps of 5 ms in one place: a four second press.
        phone.swipe(button.x, button.y, button.x, button.y, 800)
        Thread.sleep(6000)
        val burst = count(photos) - before
        Log.i("PerfectShotTest", "Burst: $burst photos in about 3.5 seconds")
        assertTrue("$burst photos", burst >= 3)
        // The button works as usual afterwards.
        assertTrue(shoot() == 1)
    }

    @Test
    fun actionUsesAFastShutter() = app("action", front) {
        choose("Action")
        phone.pressBack()
        Thread.sleep(3000)
        assertTrue(shoot() == 1)
        val exposure = exif(ExifInterface.TAG_EXPOSURE_TIME)!!.toDouble()
        Log.i("PerfectShotTest", "Action used $exposure s")
        assertTrue("$exposure s", exposure <= 1 / 240.0)
    }

    @Test
    fun foodMacroAndCameraProcessingWork() {
        app("food", front) {
            choose("Food")
            phone.pressBack()
            Thread.sleep(4000)
            picture("54-food")
            assertTrue(shoot() == 1)
            choose("Macro")
            picture("55-macro-panel")
            phone.pressBack()
            assertTrue("Macro didn't zoom", appears(By.desc(Pattern.compile("Zoom 2\\.0x.*")), 15))
            assertTrue(shoot() == 1)
            choose("Auto")
            phone.pressBack()
            assertTrue("Automatic zoom didn't return", appears(starting("Automatic zoom"), 15))
        }
        app("processing", front.copy(pro = true)) {
            tapOn(starting("Picture: "))
            assertTrue(scrollTo(By.desc("Noise reduction Strong")))
            val strong = phone.findObject(By.desc("Noise reduction Strong"))
            Log.i("PerfectShotTest", "Strong noise reduction offered: ${strong.isEnabled}")
            if (strong.isEnabled) strong.click()
            Thread.sleep(3000)
            picture("56-processing")
            assertFalse("The camera ignored it", phone.hasObject(By.text(Pattern.compile("Noise reduction.*not.*"))))
            phone.pressBack()
            assertTrue(shoot() == 1)
        }
    }
}
