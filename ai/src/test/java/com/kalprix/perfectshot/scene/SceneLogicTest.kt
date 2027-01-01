package com.kalprix.perfectshot.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneLogicTest {
    private val full = Box(0f, 0f, 1f, 1f)
    private fun face(id: Int, x: Float, y: Float, size: Float) = Found(id, Box.around(x, y, size), isFace = true)
    private fun light(fill: Int, bright: Int = 0, dark: Int = 0) = LightMap(
        10, 10, IntArray(100) { if (it < bright) 255 else if (it >= 100 - dark) 5 else fill },
    )
    private fun assertBox(e: Box, a: Box) {
        assertEquals(e.left, a.left, .001f); assertEquals(e.top, a.top, .001f)
        assertEquals(e.right, a.right, .001f); assertEquals(e.bottom, a.bottom, .001f)
    }
    private fun tracked(s: Scene, b: Box?) = Tracked(s, b, chosenByUser = false, isPoint = false)

    // --- geometry ---
    @Test fun uprightPhoneMapsStraightThrough() {
        val b = Box(.1f, .2f, .3f, .5f)
        assertBox(b, FrameMapper(full, 90, 90, false).uprightToScreen(b))
        assertBox(Box(.7f, .2f, .9f, .5f), FrameMapper(full, 270, 270, true).uprightToScreen(b))
    }

    @Test fun croppedEdgesAreRemoved() {
        // The raw image is sideways, so cropping its top and bottom trims the screen's sides.
        val m = FrameMapper(Box(0f, .25f, 1f, .75f), 90, 90, false)
        assertBox(Box(0f, 0f, 1f, 1f), m.uprightToScreen(Box(.25f, 0f, .75f, 1f)))
    }

    @Test fun sidewaysPhoneStillLandsOnTheRightSpot() {
        // Detector sees the raw image as upright (turn 0); the screen is turned 90 clockwise.
        val m = FrameMapper(full, 90, 0, false)
        assertBox(Box(.8f, 0f, 1f, .1f), m.uprightToScreen(Box(0f, 0f, .1f, .2f)))
    }

    @Test fun screenAndRawAgree() {
        for (turn in listOf(0, 90, 180, 270)) for (mirror in listOf(false, true)) {
            val m = FrameMapper(Box(.1f, .2f, .9f, .7f), turn, 0, mirror)
            val (rx, ry) = m.screenToRaw(.3f, .6f)
            val back = m.uprightToScreen(Box(rx, ry, rx, ry))
            assertEquals(.3f, back.left, .001f); assertEquals(.6f, back.top, .001f)
        }
    }

    // --- scene and subject ---
    @Test fun recognisesScenes() {
        val obj = Found(1, Box.around(.5f, .5f, .4f))
        fun c(d: Detections) = SubjectTracker.classify(d)
        assertEquals(Scene.PERSON, c(Detections(faces = listOf(face(1, .5f, .4f, .2f)))))
        assertEquals(Scene.GROUP, c(Detections(faces = listOf(face(1, .3f, .4f, .2f), face(2, .7f, .4f, .18f)))))
        assertEquals(Scene.PERSON, c(Detections(faces = listOf(face(1, .3f, .4f, .3f), face(2, .9f, .1f, .04f)))))
        assertEquals(Scene.PET, c(Detections(labels = mapOf("Cat" to .9f, "Sky" to .9f))))
        assertEquals(Scene.FOOD, c(Detections(labels = mapOf("Pizza" to .8f))))
        assertEquals(Scene.DOCUMENT, c(Detections(labels = mapOf("Receipt" to .8f))))
        assertEquals(Scene.LANDSCAPE, c(Detections(labels = mapOf("Mountain" to .8f))))
        assertEquals(Scene.PRODUCT, c(Detections(objects = listOf(obj))))
        assertEquals(Scene.OTHER, c(Detections()))
    }

    @Test fun oneOddFrameDoesNotChangeTheScene() {
        val t = SubjectTracker()
        val person = Detections(faces = listOf(face(1, .5f, .4f, .2f)))
        t.update(person, 0); assertEquals(Scene.PERSON, t.update(person, 500).scene)
        val glitch = t.update(Detections(), 600)
        assertEquals(Scene.PERSON, glitch.scene); assertNotNull(glitch.box)
        assertEquals(Scene.PERSON, t.update(person, 700).scene)
    }

    @Test fun aBlinkingFaceIsStillRecognised() {
        val t = SubjectTracker()
        val face = Detections(faces = listOf(face(1, .5f, .4f, .2f)))
        for (i in 0..5) t.update(if (i % 2 == 0) face else Detections(), i * 100L)
        assertEquals(Scene.PERSON, t.update(Detections(), 600).scene)
        t.update(Detections(), 1200)
        assertEquals(Scene.OTHER, t.update(Detections(), 1800).scene)
    }

    @Test fun tappingChangesTheSubjectUntilItLeaves() {
        val t = SubjectTracker()
        val two = Detections(faces = listOf(face(1, .3f, .4f, .2f), face(2, .7f, .4f, .2f)))
        t.update(two, 0); assertEquals(Scene.GROUP, t.update(two, 500).scene)
        t.tap(.7f, .4f, 600)
        val picked = t.update(two, 700)
        assertTrue(picked.chosenByUser); assertEquals(Scene.PERSON, picked.scene)
        assertEquals(.7f, picked.box!!.centerX, .001f)
        val one = Detections(faces = listOf(face(1, .3f, .4f, .2f)))
        assertFalse(t.update(one, 2500).chosenByUser)
    }

    @Test fun tappingEmptySpaceHoldsThatPoint() {
        val t = SubjectTracker()
        t.tap(.2f, .8f, 0)
        assertTrue(t.update(Detections(), 5000).isPoint)
        assertFalse(t.update(Detections(), 9000).isPoint)
    }

    // --- focus ---
    @Test fun focusesOnceThenOnlyWhenTheSubjectMoves() {
        val p = FocusPolicy(); val b = Box.around(.5f, .5f, .2f)
        assertTrue(p.update(b, 0) is FocusPolicy.Action.At)
        assertEquals(FocusPolicy.Action.None, p.update(b, 3000))
        assertTrue(p.update(Box.around(.8f, .5f, .2f), 3100) is FocusPolicy.Action.At)
        assertEquals(FocusPolicy.Action.None, p.update(Box.around(.4f, .5f, .2f), 3200))
        assertEquals(FocusPolicy.Action.None, p.update(null, 4000))
        assertEquals(FocusPolicy.Action.Release, p.update(null, 6000))
        assertEquals(FocusPolicy.Action.None, p.update(null, 7000))
    }

    // --- exposure ---
    @Test fun protectsBrightSkyAndRecovers() {
        val p = ExposurePolicy()
        for (i in 1..10) p.update(Scene.LANDSCAPE, null, light(120, bright = 20), i * 700L)
        assertEquals(-1f, p.value, .001f)
        for (i in 11..20) p.update(Scene.LANDSCAPE, null, light(120), i * 700L)
        assertEquals(0f, p.value, .001f)
    }

    @Test fun brightensABacklitFaceButNotADarkFaceInEvenLight() {
        val box = Box(0f, .7f, .9f, .95f)
        val backlit = IntArray(100) { if (it >= 70) 40 else 200 }
        val p = ExposurePolicy(); p.update(Scene.PERSON, box, LightMap(10, 10, backlit), 700)
        assertTrue(p.value > 0)
        val even = IntArray(100) { if (it >= 70) 70 else 95 }
        val q = ExposurePolicy(); q.update(Scene.PERSON, box, LightMap(10, 10, even), 700)
        assertEquals(0f, q.value, .001f)
    }

    @Test fun whitePaperStaysWhite() {
        val p = ExposurePolicy()
        for (i in 1..5) p.update(Scene.DOCUMENT, null, light(200, bright = 60), i * 700L)
        assertEquals(0f, p.value, .001f)
    }

    // --- zoom ---
    @Test fun digitalZoomStopsAtTwiceTheBestLens() {
        assertEquals(2f, ZoomLimits(1f, 10f).allow(6f), .001f)
        val tele = ZoomLimits(.5f, 30f, listOf(.5f, 1f, 3f))
        assertEquals(2f, tele.allow(2.7f), .001f)
        assertEquals(3.4f, tele.allow(3.4f), .001f)
        assertEquals(6f, tele.allow(20f), .001f)
        assertEquals(1f, ZoomLimits(1f, 1f).allow(4f), .001f)
    }

    @Test fun zoomsInOnASmallCentredSubjectAfterItSettles() {
        val p = ZoomPolicy(); val l = ZoomLimits(1f, 8f)
        val t = tracked(Scene.FOOD, Box.around(.5f, .5f, .4f))
        assertNull(p.update(t, 1f, l, false, false, 0))
        assertNull(p.update(t, 1f, l, false, false, 300))
        assertEquals(1.5f, p.update(t, 1f, l, false, false, 700)!!, .01f)
    }

    @Test fun neverZoomsASubjectOutOfFrame() {
        val k = ZoomPolicy.frame(Scene.FOOD, Box.around(.85f, .5f, .2f))!!
        assertTrue(k <= 1.05f)
    }

    @Test fun staysWideInTheDarkAndReturnsWhenTheSubjectLeaves() {
        val l = ZoomLimits(1f, 8f); val t = tracked(Scene.FOOD, Box.around(.5f, .5f, .4f))
        val p = ZoomPolicy()
        for (i in 0..20) assertNull(p.update(t, 1f, l, true, false, i * 100L))
        val q = ZoomPolicy(); q.update(tracked(Scene.OTHER, null), 1.8f, l, false, false, 0)
        assertEquals(1f, q.update(tracked(Scene.OTHER, null), 1.8f, l, false, false, 2100)!!, .001f)
        val r = ZoomPolicy(); r.update(tracked(Scene.OTHER, null), 1.07f, l, false, false, 0)
        assertEquals(1f, r.update(tracked(Scene.OTHER, null), 1.07f, l, false, false, 2100)!!, .001f)
    }

    @Test fun zoomSettlesInsteadOfHunting() {
        // Simulates the real loop: after zooming, the subject looks bigger on screen.
        val p = ZoomPolicy(); val l = ZoomLimits(1f, 8f); var zoom = 1f; var moves = 0
        for (i in 0..100) {
            val b = Box.around(.52f, .5f, .3f * zoom)
            p.update(tracked(Scene.PET, b), zoom, l, false, false, i * 100L)?.let { zoom = it; moves++ }
        }
        assertEquals(1, moves); assertTrue(zoom in 1.5f..2f)
    }

    // --- light and mode ---
    @Test fun knowsDarkFromBright() {
        assertEquals(15f, sceneBrightness(16f, 1 / 125.0, 100f)!!, .1f)
        val d = DarkSense()
        assertTrue(d.update(2.5f, light(100))); assertTrue(d.update(3.5f, light(100)))
        assertFalse(d.update(4.5f, light(100))); assertFalse(d.update(3.5f, light(100)))
    }

    @Test fun picksNightAndHdrOnlyWhenUseful() {
        val harsh = light(120, bright = 10, dark = 30)
        fun m(s: Scene, dark: Boolean, l: LightMap = harsh, flash: Boolean = false, has: Boolean = true) =
            choosePhotoMode(s, dark, l, flash, has, has)
        assertEquals(PhotoMode.NIGHT, m(Scene.OTHER, true))
        assertEquals(PhotoMode.NORMAL, m(Scene.OTHER, true, flash = true))
        assertEquals(PhotoMode.NORMAL, m(Scene.OTHER, true, has = false))
        assertEquals(PhotoMode.HDR, m(Scene.LANDSCAPE, false))
        assertEquals(PhotoMode.NORMAL, m(Scene.PERSON, false))
        assertEquals(PhotoMode.NORMAL, m(Scene.LANDSCAPE, false, light(120)))
    }
}
