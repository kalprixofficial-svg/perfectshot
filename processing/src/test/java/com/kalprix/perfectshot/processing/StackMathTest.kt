package com.kalprix.perfectshot.processing

import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StackMathTest {
    private val w = 800
    private val h = 600

    /** A scene with detail everywhere, which can be looked up between dots. */
    private fun scene(x: Double, y: Double): Double =
        120 + 45 * sin(x / 17) * cos(y / 23) + 30 * sin((x + 2 * y) / 41) + 15 * sin(x * y / 9000) + 14 * sin(x / 3.1 + cos(y / 11)) * sin(y / 3.7)

    private fun photo(noise: Double, seed: Long, from: (Int, Int) -> Pair<Double, Double>): Grey {
        val random = Random(seed)
        return Grey(w, h, ByteArray(w * h) {
            val (x, y) = from(it % w, it / w)
            (scene(x, y) + random.nextGaussian() * noise).toInt().coerceIn(0, 255).toByte()
        })
    }

    private fun worst(found: Shifts, truth: (Double, Double) -> Pair<Double, Double>): Double {
        var worst = 0.0
        // Edges may have nothing to match, so judge the inside.
        for (row in 2..found.rows - 2) for (column in 2..found.columns - 2) {
            val node = row * (found.columns + 1) + column
            val x = w * column / found.columns.toDouble()
            val y = h * row / found.rows.toDouble()
            val (tx, ty) = truth(x, y)
            worst = maxOf(worst, abs(found.x[node] * w - tx), abs(found.y[node] * h - ty))
        }
        return worst
    }

    @Test
    fun aHandsMovementIsFoundWithinHalfADot() {
        val base = photo(6.0, 1) { x, y -> x.toDouble() to y.toDouble() }
        // Everything moved 33.3 right and 12.6 up in the second photo.
        val other = photo(6.0, 2) { x, y -> x - 33.3 to y + 12.6 }
        val found = Aligner(base).find(other)
        val error = worst(found) { _, _ -> 33.3 to -12.6 }
        assertTrue("$error", error < 0.6)
        assertTrue("${found.noise}", found.noise in 0.015f..0.045f)
    }

    @Test
    fun aTurnOfThePhoneIsFollowedInEveryPart() {
        val base = photo(5.0, 1) { x, y -> x.toDouble() to y.toDouble() }
        val turn = Math.toRadians(1.2)
        // A dot at p in the base is at R p + t in the other, so the other shows scene(R^-1 (q - t)).
        fun there(x: Double, y: Double): Pair<Double, Double> {
            val dx = x - w / 2
            val dy = y - h / 2
            return w / 2 + dx * cos(turn) - dy * sin(turn) + 9 to h / 2 + dx * sin(turn) + dy * cos(turn) - 5
        }
        val other = photo(5.0, 2) { x, y ->
            val dx = x - w / 2 - 9.0
            val dy = y - h / 2 + 5.0
            w / 2 + dx * cos(turn) + dy * sin(turn) to h / 2 - dx * sin(turn) + dy * cos(turn)
        }
        val error = worst(Aligner(base).find(other)) { x, y -> there(x, y).let { it.first - x to it.second - y } }
        assertTrue("$error", error < 1.2)
    }

    @Test
    fun aPlainWallStaysPut() {
        val random = Random(4)
        fun wall() = Grey(w, h, ByteArray(w * h) { (90 + random.nextGaussian() * 8).toInt().toByte() })
        val found = Aligner(wall()).find(wall())
        // Small wandering does no harm where there is nothing to see.
        val most = (found.x.map { abs(it * w) } + found.y.map { abs(it * h) }).max()
        assertTrue("$most", most < 3f)
    }

    @Test
    fun theSharpestPhotoWins() {
        val sharp = photo(3.0, 1) { x, y -> x.toDouble() to y.toDouble() }
        val soft = sharp.half().let { s -> Grey(w, h, ByteArray(w * h) { s.at((it % w) / 2, (it / w) / 2).toByte() }) }
        assertTrue(sharp.detail() > soft.detail())
    }

    @Test
    fun theToneCurveIsSmoothRisingAndFitsUnderWhite() {
        for (top in listOf(0f, 0.5f, 1.3f, 2.5f)) {
            var before = toneCurve(-12f, top)
            for (i in 1..1400) {
                val x = -12f + i * 0.01f
                if (x > top) break
                val now = toneCurve(x, top)
                assertTrue("$x $top", now > before && now - before < 0.03f)
                before = now
            }
            assertTrue(toneCurve(top, top) <= 0.02f)
        }
        // An ordinary mid-tone is left as it was.
        assertEquals(-2.5f, toneCurve(-2.5f, 2f), 0.001f)
    }

    @Test
    fun darkScenesAreLiftedButBrightOnesAreNot() {
        fun flat(v: Int) = Grey(64, 48, ByteArray(64 * 48) { v.toByte() })
        assertTrue(planTone(flat(25), ToneWish(0f, lift = true)).stops in 0.8f..1.6f)
        assertEquals(0f, planTone(flat(130), ToneWish(0f, lift = true)).stops, 0.01f)
        assertEquals(1.5f, planTone(flat(60), ToneWish(1.5f, lift = false)).stops, 0.01f)
    }

    @Test
    fun theLightMapFollowsStrongEdges() {
        // Left half dark, right half bright: the broad light must change at the edge, not fade across it.
        val plan = planTone(Grey(128, 96, ByteArray(128 * 96) { if (it % 128 < 64) 40 else 220.toByte() }), ToneWish(1f, false))
        fun broad(x: Int): Float {
            val i = 48 * 128 + x
            return plan.map[i * 2] * (stopsOf(if (x < 64) 40 / 255f else 220 / 255f) + 1) + plan.map[i * 2 + 1]
        }
        assertEquals(broad(20), broad(61), 0.35f)
        assertEquals(broad(110), broad(67), 0.35f)
    }

    @Test
    fun exposuresForMergingStayInReach() {
        val iso = 100..5699
        val times = 50_000L..31_000_000_000L
        // Night in the hand: ISO 3200 at 1/15 s. Slowing to 1/12 s lowers ISO a little.
        val night = planStack(3200, 66_000_000, iso, times, 0f, 83_000_000, 8)
        assertEquals(83_000_000.0, night.ns.toDouble(), 2e6)
        assertTrue(night.iso < 3200)
        // Bright sky: 1/500 s at ISO 100 goes two stops shorter.
        val bright = planStack(100, 2_000_000, iso, times, 2f, 30_000_000, 5)
        assertEquals(100, bright.iso)
        assertEquals(500_000.0, bright.ns.toDouble(), 2e4)
        assertEquals(2f, bright.stopsUnder, 0.05f)
        // At the limit of the sensor it says how far it really got.
        assertEquals(0f, planStack(100, 50_000, iso, times, 2f, 30_000_000, 5).stopsUnder, 0.05f)
    }
}
