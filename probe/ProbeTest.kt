package com.kalprix.perfectshot

import android.media.MediaExtractor
import android.media.MediaFormat
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kalprix.perfectshot.settings.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProbeTest : PhoneTest() {
    private val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    private fun one(name: String, pro: Boolean, look: Look = Look(), kind: VideoKind = VideoKind.STANDARD) {
        SettingsStore.session = CameraSettings(front = true, mode = CameraMode.VIDEO, pro = pro, video = VideoSettings(size = VideoSize.HD, kind = kind), look = look)
        ActivityScenario.launch(MainActivity::class.java).use {
            appears(By.desc("Record video"))
            Thread.sleep(6000)
            tapOn(By.desc("Record video"))
            Thread.sleep(9000)
            tapOn(By.desc("Stop recording"))
            appears(By.desc("Record video"), 40)
            Thread.sleep(2500)
            val x = MediaExtractor()
            x.setDataSource(instrumentation.targetContext, newest(videos), null)
            val said = (0 until x.trackCount).joinToString { t ->
                x.selectTrack(t)
                var n = 0
                while (x.sampleTrackIndex == t) { n++; if (!x.advance()) break }
                x.unselectTrack(t); x.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val f = x.getTrackFormat(t)
                "${f.getString(MediaFormat.KEY_MIME)} ${f.getLong(MediaFormat.KEY_DURATION) / 1000} ms in $n"
            }
            Log.i("PerfectShotTest", "PROBE $name: $said")
        }
    }

    @Test
    fun compare() {
        for (round in 1..2) for (off in listOf("f", "", "m", "s", "a", "ms", "msa")) {
            com.kalprix.perfectshot.camera.Off.what = off
            com.kalprix.perfectshot.camera.Off.calls = 0
            one("without [$off] $round", true)
            Log.i("PerfectShotTest", "PROBE level updates [$off] $round: ${com.kalprix.perfectshot.camera.Off.calls}")
        }
        one("simple", false)
    }
}
