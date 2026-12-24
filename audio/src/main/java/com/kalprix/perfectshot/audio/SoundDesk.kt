package com.kalprix.perfectshot.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.kalprix.perfectshot.settings.SoundSettings
import com.kalprix.perfectshot.settings.SoundShape

/** Joins the sound controls on the screen to whichever engine is running: a recording's, or the meter's. */
class SoundDesk {
    @Volatile private var engine: SoundEngine? = null
    @Volatile private var listener: Listener? = null

    @Volatile var tuning = SoundSettings()
        set(value) {
            field = value
            engine?.tuning = value
        }
    /** The last recording gave up on processing, because this phone was too slow for it. */
    @Volatile var tooSlow = false
    /** How far the processed sound is behind the picture. */
    @Volatile var behindMs = 0L
    @Volatile var zoom = 1f
        set(value) {
            field = value
            engine?.zoom = value
        }

    /** Channels the microphone really gives, or null while nothing is listening. */
    val channelsIn: Int? get() = engine?.channelsIn

    fun level(): SoundLevel? = engine?.level()

    fun newEngine(rate: Int, channels: Int, shape: SoundShape) = SoundEngine(rate, channels, shape).also {
        it.tuning = tuning
        it.zoom = zoom
        engine = it
    }

    fun done(which: SoundEngine?) {
        if (engine === which) engine = null
    }

    /** Listens without recording, so that the level can be set beforehand. Nothing is kept. */
    fun listen(source: Int) {
        stopListening()
        listener = Listener(source).also(Thread::start)
    }

    fun stopListening() {
        listener?.end()
        listener = null
    }

    private inner class Listener(private val source: Int) : Thread("sound-meter") {
        @Volatile private var going = true

        fun end() {
            going = false
            // The recording needs the microphone next, so this one lets go of it first.
            join(600)
        }

        @SuppressLint("MissingPermission") // Only started once the microphone has been allowed.
        override fun run() {
            for (channels in 2 downTo 1) {
                if (!going || listen(channels)) return
            }
            Log.w("PerfectShot", "The level meter can't listen")
        }

        @SuppressLint("MissingPermission")
        private fun listen(channels: Int): Boolean {
            val layout = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            var record: AudioRecord? = null
            var mine: SoundEngine? = null
            try {
                val least = AudioRecord.getMinBufferSize(RATE, layout, AudioFormat.ENCODING_PCM_16BIT)
                if (least <= 0) return false
                record = AudioRecord(source, RATE, layout, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, 8192) * 2)
                if (record.state != AudioRecord.STATE_INITIALIZED) return false
                record.startRecording()
                val made = newEngine(RATE, channels, tuning.shape)
                mine = made
                val sound = ShortArray(1024 * channels)
                val spare = ShortArray(made.room(1024))
                var at = 0L
                while (going) {
                    val got = record.read(sound, 0, sound.size)
                    if (got <= 0) break
                    replaceForTest(sound, got / channels, channels, at)
                    at += got / channels
                    made.run(sound, got / channels, spare)
                }
                return true
            } catch (e: RuntimeException) {
                Log.w("PerfectShot", "The level meter stopped", e)
                return false
            } finally {
                done(mine)
                runCatching { record?.stop() }
                record?.release()
            }
        }
    }

    companion object {
        private const val RATE = 48_000

        /** Automated tests put a known sound here: moment and channel in, -1 to 1 out. */
        @VisibleForTesting
        @Volatile
        var testSound: ((Long, Int) -> Float)? = null

        fun replaceForTest(sound: ShortArray, frames: Int, channels: Int, from: Long) {
            val test = testSound ?: return
            for (f in 0 until frames) for (c in 0 until channels) {
                sound[f * channels + c] = (test(from + f, c) * 32767).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
    }
}
