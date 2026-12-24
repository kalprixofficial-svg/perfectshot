package com.kalprix.perfectshot

import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import com.kalprix.perfectshot.processing.PhotoFinisher
import com.kalprix.perfectshot.processing.PhotoLook
import com.kalprix.perfectshot.processing.apply
import com.kalprix.perfectshot.processing.numbers
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.ColourProfile
import com.kalprix.perfectshot.settings.Look
import com.kalprix.perfectshot.settings.Peaking
import com.kalprix.perfectshot.settings.PhotoFormat
import com.kalprix.perfectshot.settings.SettingsStore
import java.util.regex.Pattern
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks that a photo looks the way the live view did. Needs Android 14 or later. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class LookTest : PhoneTest() {
    private val photos = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private val pro = CameraSettings(front = true, pro = true)

    private fun app(name: String, settings: CameraSettings, use: () -> Unit) {
        SettingsStore.session = settings
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                assertTrue(appears(By.desc(Pattern.compile("ISO: \\d.*"))))
                Thread.sleep(5000)
                use()
            } catch (e: Throwable) {
                picture("failed-$name")
                throw e
            }
        }
    }

    /** Average colour of small squares spread over a picture, given its position in the bitmap. */
    private fun sample(from: Bitmap, left: Int, top: Int, width: Int, height: Int): List<Triple<Int, Int, Int>> {
        val spots = listOf(.15f to .15f, .5f to .15f, .85f to .15f, .3f to .5f, .12f to .8f)
        return spots.map { (x, y) ->
            var r = 0; var g = 0; var b = 0; var n = 0
            for (dx in -4..4) for (dy in -4..4) {
                val c = from.getPixel((left + width * x).toInt() + dx, (top + height * y).toInt() + dy)
                r += Color.red(c); g += Color.green(c); b += Color.blue(c); n++
            }
            Triple(r / n, g / n, b / n)
        }
    }

    private fun livePicture(): List<Triple<Int, Int, Int>> {
        val box = phone.findObject(By.desc(Pattern.compile("Live picture.*"))).visibleBounds
        val screen = instrumentation.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        return sample(screen, box.left, box.top, box.width(), box.height())
    }

    private fun savedPicture(): List<Triple<Int, Int, Int>> {
        val source = android.graphics.ImageDecoder.createSource(instrumentation.targetContext.contentResolver, newest(photos))
        val photo = android.graphics.ImageDecoder.decodeBitmap(source) { decoder, _, _ -> decoder.isMutableRequired = true }
        return sample(photo, 0, 0, photo.width, photo.height)
    }

    /** The graphics chip and the written sums must agree, for every look. */
    @Test
    fun graphicsChipMatchesTheMaths() {
        for (profile in ColourProfile.entries) {
            val look = Look(profile, contrast = 30, saturation = 20, highlights = -40, shadows = 50)
            val before = Bitmap.createBitmap(64, 2100, Bitmap.Config.ARGB_8888) // Taller than one strip.
            for (y in 0 until 2100) for (x in 0 until 64) before.setPixel(x, y, Color.rgb(x * 4, y * 255 / 2099, (x * 2 + y / 20) % 256))
            val after = before.copy(Bitmap.Config.ARGB_8888, true)
            PhotoLook.apply(after, look)
            val numbers = look.numbers()
            var worst = 0
            for (y in 0 until 2100 step 37) for (x in 0 until 64 step 5) {
                val a = before.getPixel(x, y); val b = after.getPixel(x, y)
                val (r, g, u) = numbers.apply(Color.red(a) / 255f, Color.green(a) / 255f, Color.blue(a) / 255f)
                worst = maxOf(worst, abs(Color.red(b) - (r * 255).toInt()), abs(Color.green(b) - (g * 255).toInt()), abs(Color.blue(b) - (u * 255).toInt()))
            }
            Log.i("PerfectShotTest", "Look ${profile.label}: worst difference $worst of 255")
            assertTrue("${profile.label} differs by $worst", worst <= 3)
        }
    }

    private fun gaps(a: List<Triple<Int, Int, Int>>, b: List<Triple<Int, Int, Int>>) =
        a.zip(b).map { (p, q) -> maxOf(abs(p.first - q.first), abs(p.second - q.second), abs(p.third - q.third)) }

    /** One spot may sit on an edge in the virtual camera's blocky scene, so the middle value counts. */
    private fun List<Int>.middle() = sorted()[size / 2]

    private fun look(at: List<Triple<Int, Int, Int>>, look: Look) = at.map { (r, g, b) ->
        val (x, y, z) = look.numbers().apply(r / 255f, g / 255f, b / 255f)
        Triple((x * 255).toInt(), (y * 255).toInt(), (z * 255).toInt())
    }

    /**
     * This virtual camera's photos differ a little from its own live view, even untouched. So each
     * is compared with its own untouched picture: the look must change both in exactly the same way.
     */
    @Test
    fun theLookIsTheSameOnScreenAndInThePhoto() {
        var plainLive = emptyList<Triple<Int, Int, Int>>()
        var plainSaved = emptyList<Triple<Int, Int, Int>>()
        for (look in listOf(Look(), Look(ColourProfile.MONO), Look(ColourProfile.WARM, contrast = 40), Look(ColourProfile.FLAT))) {
            app("match-${look.profile}", pro.copy(look = look)) {
                picture("l-${look.profile}")
                val live = livePicture()
                takePhoto()
                val saved = savedPicture()
                if (look.untouched) {
                    plainLive = live
                    plainSaved = saved
                }
                val onScreen = gaps(live, look(plainLive, look))
                val inPhoto = gaps(saved, look(plainSaved, look))
                Log.i("PerfectShotTest", "Match ${look.profile}: on screen $onScreen, in photo $inPhoto")
                assertTrue("${look.profile} on screen: $onScreen", onScreen.middle() <= 10)
                assertTrue("${look.profile} in photo: $inPhoto", inPhoto.middle() <= 10)
                if (look.profile == ColourProfile.MONO) {
                    assertTrue("Not grey: $saved", saved.all { (r, g, b) -> maxOf(r, g, b) - minOf(r, g, b) <= 4 })
                }
            }
        }
    }

    @Test
    fun heicKeepsTheCameraDetails() {
        Log.i("PerfectShotTest", "HEIC possible: ${PhotoFinisher.canMakeHeic}")
        assumeTrue(PhotoFinisher.canMakeHeic)
        app("heic", pro.copy(format = PhotoFormat.HEIC, look = Look(ColourProfile.VIVID))) {
            takePhoto()
            val uri = newest(photos)
            val resolver = instrumentation.targetContext.contentResolver
            Log.i("PerfectShotTest", "HEIC saved as ${resolver.getType(uri)}")
            assertEquals("image/heic", resolver.getType(uri))
            val saved = savedPicture()
            assertTrue("$saved", saved.isNotEmpty())
            val iso = resolver.openInputStream(uri)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, -1) }
            assertTrue("ISO was lost", iso > 0)
            // Read the way a gallery does, which applies the file's own rotation.
            val source = android.graphics.ImageDecoder.createSource(resolver, uri)
            val photo = android.graphics.ImageDecoder.decodeBitmap(source)
            assertTrue("Not upright: ${photo.width} x ${photo.height}", photo.height > photo.width)
        }
    }

    @Test
    fun toolsShowOnScreenButNeverInPhotos() = app("tools", pro) {
        takePhoto()
        val plain = savedPicture()
        tapOn(By.desc(Pattern.compile("Guides: .*")))
        for (tool in listOf("Histogram", "Zebra")) tapOn(By.desc(tool))
        tapOn(By.desc(Pattern.compile("Guides: .*")))
        Thread.sleep(2500)
        picture("l-zebra")
        tapOn(By.desc(Pattern.compile("Guides: .*")))
        tapOn(By.desc("Clipping"))
        picture("l-tools-panel")
        phone.findObject(By.desc("Grid Off")).parent.parent.swipe(androidx.test.uiautomator.Direction.UP, .8f)
        tapOn(By.desc("Peaking More"))
        tapOn(By.desc(Pattern.compile("Guides: .*")))
        Thread.sleep(3000)
        assertTrue(appears(By.desc("Histogram"), 10))
        picture("l-tools")
        takePhoto()
        val saved = savedPicture()
        val difference = gaps(plain, saved)
        Log.i("PerfectShotTest", "Tools: photo with tools on against one without $difference")
        assertTrue("Marks reached the photo: $difference", difference.middle() <= 6)
        tapOn(By.desc(Pattern.compile("Look: .*")))
        tapOn(By.desc("Look Vivid"))
        tapOn(By.desc("Adjust Shadows"))
        Thread.sleep(1500)
        picture("l-look-panel")
        assertEquals(Peaking.HIGH, SettingsStore.session!!.peaking)
    }

    /** Closing the screen at any moment, however awkward, must never crash the live effect. */
    @Test
    fun survivesOpeningAndClosingInAHurry() {
        SettingsStore.session = pro.copy(look = Look(ColourProfile.VIVID))
        for (pause in listOf(150L, 300L, 500L, 700L, 900L, 1200L, 1600L, 2200L)) {
            ActivityScenario.launch(MainActivity::class.java).use { Thread.sleep(pause) }
        }
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            repeat(5) {
                screen.recreate()
                Thread.sleep(400L + it * 350)
            }
            repeat(4) {
                tapOn(By.desc("Switch camera"))
                Thread.sleep(300L + it * 400)
            }
            assertTrue(appears(By.desc(Pattern.compile("Live picture.*"))))
            assertTrue("Never came back", appears(By.desc(Pattern.compile("ISO: \\d.*"))))
            takePhoto()
        }
    }
}
