package com.kalprix.perfectshot.video

import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.VideoCodec
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.settings.VideoQuality
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize

val FRAME_RATES = listOf(24, 25, 30, 50, 60)

/** How well a lens can keep to a frame rate. */
enum class Pace {
    /** The camera holds it by itself. */
    STEADY,

    /** Only with ISO or shutter set by hand, because automatic exposure would drift off it. */
    BY_HAND,
    NO,
}

/** What one lens can do for video, once for each codec. */
data class VideoOffer(
    /** Fastest frame rate for each size the lens has. */
    val fastest: Map<VideoSize, Int> = emptyMap(),
    /** Frame rate ranges that automatic exposure can be held to. */
    val ranges: List<IntRange> = emptyList(),
    val sizes: Map<VideoCodec, Set<VideoSize>> = emptyMap(),
    val manual: Boolean = false,
    val optical: Boolean = false,
    val electronic: Boolean = false,
    /** Sizes and rates that the camera can film for slow motion. */
    val slow: List<Pair<VideoSize, Int>> = emptyList(),
    val motionSensors: Boolean = false,
) {
    /** The rate used for a slow-motion mode, or null if this lens has none. */
    fun slowPlan(kind: VideoKind): Pair<VideoSize, Int>? {
        val best = compareBy<Pair<VideoSize, Int>>({ it.second }, { it.first.height })
        val ordinary = slow.filter { it.second in 100..240 }.maxWithOrNull(best)
        if (kind == VideoKind.SLOW) return ordinary
        // "Super" has to be something beyond ordinary slow motion.
        return slow.filter { it.second > maxOf(240, ordinary?.second ?: 0) }.maxWithOrNull(best)
    }

    /** Why a mode can't be used on this lens, or null if it can. */
    fun obstacle(kind: VideoKind, effectsWork: Boolean): String? = when {
        kind == VideoKind.CINEMATIC && !manual -> "this lens doesn't let apps set the shutter"
        kind == VideoKind.CINEMATIC && ranges.none { 24 in it } -> "this lens doesn't offer apps 24 FPS"
        kind == VideoKind.SLOW && slowPlan(kind) == null -> "this lens doesn't offer apps 100 FPS or more"
        kind == VideoKind.SUPER_SLOW && slowPlan(kind) == null -> "this lens doesn't offer apps more than 240 FPS"
        kind.moving && !motionSensors -> "this phone has no motion sensor for it"
        (kind.moving || kind.lapse) && !effectsWork -> "live effects can't run on this phone"
        else -> null
    }

    fun pace(size: VideoSize, fps: Int): Pace = when {
        fps > (fastest[size] ?: 0) -> Pace.NO
        ranges.any { it.first == fps && it.last == fps } -> Pace.STEADY
        manual && ranges.any { fps in it } -> Pace.BY_HAND
        else -> Pace.NO
    }

    fun has(codec: VideoCodec, size: VideoSize) = size in sizes[codec].orEmpty() && size in fastest

    fun has(steady: Steady) = (!steady.optical || optical) && (!steady.electronic || electronic)

    /** What the chosen mode itself decides. */
    private fun shaped(want: VideoSettings): VideoSettings = when (want.kind) {
        VideoKind.STANDARD -> want
        VideoKind.CINEMATIC -> want.copy(fps = 24)
        VideoKind.SLOW, VideoKind.SUPER_SLOW ->
            want.copy(codec = VideoCodec.H264, steady = Steady.OFF, horizon = false)
        VideoKind.TIME_LAPSE, VideoKind.HYPERLAPSE -> want.copy(
            size = if (want.size.height > 1080) VideoSize.FHD else want.size,
            fps = 30, codec = VideoCodec.H264,
        )
        VideoKind.ACTION -> want.copy(size = if (want.size.height > 1080) VideoSize.FHD else want.size)
        VideoKind.LONG -> want.copy(
            size = if (want.size.height > 1080) VideoSize.FHD else want.size,
            quality = VideoQuality.SMALL,
            codec = if (has(VideoCodec.HEVC, VideoSize.FHD)) VideoCodec.HEVC else VideoCodec.H264,
        )
    }.let {
        // Two ways of steadying at once would fight each other.
        if (it.kind.moving || it.horizon) it.copy(steady = Steady.OFF) else it
    }

    /** The nearest thing to what was asked that this lens can really do. */
    fun fit(asked: VideoSettings, byHand: Boolean): VideoSettings {
        val want = shaped(asked)
        if (want.kind.highSpeed) {
            val plan = slowPlan(want.kind)
            if (plan != null) return want.copy(size = plan.first, fps = plan.second)
        }
        val codec = want.codec.takeIf { c -> VideoSize.entries.any { has(c, it) } } ?: VideoCodec.H264
        val able = VideoSize.entries.filter { has(codec, it) }
        val size = able.lastOrNull { it.height <= want.size.height } ?: able.firstOrNull() ?: VideoSize.FHD
        fun holds(fps: Int) = pace(size, fps).let { it == Pace.STEADY || (it == Pace.BY_HAND && byHand) }
        val fps = want.fps.takeIf(::holds) ?: FRAME_RATES.filter(::holds).minByOrNull { kotlin.math.abs(it - 30) } ?: 30
        val steady = if (has(want.steady)) {
            want.steady
        } else {
            Steady.entries.lastOrNull {
                has(it) && (want.steady.optical || !it.optical) && (want.steady.electronic || !it.electronic)
            } ?: Steady.OFF
        }
        return want.copy(size = size, fps = fps, codec = codec, steady = steady)
    }
}

