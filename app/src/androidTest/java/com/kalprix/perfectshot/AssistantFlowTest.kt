package com.kalprix.perfectshot

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.media.ExifInterface
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.camera.SceneAnalyzer
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.SettingsStore
import java.util.regex.Pattern
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the assistant the way a person would. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class AssistantFlowTest : PhoneTest() {
    private val photos = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    private fun starting(words: String) = By.desc(Pattern.compile("$words.*"))

    private fun app(name: String, settings: CameraSettings, use: () -> Unit) {
        SettingsStore.session = settings
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                assertTrue(appears(By.desc("AI Assistant")))
                Thread.sleep(3000)
                use()
            } catch (e: Throwable) {
                picture("failed-assistant-$name")
                throw e
            }
        }
    }

    /** A grey picture with a real face, its middle at [x] and [y] as fractions. */
    private fun faceAt(x: Float, y: Float) {
        val portrait = instrumentation.context.assets.open("person.jpg").use(BitmapFactory::decodeStream)
        SceneAnalyzer.testPicture = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888).also {
            val left = x * 480 - 114
            val top = y * 640 - 60
            Canvas(it).apply {
                drawColor(Color.GRAY)
                drawBitmap(portrait, null, RectF(left, top, left + 260, top + 260), null)
            }
        }
    }

    @After
    fun clear() {
        SceneAnalyzer.testPicture = null
    }

    @Test
    fun aGoalSetsTheCameraAndCanBeUndone() = app("goal", CameraSettings(front = true)) {
        tapOn(By.desc("AI Assistant"))
        picture("40-assistant")
        assertTrue(appears(starting("Describe the photo you want"), 5))
        phone.findObject(starting("Describe the photo you want")).click()
        phone.executeShellCommand("input text 'freeze%smotion'")
        Thread.sleep(800)
        picture("41-typed")
        phone.pressEnter()
        assertTrue("Freeze motion was not applied", appears(By.text("Freeze motion: what changed"), 20))
        picture("42-goal-applied")
        phone.pressBack()
        assertTrue("Not in Professional Mode", appears(By.desc("Switch to Simple Mode"), 20))
        Thread.sleep(4000)
        assertFalse("The camera ignored the shutter", phone.hasObject(By.text(Pattern.compile(".*not applied.*"))))
        takePhoto()
        val exposure = instrumentation.targetContext.contentResolver.openInputStream(newest(photos))!!
            .use { ExifInterface(it).getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0) }
        Log.i("PerfectShotTest", "Freeze motion used $exposure s")
        assertTrue("Exposure $exposure s", exposure > 0 && exposure <= 1 / 240.0)

        tapOn(By.desc("AI Assistant"))
        tapOn(By.desc("Undo Freeze motion"))
        phone.pressBack()
        assertTrue("Not back in Simple Mode", appears(By.desc("Switch to Professional Mode"), 20))
        takePhoto()
    }

    @Test
    fun presetsSwitchModesAndReturnToAuto() = app("preset", CameraSettings(front = true)) {
        tapOn(By.desc("AI Assistant"))
        assertTrue(scrollTo(By.desc("Landscape preset")))
        tapOn(By.desc("Landscape preset"))
        assertTrue("No picture", appears(starting("White balance|Shutter: "), 30))
        picture("43-landscape")
        phone.pressBack()
        takePhoto()

        tapOn(By.desc("AI Assistant"))
        assertTrue(scrollTo(By.desc("Low-Light Video preset")))
        tapOn(By.desc("Low-Light Video preset"))
        phone.pressBack()
        assertTrue("Not in Video", appears(By.desc("Record video"), 20))
        Thread.sleep(4000)
        picture("44-low-light-video")
        val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val before = count(videos)
        tapOn(By.desc("Record video"))
        assertTrue(appears(By.desc("Stop recording"), 20))
        Thread.sleep(5000)
        tapOn(By.desc("Stop recording"))
        val end = System.currentTimeMillis() + 30_000
        while (count(videos) == before && System.currentTimeMillis() < end) Thread.sleep(300)
        assertEquals(before + 1, count(videos))

        Thread.sleep(2000)
        tapOn(By.desc("AI Assistant"))
        assertTrue("Nothing to return to automatic", scrollTo(By.desc("Return to Auto")))
        tapOn(By.desc("Return to Auto"))
        Thread.sleep(1500)
        assertFalse("Settings are still set by hand", phone.hasObject(By.desc("Return to Auto")))
    }

    @Test
    fun aTipShowsHowToFrameAndCanBeDismissed() {
        CameraController.testNoTips = false
        faceAt(0.14f, 0.4f)
        app("tip", CameraSettings()) {
            assertTrue("No tip", appears(starting("Tip: Aim a little left"), 40))
            assertTrue("No arrow", appears(By.desc("Point the phone left"), 3))
            picture("45-framing-tip")
            tapOn(By.desc("Dismiss tip"))
            Thread.sleep(6000)
            assertFalse("The tip came back", phone.hasObject(starting("Tip: Aim a little left")))
            // Well placed: nothing to say about framing.
            faceAt(0.5f, 0.4f)
            Thread.sleep(5000)
            assertFalse(phone.hasObject(starting("Point the phone")))
            picture("46-well-framed")
        }
    }

    @Test
    fun autoCaptureTakesOnePhotoOfOnePose() {
        faceAt(0.5f, 0.4f)
        app("auto-capture", CameraSettings()) {
            assertTrue(appears(starting("Scene: Person"), 40))
            val before = count(photos)
            tapOn(By.desc("AI Assistant"))
            assertTrue(scrollTo(By.desc("Auto-capture")))
            tapOn(By.desc("Auto-capture"))
            phone.pressBack()
            val end = System.currentTimeMillis() + 60_000
            while (count(photos) == before && System.currentTimeMillis() < end) Thread.sleep(300)
            assertEquals("No automatic photo", before + 1, count(photos))
            Thread.sleep(12_000)
            assertEquals("The same pose was taken again", before + 1, count(photos))
            // Last, because the screenshot itself is counted as a picture.
            picture("47-auto-capture")
        }
    }
}
