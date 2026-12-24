package com.kalprix.perfectshot.video

import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.VideoCodec
import com.kalprix.perfectshot.settings.VideoQuality
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRulesTest {
    private val three = setOf(VideoSize.HD, VideoSize.FHD, VideoSize.UHD)

    // Like the OnePlus 7T: 720p, 1080p and 4K at 30 on the rear, and up to 1080p on the front.
    private val rear = VideoOffer(
        fastest = three.associateWith { 30 }, ranges = listOf(7..30, 24..24, 30..30),
        sizes = mapOf(VideoCodec.H264 to three, VideoCodec.HEVC to three), manual = true, optical = true, electronic = true,
    )
    private val front = rear.copy(
        fastest = mapOf(VideoSize.HD to 30, VideoSize.FHD to 30),
        sizes = mapOf(VideoCodec.H264 to three, VideoCodec.HEVC to three), optical = false,
    )

    @Test fun knowsWhichFrameRatesHold() {
        assertEquals(Pace.STEADY, rear.pace(VideoSize.FHD, 30))
        assertEquals(Pace.STEADY, rear.pace(VideoSize.UHD, 24))
        assertEquals(Pace.BY_HAND, rear.pace(VideoSize.FHD, 25))
        assertEquals(Pace.NO, rear.copy(manual = false).pace(VideoSize.FHD, 25))
        assertEquals(Pace.NO, rear.pace(VideoSize.FHD, 60)); assertEquals(Pace.NO, rear.pace(VideoSize.QHD, 30))
    }

    @Test fun fitsToTheLens() {
        val want = VideoSettings(VideoSize.UHD, 25, VideoCodec.AV1, VideoQuality.HIGH, Steady.HYBRID)
        assertEquals(want.copy(codec = VideoCodec.H264, fps = 30), rear.fit(want, byHand = false).copy(fps = 30))
        assertEquals(25, rear.fit(want, byHand = true).fps)
        val f = front.fit(want, byHand = false)
        assertEquals(VideoSize.FHD, f.size); assertEquals(Steady.ELECTRONIC, f.steady)
        assertEquals(Steady.OFF, front.fit(want.copy(steady = Steady.OPTICAL), false).steady)
        assertEquals(VideoSize.HD, rear.copy(sizes = mapOf(VideoCodec.H264 to setOf(VideoSize.HD))).fit(want, false).size)
    }

    @Test fun autoNeverPicksARateThatDrifts() {
        assertEquals(30, rear.fit(VideoSettings(fps = 60), false).fps)
        val f = rear.fit(VideoSettings(fps = 25), false).fps
        assertTrue("$f", f == 30)
    }

    @Test fun bitRatesAreSensible() {
        val b = bitRate(VideoSettings())
        assertEquals(17_000_000, b)
        assertTrue(bitRate(VideoSettings(codec = VideoCodec.HEVC)) < b)
        assertTrue(bitRate(VideoSettings(quality = VideoQuality.HIGH)) > b)
        assertTrue(bitRate(VideoSettings(size = VideoSize.UHD)) > 2 * b)
        assertEquals("1 h 56 min", timeText(secondsLeft(15_150_000_000, 150_000_000, b)))
        assertEquals("under 1 min", timeText(secondsLeft(100, 150_000_000, b)))
    }
}