/** Bits per second. Newer codecs need fewer for the same quality. */
fun bitRate(video: VideoSettings): Int {
    val base = when (video.size) {
        VideoSize.HD -> 10.0
        VideoSize.FHD -> 17.0
        VideoSize.QHD -> 28.0
        VideoSize.UHD -> 45.0
        VideoSize.UHD8K -> 120.0
    }
    // Slow motion is saved at 30 frames a second, so each second filmed becomes several of video.
    if (video.kind.highSpeed) return bitRate(video.copy(kind = VideoKind.STANDARD, fps = 30, quality = VideoQuality.HIGH))
    val speed = 0.4 + 0.6 * video.fps / 30.0
    val codec = when (video.codec) {
        VideoCodec.H264 -> 1.0
        VideoCodec.HEVC -> 0.65
        VideoCodec.AV1 -> 0.55
    }
    val quality = when (video.quality) {
        VideoQuality.SMALL -> 0.5
        VideoQuality.STANDARD -> 1.0
        VideoQuality.HIGH -> 1.8
    }
    return (base * speed * codec * quality * 1_000_000).toInt()
}

/** Seconds that still fit, leaving [reserve] bytes free. */
fun secondsLeft(freeBytes: Long, reserve: Long, bitsPerSecond: Int): Long =
    ((freeBytes - reserve).coerceAtLeast(0) * 8) / (bitsPerSecond + 128_000L)

/** Seconds of filming that make one second of storage use, which depends on the mode. */
fun filmingSeconds(video: VideoSettings, seconds: Long): Long = when {
    video.kind.highSpeed -> seconds * 30 / video.fps
    video.kind.lapse -> seconds * video.speed
    else -> seconds
}

/**
 * Picks frames for a time-lapse and says when each is shown. The times come from the real clock, so
 * the speed stays right even when a busy phone delivers too few frames.
 */
class LapseClock(private val speed: Int) {
    private val gapNs = 1_000_000_000L * speed / 30
    private var startNs = -1L
    private var next = 0L
    /** Length of the video so far. */
    @Volatile var filmedNs = 0L
        private set

    /** When to show a frame taken at [ns], with pauses left out, or null to skip it. */
    fun take(ns: Long): Long? {
        if (startNs < 0) startNs = ns
        val since = ns - startNs
        if (since < next * gapNs) return null
        next = since / gapNs + 1
        filmedNs = since / speed
        return filmedNs
    }
}

/**
 * Film-like exposure: ISO does the work while the shutter stays at half a frame. In strong light
 * even the lowest ISO is too bright, and only then does the shutter get faster.
 */
fun cinematicExposure(now: Pair<Int, Long>, error: Float, iso: IntRange, shutter: LongRange, fps: Int): Pair<Int, Long> {
    val steer = if (kotlin.math.abs(error) < 0.12f) 1.0 else Math.pow(2.0, -error * 0.5)
    val total = now.first.toDouble() * now.second * steer
    val half = (500_000_000L / fps).coerceIn(shutter)
    val wanted = total / half
    return if (wanted >= iso.first) {
        Math.round(wanted).toInt().coerceIn(iso) to half
    } else {
        iso.first to (total / iso.first).toLong().coerceIn(shutter.first, half)
    }
}

/** On a tripod, a longer exposure at a lower ISO gives the same brightness with less grain. */
fun tripodExposure(iso: Int, ns: Long, isoRange: IntRange, longest: Long): Pair<Int, Long>? {
    val limit = minOf(longest, 1_000_000_000L)
    val total = iso.toDouble() * ns
    val lower = maxOf(isoRange.first.toDouble(), total / limit, iso / 8.0).let { kotlin.math.ceil(it).toInt() }
    val time = (total / lower).toLong()
    // Not worth making anyone wait for a small gain.
    return if (lower * 2 > iso) null else lower to time.coerceAtMost(limit)
}

fun timeText(seconds: Long): String = when {
    seconds < 60 -> "under 1 min"
    seconds < 3600 -> "${seconds / 60} min"
    seconds < 36_000 -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
    else -> "${seconds / 3600} h"
}
