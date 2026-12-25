package com.kalprix.perfectshot

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.SettingsStore
import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.sqrt
import com.kalprix.perfectshot.camera.CameraController
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Films while the build server really moves the virtual phone, see .github/phone/sway.py. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class MotionVideoTest : PhoneTest() {
    private val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    private fun pose(name: String) {
        phone.executeShellCommand("setprop debug.pose $name")
        Thread.sleep(1500)
    }

    /** Measured on the virtual phone: its camera reports a far wider lens than it draws with. */
    @Before
    fun knowTheVirtualCamera() {
        CameraController.testLens = 0.733f
        CameraController.testDelayNs = 40_000_000L
    }

    @After
    fun holdStill() {
        CameraController.testLens = null
        CameraController.testDelayNs = 0
        pose("still")
    }

    /** Frames of a video made in this pose, each [WIDE] pixels wide and in grey. */
    private fun film(name: String, pose: String, kind: VideoKind, horizon: Boolean): List<Bitmap> {
        pose(pose)
        SettingsStore.session = CameraSettings(
            mode = CameraMode.VIDEO, video = VideoSettings(size = VideoSize.HD, steady = Steady.OFF, kind = kind, horizon = horizon),
        )
        val before = count(videos)
        ActivityScenario.launch(MainActivity::class.java).use {
            assertTrue(appears(By.desc("Record video")))
            Thread.sleep(6000)
            picture("move-$name")
            tapOn(By.desc("Record video"))
            assertTrue("Did not start", appears(By.desc(Pattern.compile("Recording 00:.*")), 40))
            Thread.sleep(9000)
            tapOn(By.desc("Stop recording"))
            assertTrue("Did not stop", appears(By.desc("Record video"), 40))
            Thread.sleep(2000)
        }
        assertTrue("Not saved", count(videos) == before + 1)
        val info = MediaMetadataRetriever()
        info.setDataSource(instrumentation.targetContext, newest(videos))
        val ms = info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        val frames = (1500L until ms - 500 step 130).mapNotNull { at ->
            info.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { Bitmap.createScaledBitmap(it, WIDE, WIDE * it.height / it.width, true) }
        }
        info.release()
        Log.i("PerfectShotTest", "Motion $name: $ms ms, ${frames.size} frames looked at")
        return frames
    }

    // The television in the virtual room plays a moving pattern, so only the furniture below it counts.

    /** How far sideways the picture has moved compared with [first], found by sliding one over the other. */
    private fun shift(first: Bitmap, now: Bitmap): Int = (-60..60).minBy { by ->
        var sum = 0.0
        var n = 0
        for (y in first.height * 58 / 100 until first.height * 96 / 100 step 5) for (x in 64 until WIDE - 64 step 3) {
            sum += abs(Color.green(first.getPixel(x, y)) - Color.green(now.getPixel(x + by, y)))
            n++
        }
        sum / n
    }

    /** Typical distance from the middle position, in shares of the picture's width. */
    private fun wander(frames: List<Bitmap>): Double {
        val at = frames.map { shift(frames.first(), it).toDouble() / WIDE }
        val middle = at.average()
        return sqrt(at.sumOf { (it - middle) * (it - middle) } / at.size)
    }

    @Test
    fun actionRemovesMostOfARealSway() {
        val still = wander(film("still", "still", VideoKind.STANDARD, false))
        val plain = wander(film("sway-plain", "sway", VideoKind.STANDARD, false))
        val action = wander(film("sway-action", "sway", VideoKind.ACTION, false)) / 1.4
        Log.i("PerfectShotTest", "Motion wander: still $still, plain $plain, action $action")
        assertTrue("The phone never moved: $plain", plain > 0.015)
        assertTrue("Action left $action of $plain", action < plain * 0.6)
    }

    /** Compared at the best fit, as the virtual phone turns about a point beside its camera. */
    private fun difference(a: Bitmap, b: Bitmap): Double =
        (-30..30 step 3).minOf { dx -> (-30..30 step 3).minOf { dy -> difference(a, b, dx, dy) } }

    private fun difference(a: Bitmap, b: Bitmap, dx: Int, dy: Int): Double {
        var sum = 0.0
        var n = 0
        for (y in a.height * 58 / 100 until a.height - 40 step 5) for (x in 40 until WIDE - 40 step 6) {
            sum += abs(Color.green(a.getPixel(x, y)) - Color.green(b.getPixel(x + dx, y + dy)))
            n++
        }
        return sum / n
    }

    /** The middle of a picture, as horizon lock would crop it. */
    private fun middle(a: Bitmap): Bitmap {
        val w = (a.width / 1.65).toInt()
        val h = (a.height / 1.65).toInt()
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(a, (a.width - w) / 2, (a.height - h) / 2, w, h), a.width, a.height, true)
    }

    @Test
    fun horizonLockUndoesARealTilt() {
        val level = film("level", "still", VideoKind.STANDARD, true).last()
        val tilted = middle(film("tilt-plain", "tilt", VideoKind.STANDARD, false).last())
        val locked = film("tilt-locked", "tilt", VideoKind.STANDARD, true).last()
        val without = difference(level, tilted)
        val with = difference(level, locked)
        Log.i("PerfectShotTest", "Motion horizon: without lock $without, with lock $with")
        assertTrue("The phone never tilted: $without", without > 5)
        assertTrue("Lock left $with of $without", with < without * 0.6)
    }

    private companion object { const val WIDE = 360 }
}
