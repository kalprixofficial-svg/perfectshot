package com.kalprix.perfectshot.video

import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.VideoCodec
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
) {
    fun pace(size: VideoSize, fps: Int): Pace = when {
        fps > (fastest[size] ?: 0) -> Pace.NO
        ranges.any { it.first == fps && it.last == fps } -> Pace.STEADY
        manual && ranges.any { fps in it } -> Pace.BY_HAND
        else -> Pace.NO
    }

    fun has(codec: VideoCodec, size: VideoSize) = size in sizes[codec].orEmpty() && size in fastest

    fun has(steady: Steady) = (!steady.optical || optical) && (!steady.electronic || electronic)

    /** The nearest thing to what was asked that this lens can really do. */
    fun fit(want: VideoSettings, byHand: Boolean): VideoSettings {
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

fun timeText(seconds: Long): String = when {
    seconds < 60 -> "under 1 min"
    seconds < 3600 -> "${seconds / 60} min"
    seconds < 36_000 -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
    else -> "${seconds / 3600} h"
}
