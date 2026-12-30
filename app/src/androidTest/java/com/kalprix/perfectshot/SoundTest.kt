package com.kalprix.perfectshot

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.uiautomator.By
import com.kalprix.perfectshot.audio.SoundDesk
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.SettingsStore
import com.kalprix.perfectshot.settings.SoundSettings
import com.kalprix.perfectshot.settings.SoundShape
import com.kalprix.perfectshot.settings.Strength
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize
import java.util.regex.Pattern
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Feeds in a known sound and measures what is really in the saved video. Needs Android 14 or later. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class SoundTest : PhoneTest() {
    private val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    /** Deep rumble on both sides, a 1000 Hz tone on the left, and 2000 Hz on the right. */
    private val known = { at: Long, channel: Int ->
        val t = 2 * PI * at / 48_000
        (0.3 * sin(50 * t) + 0.1 * sin((if (channel == 0) 1000 else 2000) * t)).toFloat()
    }

    @After
    fun realSoundAgain() {
        SoundDesk.testSound = null
    }

    private fun app(name: String, sound: SoundSettings, use: () -> Unit) {
        SoundDesk.testSound = known
        SettingsStore.session = CameraSettings(
            front = true, mode = CameraMode.VIDEO, pro = true, video = VideoSettings(size = VideoSize.HD), sound = sound,
        )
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

    /** Returns whether the app warned that sound fell behind. */
    private fun record(meanwhile: () -> Unit = {}): Boolean {
        val before = count(videos)
        tapOn(By.desc("Record video"))
        assertTrue("Did not start", appears(By.desc(Pattern.compile("Recording 00:(0[4-9]|[1-5]\\d)")), 90))
        meanwhile()
        phone.findObject(By.desc("Stop recording")).click()
        val warned = appears(By.text(Pattern.compile("Video saved, but your phone was too busy.*")), 12)
        assertTrue("Did not stop", appears(By.desc("Record video"), 40))
        Thread.sleep(2000)
        assertEquals(before + 1, count(videos))
        return warned
    }

    private class Sound(val rate: Int, val sides: List<FloatArray>)

    private fun savedSound(warned: Boolean = false): Sound {
        val reader = MediaExtractor()
        reader.setDataSource(instrumentation.targetContext, newest(videos), null)
        val track = (0 until reader.trackCount).first { reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio") }
        val video = (0 until reader.trackCount).first { it != track }
        val lengths = listOf(track, video).map { reader.getTrackFormat(it).getLong(MediaFormat.KEY_DURATION) / 1000 }
        Log.i("PerfectShotTest", "Sound lasts ${lengths[0]} ms, picture ${lengths[1]} ms")
        // The virtual phone has no graphics chip, so in Pro it can be too slow for effects. Then the app must say so.
        assertTrue("Sound ${lengths[0]} ms, picture ${lengths[1]} ms, warned $warned", abs(lengths[0] - lengths[1]) < 1500 || warned)
        reader.selectTrack(track)
        val format = reader.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        val all = ArrayList<Short>()
        val info = MediaCodec.BufferInfo()
        var fed = false
        while (true) {
            if (!fed) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val n = reader.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, reader.sampleTime, 0)
                        reader.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o >= 0) {
                val part = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                while (part.hasRemaining()) all += part.get()
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        val out = codec.outputFormat
        codec.release()
        reader.release()
        val channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        return Sound(out.getInteger(MediaFormat.KEY_SAMPLE_RATE), List(channels) { c -> FloatArray(all.size / channels) { all[it * channels + c] / 32768f } })
    }

    /** Strongest reading of a tone over tenths of a second, so that a hiccup of the virtual phone doesn't spoil it. */
    private fun tone(sound: Sound, side: Int, hertz: Int): Double {
        val length = sound.rate / 10
        val data = sound.sides[side]
        val found = (3 until data.size / length - 1).map { part ->
            var x = 0.0
            var y = 0.0
            for (i in part * length until (part + 1) * length) {
                x += data[i] * cos(2 * PI * hertz * i / sound.rate)
                y += data[i] * sin(2 * PI * hertz * i / sound.rate)
            }
            2 * sqrt(x * x + y * y) / length
        }.sorted()
        assertTrue("Too little sound to measure: ${data.size}", found.isNotEmpty())
        return found[found.size / 2]
    }

    @Test
    fun soundControlsReachTheSavedVideo() = app("sound", SoundSettings(wind = Strength.HIGH, gain = 6)) {
        val warned = record { picture("a-recording") }
        val sound = savedSound(warned)
        val rumble = tone(sound, 0, 50)
        val left = tone(sound, 0, 1000)
        val right = tone(sound, sound.sides.size - 1, 2000)
        val wrong = tone(sound, 0, 2000)
        Log.i("PerfectShotTest", "Saved sound: ${sound.sides.size} channels at ${sound.rate}, rumble $rumble, left $left, right $right, leak $wrong")
        assertTrue("Rumble is still there: $rumble", rumble < 0.02)
        assertEquals("Stereo", 2, sound.sides.size)
        assertEquals("Full quality", 48_000, sound.rate)
        assertEquals("Gain +6 dB on the left", 0.2, left, 0.03)
        assertEquals("Gain +6 dB on the right", 0.2, right, 0.03)
        assertTrue("Sides are mixed: $wrong", wrong < 0.02)
    }

    @Test
    fun oneMicrophoneCanBeRecordedAlone() = app("one-mic", SoundSettings(shape = SoundShape.MIC_2)) {
        val warned = record()
        val sound = savedSound(warned)
        val own = tone(sound, 0, 2000)
        val other = tone(sound, 0, 1000)
        val rumble = tone(sound, 0, 50)
        Log.i("PerfectShotTest", "Mic 2 only: ${sound.sides.size} channels, own $own, other $other, rumble $rumble")
        assertEquals(1, sound.sides.size)
        assertEquals(0.1, own, 0.02)
        assertTrue("$other", other < 0.01)
        assertEquals("Untouched rumble", 0.3, rumble, 0.05)
    }

    @Test
    fun ordinaryProSoundIsCompleteOrSaysSo() = app("plain", SoundSettings()) {
        val warned = record()
        // On the slow virtual phone Pro can lose the end of the sound. The app must never hide that.
        Log.i("PerfectShotTest", "Pro sound without effects: warned $warned")
        val sound = savedSound(warned)
        assertEquals("Stereo", 2, sound.sides.size)
        assertEquals("Full quality", 48_000, sound.rate)
    }

    @Test
    fun panelShowsTheLevelAndWhatIsMissing() = app("panel", SoundSettings()) {
        tapOn(By.desc(Pattern.compile("Sound: .*")))
        assertTrue("No level", appears(By.desc(Pattern.compile("Sound level: -\\d+ dB")), 20))
        val shown = phone.findObject(By.desc(Pattern.compile("Sound level: -\\d+ dB"))).contentDescription.filter { it.isDigit() }.toInt()
        Log.i("PerfectShotTest", "Level shown: -$shown dB")
        // The known sound peaks at 0.4, which is -8 dB.
        assertTrue("-$shown dB", abs(shown - 8) <= 2)
        picture("a-panel")
        tapOn(By.desc("Wind reduction High"))
        assertTrue("Wind reduction didn't change the level", appears(By.desc(Pattern.compile("Sound level: -(19|2\\d) dB")), 20))
        phone.swipe(phone.displayWidth / 2, phone.displayHeight / 2, phone.displayWidth / 2, phone.displayHeight / 5, 40)
        assertTrue(appears(By.text(Pattern.compile("Using: Phone.*Not connected:.*USB.*")), 20))
        picture("a-panel-lower")
        // Closing the panel must let go of the microphone.
        tapOn(By.desc(Pattern.compile("Sound: .*")))
        Thread.sleep(1500)
        val audio = instrumentation.targetContext.getSystemService(android.media.AudioManager::class.java)
        assertFalse("Still listening", audio.activeRecordingConfigurations.isNotEmpty())
    }
}
