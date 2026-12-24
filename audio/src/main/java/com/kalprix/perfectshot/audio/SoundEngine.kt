package com.kalprix.perfectshot.audio

import com.kalprix.perfectshot.settings.SoundSettings
import com.kalprix.perfectshot.settings.SoundShape
import com.kalprix.perfectshot.settings.Strength
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max

/** How loud each side is right now, from 0 to 1. */
data class SoundLevel(
    val left: Float = 0f,
    val right: Float = 0f,
    /** The microphone itself was overloaded, which turning the gain down can't mend. */
    val overloaded: Boolean = false,
    val stereo: Boolean = false,
)

/**
 * Everything done to the sound, one stretch at a time. The same number of moments comes out as
 * goes in, in the same order, though up to a fiftieth of a second later.
 */
class SoundEngine(private val rate: Int, val channelsIn: Int, shape: SoundShape) {
    /** Mic 1 and Mic 2 exist only when the phone really gives two channels. */
    private val shape = if (channelsIn >= 2) shape else SoundShape.MONO
    val channelsOut = if (channelsIn >= 2 && shape == SoundShape.STEREO) 2 else 1

    @Volatile var tuning = SoundSettings()
    /** The picture's zoom, which the sound can follow. */
    @Volatile var zoom = 1f

    private val limiter = Limiter(rate)
    private val leveller = Leveller(rate)
    private val denoiser = Denoiser(channelsOut, rate)
    private var wind = Strength.OFF
    private var windCut = windFilters(Strength.OFF)
    private val clarity = List(channelsOut) {
        listOf(
            Biquad.highPass(85.0, rate, 0.707),
            Biquad.peak(300.0, rate, 1.0, -2.5),
            Biquad.peak(3000.0, rate, 0.9, 4.5),
        )
    }
    private var gain = 1f
    private var closeness = 0f
    private val glide = 1f / (0.05f * rate)
    private val now = FloatArray(2)

    private var peakLeft = 0f
    private var peakRight = 0f
    private var over = false

    private fun windFilters(strength: Strength): List<List<Biquad>> = List(channelsOut) {
        when (strength) {
            Strength.OFF -> emptyList()
            // Two stages make a steep edge, so voices keep their body.
            Strength.LOW -> listOf(Biquad.highPass(110.0, rate, 0.541), Biquad.highPass(110.0, rate, 1.307))
            Strength.HIGH -> listOf(Biquad.highPass(220.0, rate, 0.541), Biquad.highPass(220.0, rate, 1.307))
        }
    }

    fun clear() {
        denoiser.clear()
        peakLeft = 0f
        peakRight = 0f
        over = false
    }

    /** Reads [frames] moments from [input], and gives finished samples to [out]. Returns how many. */
    fun run(input: ShortArray, frames: Int, out: ShortArray): Int {
        val tuning = tuning
        if (tuning.wind != wind) {
            wind = tuning.wind
            windCut = windFilters(wind)
        }
        denoiser.amount = tuning.clean.ordinal
        val gainWanted = fromDb(tuning.gain.toFloat())
        val closenessWanted = if (tuning.zoom) (log2(max(1f, zoom)) / 2f).coerceIn(0f, 1f) else 0f
        var written = 0
        for (f in 0 until frames) {
            val a = input[f * channelsIn] / 32768f
            val b = if (channelsIn >= 2) input[f * channelsIn + 1] / 32768f else a
            if (abs(a) > 0.995f || abs(b) > 0.995f) over = true
            closeness += (closenessWanted - closeness) * glide
            if (channelsOut == 2) {
                // Zoomed in, sound from straight ahead reaches both mics together, so what they share is kept.
                val shared = (a + b) / 2
                now[0] = a + (shared - a) * closeness
                now[1] = b + (shared - b) * closeness
            } else {
                now[0] = when (shape) {
                    SoundShape.MIC_1 -> a
                    SoundShape.MIC_2 -> b
                    else -> (a + b) / 2
                }
            }
            for (c in 0 until channelsOut) {
                for (stage in windCut[c]) now[c] = stage.next(now[c])
                if (tuning.voice) for (stage in clarity[c]) now[c] = stage.next(now[c])
            }
            denoiser.add({ now[it] }) { done, from, to ->
                for (i in from until to) {
                    val left = done[0][i]
                    val right = if (channelsOut == 2) done[1][i] else left
                    gain += (gainWanted - gain) * glide
                    var factor = gain * (1 + closeness * CLOSER)
                    if (tuning.voice) factor *= leveller.next(max(abs(left), abs(right)))
                    val loudest = max(abs(left), abs(right)) * factor
                    // Untouched sound passes exactly as it came.
                    if (factor != 1f) factor *= limiter.next(loudest)
                    val l = left * factor
                    val r = right * factor
                    peakLeft = max(peakLeft, abs(l))
                    peakRight = max(peakRight, abs(r))
                    out[written++] = toShort(l)
                    if (channelsOut == 2) out[written++] = toShort(r)
                }
            }
        }
        return written
    }

    /** Most samples that [run] can produce for this many moments. */
    fun room(frames: Int) = (frames + Denoiser.HOP) * channelsOut

    /** The loudest since the last time this was asked. */
    fun level(): SoundLevel {
        val answer = SoundLevel(peakLeft.coerceAtMost(1f), peakRight.coerceAtMost(1f), over, channelsOut == 2)
        peakLeft = 0f
        peakRight = 0f
        over = false
        return answer
    }

    private fun toShort(v: Float) = Math.round(v * 32768f).coerceIn(-32768, 32767).toShort()

    private companion object {
        /** Zoomed fully in, sound comes about 9 dB closer. */
        const val CLOSER = 1.8f
    }
}
