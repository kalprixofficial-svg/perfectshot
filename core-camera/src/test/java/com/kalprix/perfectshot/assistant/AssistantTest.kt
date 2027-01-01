package com.kalprix.perfectshot.assistant

import com.kalprix.perfectshot.camera.ManualShot
import com.kalprix.perfectshot.scene.Box
import com.kalprix.perfectshot.scene.Lighting
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.scene.Tracked
import com.kalprix.perfectshot.scene.ZoomLimits
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.CameraSettings
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.settings.WhiteBalance
import kotlin.math.abs
import kotlin.math.log2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTest {
    /** The main lens of the OnePlus 7T, from its own report. */
    private val main = Gear(
        iso = 100..5699, shutterNs = 50_000L..31_600_000_000L, aperture = 1.65f, manualExposure = true, manualColour = true,
        closestFocus = 10f, flash = true, zoom = ZoomLimits(1f, 8f), colours = WhiteBalance.entries.toSet(), ev = -4f..4f,
        lockFocus = true, fastestVideo = 2160,
    )
    private val bare = Gear(shutterNs = null, zoom = ZoomLimits(1f, 1f), looks = false, noCinematic = "no manual control", fastestVideo = 1080)
    private val simple = Setup(CameraSettings(), ManualShot())

    private fun sight(scene: Scene, box: Box? = null, ev: Float? = 9f, moving: Boolean = false, tripod: Boolean = false) =
        Sight(Tracked(scene, box, chosenByUser = false, isPoint = false, moving = moving), box, ev = ev, tripod = tripod, highlights = 0f, mean = 110f)

    private fun evOf(iso: Int, ns: Long) = log2(1.65 * 1.65 / (ns / 1e9)) - log2(iso / 100.0)

    @Test
    fun exposuresAreCorrectAndWithinTheLens() {
        for (ev in -2..16) for (goal in listOf(1_000_000L, 8_000_000L, 40_000_000L)) {
            val (iso, ns) = planExposure(ev.toFloat(), main, goal, 40_000_000L, 1600)!!
            assertTrue(iso in main.iso!! && ns in main.shutterNs!!)
            // Only the darkest scenes may come out dark; everything else is within half a stop.
            if (iso < main.iso!!.last) assertEquals("EV $ev", ev.toDouble(), evOf(iso, ns), 0.5)
        }
        assertNull(planExposure(9f, bare, 1_000_000L, 1_000_000L, 800))
        assertNull(planExposure(null, main, 1_000_000L, 1_000_000L, 800))
    }

    @Test
    fun fastMovementGetsAFastShutterAsFarAsLightAllows() {
        assertEquals(1_000_000L, plan(Goal.FREEZE, simple, sight(Scene.PERSON, ev = 11f), main).setup.shot.shutterNs)
        val dim = plan(Goal.FREEZE, simple, sight(Scene.PERSON, ev = 4f), main)
        assertEquals(4_000_000L, dim.setup.shot.shutterNs)
        assertTrue(dim.skipped.any { "too little light" in it })
    }

    @Test
    fun everyPresetAndGoalWorksOnAnyLensAndExplainsItself() {
        for (gear in listOf(main, bare)) for (ev in listOf(null, 0f, 6f, 14f)) for (tripod in listOf(true, false)) {
            val s = sight(Scene.PERSON, Box(.4f, .2f, .6f, .4f), ev, tripod = tripod)
            val all = Preset.entries.map { it.label to plan(it, simple, s, gear) } + Goal.entries.map { it.label to plan(it, simple, s, gear) }
            for ((name, made) in all) {
                assertTrue(name, made.changed.isNotEmpty())
                assertTrue(name, made.setup.settings.pro)
                val shot = made.setup.shot
                if (gear === bare) assertTrue(name, shot.shutterNs == null && shot.iso == null && shot.kelvin == null && made.skipped.isNotEmpty())
                else assertTrue(name, shot.shutterNs?.let { it in gear.shutterNs!! } ?: true)
                // A hand can't hold a slow shutter still, except where blur is the point.
                if (!tripod && name != Goal.LIGHT_TRAILS.label) assertTrue(name, (shot.shutterNs ?: 0) <= 40_000_000L)
            }
        }
        assertEquals(CameraMode.VIDEO, plan(Preset.REELS, simple, sight(Scene.OTHER), main).setup.settings.mode)
        assertEquals(VideoKind.CINEMATIC, plan(Preset.CINEMATIC_VIDEO, simple, sight(Scene.OTHER), main).setup.settings.video.kind)
        assertEquals(VideoKind.STANDARD, plan(Preset.CINEMATIC_VIDEO, simple, sight(Scene.OTHER), bare).setup.settings.video.kind)
    }

    @Test
    fun ordinaryWordsFindTheGoal() {
        assertEquals(Goal.FREEZE, goalFrom("Freeze motion"))
        assertEquals(Goal.FREEZE, goalFrom("my kids running around"))
        assertEquals(Goal.BLUR_BACKGROUND, goalFrom("I want a blurry background!"))
        assertEquals(Goal.MOODY_NIGHT, goalFrom("moody night street"))
        assertEquals(Goal.LIGHT_TRAILS, goalFrom("silky waterfall"))
        assertEquals(Goal.CLOSE_UP, goalFrom("close-up of a flower"))
        for (goal in Goal.entries) assertEquals(goal, goalFrom(goal.label))
        assertNull(goalFrom("hello"))
        assertNull(goalFrom("  "))
    }

    @Test
    fun recommendationsFitTheScene() {
        fun value(s: Sight, name: String) = recommend(s, main, false, 30).first { it.name == name }.value
        assertEquals("1/125 s", value(sight(Scene.PERSON, ev = 8f), "Shutter"))
        assertEquals("1/1000 s", value(sight(Scene.PERSON, ev = 11f, moving = true), "Shutter"))
        assertEquals("2x", value(sight(Scene.PERSON), "Zoom"))
        assertEquals("1x", value(sight(Scene.LANDSCAPE), "Zoom"))
        assertTrue(recommend(sight(Scene.PERSON), bare, false, 30).none { it.name == "ISO" })
    }

    private fun keys(s: Sight, setup: Setup = simple, byHand: Set<Area> = emptySet()) = tips(s, main, setup, byHand).map { it.key }

    @Test
    fun tipsLeaveHandMadeSettingsAlone() {
        val bright = sight(Scene.LANDSCAPE).copy(highlights = .3f)
        assertEquals("bright", keys(bright).first())
        val hand = tips(bright, main, simple, setOf(Area.EXPOSURE)).first()
        assertTrue(hand.backToAuto && hand.apply == null)
        val golden = sight(Scene.LANDSCAPE).copy(lighting = Lighting.GOLDEN)
        assertTrue("golden" in keys(golden))
        assertFalse("golden" in keys(golden, byHand = setOf(Area.COLOUR)))
        assertTrue("moving" in keys(sight(Scene.PERSON, moving = true).copy(shutterNs = 10_000_000)))
        assertFalse("moving" in keys(sight(Scene.PERSON, moving = true).copy(shutterNs = 10_000_000), byHand = setOf(Area.EXPOSURE)))
    }

    @Test
    fun anOrdinaryWellPlacedSceneGetsNoTip() {
        assertEquals(emptyList<String>(), keys(sight(Scene.PERSON, Box(.4f, .25f, .6f, .42f)).copy(zoom = 1f)))
        assertEquals(emptyList<String>(), keys(sight(Scene.OTHER)))
    }

    @Test
    fun framingPointsTheRightWay() {
        fun move(box: Box, scene: Scene = Scene.PERSON) = framing(sight(scene, box))?.move
        assertEquals(Move.LEFT, move(Box(0f, .3f, .2f, .5f)))
        assertEquals(Move.RIGHT, move(Box(.8f, .3f, 1f, .5f)))
        assertEquals(Move.UP, move(Box(.4f, .03f, .6f, .2f)))
        assertEquals(Move.DOWN, move(Box(.4f, .6f, .6f, .8f)))
        assertEquals(Move.CLOSER, move(Box(.48f, .3f, .52f, .33f)))
        assertEquals(Move.BACK, move(Box(0f, .3f, 1f, .8f), Scene.PRODUCT))
        assertNull(move(Box(.3f, .3f, .7f, .7f), Scene.FOOD))
    }

    @Test
    fun tipsDoNotFlickerAndStayDismissed() {
        val gate = TipGate()
        val a = Tip("a", "A")
        // On and off in turn: never steady, so never shown.
        for (i in 0..20) assertNull(gate.update(if (i % 2 == 0) listOf(a) else emptyList(), i * 300L))
        gate.clear()
        var at = 10_000L
        while (gate.update(listOf(a), at) == null) at += 300
        assertTrue(abs(at - 11_200) <= 300)
        // A short gap doesn't hide it.
        assertNotNull(gate.update(emptyList(), at + 300))
        assertNotNull(gate.update(listOf(a), at + 600))
        gate.close(at + 900)
        for (i in 4..100) assertNull(gate.update(listOf(a), at + i * 300))
        var later = at + 121_000
        for (i in 0..5) gate.update(listOf(a), (later + i * 300))
        assertNotNull(gate.shown)
        // Gone for good: hides after a moment.
        later += 10_000
        for (i in 0..5) gate.update(emptyList(), later + i * 300)
        assertNull(gate.shown)
    }

    @Test
    fun aWrongExposureInterruptsOtherTips() {
        val gate = TipGate()
        val grid = Tip("grid", "Grid")
        val dark = Tip("dark-hand", "Dark", backToAuto = true)
        for (i in 0..5) gate.update(listOf(grid), i * 300L)
        assertEquals("grid", gate.shown?.key)
        for (i in 6..12) gate.update(listOf(dark, grid), i * 300L)
        assertEquals("dark-hand", gate.shown?.key)
    }
}
