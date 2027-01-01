package com.kalprix.perfectshot.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentTest {
    private val spot = Box(.4f, .3f, .6f, .5f)

    private fun face(box: Box = spot, open: Float? = .9f, smile: Float? = .1f, speed: Float = 0f) = Tracked(
        Scene.PERSON, box, chosenByUser = false, isPoint = false, speed = speed, moving = speed > .3f,
        faces = listOf(Found(1, box, isFace = true, eyesOpen = open, smile = smile)),
    )

    /** Feeds the same view from [from] to [to] and returns when photos were taken. */
    private fun MomentPolicy.run(seen: Tracked, from: Long, to: Long, hand: Double = 2.0) =
        (from..to step 100).filter { update(seen, hand, it) }

    @Test
    fun aSmileIsTakenAtOnceAndANeutralFaceAfterAWhile() {
        assertEquals(listOf(500L), MomentPolicy().run(face(smile = .9f), 0, 3000))
        assertEquals(listOf(2500L), MomentPolicy().run(face(), 0, 3000))
    }

    @Test
    fun itWaitsForEyesHandsAndMovement() {
        assertEquals(emptyList<Long>(), MomentPolicy().run(face(open = .1f), 0, 9000))
        assertEquals(emptyList<Long>(), MomentPolicy().run(face(), 0, 9000, hand = 20.0))
        assertEquals(emptyList<Long>(), MomentPolicy().run(face(speed = .5f), 0, 9000))
        assertEquals(emptyList<Long>(), MomentPolicy().run(face(Box(0f, .3f, .2f, .5f)), 0, 9000))
        assertEquals(emptyList<Long>(), MomentPolicy().run(Tracked(Scene.OTHER, null, false, false), 0, 9000))
    }

    @Test
    fun onePoseGivesOnePhotoAndANewPoseAnother() {
        val p = MomentPolicy()
        assertEquals(1, p.run(face(), 0, 60_000).size)
        assertEquals(1, p.run(face(Box(.1f, .3f, .3f, .5f)), 60_100, 90_000).size)
    }

    @Test
    fun theNearestEyeIsChosen() {
        val eyes = listOf(.4f to .3f, .6f to .3f)
        assertEquals(.4f, nearestEye(eyes, 25f)!!.first)
        assertEquals(.6f, nearestEye(eyes, -25f)!!.first)
        assertNull(nearestEye(emptyList(), 0f))
    }

    @Test
    fun speedIsMeasuredOnlyFromFreshLooks() {
        val p = PaceSense()
        for (i in 0..10) p.update(spot, i * 100L, true)
        assertFalse(p.moving)
        fun at(i: Int) = Box(.1f + i * .06f, .3f, .3f + i * .06f, .5f)
        for (i in 0..8) p.update(at(i), 1100 + i * 100L, true)
        assertTrue(p.moving)
        val t = PaceSense()
        for (i in 0..8) t.update(at(i), i * 100L, false)
        assertFalse(t.moving)
    }

    @Test
    fun lightGetsTheRightName() {
        val even = LightMap(4, 4, IntArray(16) { 120 })
        fun name(ev: Float?, kelvin: Int?, hour: Int = 12, dark: Boolean = false, cast: ColourCast? = null) =
            nameLight(even, null, dark, ev, kelvin, cast, hour)
        assertEquals(Lighting.GOLDEN, name(11f, 3800, hour = 18))
        assertEquals(Lighting.BRIGHT, name(13f, 3800, hour = 12))
        assertEquals(Lighting.NORMAL, name(7f, 2800, hour = 18))
        assertEquals(Lighting.LOW, name(2f, 2800, dark = true))
        assertEquals(Lighting.MIXED, name(7f, 4000, cast = ColourCast(.3f, .3f)))
        assertEquals(Lighting.NORMAL, name(7f, 4000, cast = ColourCast(.5f, 0f)))
        val backlit = LightMap(4, 4, IntArray(16) { if (it == 5) 30 else 180 })
        assertEquals(Lighting.BACKLIT, nameLight(backlit, Box(.26f, .26f, .49f, .49f), false, 9f, 5500, null, 12))
    }

    @Test
    fun whatTheUserSeesTurnsWithThePhone() {
        // Phone a quarter turn clockwise: its left edge is now at the top.
        val seen = Box(0f, .4f, .2f, .6f).seenWhenHeld(90)
        assertEquals(0f, seen.top, .001f)
        assertEquals(.5f, seen.centerX, .001f)
    }
}
