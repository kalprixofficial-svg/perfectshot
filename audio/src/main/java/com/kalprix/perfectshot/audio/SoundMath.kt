package com.kalprix.perfectshot.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

fun fromDb(db: Float) = 10f.pow(db / 20f)

fun toDb(level: Float) = if (level <= 0.00001f) -100f else 20f * log10(level)

/** One filter stage, for one channel. */
class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun run(sound: FloatArray, count: Int) {
        var p = z1
        var q = z2
        for (i in 0 until count) {
            val x = sound[i]
            val y = b0 * x + p
            p = b1 * x - a1 * y + q
            q = b2 * x - a2 * y
            sound[i] = y.toFloat()
        }
        z1 = p
        z2 = q
    }

    companion object {
        /** Lets everything above [hertz] through. */
        fun highPass(hertz: Double, rate: Int, q: Double): Biquad {
            val w = 2 * PI * hertz / rate
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            val a0 = 1 + alpha
            return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
        }

        /** Raises or lowers the sound around [hertz]. */
        fun peak(hertz: Double, rate: Int, q: Double, db: Double): Biquad {
            val a = 10.0.pow(db / 40)
            val w = 2 * PI * hertz / rate
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            val a0 = 1 + alpha / a
            return Biquad((1 + alpha * a) / a0, -2 * c / a0, (1 - alpha * a) / a0, -2 * c / a0, (1 - alpha / a) / a0)
        }
    }
}

/** A plain fast Fourier transform. [size] must be a power of two. */
class Fourier(private val size: Int) {
    private val cosines = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
    private val sines = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }

    fun run(re: FloatArray, im: FloatArray, backwards: Boolean) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val r = re[i]; re[i] = re[j]; re[j] = r
                val m = im[i]; im[i] = im[j]; im[j] = m
            }
        }
        var length = 2
        while (length <= size) {
            val half = length / 2
            val step = size / length
            for (start in 0 until size step length) for (k in 0 until half) {
                val c = cosines[k * step]
                val s = if (backwards) sines[k * step] else -sines[k * step]
                val p = start + k
                val q = p + half
                val r = re[q] * c - im[q] * s
                val m = re[q] * s + im[q] * c
                re[q] = re[p] - r; im[q] = im[p] - m
                re[p] += r; im[p] += m
            }
            length *= 2
        }
        if (backwards) for (i in 0 until size) {
            re[i] /= size; im[i] /= size
        }
    }
}

/**
 * Turns down steady background noise such as fans, traffic and hiss. It learns the quietest level
 * of each part of the sound, and lowers whatever is not clearly above it. Sound comes out in
 * step with what went in, only later, so the picture and the sound stay together.
 */
class Denoiser(private val channels: Int, rate: Int) {
    /** 0 leaves the sound alone. */
    var amount = 0

    private val fourier = Fourier(SIZE)
    private val window = FloatArray(SIZE) { sqrt(0.5 - 0.5 * cos(2 * PI * it / SIZE)).toFloat() }
    private val plain = FloatArray(SIZE) { window[it] * window[it] * 0.5f }
    private val input = Array(channels) { FloatArray(SIZE) }
    private val output = Array(channels) { FloatArray(SIZE) }
    private val re = Array(channels) { FloatArray(SIZE) }
    private val im = Array(channels) { FloatArray(SIZE) }
    private val bins = SIZE / 2 + 1
    private val power = FloatArray(bins)
    private val gain = FloatArray(bins)
    private val rough = FloatArray(bins)
    private val quietest = Array(5) { FloatArray(bins) }
    private val partLength = max(1, (rate * 0.35 / HOP).toInt())
    private var part = 0
    private var filled = 0
    private var frames = 0
    private var toSkip = SIZE - HOP

    init {
        clear()
    }

    fun clear() {
        input.forEach { it.fill(0f) }
        output.forEach { it.fill(0f) }
        power.fill(0f)
        gain.fill(1f)
        quietest.forEach { it.fill(Float.MAX_VALUE) }
        part = 0
        filled = 0
        frames = 0
        toSkip = SIZE - HOP
    }

