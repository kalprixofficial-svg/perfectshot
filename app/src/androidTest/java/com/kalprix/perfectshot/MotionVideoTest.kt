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
        // The virtual camera's frames are late by an amount that changes with how busy the computer is.
        val action = listOf(0, 50, 100, 150).associateWith { ms ->
            CameraController.testDelayNs = ms * 1_000_000L
            wander(film("sway-action", "sway", VideoKind.ACTION, false)) / 1.4
        }
        // Badly wrong timing must make it worse, or the measurement means nothing.
        CameraController.testDelayNs = -300_000_000L
        val wrong = wander(film("sway-wrong", "sway", VideoKind.ACTION, false)) / 1.4
        Log.i("PerfectShotTest", "Motion wander: still $still, plain $plain, action by delay $action, wrong timing $wrong")
        assertTrue("The phone never moved: $plain", plain > 0.015)
        assertTrue("Action left $action of $plain", action.values.min() < plain * 0.65)
        assertTrue("Wrong timing made no difference: $wrong", wrong > action.values.min() * 1.3)
    }

    /** How many degrees [now] must be turned to match [level], trying small offsets as well. */
    private fun turnTo(level: Bitmap, now: Bitmap): Int {
        val w = level.width
        val h = level.height
        val wanted = IntArray(w * h).also { level.getPixels(it, 0, w, 0, 0, w, h) }
        return (-20..20).minBy { degrees ->
            val turned = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(turned).drawBitmap(
                now, android.graphics.Matrix().apply { setRotate(degrees.toFloat(), w / 2f, h / 2f) }, null,
            )
            val got = IntArray(w * h).also { turned.getPixels(it, 0, w, 0, 0, w, h) }
            (-48..48 step 6).minOf { dy ->
                (-48..48 step 6).minOf { dx ->
                    var sum = 0L
                    // Keeps clear of the television above and the corners that turning leaves empty.
                    for (y in h * 60 / 100 until h * 82 / 100 step 6) for (x in 95 until w - 95 step 6) {
                        sum += abs(Color.green(wanted[y * w + x]) - Color.green(got[(y + dy) * w + x + dx]))
                    }
                    sum
                }
            }
        }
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
        val tilted = turnTo(level, middle(film("tilt-plain", "tilt", VideoKind.STANDARD, false).last()))
        val locked = turnTo(level, film("tilt-locked", "tilt", VideoKind.STANDARD, true).last())
        Log.i("PerfectShotTest", "Motion horizon: tilted by $tilted degrees without the lock, $locked with it")
        // This way of measuring reads the true 12 degrees as anything from 12 to 15.
        assertTrue("The phone never tilted: $tilted", abs(tilted) in 9..16)
        assertTrue("Still tilted by $locked", abs(locked) <= 4)
    }

    private companion object { const val WIDE = 360 }
}
