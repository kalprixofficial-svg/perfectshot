package com.kalprix.perfectshot.capability

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceReportTest {
    // Invented phone: main, front, a zoom-only telephoto and a hidden ultra-wide.
    private val main = CameraCapabilities(
        id = "0", focalMm = 4.76f, sensorMm = 6.4f to 4.8f, level = "Full", manualSensor = true,
        iso = 100..6400, shutterNs = 100_000L..30_000_000_000L, apertures = listOf(1.6f),
        closestFocus = 10f, focusModes = listOf("Manual", "Single"), zoom = 1f..8f,
        ev = -4f..4f, evStep = .5f, flash = true, raw = true,
        photos = listOf(PhotoSize(4000, 3000, "JPEG"), PhotoSize(8000, 6000, "JPEG", fullSensorMode = true)),
        videos = listOf(VideoMode(3840, 2160, 30), VideoMode(1920, 1080, 240, highSpeed = true)),
    )
    private val front = CameraCapabilities(id = "1", front = true, focalMm = 3.4f, sensorMm = 4.8f to 3.6f, closestFocus = 0f)
    private val tele = CameraCapabilities(id = "2", parentId = "0", listed = false, focalMm = 6f, sensorMm = 4f to 3f)
    private val wide = CameraCapabilities(id = "3", listed = false, focalMm = 1.9f, sensorMm = 4.8f to 3.6f)
    private val all = listOf(main, front, tele, wide)
    private fun CameraCapabilities.verdict(id: String, sdk: Int = 31) = verdicts(this, sdk).first { it.feature == id }

    @Test fun namesLenses() {
        assertEquals(listOf("Main", "Front", "Telephoto", "Ultra-wide"), all.map { lensName(it, all) })
        assertEquals(25.7f, main.equivalentMm!!, .1f)
    }

    @Test fun writesShutterSpeedsLikeACamera() {
        assertEquals("1/50 s", shutterText(20_000_000))
        assertEquals("1/10000 s", shutterText(100_000))
        assertEquals("0.5 s", shutterText(500_000_000))
        assertEquals("30 s", shutterText(30_000_000_000))
    }

    @Test fun explainsWhatIsMissing() {
        assertEquals("ISO 100 to 6400", main.verdict("D1").detail)
        assertFalse(front.verdict("D1").supported)
        assertEquals("Fixed at f/1.6 by the hardware", main.verdict("D3").detail)
        assertTrue(main.verdict("E2").supported)
        assertEquals("Down to about 10 cm", main.verdict("E2").detail)
        assertEquals("This lens has fixed focus", front.verdict("E2").detail)
        assertEquals("48 MP", main.verdict("H1").detail)
        assertEquals("Up to 240 FPS at 1080p", main.verdict("I2").detail)
        assertEquals("Needs Android 13 or later", main.verdict("I6").detail)
        assertEquals("This lens does not offer HDR video", main.verdict("I6", 34).detail)
        assertEquals("On and off only; brightness needs Android 13 or later", main.verdict("M2").detail)
    }

    @Test fun knowsWhichCamerasRunTogether() {
        val phone = DeviceCapabilities("Test", "12", 31, all)
        assertFalse(phone.canRunFrontAndRear())
        assertFalse(phone.copy(together = listOf(setOf("0", "2"))).canRunFrontAndRear())
        assertTrue(phone.copy(together = listOf(setOf("0", "1"))).canRunFrontAndRear())
    }

    @Test fun copiedTextHasEverything() {
        val live = liveSections(
            listOf(
                LiveResult("0", "Manual ISO", "800", "400", Outcome.FAILED),
                LiveResult("1", "Manual focus", "", "This lens has fixed focus", Outcome.SKIPPED),
            ),
            all,
        )
        val text = (DeviceCapabilities("Test", "12", 31, all).report() + live).asText()
        assertTrue(text, "Lenses found but not offered to apps: Ultra-wide (id 3)" in text)
        assertTrue(text, "Lenses reached by zooming: Telephoto (id 2)" in text)
        assertTrue(text, "[no] Manual ISO: asked 800, camera did 400" in text)
        assertTrue(text, "\nManual focus: This lens has fixed focus" in text)
        assertTrue(text, "4K 30; 1080p 240 (slow motion)" in text)
    }
}
