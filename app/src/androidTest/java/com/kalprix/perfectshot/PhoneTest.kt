package com.kalprix.perfectshot

import android.Manifest
import android.content.ContentUris
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import com.kalprix.perfectshot.camera.CameraController
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.SettingsStore
import java.io.File
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule

/** Shared ways of using the app on a virtual phone, the way a person would. */
abstract class PhoneTest {
    @get:Rule
    val permission: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val phone: UiDevice = UiDevice.getInstance(instrumentation)

    @Before
    fun startFresh() {
        // The live view never stops moving, so don't wait for the screen to be still.
        Configurator.getInstance().waitForIdleTimeout = 300
        SettingsStore.session = CameraSettings()
        CameraController.forgetManualValues()
        CameraController.testNoTips = true
    }

    protected fun picture(name: String) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            ?: instrumentation.targetContext.cacheDir.path
        instrumentation.uiAutomation.clearCache()
        phone.takeScreenshot(File(folder, "$name.png"))
        val scene = phone.findObject(By.desc(Pattern.compile("Scene: .*")))?.contentDescription
        val zoom = phone.findObject(By.desc(Pattern.compile(".*[Zz]oom.*")))?.contentDescription
        Log.i("PerfectShotTest", "$name: $scene | $zoom")
    }

    /** Waits for something to appear, always reading the screen afresh. */
    protected fun appears(what: BySelector, seconds: Int = 60): Boolean {
        val end = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < end) {
            instrumentation.uiAutomation.clearCache()
            if (phone.hasObject(what)) return true
            Thread.sleep(300)
        }
        return false
    }

    /** Slides the open panel up until something shows. */
    protected fun scrollTo(what: BySelector): Boolean {
        repeat(8) {
            if (appears(what, 2)) return true
            phone.swipe(phone.displayWidth / 2, phone.displayHeight / 2, phone.displayWidth / 2, phone.displayHeight * 3 / 10, 30)
        }
        return appears(what, 5)
    }

    protected fun tapOn(what: BySelector) {
        assertTrue("Not on screen: $what", appears(what, 30))
        phone.findObject(what).click()
        Thread.sleep(600)
    }

    protected fun zoomShown(): Float =
        phone.also { appears(By.desc(Pattern.compile("Automatic zoom, .*"))) }
            .findObject(By.desc(Pattern.compile("Automatic zoom, .*")))
            .contentDescription.removePrefix("Automatic zoom, ").removeSuffix("x").toFloat()

    protected fun count(album: Uri): Int = instrumentation.targetContext.contentResolver
        .query(album, arrayOf("_id"), null, null, null)!!.use { it.count }

    protected fun newest(album: Uri): Uri = instrumentation.targetContext.contentResolver
        .query(album, arrayOf("_id"), null, null, "_id DESC")!!.use {
            assertTrue("Nothing saved in $album", it.moveToFirst())
            ContentUris.withAppendedId(album, it.getLong(0))
        }

    protected fun takePhoto() {
        val album = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val before = count(album)
        tapOn(By.desc("Take photo"))
        val end = System.currentTimeMillis() + 30_000
        while (count(album) == before && System.currentTimeMillis() < end) Thread.sleep(200)
        assertEquals("Photos saved", before + 1, count(album))
        assertTrue(appears(By.desc("Open last photo"), 10))
        Thread.sleep(1000)
    }

    /** Width and height of the newest photo, the way a gallery shows it. */
    protected fun newestPhotoSize(): Pair<Int, Int> {
        val resolver = instrumentation.targetContext.contentResolver
        val uri = newest(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, size) }
        val turned = resolver.openInputStream(uri)!!.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
        } in 5..8
        return if (turned) size.outHeight to size.outWidth else size.outWidth to size.outHeight
    }
}
