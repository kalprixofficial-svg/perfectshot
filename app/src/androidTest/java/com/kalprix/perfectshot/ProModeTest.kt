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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks that hand-set values reach the saved photo. Needs Android 14 or later. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class ProModeTest : PhoneTest() {
    private val photos = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    private fun starting(words: String) = By.desc(Pattern.compile("$words.*"))

    /** The virtual front camera is the one with full manual control. */
    private fun app(name: String, use: () -> Unit) {
        SettingsStore.session = CameraSettings(front = true, pro = true)
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                assertTrue(appears(starting("ISO: \\d")))
                Thread.sleep(2000)
                use()
            } catch (e: Throwable) {
                picture("failed-$name")
                throw e
            }
        }
    }

    /** Turns a dial by dragging, then returns the value it shows. */
    private fun turn(dial: String, steps: Int): String {
        assertTrue("No $dial dial", appears(By.desc("$dial dial"), 10))
        val box = phone.findObject(By.desc("$dial dial")).visibleBounds
        val gap = 13 * instrumentation.targetContext.resources.displayMetrics.density
        val middle = box.centerX()
        val y = box.bottom - box.height() / 4
        phone.swipe(middle, y, (middle - steps * gap).toInt().coerceIn(40, phone.displayWidth - 40), y, 40)
        Thread.sleep(2500)
        assertFalse("The camera ignored $dial", phone.hasObject(By.text(Pattern.compile(".*not applied.*"))))
        return phone.findObject(starting("$dial: ").takeIf { dial != "Kelvin" } ?: starting("White balance: ")).contentDescription
            .substringAfter(": ").removeSuffix(", set by hand")
    }

    private fun exif(tag: String): Double = instrumentation.targetContext.contentResolver
        .openInputStream(newest(photos))!!.use { ExifInterface(it).getAttributeDouble(tag, -1.0) }

    private fun seconds(text: String): Double =
        if ('/' in text) 1 / text.substringAfter('/').toDouble() else text.removeSuffix("s").toDouble()

    @Test
    fun isoAndShutterReachTheSavedPhoto() = app("exposure") {
        picture("p-pro")
        tapOn(starting("ISO: "))
        val iso = turn("ISO", 5)
        picture("p-iso")
        tapOn(starting("Shutter: "))
        val shutter = turn("Shutter", 11) // Slower: saved values below 1/1000 are rounded by the virtual phone.
        picture("p-shutter")
        tapOn(starting("EV: "))
        assertTrue(appears(By.text(Pattern.compile("Has no effect.*")), 10))
        picture("p-ev-off")
        tapOn(starting("EV: "))
        takePhoto()
        Log.i("PerfectShotTest", "Asked ISO $iso, $shutter; saved ISO ${exif(ExifInterface.TAG_ISO_SPEED_RATINGS)}, ${exif(ExifInterface.TAG_EXPOSURE_TIME)} s")
        assertEquals(iso.toDouble(), exif(ExifInterface.TAG_ISO_SPEED_RATINGS), iso.toDouble() * .05)
        assertEquals(seconds(shutter), exif(ExifInterface.TAG_EXPOSURE_TIME), seconds(shutter) * .1 + 1e-4)

        // Slower than the live view can show, so this checks the switch to the real value.
        tapOn(starting("Shutter: "))
        val slow = turn("Shutter", 14)
        tapOn(starting("Shutter: "))
        takePhoto()
        Log.i("PerfectShotTest", "Asked $slow; saved ${exif(ExifInterface.TAG_EXPOSURE_TIME)} s")
        assertTrue("Not a slow shutter: $slow", seconds(slow) > .07)
        assertEquals(seconds(slow), exif(ExifInterface.TAG_EXPOSURE_TIME), seconds(slow) * .1)

        // Back to Simple, and again to Professional: the values wait.
        tapOn(By.desc("Switch to Simple Mode"))
        assertTrue(appears(starting("Exposure: "), 20))
        Thread.sleep(3000)
        takePhoto()
        tapOn(By.desc("Switch to Professional Mode"))
        assertTrue("ISO was forgotten", appears(By.desc("ISO: $iso, set by hand"), 20))
    }

    @Test
    fun theOtherValueFollowsWhenOneIsSet() = app("half") {
        tapOn(starting("ISO: "))
        turn("ISO", 4)
        Thread.sleep(6000)
        val before = phone.findObject(starting("Shutter: ")).contentDescription
        assertFalse(before, "by hand" in before)
        val fast = turn("ISO", 9)
        Thread.sleep(8000)
        val after = phone.findObject(starting("Shutter: ")).contentDescription
        Log.i("PerfectShotTest", "Shutter followed ISO $fast: $before to $after")
        picture("p-half")
        assertTrue("$before to $after", seconds(after.substringAfter(": ")) < seconds(before.substringAfter(": ")))
    }

    @Test
    fun focusColourAndMeteringAreApplied() = app("rest") {
        tapOn(starting("Focus: "))
        tapOn(By.desc("Manual focus"))
        val distance = turn("Focus", 12)
        Log.i("PerfectShotTest", "Focus $distance")
        picture("p-focus")
        tapOn(By.desc("Single focus"))
        Thread.sleep(2500)
        tapOn(starting("White balance: "))
        val kelvin = turn("Kelvin", -10)
        assertTrue(kelvin, kelvin.endsWith("K"))
        picture("p-kelvin")
        tapOn(starting("Metering: "))
        tapOn(By.desc("Meter Spot"))
        tapOn(By.desc("Exposure lock on"))
        Thread.sleep(2500)
        picture("p-meter")
        assertTrue(appears(By.desc("Metering: Locked"), 5))
        assertFalse(phone.hasObject(By.text(Pattern.compile(".*not applied.*"))))
        takePhoto()
    }

    @Test
    fun sizesRawAndGuidesWork() = app("files") {
        tapOn(starting("Guides: "))
        tapOn(By.desc("Grid Thirds"))
        tapOn(By.desc("Centre mark"))
        tapOn(By.desc("Horizon level"))
        picture("p-guides")
        tapOn(starting("Guides: ")) // The open panel covers the level.
        assertTrue("No level shown", appears(By.desc(Pattern.compile("Level|Tilted .*")), 15))
        tapOn(starting("Picture: "))
        picture("p-picture")
        val offered = phone.findObjects(starting("Size ")).map { it.contentDescription }
        Log.i("PerfectShotTest", "Sizes: $offered")
        if (offered.size > 1) {
            tapOn(By.desc(offered[1]))
            Thread.sleep(4000)
            tapOn(starting("Picture: "))
            takePhoto()
            val (w, h) = newestPhotoSize()
            val wanted = offered[1].filter(Char::isDigit).toInt()
            assertEquals("Saved $w x $h", wanted.toDouble(), w * h / 1e6, .51)
            tapOn(starting("Picture: "))
        }
        val raw = phone.findObject(By.desc("File RAW + JPEG"))
        Log.i("PerfectShotTest", "RAW offered: ${raw?.isEnabled}")
        if (raw != null && raw.isEnabled) {
            raw.click()
            Thread.sleep(5000)
            tapOn(starting("Picture: "))
            picture("p-raw")
            val before = count(photos)
            tapOn(By.desc("Take photo"))
            val end = System.currentTimeMillis() + 30_000
            while (count(photos) < before + 2 && System.currentTimeMillis() < end) Thread.sleep(300)
            assertEquals("A RAW and a JPEG", before + 2, count(photos))
        }
    }
}
