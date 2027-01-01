package com.kalprix.perfectshot

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.vision.common.InputImage
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.scene.SubjectDetector
import com.kalprix.perfectshot.scene.SubjectTracker
import com.kalprix.perfectshot.scene.Tracked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real detection models on real photos. */
@RunWith(AndroidJUnit4::class)
class DetectionTest {
    private fun look(name: String): Tracked {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val photo = assets.open(name).use(BitmapFactory::decodeStream)
        val image = InputImage.fromBitmap(photo, 0)
        val tracker = SubjectTracker()
        val detector = SubjectDetector.shared
        return SubjectDetector.thread.submit<Tracked> {
            detector.startFresh()
            var result: Tracked? = null
            for (i in 0..20) {
                val found = detector.detect(image, i * 200L) { it }
                result = tracker.update(found, i * 200L)
                if (i == 20) Log.i("PerfectShotTest", "$name -> $result from $found")
            }
            result!!
        }.get()
    }

    @Test
    fun findsAPersonsFace() {
        val seen = look("person.jpg")
        assertEquals(Scene.PERSON, seen.scene)
        // The face is near the top, slightly left of centre.
        val face = seen.box!!
        assertTrue("$face", face.contains(0.44f, 0.22f))
        // Focus goes to an eye, which sits in the middle part of the face.
        val (x, y) = seen.eye!!
        assertTrue("Eye at $x, $y in $face", face.contains(x, y) && y < face.top + face.height * 0.6f)
    }

    @Test
    fun recognisesACat() = assertEquals(Scene.PET, look("cat.jpg").scene)

    @Test
    fun recognisesCoffee() {
        val seen = look("coffee.jpg")
        assertEquals(Scene.FOOD, seen.scene)
        assertNotNull(seen.box)
    }
}
