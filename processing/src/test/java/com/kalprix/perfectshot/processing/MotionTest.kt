package com.kalprix.perfectshot.processing

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    private val f = 0.8
    private val w = 9.0 / 16
    private val ms = 1_000_000L

    /** Held upright and looking at the horizon: the phone's top is the world's up. */
    private val upright = Turn.about(1.0, 0.0, 0.0, 90.0)

    /** Where something in the world shows up in the camera's own picture. */
    private fun seen(phone: Turn, world: DoubleArray, front: Boolean): Pair<Double, Double> {
        val m = phone.back.rows()
        val d = DoubleArray(3) { m[it * 3] * world[0] + m[it * 3 + 1] * world[1] + m[it * 3 + 2] * world[2] }
        val z = if (front) d[2] else -d[2]
        return (f * d[0] / z / w + .5) to (f * d[1] / z + .5)
    }

    /** Where the finished picture shows it: undoes the matrix by searching. */
    private fun shown(h: FloatArray, at: Pair<Double, Double>): Pair<Double, Double> {
        var u = .5; var v = .5
        repeat(200) {
            val z = h[2] * u + h[5] * v + h[8]
            u += ((at.first - (h[0] * u + h[3] * v + h[6]) / z)) * .5
            v += ((at.second - (h[1] * u + h[4] * v + h[7]) / z)) * .5
        }
        return u to v
    }

    private fun shake(plan: SteadyPlan, front: Boolean, move: (Double) -> Turn): Pair<Double, Double> {
        val log = MotionLog()
        val steadier = Steadier(plan, log, front).also { it.focal = f; it.shape = w }
        val ahead = doubleArrayOf(0.0, if (front) -1.0 else 1.0, 0.0)
        val raw = ArrayList<Pair<Double, Double>>(); val done = ArrayList<Pair<Double, Double>>()
        for (t in 0..8000 step 5) {
            log.add(t * ms, move(t / 1000.0))
            if (t % 35 != 0 || t < 2000) { if (t % 35 == 0) steadier.matrix(t * ms); continue }
            val p = seen(move(t / 1000.0), ahead, front)
            raw += p; done += shown(steadier.matrix(t * ms), p)
        }
        fun jitter(l: List<Pair<Double, Double>>) = l.zipWithNext { a, b -> hypot((a.first - b.first) * w, a.second - b.second) }.average()
        return jitter(raw) to jitter(done)
    }

    @Test fun shakeGetsSmallerForBothCamerasAndAllDirections() {
        for (front in listOf(false, true)) for ((x, y) in listOf(1.0 to 0.0, 0.0 to 1.0)) {
            val (raw, done) = shake(SteadyPlan(.7, false, 1.4f), front) { t -> upright * Turn.about(x, y, 0.0, 2 * sin(t * 12)) }
            println("front $front axis $x,$y: shake $raw to $done")
            assertTrue("front $front $x $y: $raw $done", done < raw * .4)
        }
    }

    @Test fun rollShakeGetsSmallerToo() {
        for (front in listOf(false, true)) {
            val log = MotionLog(); val s = Steadier(SteadyPlan(.7, false, 1.4f), log, front).also { it.focal = f; it.shape = w }
            var most = 0.0
            for (t in 0..5000 step 5) {
                val phone = upright * Turn.about(0.0, 0.0, 1.0, 3 * sin(t * .012)); log.add(t * ms, phone)
                if (t % 35 == 0) { val h = s.matrix(t * ms); if (t > 2000) most = maxOf(most, abs(tilt(h, phone, front))) }
            }
            assertTrue("$front $most", most < 1.2)
        }
    }

    /** How far the world's horizon is from level in the finished picture. */
    private fun tilt(h: FloatArray, phone: Turn, front: Boolean): Double {
        val y = if (front) -1.0 else 1.0
        val a = shown(h, seen(phone, doubleArrayOf(-.1, y, 0.0), front)); val b = shown(h, seen(phone, doubleArrayOf(.1, y, 0.0), front))
        var angle = Math.toDegrees(atan2(b.second - a.second, (b.first - a.first) * w))
        if (angle > 90) angle -= 180; if (angle < -90) angle += 180
        return angle
    }

    @Test fun horizonBecomesLevel() {
        for (front in listOf(false, true)) for (roll in listOf(-20.0, -7.0, 12.0, 22.0)) {
            val phone = upright * Turn.about(0.0, 0.0, 1.0, roll)
            val log = MotionLog().also { it.add(0, phone); it.add(10 * ms, phone) }
            val s = Steadier(SteadyPlan(null, true, 1.65f), log, front).also { it.focal = f; it.shape = w }
            assertTrue(abs(tilt(Steadier.STILL, phone, front)) > 5)
            assertEquals("$front $roll", 0.0, tilt(s.matrix(5 * ms), phone, front), .3)
        }
    }

    @Test fun horizonWorksHeldSideways() {
        // Turned clockwise, as seen by the person holding it, so the left edge is up.
        val phone = upright * Turn.about(0.0, 0.0, 1.0, -90.0 + 9)
        val log = MotionLog().also { it.add(0, phone); it.add(10 * ms, phone) }
        val s = Steadier(SteadyPlan(null, true, 1.65f), log, false).also { it.focal = f; it.shape = w; it.held = 90 }
        val h = s.matrix(5 * ms)
        val a = shown(h, seen(phone, doubleArrayOf(-.1, 1.0, 0.0), false)); val b = shown(h, seen(phone, doubleArrayOf(.1, 1.0, 0.0), false))
        // Level now means straight up and down in the phone's own upright picture.
        assertEquals(0.0, (b.first - a.first) * w, .001); assertTrue(abs(b.second - a.second) > .05)
    }

    @Test fun neverShowsBeyondTheEdge() {
        val log = MotionLog(); val s = Steadier(SteadyPlan(.7, true, 1.4f), log, false).also { it.focal = f; it.shape = w }
        for (t in 0..6000 step 5) {
            log.add(t * ms, upright * Turn.about(0.6, 0.8, 0.0, 40 * sin(t * .003)) * Turn.about(0.0, 0.0, 1.0, 50 * sin(t * .002)))
            if (t % 35 != 0) continue
            val h = s.matrix(t * ms)
            for (u in 0..1) for (v in 0..1) {
                val z = h[2] * u + h[5] * v + h[8]
                assertTrue((h[0] * u + h[3] * v + h[6]) / z in -.001f..1.001f); assertTrue((h[1] * u + h[4] * v + h[7]) / z in -.001f..1.001f)
            }
        }
    }

    @Test fun withoutSensorsItOnlyCrops() {
        val h = Steadier(SteadyPlan(.7, true, 2f), MotionLog(), false).matrix(0)
        assertEquals(.25f, h[6] / h[8], .001f); assertEquals(.75f, (h[0] + h[6]) / h[8], .001f); assertEquals(.75f, (h[4] + h[7]) / h[8], .001f)
    }

    @Test fun remembersAndMeasuresMovement() {
        val log = MotionLog()
        assertNull(log.spread(1000)); for (t in 0..3000 step 10) log.add(t * ms, Turn.about(0.0, 1.0, 0.0, t / 1000.0))
        assertEquals(1.505, log.at(1505 * ms)!!.angle, .001); assertEquals(2.0, log.spread(2000 * ms)!!, .02)
        assertNull(log.at(3400 * ms)); assertNull(MotionLog().at(5))
    }

    @Test fun findsTheRightClock() {
        val sleep = 9_000_000_000_000L
        assertEquals(1000 * ms + sleep, sensorTime(1000 * ms, 1050 * ms + sleep, 1050 * ms))
        assertEquals(1000 * ms + sleep, sensorTime(1000 * ms + sleep, 1050 * ms + sleep, 1050 * ms))
        assertEquals(1000 * ms, sensorTime(1000 * ms, 1050 * ms, 1050 * ms))
    }
}
