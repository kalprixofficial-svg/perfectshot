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
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize
import java.util.regex.Pattern
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The special video modes. Needs Android 14 or later. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class ModesTest : PhoneTest() {
    private val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    private val small = VideoSettings(size = VideoSize.HD)

    private fun starting(words: String) = By.desc(Pattern.compile("$words.*"))

    private fun app(name: String, settings: CameraSettings, use: () -> Unit) {
        SettingsStore.session = settings.copy(front = true)
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                assertTrue(appears(By.desc(if (settings.mode == CameraMode.VIDEO) "Record video" else "Take photo")))
                Thread.sleep(6000)
                use()
            } catch (e: Throwable) {
                picture("failed-$name")
                throw e
            }
        }
    }

    private fun video(kind: VideoKind, pro: Boolean = false, speed: Int = 10) =
        CameraSettings(mode = CameraMode.VIDEO, pro = pro, video = small.copy(kind = kind, speed = speed))

    private fun record(seconds: Int, meanwhile: () -> Unit = {}) {
        val before = count(videos)
        tapOn(By.desc("Record video"))
        assertTrue("Did not start", appears(starting("Recording 00:"), 30))
        Thread.sleep(seconds * 1000L)
        meanwhile()
        tapOn(By.desc("Stop recording"))
        assertTrue("Did not stop", appears(By.desc("Record video"), 40))
        val end = System.currentTimeMillis() + 20_000
        while (count(videos) == before && System.currentTimeMillis() < end) Thread.sleep(300)
        assertEquals("Videos saved", before + 1, count(videos))
        Thread.sleep(1000)
    }

    private fun <T> newestVideo(use: (MediaMetadataRetriever) -> T): T {
        val info = MediaMetadataRetriever()
        info.setDataSource(instrumentation.targetContext, newest(videos))
        return use(info).also { info.release() }
    }

    private fun MediaMetadataRetriever.number(key: Int) = extractMetadata(key)?.toInt() ?: 0

    private fun frame(): Bitmap = newestVideo { Bitmap.createScaledBitmap(it.getFrameAtTime(500_000)!!, 45, 80, true) }

    private fun difference(a: Bitmap, b: Bitmap, mirrored: Boolean): Double {
        var sum = 0.0
        for (y in 0 until 80) for (x in 0 until 45) {
            sum += abs(Color.green(a.getPixel(x, y)) - Color.green(b.getPixel(if (mirrored) 44 - x else x, y)))
        }
        return sum / (80 * 45)
    }

    @Test
    fun timeLapseHasTheRightSpeedAndPicture() {
        var ordinary: Bitmap? = null
        app("ordinary", CameraSettings(mode = CameraMode.VIDEO, video = small)) {
            record(4)
            ordinary = frame()
        }
        app("lapse", video(VideoKind.TIME_LAPSE)) {
            var filmed = 0
            record(25) {
                val pill = phone.findObject(starting("Recording 00:")).contentDescription
                filmed = pill.takeLast(2).toInt()
                picture("m-lapse")
            }
            val length = newestVideo { it.number(MediaMetadataRetriever.METADATA_KEY_DURATION) }
            val sound = newestVideo { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) }
            val lapse = frame()
            val right = difference(ordinary!!, lapse, mirrored = false)
            val mirrored = difference(ordinary!!, lapse, mirrored = true)
            Log.i("PerfectShotTest", "Mode time-lapse: filmed at least $filmed s, video $length ms, sound $sound, difference $right, mirrored $mirrored, ${lapse.width}x${lapse.height}")
            assertTrue("$filmed s became $length ms", length in filmed * 90..(filmed + 8) * 115)
            assertEquals(null, sound)
            assertTrue("Picture differs: $right, as a mirror $mirrored", right < mirrored)
            assertTrue("Portrait", newestVideo { it.getFrameAtTime(0)!!.run { height > width } })
        }
    }

    @Test
    fun cinematicKeepsAFilmShutter() = app("cinematic", video(VideoKind.CINEMATIC, pro = true)) {
        Thread.sleep(8000)
        picture("m-cinematic")
        val shutter = phone.findObject(starting("Shutter: ")).contentDescription
        val iso = phone.findObject(starting("ISO: ")).contentDescription
        Log.i("PerfectShotTest", "Mode cinematic: $shutter, $iso")
        val part = Regex("1/(\\d+)").find(shutter)!!.groupValues[1].toInt()
        // Slower than 1/48 is never right, and faster only once ISO can go no lower.
        assertTrue(shutter, part >= 47)
        if (part > 50) assertEquals("ISO: 100", iso.substringBefore(','))
        record(5)
        assertFalse("Not obeyed", phone.hasObject(By.text(Pattern.compile(".*was not applied.*"))))
    }

    @Test
    fun impossibleModesAreGreyWithAReason() = app("modes", CameraSettings(mode = CameraMode.VIDEO, video = small)) {
        tapOn(starting("Video: "))
        picture("m-modes")
        assertTrue(appears(By.text(Pattern.compile("Slow motion.*(this lens|doesn't).*")), 10))
        phone.findObject(By.desc("Mode Slow motion")).click()
        Thread.sleep(2000)
        assertTrue("A grey button worked", appears(By.text("Ordinary video"), 5))
        tapOn(By.desc("Mode Hyperlapse"))
        assertTrue("Hyperlapse did not start", appears(starting("Video: Hyper"), 20))
        picture("m-hyper")
        tapOn(By.desc("Mode Action"))
        assertTrue("Action did not start", appears(starting("Video: Action"), 20))
        tapOn(starting("Video: "))
        record(4)
        assertTrue(newestVideo { it.number(MediaMetadataRetriever.METADATA_KEY_DURATION) } > 2000)
    }

    @Test
    fun longRecordingRestsTheScreen() = app("long", video(VideoKind.LONG)) {
        record(4) {
            assertTrue("Screen did not dim", appears(starting("Screen dimmed"), 60))
            picture("m-dimmed")
            tapOn(starting("Screen dimmed"))
            assertTrue("Did not wake", appears(By.desc("Stop recording"), 10))
        }
    }

    @Test
    fun aRestingPhoneIsNoticed() = app("tripod", CameraSettings(mode = CameraMode.PHOTO)) {
        assertTrue("Tripod not noticed", appears(By.text(Pattern.compile(".*Steady")), 30))
        picture("m-tripod")
        takePhoto()
    }
}
