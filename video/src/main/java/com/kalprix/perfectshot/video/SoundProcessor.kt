package com.kalprix.perfectshot.video

import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.video.AudioProcessor
import androidx.camera.video.ExperimentalAudioApi
import com.kalprix.perfectshot.audio.SoundDesk
import com.kalprix.perfectshot.audio.SoundEngine
import com.kalprix.perfectshot.settings.SoundShape
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Runs a recording's sound through the app's [SoundEngine] just before it is saved. */
@OptIn(ExperimentalAudioApi::class)
internal class SoundProcessor(private val desk: SoundDesk, private val shape: SoundShape) : AudioProcessor {
    private var engine: SoundEngine? = null
    private var input = ShortArray(0)
    private var output = ShortArray(0)
    private var ready: ByteBuffer = NOTHING
    private var at = 0L
    private var broken = false
    private var begunMs = 0L
    private var begunAt = 0L
    private val hurried = mutableSetOf<Int>()
    private var spentNs = 0L
    private var spentFrames = 0
    private var slowTimes = 0

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        Log.i("PerfectShot", "Sound arrives as $inputAudioFormat")
        if (inputAudioFormat.encoding != android.media.AudioFormat.ENCODING_PCM_16BIT) {
            engine = null
            return inputAudioFormat
        }
        val made = desk.newEngine(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, shape)
        engine = made
        at = 0
        broken = false
        desk.tooSlow = false
        desk.behindMs = 0
        begunMs = 0
        spentNs = 0
        spentFrames = 0
        slowTimes = 0
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, made.channelsOut)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val engine = engine
        if (engine == null) {
            ready = inputBuffer
            return
        }
        // Sound comes in small pieces, each needing its own turn, so this thread must not wait in line.
        val thread = Process.myTid()
        if (hurried.add(thread)) runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val sound = inputBuffer.asShortBuffer()
        val count = sound.remaining()
        if (input.size < count) input = ShortArray(count)
        sound.get(input, 0, count)
        inputBuffer.position(inputBuffer.limit())
        val frames = count / engine.channelsIn
        SoundDesk.replaceForTest(input, frames, engine.channelsIn, at)
        if (frames > 0 && begunMs == 0L) {
            begunMs = SystemClock.elapsedRealtime()
            begunAt = at
        }
        at += frames
        if (begunMs != 0L) {
            desk.behindMs = SystemClock.elapsedRealtime() - begunMs - (at - begunAt) * 1000 / engine.rate
        }
        val room = engine.room(frames)
        if (output.size < room) output = ShortArray(room)
        val start = System.nanoTime()
        val made = try {
            if (broken) plain(engine, frames) else engine.run(input, frames, output)
        } catch (e: RuntimeException) {
            // Plain sound is far better than none.
            Log.e("PerfectShot", "Sound processing failed, so the plain sound is kept", e)
            broken = true
            plain(engine, frames)
        }
        keepPace(System.nanoTime() - start, frames, engine)
        if (ready.capacity() < made * 2 || ready === NOTHING) {
            ready = ByteBuffer.allocateDirect(maxOf(made * 2, 8192)).order(ByteOrder.nativeOrder())
        }
        ready.clear()
        ready.asShortBuffer().put(output, 0, made)
        ready.limit(made * 2)
    }

    /** If this phone can't process sound as fast as it arrives, the end would be lost, so it stops trying. */
    private fun keepPace(tookNs: Long, frames: Int, engine: SoundEngine) {
        spentNs += tookNs
        spentFrames += frames
        if (spentFrames < engine.rate * 2) return
        val share = spentNs / (spentFrames * 1e9 / engine.rate)
        Log.i("PerfectShot", String.format(Locale.US, "Sound processing takes %.0f%% of the time there is", share * 100))
        // Twice in a row, as the first moments are always slower.
        slowTimes = if (share > 0.7) slowTimes + 1 else 0
        if (slowTimes >= 2 && !broken) {
            Log.w("PerfectShot", "Sound processing is too slow here, so the plain sound is kept")
            broken = true
            desk.tooSlow = true
        }
        spentNs = 0
        spentFrames = 0
    }

    private fun plain(engine: SoundEngine, frames: Int): Int {
        for (f in 0 until frames) for (c in 0 until engine.channelsOut) {
            output[f * engine.channelsOut + c] = input[f * engine.channelsIn + c]
        }
        return frames * engine.channelsOut
    }

    override fun getOutput(): ByteBuffer = if (ready.hasRemaining()) ready else NOTHING

    override fun flush() {
        begunMs = 0
        calmDown()
        engine?.clear()
        ready = NOTHING
    }

    /** These threads are shared with the rest of CameraX, so they go back to normal afterwards. */
    private fun calmDown() {
        for (thread in hurried) runCatching { Process.setThreadPriority(thread, Process.THREAD_PRIORITY_DEFAULT) }
        hurried.clear()
    }

    override fun reset() {
        calmDown()
        desk.done(engine)
        engine = null
        ready = NOTHING
    }

    private companion object {
        val NOTHING: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }
}
