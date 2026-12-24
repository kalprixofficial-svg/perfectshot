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
class SoundEngine(val rate: Int, val channelsIn: Int, shape: SoundShape) {
    /** Mic 1 and Mic 2 exist only when the phone really gives two channels. */
    private val shape = if (channelsIn >= 2) shape else SoundShape.MONO
    val channelsOut = if (channelsIn >= 2 && shape == SoundShape.STEREO) 2 else 1

    @Volatile var tuning = SoundSettings()
    /** The picture's zoom, which the sound can follow. */
    @Volatile var zoom = 1f

    private val limiter = Limiter(rate)
    private val leveller = Leveller(rate / STEP)
    private val denoiser = Denoiser(channelsOut, rate)
    private var wind = Strength.OFF
    private var windCut = windFilters(Strength.OFF)
    private var work = Array(2) { FloatArray(0) }
    private var done = Array(2) { FloatArray(0) }
    private var evenness = 1f
    private var evennessStep = 0f
    private var evennessLeft = 0
    private var recent = 0f
    private val clarity = List(channelsOut) {
        arrayOf(
            Biquad.highPass(85.0, rate, 0.707),
            Biquad.peak(300.0, rate, 1.0, -2.5),
            Biquad.peak(3000.0, rate, 0.9, 4.5),
        )
    }
    private var gain = 1f
    private var closeness = 0f
    private val glide = 1f / (0.05f * rate)

    private var peakLeft = 0f
    private var peakRight = 0f
    private var over = false

    private fun windFilters(strength: Strength): List<Array<Biquad>> = List(channelsOut) {
        when (strength) {
            Strength.OFF -> emptyArray()
            // Two stages make a steep edge, so voices keep their body.
            Strength.LOW -> arrayOf(Biquad.highPass(110.0, rate, 0.541), Biquad.highPass(110.0, rate, 1.307))
            Strength.HIGH -> arrayOf(Biquad.highPass(220.0, rate, 0.541), Biquad.highPass(220.0, rate, 1.307))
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
        if (work[0].size < frames) work = Array(2) { FloatArray(frames) }
        if (done[0].size < frames + Denoiser.HOP) done = Array(2) { FloatArray(frames + Denoiser.HOP) }
        separate(input, frames, closenessWanted)
        for (c in 0 until channelsOut) {
            for (stage in windCut[c]) stage.run(work[c], frames)
            if (tuning.voice) for (stage in clarity[c]) stage.run(work[c], frames)
        }
        val made = denoiser.run(work, frames, done)
        finish(made, gainWanted, tuning.voice, out)
        return made * channelsOut
    }

    private fun separate(input: ShortArray, frames: Int, closenessWanted: Float) {
        val one = work[0]
        val two = work[1]
        val step = channelsIn
        var near = closeness
        var loudest = 0
        for (f in 0 until frames) {
            val a = input[f * step].toInt()
            val b = if (step >= 2) input[f * step + 1].toInt() else a
            loudest = max(loudest, max(abs(a), abs(b)))
            val x = a / 32768f
            val y = b / 32768f
            near += (closenessWanted - near) * glide
            if (channelsOut == 2) {
                // Zoomed in, sound from straight ahead reaches both mics together, so what they share is kept.
                val shared = (x + y) / 2
                one[f] = x + (shared - x) * near
                two[f] = y + (shared - y) * near
            } else {
                one[f] = if (shape == SoundShape.MIC_1) x else if (shape == SoundShape.MIC_2) y else (x + y) / 2
            }
        }
        closeness = near
        if (loudest > 32_600) over = true
    }

    private fun finish(made: Int, gainWanted: Float, voice: Boolean, out: ShortArray) {
        val left = done[0]
        val right = if (channelsOut == 2) done[1] else left
        val closer = 1 + closeness * CLOSER
        var written = 0
        for (i in 0 until made) {
            gain += (gainWanted - gain) * glide
            var factor = gain * closer
            val loud = max(abs(left[i]), abs(right[i]))
            if (voice) {
                recent = max(recent, loud)
                if (evennessLeft == 0) {
                    // Worked out every few moments and glided between, as it changes slowly anyway.
                    evennessStep = (leveller.next(recent) - evenness) / STEP
                    evennessLeft = STEP
                    recent = 0f
                }
                evenness += evennessStep
                evennessLeft--
                factor *= evenness
            }
            // Untouched sound passes exactly as it came.
            if (factor != 1f) factor *= limiter.next(loud * factor)
            val l = left[i] * factor
            peakLeft = max(peakLeft, abs(l))
            out[written++] = toShort(l)
            if (channelsOut == 2) {
                val r = right[i] * factor
                peakRight = max(peakRight, abs(r))
                out[written++] = toShort(r)
            }
        }
        if (channelsOut == 1) peakRight = peakLeft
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
        const val STEP = 16
    }
}
