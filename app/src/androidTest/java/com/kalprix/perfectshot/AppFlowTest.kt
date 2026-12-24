package com.kalprix.perfectshot

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.kalprix.perfectshot.camera.SceneAnalyzer
import java.io.File
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Needs Android 14 or later. Opens the real app on a virtual phone and uses it the way a person would. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class AppFlowTest {
    @get:Rule
    val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val phone = UiDevice.getInstance(instrumentation)

    private fun picture(name: String) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            ?: instrumentation.targetContext.cacheDir.path
        instrumentation.uiAutomation.clearCache()
        phone.takeScreenshot(File(folder, "$name.png"))
        val scene = phone.findObject(By.desc(Pattern.compile("Scene: .*")))?.contentDescription
        val zoom = phone.findObject(By.desc(Pattern.compile(".*[Zz]oom.*")))?.contentDescription
        Log.i("PerfectShotTest", "$name: $scene | $zoom")
    }

    /** Waits for something to appear, always reading the screen afresh. */
    private fun appears(what: BySelector, seconds: Int = 60): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < end) {
            instrumentation.uiAutomation.clearCache()
            if (phone.hasObject(what)) return true
            Thread.sleep(300)
        }
        return false
    }

    private fun zoomShown(): Float =
        phone.also { appears(By.desc(Pattern.compile("Automatic zoom, .*"))) }
            .findObject(By.desc(Pattern.compile("Automatic zoom, .*")))
            .contentDescription.removePrefix("Automatic zoom, ").removeSuffix("x").toFloat()

    private fun photosSaved(): Int = instrumentation.targetContext.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf("_id"), null, null, null,
    )!!.use { it.count }

    private fun takePhoto() {
        val before = photosSaved()
        phone.findObject(By.desc("Take photo")).click()
        val end = System.currentTimeMillis() + 30_000
        while (photosSaved() == before && System.currentTimeMillis() < end) Thread.sleep(200)
        assertEquals(before + 1, photosSaved())
        assertTrue(phone.wait(Until.hasObject(By.desc("Open last photo")), 10_000))
    }

    @Test
    fun wholeAppWorks() {
        // The live view never stops moving, so don't wait for the screen to be still.
        Configurator.getInstance().waitForIdleTimeout = 300
        try {
            useTheApp()
        } catch (e: Throwable) {
            picture("failed")
            Log.e("PerfectShotTest", "App test failed", e)
            throw e
        }
    }

    private fun useTheApp() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(phone.wait(Until.hasObject(By.desc("Take photo")), 60_000))
            Thread.sleep(8000)
            picture("1-live")
            takePhoto()
            picture("2-after-photo")

            phone.click(phone.displayWidth / 2, phone.displayHeight / 3)
            Thread.sleep(500)
            picture("3-tapped")

            phone.findObject(By.desc("Switch camera"))?.let { button ->
                button.click()
                Thread.sleep(5000)
                picture("4-front")
                takePhoto()
                phone.findObject(By.desc("Switch camera")).click()
                Thread.sleep(4000)
            }

            phone.pressHome()
            Thread.sleep(2000)
            phone.executeShellCommand("am start -n com.kalprix.perfectshot/.MainActivity")
            assertNotNull(phone.wait(Until.findObject(By.desc("Take photo")), 10_000))
            Thread.sleep(5000)
            picture("5-returned")
            takePhoto()
        }
    }

    /** Swaps a portrait into the live detection, then checks the app reacts on screen. */
    @Test
    fun followsAPersonInTheLiveView() {
        Configurator.getInstance().waitForIdleTimeout = 300
        val portrait = instrumentation.context.assets.open("person.jpg").use(BitmapFactory::decodeStream)
        val upright = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888)
        // Puts the face at 50% across and 40% down, about 15% of the picture wide.
        Canvas(upright).apply {
            drawColor(Color.GRAY)
            drawBitmap(portrait, null, RectF(126f, 196f, 386f, 456f), null)
        }
        SceneAnalyzer.testPicture = upright
        try {
            ActivityScenario.launch(MainActivity::class.java).use { app ->
                val found = appears(By.desc("Scene: Person"))
                picture("6-person-found")
                assertTrue("Person not recognised live", found)
                val cameras = instrumentation.targetContext.getSystemService(CameraManager::class.java)
                val zooms = cameras.cameraIdList.associate { id ->
                    val info = cameras.getCameraCharacteristics(id)
                    info.get(CameraCharacteristics.LENS_FACING) to
                        (info.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
                }
                Log.i("PerfectShotTest", "max zoom by facing (0 front, 1 back): $zooms")
                if ((zooms[1] ?: 1f) < 2f) {
                    phone.findObject(By.desc("Switch camera")).click()
                    assertTrue(appears(By.desc("Scene: Person")))
                }
                val zoomed = Pattern.compile("Automatic zoom, (1\\.[2-9]|[2-9]\\.\\d)x")
                assertTrue("Did not zoom", appears(By.desc(zoomed)))
                picture("7-person-zoomed")

                // This subject never looks any bigger, so only the digital limit can stop the
                // zoom. The virtual front camera has lenses at 1x and 1.6x, so that is 3.2x.
                Thread.sleep(25_000)
                val settled = zoomShown()
                assertTrue("Zoomed to $settled", settled in 1.9f..3.3f)
                Thread.sleep(6000)
                assertEquals("Kept zooming", settled, zoomShown(), 0.01f)

                SceneAnalyzer.testPicture = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888)
                assertTrue("Did not zoom back out", appears(By.desc("Automatic zoom, 1.0x")))
                picture("8-person-left")

                // Restart the camera again and again while detection is busy.
                SceneAnalyzer.testPicture = upright
                repeat(6) {
                    phone.wait(Until.findObject(By.desc("Switch camera")), 20_000).click()
                    Thread.sleep(1500)
                }
                repeat(4) {
                    app.recreate()
                    Thread.sleep(1500)
                }
                assertTrue("Did not survive restarts", appears(By.desc("Scene: Person")))
                picture("9-after-restarts")
            }
        } catch (e: Throwable) {
            picture("failed-person")
            throw e
        } finally {
            SceneAnalyzer.testPicture = null
        }
    }

    @Test
    fun deviceReportAndLiveCheckWork() {
        Configurator.getInstance().waitForIdleTimeout = 300
        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(appears(By.desc(Pattern.compile("Scene: .*"))))
            Thread.sleep(3000)
            phone.findObject(By.desc(Pattern.compile("Scene: .*"))).longClick()
            assertTrue("Report did not open", appears(By.text("Summary")))
            picture("report-1")
            phone.findObject(By.text("Run live check")).click()
            assertTrue("Check did not finish", appears(By.text(Pattern.compile("Live check finished.*")), 180))
            picture("report-2")
            assertTrue(appears(By.text("Manual ISO")))
            phone.findObject(By.text("Copy report")).click()
            phone.pressBack()
            assertTrue("Camera did not come back", appears(By.desc("Take photo")))
            Thread.sleep(3000)
            picture("report-3-back")
            takePhoto()
        }
    }
}