    /**
     * Takes [count] moments from [sound], replacing nothing there, and puts what is finished into
     * [done]. Returns how many moments that is.
     */
    fun run(sound: Array<FloatArray>, count: Int, done: Array<FloatArray>): Int {
        var read = 0
        var made = 0
        while (read < count) {
            val some = min(count - read, HOP - filled)
            for (c in 0 until channels) sound[c].copyInto(input[c], SIZE - HOP + filled, read, read + some)
            filled += some
            read += some
            if (filled == HOP) {
                work()
                val from = skipped()
                for (c in 0 until channels) output[c].copyInto(done[c], made, from, HOP)
                made += HOP - from
                shift()
            }
        }
        return made
    }

    /** How much of the finished stretch is only the empty start-up time. */
    private fun skipped(): Int {
        val skip = min(toSkip, HOP)
        toSkip -= skip
        return skip
    }

    private fun work() {
        val strength = amount
        if (strength == 0) {
            for (c in 0 until channels) {
                val from = input[c]
                val to = output[c]
                for (i in 0 until SIZE) to[i] += from[i] * plain[i]
            }
            // Starts learning afresh when it is switched on again.
            frames = 0
            return
        }
        if (frames == 0) {
            power.fill(0f); gain.fill(1f); quietest.forEach { it.fill(Float.MAX_VALUE) }
        }
        for (c in 0 until channels) {
            for (i in 0 until SIZE) re[c][i] = input[c][i] * window[i]
            im[c].fill(0f)
            fourier.run(re[c], im[c], backwards = false)
        }
        val most = if (strength == 1) 1.6f else 3.2f
        val least = if (strength == 1) 0.4f else 0.12f
        val settling = min(1f, frames * HOP / 24_000f)
        if (frames % partLength == 0) {
            part = (part + 1) % quietest.size
            quietest[part].fill(Float.MAX_VALUE)
        }
        for (b in 0 until bins) {
            var now = 0f
            for (c in 0 until channels) now += re[c][b] * re[c][b] + im[c][b] * im[c][b]
            power[b] = if (frames == 0) now else power[b] * 0.8f + now * 0.2f
            quietest[part][b] = min(quietest[part][b], power[b])
            var low = Float.MAX_VALUE
            for (p in quietest) low = min(low, p[b])
            // The quietest moment is always a little below the usual noise.
            val noise = low * 2f * most
            rough[b] = (1 - sqrt(noise / max(max(power[b], now), 1e-12f))).coerceIn(least, 1f)
        }
        for (b in 0 until bins) {
            val around = (rough[max(0, b - 1)] + rough[b] * 2 + rough[min(bins - 1, b + 1)]) / 4
            gain[b] += (around - gain[b]) * (if (around > gain[b]) 0.7f else 0.25f)
            val used = 1 + (gain[b] - 1) * settling
            for (c in 0 until channels) {
                re[c][b] *= used; im[c][b] *= used
                if (b in 1 until SIZE / 2) {
                    re[c][SIZE - b] *= used; im[c][SIZE - b] *= used
                }
            }
        }
        for (c in 0 until channels) {
            fourier.run(re[c], im[c], backwards = true)
            for (i in 0 until SIZE) output[c][i] += re[c][i] * window[i] * 0.5f
        }
        frames++
    }

    private fun shift() {
        for (c in 0 until channels) {
            input[c].copyInto(input[c], 0, HOP, SIZE)
            output[c].copyInto(output[c], 0, HOP, SIZE)
            output[c].fill(0f, SIZE - HOP, SIZE)
        }
        filled = 0
    }

    companion object {
        const val SIZE = 1024
        const val HOP = 256
    }
}

/** Keeps loud moments just under the maximum, so that they never crackle. Both channels move together. */
class Limiter(rate: Int) {
    private var level = 1f
    private val recover = 1 - exp(-1f / (0.15f * rate))

    fun next(loudest: Float): Float {
        val needed = if (loudest > TOP) TOP / loudest else 1f
        level = if (needed < level) needed else level + (needed - level) * recover
        return min(level, needed)
    }

    companion object { const val TOP = 0.97f }
}

/** Evens out a voice: quiet words come up, loud ones come down. */
class Leveller(rate: Int) {
    private var level = 0f
    private val rise = 1 - exp(-1f / (0.005f * rate))
    private val fall = 1 - exp(-1f / (0.2f * rate))

    fun next(loudest: Float): Float {
        level += (loudest - level) * (if (loudest > level) rise else fall)
        val over = max(0f, toDb(level) - FROM)
        return fromDb(LIFT - over * (1 - 1 / 2.5f))
    }

    companion object {
        const val FROM = -24f
        const val LIFT = 5f
    }
}
