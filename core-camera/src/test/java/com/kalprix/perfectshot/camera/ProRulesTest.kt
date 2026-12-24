package com.kalprix.perfectshot.camera

import com.kalprix.perfectshot.capability.shutterText
import com.kalprix.perfectshot.scene.LightMap
import kotlin.math.abs
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProRulesTest {
    // The real limits of the OnePlus 7T's main camera.
    private val iso = 100..5699
    private val shutter = (1_000_000_000L / 92739)..31_600_000_000L

    @Test fun offersOnlyStepsTheLensCanDo() {
        val i = isoStops(iso)
        assertEquals(100, i.first()); assertEquals(5699, i.last()); assertTrue(6400 !in i)
        val s = shutterStops(shutter)
        assertEquals("1/64000 s", shutterText(s.first())); assertEquals("30 s", shutterText(s.last()))
        assertTrue(s.all { it in shutter }); assertEquals(s.sorted(), s)
        assertEquals("1/60 s", shutterText(s[s.nearestIndex(16_000_000L)]))
    }

    @Test fun slowShutterKeepsTheLiveViewMoving() {
        assertEquals(200 to 10_000_000L, previewExposure(200, 10_000_000L, iso))
        val (i, n) = previewExposure(100, 660_000_000L, iso)
        assertEquals(1000, i); assertEquals(PREVIEW_LONGEST_NS, n)
        assertEquals(5699, previewExposure(800, 30_000_000_000L, iso).first)
        assertEquals(1f, stopsBetween(100 to 10L, 200 to 10L), .001f)
    }

    @Test fun meterReadsStops() {
        assertEquals(0f, meterStops(118f), .01f)
        assertEquals(1f, meterStops(118f * 2f.pow(1 / 2.2f)), .01f)
        val centreBright = LightMap(4, 4, IntArray(16) { if (it in listOf(5, 6, 9, 10)) 200 else 40 })
        assertTrue(measured(centreBright, Metering.CENTRE, null, null) > measured(centreBright, Metering.MATRIX, null, null))
        assertEquals(40f, measured(centreBright, Metering.SPOT, null, .05f to .05f), .01f)
    }

    /** A pretend camera whose picture reacts a few frames late, like a real one. */
    private fun settle(shot: ManualShot, start: Pair<Int, Long>, sceneNeeds: Double, want: Float = 0f): List<Float> {
        val history = ArrayDeque(List(4) { start })
        var now = start
        return (0 until 60).map {
            val seen = history.removeFirst()
            val light = (seen.first.toDouble() * seen.second / sceneNeeds * (118 / 255.0).pow(2.2)).pow(1 / 2.2) * 255
            val reading = meterStops(light.toFloat().coerceIn(0f, 255f))
            if (it % 4 == 0) now = fillIn(shot, now, reading - want, iso, shutter)
            history.addLast(now)
            reading
        }
    }

    @Test fun shutterFollowsWhenOnlyIsoIsSet() {
        val r = settle(ManualShot(iso = 400), 400 to 1_000_000L, 400.0 * 20_000_000)
        assertTrue("$r", r.takeLast(20).all { abs(it) < .3f })
    }

    @Test fun isoFollowsWhenOnlyShutterIsSetAndObeysCompensation() {
        val r = settle(ManualShot(shutterNs = 5_000_000), 3200 to 5_000_000L, 400.0 * 5_000_000, want = 1f)
        assertTrue("$r", r.takeLast(20).all { abs(it - 1) < .3f })
    }

    @Test fun fillInStaysInsideLimitsAndLeavesTheHandSetValueAlone() {
        val dark = fillIn(ManualShot(iso = 100), 100 to 60_000_000L, -5f, iso, shutter)
        assertEquals(100, dark.first); assertEquals(PREVIEW_LONGEST_NS, dark.second)
        assertEquals(5699 to 1000000L, fillIn(ManualShot(shutterNs = 1_000_000), 5000 to 1_000_000L, -5f, iso, shutter))
    }

    // Typical phone sensor calibration (XYZ to sensor colours), at tungsten and daylight.
    private val colour = ColourCalibration(
        listOf(1.10f, -.45f, -.08f, -.40f, 1.25f, .16f, -.05f, .20f, .60f), 2856f,
        listOf(.85f, -.27f, -.09f, -.45f, 1.30f, .16f, -.10f, .25f, .55f), 6504f,
    )

    @Test fun colourTemperatureMovesTheRightWay() {
        val tungsten = colourGains(2800, 0, colour); val shade = colourGains(8000, 0, colour)
        assertTrue("warm light needs more blue", tungsten.third > shade.third)
        assertTrue("cool light needs more red", shade.first > tungsten.first)
        for (k in 2000..10000 step 100) colourGains(k, 0, colour).let { (r, g, b) -> assertTrue(minOf(r, g, b) >= .999f && maxOf(r, g, b) < 8f) }
        val pink = colourGains(5500, 50, colour); val green = colourGains(5500, -50, colour)
        assertTrue("plus is pinker", pink.second / pink.first < green.second / green.first)
        val (x, y) = lightColour(6504, 0); assertEquals(.3135, x, .003); assertEquals(.3237, y, .003)
    }

    @Test fun namesDistancesAndLevels() {
        assertEquals("Far", distanceText(0f)); assertEquals("2 m", distanceText(.5f))
        assertEquals("1.5 m", distanceText(.667f)); assertEquals("8 cm", distanceText(12.5f))
        assertEquals(0f, tiltDegrees(0f, 9.8f, 0f)!!, .01f); assertEquals(0f, tiltDegrees(9.8f, 0f, 0f)!!, .01f)
        assertEquals(10f, tiltDegrees(1.70f, 9.65f, 0f)!!, .1f)
        assertNull(tiltDegrees(.5f, .5f, 9.7f))
    }
}
