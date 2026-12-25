package com.kalprix.perfectshot.video

import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.VideoCodec
import com.kalprix.perfectshot.settings.VideoKind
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

    private val seven = rear.copy(slow = listOf(VideoSize.FHD to 240, VideoSize.HD to 480, VideoSize.HD to 240), motionSensors = true)

    @Test fun slowMotionUsesOnlyRealFrames() {
        assertEquals(VideoSize.FHD to 240, seven.slowPlan(VideoKind.SLOW)); assertEquals(VideoSize.HD to 480, seven.slowPlan(VideoKind.SUPER_SLOW))
        val p = seven.fit(VideoSettings(kind = VideoKind.SLOW, size = VideoSize.UHD, horizon = true), true)
        assertEquals(240, p.fps); assertEquals(VideoSize.FHD, p.size); assertEquals(Steady.OFF, p.steady); assertTrue(!p.horizon)
        assertTrue(rear.obstacle(VideoKind.SLOW, true) != null); assertEquals(null, seven.obstacle(VideoKind.SUPER_SLOW, true))
        // Extra frames up to 240 are ordinary slow motion.
        assertTrue(seven.copy(slow = listOf(VideoSize.FHD to 240, VideoSize.FHD to 120)).obstacle(VideoKind.SUPER_SLOW, true) != null)
    }

    @Test fun modesShapeTheVideo() {
        val a = seven.fit(VideoSettings(kind = VideoKind.ACTION, size = VideoSize.UHD), false)
        assertEquals(VideoSize.FHD, a.size); assertEquals(Steady.OFF, a.steady)
        assertEquals(VideoCodec.HEVC, seven.fit(VideoSettings(kind = VideoKind.LONG), false).codec)
        assertEquals(24, seven.fit(VideoSettings(kind = VideoKind.CINEMATIC), true).fps)
        assertEquals(Steady.OFF, seven.fit(VideoSettings(horizon = true), false).steady)
        assertTrue(seven.obstacle(VideoKind.ACTION, false) != null); assertTrue(seven.copy(motionSensors = false).obstacle(VideoKind.HYPERLAPSE, true) != null)
    }

    @Test fun timeLapseKeepsItsSpeed() {
        for ((camera, frames) in listOf(30 to 180, 24 to 180, 13 to 180, 2 to 120)) {
            val clock = LapseClock(10); val shown = ArrayList<Long>()
            for (i in 0..camera * 60) clock.take(1_000_000_000L * i / camera)?.let { shown += it }
            assertEquals("$camera", 6000.0, shown.last() / 1e6, 60.0)
            assertEquals("$camera", frames.toDouble(), shown.size.toDouble(), 3.0)
            assertTrue(shown.zipWithNext().all { (a, b) -> b > a })
        }
        assertEquals(600, filmingSeconds(VideoSettings(kind = VideoKind.TIME_LAPSE, speed = 60), 10))
    }

    @Test fun cinematicKeepsTheShutterUntilItIsTooBright() {
        val iso = 100..3200; val shutter = 10_000L..1_000_000_000L
        assertEquals(400 to 20_833_333L, cinematicExposure(400 to 20_833_333L, 0f, iso, shutter, 24))
        val dark = cinematicExposure(100 to 40_000_000L, 0f, iso, shutter, 24); assertEquals(20_833_333L, dark.second); assertEquals(192, dark.first)
        val sun = cinematicExposure(100 to 1_000_000L, 0f, iso, shutter, 24); assertEquals(100 to 1_000_000L, sun)
        assertTrue(cinematicExposure(100 to 20_833_333L, 2f, iso, shutter, 24).second < 20_833_333L)
    }

    @Test fun tripodMeansLongerAndCleaner() {
        val t = tripodExposure(1600, 66_000_000L, 100..3200, 30_000_000_000L)!!
        assertEquals(200, t.first); assertEquals(1600 * 66.0, t.first * (t.second / 1e6), 700.0)
        assertTrue(tripodExposure(3200, 200_000_000L, 100..3200, 30_000_000_000L)!!.second <= 1_000_000_000L)
        assertEquals(null, tripodExposure(100, 66_000_000L, 100..3200, 30_000_000_000L)); assertEquals(null, tripodExposure(800, 60_000_000L, 100..3200, 66_000_000L))
    }
}
