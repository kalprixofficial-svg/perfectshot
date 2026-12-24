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

data class VideoSettings(
    val size: VideoSize = VideoSize.FHD,
    val fps: Int = 30,
    val codec: VideoCodec = VideoCodec.H264,
    val quality: VideoQuality = VideoQuality.STANDARD,
    val steady: Steady = Steady.HYBRID,
)
