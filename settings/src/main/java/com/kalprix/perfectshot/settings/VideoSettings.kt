package com.kalprix.perfectshot.settings

enum class VideoSize(val label: String, val height: Int) {
    HD("720p", 720), FHD("1080p", 1080), QHD("2K", 1440), UHD("4K", 2160), UHD8K("8K", 4320)
}

enum class VideoCodec(val label: String, val type: String) {
    H264("H.264", "video/avc"), HEVC("HEVC", "video/hevc"), AV1("AV1", "video/av01")
}

enum class VideoQuality(val label: String) { SMALL("Small file"), STANDARD("Standard"), HIGH("High") }

enum class Steady(val label: String, val optical: Boolean, val electronic: Boolean) {
    OFF("Off", false, false), OPTICAL("Optical", true, false), ELECTRONIC("Electronic", false, true), HYBRID("Hybrid", true, true)
}

enum class VideoKind(val label: String, val about: String) {
    STANDARD("Standard", "Ordinary video"),
    CINEMATIC("Cinematic", "24 frames a second with a slow shutter, for natural film-like movement"),
    SLOW("Slow motion", "Real extra frames, played back slowly. No sound."),
    SUPER_SLOW("Super slow", "The most frames this camera can take. Needs bright light. No sound."),
    TIME_LAPSE("Time-lapse", "Speeds up slow things like clouds. Keep the phone still. No sound."),
    HYPERLAPSE("Hyperlapse", "A time-lapse you can walk with. Steadied by the motion sensors. No sound."),
    ACTION("Action", "Strong steadying for running and sports. The edges are trimmed to make room."),
    LONG("Long recording", "Smaller files and less heat. The screen dims after a while; tap to wake it.");

    val highSpeed get() = this == SLOW || this == SUPER_SLOW
    val lapse get() = this == TIME_LAPSE || this == HYPERLAPSE
    val silent get() = highSpeed || lapse
    /** Steadied by the app itself, which needs the motion sensors. */
    val moving get() = this == ACTION || this == HYPERLAPSE
}

val LAPSE_SPEEDS = listOf(5, 10, 30, 60, 120)

data class VideoSettings(
    val size: VideoSize = VideoSize.FHD,
    val fps: Int = 30,
    val codec: VideoCodec = VideoCodec.H264,
    val quality: VideoQuality = VideoQuality.STANDARD,
    val steady: Steady = Steady.HYBRID,
    val kind: VideoKind = VideoKind.STANDARD,
    /** Keeps the horizon level by turning the picture. */
    val horizon: Boolean = false,
    /** How many times faster a time-lapse plays. */
    val speed: Int = 10,
)
