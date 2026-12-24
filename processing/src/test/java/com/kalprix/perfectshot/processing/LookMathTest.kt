package com.kalprix.perfectshot.processing

import com.kalprix.perfectshot.settings.ColourProfile
import com.kalprix.perfectshot.settings.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookMathTest {
    private val extremes = ColourProfile.entries.flatMap { p ->
        listOf(-100, 0, 100).flatMap { a -> listOf(-100, 0, 100).flatMap { b -> listOf(-100, 0, 100).map { c -> Look(p, contrast = a, highlights = b, shadows = c) } } }
    }

    @Test fun untouchedLookChangesNothing() {
        assertTrue(Look().untouched)
        val n = Look().numbers()
        for (i in 0..10) for (j in 0..10) {
            val (r, g, b) = n.apply(i / 10f, j / 10f, .3f)
            assertEquals(i / 10f, r, .001f); assertEquals(j / 10f, g, .001f); assertEquals(.3f, b, .001f)
        }
    }

    @Test fun curvesNeverReverseTones() {
        for (look in extremes) {
            val n = look.numbers()
            var last = -1f
            for (i in 0..200) n.tone(i / 200f).let { assertTrue("$look at $i", it >= last - 1e-5f); last = it }
            assertEquals(0f, n.tone(0f), 1e-5f); assertEquals(1f, n.tone(1f), 1e-5f)
        }
    }

    @Test fun slidersDoWhatTheySay() {
        assertTrue("shadows up", Look(shadows = 100).numbers().tone(.15f) > .2f)
        assertTrue("shadows leave highlights alone", Look(shadows = 100).numbers().tone(.9f) < .902f)
        assertTrue("highlights down", Look(highlights = -100).numbers().tone(.85f) < .78f)
        assertTrue("highlights leave shadows alone", Look(highlights = -100).numbers().tone(.1f) > .098f)
        val c = Look(contrast = 100).numbers()
        assertTrue(c.tone(.25f) < .25f && c.tone(.75f) > .75f)
        val (r, g, _) = Look(saturation = 100).numbers().apply(.6f, .4f, .4f)
        assertTrue(r - g > .3f)
    }

    @Test fun monoIsAlwaysGrey() {
        for (p in listOf(ColourProfile.MONO, ColourProfile.MONO_STRONG)) {
            val (r, g, b) = Look(p, saturation = 100).numbers().apply(.8f, .2f, .5f)
            assertEquals(r, g, .001f); assertEquals(g, b, .001f)
        }
    }
}
