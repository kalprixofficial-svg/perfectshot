package com.kalprix.perfectshot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.kalprix.perfectshot.processing.LongStack
import com.kalprix.perfectshot.processing.PhotoStack
import com.kalprix.perfectshot.processing.ToneWish
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Merges made-up photos, where the right answer is known exactly. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class PhotoStackTest {
    private val w = 1200
    private val h = 900
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    /** A scene with edges, writing and smooth parts, moved and turned like an unsteady hand, and a ball at [ball]. */
    private fun scene(dx: Float = 0f, dy: Float = 0f, turn: Float = 0f, ball: Float? = null): Bitmap {
        val photo = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(photo)
        canvas.concat(Matrix().apply { setRotate(turn, w / 2f, h / 2f); postTranslate(dx, dy) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(-200f, -200f, w + 200f, h + 200f, Color.rgb(70, 90, 120), Color.rgb(170, 150, 110), Shader.TileMode.CLAMP)
        canvas.drawRect(-200f, -200f, w + 200f, h + 200f, paint)
        paint.shader = null
        val random = Random(7)
        repeat(160) {
            paint.color = Color.rgb(40 + random.nextInt(170), 40 + random.nextInt(170), 40 + random.nextInt(170))
            val x = random.nextInt(w + 200) - 100f
            val y = random.nextInt(h + 200) - 100f
            canvas.drawRect(x, y, x + 15 + random.nextInt(90), y + 15 + random.nextInt(70), paint)
        }
        paint.color = Color.WHITE
        paint.textSize = 42f
        repeat(12) { canvas.drawText("PerfectShot merges photos $it", 60f + it * 23, 80f + it * 70, paint) }
        if (ball != null) {
            paint.color = Color.rgb(230, 30, 30)
            canvas.drawCircle(ball, 450f, 60f, paint)
        }
        return photo
    }

    private fun Bitmap.pixels() = IntArray(w * h).also { getPixels(it, 0, w, 0, 0, w, h) }

    private fun change(photo: Bitmap, how: (Int) -> Int): Bitmap {
        val dots = photo.pixels()
        for (i in dots.indices) {
            val p = dots[i]
            dots[i] = Color.rgb(how(Color.red(p)).coerceIn(0, 255), how(Color.green(p)).coerceIn(0, 255), how(Color.blue(p)).coerceIn(0, 255))
        }
        photo.setPixels(dots, 0, w, 0, 0, w, h)
        return photo
    }

    private fun noisy(photo: Bitmap, seed: Long): Bitmap {
        val random = Random(seed)
        return change(photo) { it + (random.nextGaussian() * 14).toInt() }
    }

    private fun file(photo: Bitmap, name: String) = File(folder, name).also { f ->
        f.outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Typical difference from the truth, away from the edges, in steps of 0 to 255. */
    private fun error(a: Bitmap, b: Bitmap, from: Int = 80, to: Int = w - 80): Double {
        val x = a.pixels()
        val y = b.pixels()
        var sum = 0.0
        var n = 0
        for (row in 80 until h - 80) for (column in from until to) {
            val d = Color.green(x[row * w + column]) - Color.green(y[row * w + column])
            sum += d * d
            n++
        }
        return sqrt(sum / n)
    }

    @Test
    fun mergingRemovesGrainWithoutBlurOrGhosts() {
        val truth = scene(ball = 300f)
        val photo = noisy(scene(ball = 300f), 1)
        val before = error(photo, truth)
        val moves = listOf(14f to -9f, -22f to 11f, 31f to 18f, -8f to -27f, 40f to -3f)
        val others = moves.mapIndexed { i, (dx, dy) ->
            file(noisy(scene(dx, dy, turn = (i - 2) * 0.3f, ball = 420f + i * 130), 10L + i), "stack$i.png")
        }
        PhotoStack.merge(photo, others, null)
        val after = error(photo, truth)
        Log.i("PerfectShotTest", "Merging: error $before before, $after after")
        // Six photos can lower grain to 41 percent at best.
        assertTrue("Error went from $before to $after", after < before * 0.62)
        // Where the ball was in the other photos there must be no trace of it.
        val dots = photo.pixels()
        val right = truth.pixels()
        for (i in 0 until 5) {
            val x = 420 + i * 130
            var red = 0
            for (y in 430..470) for (dx in -20..20) red += Color.red(dots[y * w + x + dx]) - Color.red(right[y * w + x + dx])
            assertTrue("A ghost of the ball at $x: ${red / 1681}", abs(red / 1681) < 9)
        }
        others.forEach(File::delete)
    }

    @Test
    fun hdrBrightensShadowsAndKeepsTheSky() {
        // Left: shadows. Right: a sky with clouds that an ordinary exposure would wash out.
        val real = { x: Int, y: Int -> if (x < w / 2) 0.02 + 0.02 * ((x / 40 + y / 40) % 2) else 1.0 + 1.2 * ((x / 60 + y / 60) % 2) }
        fun shot(stops: Double): Bitmap {
            val dots = IntArray(w * h) {
                val v = (255 * (real(it % w, it / w) / 2.0.pow(stops)).coerceAtMost(1.0).pow(1 / 2.2)).toInt()
                Color.rgb(v, v, v)
            }
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(dots, 0, w, 0, 0, w, h) }
        }
        val photo = shot(1.3)
        val others = (0 until 4).map { file(noisy(shot(1.3), it.toLong()), "hdr$it.png") }
        val ordinary = shot(0.0).pixels()
        PhotoStack.merge(photo, others, ToneWish(1.3f, lift = false))
        val dots = photo.pixels()
        fun at(all: IntArray, x: Int, y: Int) = Color.green(all[y * w + x])
        val shadow = at(dots, 220, 420) to at(dots, 260, 420)
        val sky = at(dots, 930, 450) to at(dots, 990, 450)
        Log.i("PerfectShotTest", "HDR: shadows $shadow, ordinary ${at(ordinary, 220, 420)} ${at(ordinary, 260, 420)}; sky $sky")
        assertTrue("Shadows too dark: $shadow", minOf(shadow.first, shadow.second) >= minOf(at(ordinary, 220, 420), at(ordinary, 260, 420)) - 6)
        assertTrue("The clouds are gone: $sky", abs(sky.first - sky.second) > 18 && maxOf(sky.first, sky.second) <= 255)
        others.forEach(File::delete)
    }

    @Test
    fun longExposuresAddUpAsChosen() {
        fun dot(i: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply {
                drawColor(Color.rgb(30, 30, 30))
                drawCircle(150f + i * 100, 450f, 30f, Paint().apply { color = Color.rgb(250, 250, 250) })
            }
        }
        for (trails in listOf(true, false)) {
            val stack = LongStack(trails)
            val result = dot(0)
            repeat(8) { stack.add(file(dot(it), "long$it.png"), keep = false) }
            stack.finish(result)
            stack.close()
            val dots = result.pixels()
            val seen = (0 until 8).map { Color.green(dots[450 * w + 150 + it * 100]) }
            val background = Color.green(dots[100 * w + 100])
            Log.i("PerfectShotTest", "Long exposure, trails $trails: lights $seen, background $background")
            assertTrue("$background", background in 28..33)
            // One eighth of the time as light: 250 becomes about 100 on screen.
            assertTrue("$trails $seen", if (trails) seen.all { it > 240 } else seen.all { it in 85..115 })
        }
    }
}
