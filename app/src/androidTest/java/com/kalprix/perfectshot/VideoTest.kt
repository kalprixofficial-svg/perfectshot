package com.kalprix.perfectshot

import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.ColourProfile
import com.kalprix.perfectshot.settings.Look
import com.kalprix.perfectshot.settings.SettingsStore
import com.kalprix.perfectshot.settings.VideoCodec
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks what is really inside recorded videos. Needs Android 14 or later. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class VideoTest : PhoneTest() {
    private val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    private val target get() = instrumentation.targetContext
    private val small = VideoSettings(size = VideoSize.HD)

    private fun starting(words: String) = By.desc(Pattern.compile("$words.*"))

    private fun app(name: String, settings: CameraSettings, use: () -> Unit) {
        SettingsStore.session = settings.copy(front = true, mode = CameraMode.VIDEO)
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                assertTrue(appears(By.desc("Record video")))
                Thread.sleep(6000)
                use()
            } catch (e: Throwable) {
                picture("failed-$name")
                throw e
            }
        }
    }

    private fun record(untilSecond: Int, meanwhile: () -> Unit = {}) {
        val before = count(videos)
        tapOn(By.desc("Record video"))
        assertTrue("Did not start", appears(By.desc(Pattern.compile("Recording 00:(0[$untilSecond-9]|[1-5]\\d)")), 90))
        meanwhile()
        tapOn(By.desc("Stop recording"))
        assertTrue("Did not stop", appears(By.desc("Record video"), 40))
        Thread.sleep(2000)
        assertEquals("Videos saved", before + 1, count(videos))
    }

    private fun track(): MediaFormat {
        val reader = MediaExtractor()
        reader.setDataSource(target, newest(videos), null)
        return (0 until reader.trackCount).map(reader::getTrackFormat)
            .first { it.getString(MediaFormat.KEY_MIME)!!.startsWith("video") }
    }

    private fun <T> newestVideo(use: (MediaMetadataRetriever) -> T): T {
        val info = MediaMetadataRetriever()
        info.setDataSource(target, newest(videos))
        return use(info).also { info.release() }
    }

    /** Bright spots that turn dark and bright again within a stripe's width, compared with their size. */
    private fun striped(image: android.graphics.Bitmap, top: Int, bottom: Int): Int {
        val reach = image.width / 12
        var found = 0
        for (x in 40 until image.width - reach - 40 step 15) for (y in top until bottom step 15) {
            val near = (0..reach step 3).map { Color.green(image.getPixel(x + it, y)) }
            if (near.first() > 150 && near.min() < 60 && near.last() > 150) found++
        }
        return found
    }

    private fun length() = newestVideo { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toInt() }

    @Test
    fun recordsTheChosenSizeAndCodec() {
        for (codec in VideoCodec.entries) {
            app("codec-${codec.name}", CameraSettings(pro = true, video = small.copy(codec = codec))) {
                tapOn(starting("Video: "))
                picture("v-panel-${codec.name}")
                phone.swipe(phone.displayWidth / 2, phone.displayHeight / 2, phone.displayWidth / 2, phone.displayHeight / 5, 40)
                assertTrue("No codec choice", appears(By.desc("Codec ${codec.label}"), 20))
                val offered = !phone.hasObject(By.text(Pattern.compile("This phone cannot record.*${codec.label}.*")))
                Log.i("PerfectShotTest", "${codec.label} button enabled: ${phone.findObject(By.desc("Codec ${codec.label}")).isEnabled}")
                picture("v-codec-${codec.name}")
                tapOn(starting("Video: "))
                record(3)
                val format = track()
                val mime = format.getString(MediaFormat.KEY_MIME)
                val shape = listOf(format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT)).sorted()
                Log.i("PerfectShotTest", "Video ${codec.label}: offered $offered, saved $mime $shape, ${length()} ms")
                assertEquals(listOf(720, 1280), shape)
                // A greyed-out codec must fall back to H.264, and an offered one must really be used.
                assertEquals(if (offered) codec.type else VideoCodec.H264.type, mime)
            }
        }
    }

    @Test
    fun pausedTimeIsLeftOut() = app("pause", CameraSettings(video = small)) {
        picture("v-simple")
        var wall = 0L
        record(3) {
            val start = System.currentTimeMillis()
            tapOn(By.desc("Pause recording"))
            assertTrue("Did not pause", appears(starting("Paused "), 15))
            picture("v-paused")
            Thread.sleep(8000)
            tapOn(By.desc("Resume recording"))
            assertTrue("Did not resume", appears(starting("Recording "), 15))
            wall = System.currentTimeMillis() - start
            Thread.sleep(2000)
        }
        val clock = length()
        Log.i("PerfectShotTest", "Video paused for about $wall ms, saved length $clock ms")
        assertTrue("$clock ms", clock > 3000)
        // Everything before the pause, plus a few seconds after it, but not the wait itself.
        val shown = phone.wait(androidx.test.uiautomator.Until.hasObject(By.desc("Record video")), 1000)
        assertTrue(shown)
        assertTrue("The pause was recorded: $clock", clock < 3000 + 9000 + wall - 6000)
    }

    @Test
    fun looksAreRecordedButToolsAreNot() = app(
        "look",
        CameraSettings(pro = true, video = small, look = Look(ColourProfile.MONO), zebra = 60, clipping = true),
    ) {
        picture("v-mono-live")
        val live = instrumentation.uiAutomation.takeScreenshot().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val shown = striped(live, live.height / 8, live.height / 2)
        Log.i("PerfectShotTest", "Video zebra on screen: $shown striped spots")
        assertTrue("Zebra is missing from the screen: $shown", shown > 100)
        record(3) {
            // Hand-set exposure must be reachable while recording.
            tapOn(starting("ISO: "))
            picture("v-recording-pro")
            assertTrue(appears(By.desc("ISO dial"), 10))
            tapOn(starting("ISO: "))
        }
        val frame = newestVideo { it.getFrameAtTime(1_500_000)!! }
        var colour = 0
        for (x in 40 until frame.width - 40 step 23) for (y in 40 until frame.height - 40 step 23) {
            val c = frame.getPixel(x, y)
            colour = maxOf(colour, maxOf(Color.red(c), Color.green(c), Color.blue(c)) - minOf(Color.red(c), Color.green(c), Color.blue(c)))
        }
        val striped = striped(frame, 40, frame.height - 40)
        Log.i("PerfectShotTest", "Video look: strongest colour $colour, striped spots $striped")
        assertTrue("Colour in a mono video: $colour", colour <= 12)
        assertTrue("Zebra stripes were recorded: $striped", striped < 40)
    }

    @Test
    fun stopsSafelyWhenTheBatteryIsEmpty() = app("battery", CameraSettings(video = small)) {
        val before = count(videos)
        try {
            tapOn(By.desc("Record video"))
            assertTrue(appears(By.desc(Pattern.compile("Recording 00:(0[3-9]|[1-5]\\d)")), 90))
            phone.executeShellCommand("dumpsys battery unplug")
            phone.executeShellCommand("dumpsys battery set level 2")
            assertTrue("Kept recording", appears(By.desc("Record video"), 30))
            assertTrue("No reason given", appears(By.text(Pattern.compile("The battery is almost empty.*")), 10))
            assertEquals(before + 1, count(videos))
            Thread.sleep(3000)
            tapOn(By.desc("Record video"))
            assertTrue("Started anyway", appears(By.text(Pattern.compile("The battery is too low.*")), 10))
            assertFalse(phone.hasObject(By.desc("Stop recording")))
        } finally {
            phone.executeShellCommand("dumpsys battery reset")
        }
    }
}
