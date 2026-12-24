package com.kalprix.perfectshot.audio

import com.kalprix.perfectshot.settings.SoundSettings
import com.kalprix.perfectshot.settings.SoundShape
import com.kalprix.perfectshot.settings.Strength
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundEngineTest {
    private val rate = 48_000
    private val seconds = 4
    private val frames = rate * seconds
    private val random = Random(1)

    private fun tone(hertz: Double, level: Double): (Int) -> Double = { level * sin(2 * PI * hertz * it / rate) }

    private fun run(
        tuning: SoundSettings, left: (Int) -> Double, right: (Int) -> Double = left,
        shape: SoundShape = SoundShape.STEREO, zoom: Float = 1f, block: () -> Int = { 1024 },
    ): Array<FloatArray> {
        val engine = SoundEngine(rate, 2, shape)
        engine.tuning = tuning
        engine.zoom = zoom
        val result = ArrayList<Short>()
        var at = 0
        while (at < frames) {
            val n = minOf(block(), frames - at)
            val input = ShortArray(n * 2) { i ->
                val v = if (i % 2 == 0) left(at + i / 2) else right(at + i / 2)
                (v * 32767).toInt().coerceIn(-32768, 32767).toShort()
            }
            val out = ShortArray(engine.room(n))
            val made = engine.run(input, n, out)
            for (i in 0 until made) result += out[i]
            at += n
        }
        val c = engine.channelsOut
        return Array(c) { ch -> FloatArray(result.size / c) { result[it * c + ch] / 32768f } }
    }

    /** Strength of one tone in the last two seconds. */
    private fun level(sound: FloatArray, hertz: Double): Double {
        var x = 0.0; var y = 0.0
        val from = sound.size - rate * 2
        for (i in from until sound.size) {
            x += sound[i] * cos(2 * PI * hertz * i / rate); y += sound[i] * sin(2 * PI * hertz * i / rate)
        }
        return 2 * sqrt(x * x + y * y) / (rate * 2)
    }

    private fun rms(s: FloatArray) = sqrt(s.drop(rate * 2).sumOf { it.toDouble() * it } / (s.size - rate * 2))

    @Test fun untouchedSoundIsExactAndInStep() {
        val a = tone(1000.0, .3)
        val out = run(SoundSettings(), a, tone(440.0, .2))
        assertTrue(frames - out[0].size in 0..1024)
        for (i in out[0].indices) assertEquals("at $i", a(i).toFloat(), out[0][i], .0002f)
    }

    @Test fun sizeOfPiecesMakesNoDifference() {
        val t = SoundSettings(wind = Strength.LOW, clean = Strength.LOW, voice = true, gain = 6)
        val whole = run(t, tone(500.0, .2))
        val pieces = run(t, tone(500.0, .2), block = { 1 + random.nextInt(3000) })
        for (i in 0 until minOf(whole[0].size, pieces[0].size)) assertEquals(whole[0][i], pieces[0][i], .0002f)
    }

    @Test fun windIsCutAndVoicesStay() {
        val both = { i: Int -> tone(50.0, .3)(i) + tone(1000.0, .2)(i) }
        for ((strength, cut) in listOf(Strength.LOW to 24, Strength.HIGH to 45)) {
            val out = run(SoundSettings(wind = strength), both)[0]
            assertTrue("$strength ${level(out, 50.0)}", toDb((level(out, 50.0) / .3).toFloat()) < -cut)
            assertEquals(.2, level(out, 1000.0), .01)
        }
    }

    @Test fun steadyNoiseDropsButSoundStays() {
        fun noise(): (Int) -> Double { val n = DoubleArray(frames) { random.nextGaussian() * .02 }; return { n[it] } }
        val plain = rms(run(SoundSettings(), noise())[0])
        val low = toDb((rms(run(SoundSettings(clean = Strength.LOW), noise())[0]) / plain).toFloat())
        val high = toDb((rms(run(SoundSettings(clean = Strength.HIGH), noise())[0]) / plain).toFloat())
        println("Noise: low $low dB, high $high dB")
        assertTrue("$low", low < -5); assertTrue("$high", high < -12)
        // Words come and go, unlike a fan.
        val n = noise()
        val words = { i: Int -> if ((i / 9600) % 2 == 0) tone(700.0, .25)(i) else 0.0 }
        val before = level(run(SoundSettings(), words)[0], 700.0)
        val after = level(run(SoundSettings(clean = Strength.HIGH), { words(it) + n(it) })[0], 700.0)
        println("Words: ${toDb((after / before).toFloat())} dB")
        assertTrue("$before $after", after > before * .75)
    }

    @Test fun gainIsExactAndNeverCrackles() {
        assertEquals(.2, level(run(SoundSettings(gain = 6), tone(1000.0, .1))[0], 1000.0), .003)
        assertEquals(.1, level(run(SoundSettings(gain = -12), tone(1000.0, .4))[0], 1000.0), .003)
        val loud = run(SoundSettings(gain = 24), tone(1000.0, .5))[0]
        assertTrue(loud.maxOf { abs(it) } <= .98f)
        // Hard clipping would add a strong third overtone.
        assertTrue("${level(loud, 3000.0)}", level(loud, 3000.0) < .03)
    }

    @Test fun shapesPickTheRightMicrophone() {
        val a = tone(400.0, .2); val b = tone(900.0, .2)
        val one = run(SoundSettings(), a, b, SoundShape.MIC_1); val two = run(SoundSettings(), a, b, SoundShape.MIC_2)
        val mono = run(SoundSettings(), a, b, SoundShape.MONO)
        assertEquals(1, one.size)
        assertEquals(.2, level(one[0], 400.0), .001); assertEquals(0.0, level(one[0], 900.0), .001)
        assertEquals(.2, level(two[0], 900.0), .001); assertEquals(0.0, level(two[0], 400.0), .001)
        assertEquals(.1, level(mono[0], 400.0), .001); assertEquals(.1, level(mono[0], 900.0), .001)
    }

    @Test fun zoomBringsWhatIsAheadCloser() {
        val ahead = tone(600.0, .1)
        val side = tone(1500.0, .1)
        val opposite = { i: Int -> -side(i) }
        val out = run(SoundSettings(zoom = true), { ahead(it) + side(it) }, { ahead(it) + opposite(it) }, zoom = 4f)[0]
        assertTrue(level(out, 600.0) > .25); assertTrue("${level(out, 1500.0)}", level(out, 1500.0) < .01)
        assertEquals(.1, level(run(SoundSettings(zoom = true), ahead, zoom = 1f)[0], 600.0), .002)
    }

    @Test fun voicesBecomeClearerAndMoreEven() {
        val t = SoundSettings(voice = true)
        fun rise(hz: Double, v: Double) = toDb((level(run(t, tone(hz, v))[0], hz) / v).toFloat())
        println("Voice: 3 kHz ${rise(3000.0, .02)}, 300 Hz ${rise(300.0, .02)}, loud ${rise(1000.0, .5)}")
        assertTrue(rise(3000.0, .02) > rise(300.0, .02) + 5)
        assertTrue(rise(1000.0, .02) > 3); assertTrue(rise(1000.0, .5) < 0)
    }

    @Test fun isFastEnough() {
        val t = SoundSettings(wind = Strength.HIGH, clean = Strength.HIGH, voice = true, zoom = true, gain = 6)
        run(t, tone(500.0, .1))
        val start = System.nanoTime()
        run(t, tone(500.0, .1))
        val ms = (System.nanoTime() - start) / 1e6
        println("$seconds s of sound took $ms ms")
        assertTrue("$ms", ms < seconds * 1000 / 4)
    }
}
