package com.kalprix.perfectshot.camera

import com.kalprix.perfectshot.capability.CameraCapabilities
import com.kalprix.perfectshot.settings.FlashChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraRulesTest {
    private fun lens(id: String, mm: Float, zoom: ClosedFloatingPointRange<Float> = 1f..8f, parent: String? = null, listed: Boolean = true) =
        CameraCapabilities(id = id, parentId = parent, listed = listed, focalMm = mm, sensorMm = 34.6f to 25.98f, zoom = zoom)

    private fun labels(vararg lenses: CameraCapabilities) =
        zoomStops(false, lenses.toList()).map { it.label + (if (it.digital) "d" else "") + (it.cameraId?.let { id -> "@$id" } ?: "") }

    @Test fun onlyTheMainLensGivesOneAndTwo() = assertEquals(listOf("1x", "2xd"), labels(lens("0", 26f)))

    @Test fun lensesInsideOneCameraBecomeZoomSteps() = assertEquals(
        listOf("0.6x", "1x", "2x", "3xd"),
        labels(lens("0", 26f, 0.6f..10f), lens("2", 16f, parent = "0"), lens("3", 52f, parent = "0")),
    )

    @Test fun separateLensesOpenTheirOwnCamera() = assertEquals(
        listOf("0.6x@2", "1x", "2x@3"),
        labels(lens("0", 26f), lens("2", 16f), lens("3", 52f)),
    )

    @Test fun blockedLensesAndMissingZoomGiveNoButtons() {
        assertEquals(listOf("1x", "2xd"), labels(lens("0", 26f), lens("2", 16f, listed = false)))
        assertEquals(listOf("1x"), labels(lens("0", 26f, 1f..1f)))
        assertEquals(listOf("1x"), zoomStops(true, listOf(lens("0", 26f))).map { it.label })
    }

    @Test fun picksTheRightLight() {
        fun light(c: FlashChoice, flash: Boolean, front: Boolean, dark: Boolean = false, torch: Boolean = false) =
            chooseLight(c, flash, front, dark, torch)
        assertEquals(Light.FLASH, light(FlashChoice.ON, flash = true, front = false))
        assertEquals(Light.FLASH_IF_NEEDED, light(FlashChoice.AUTO, flash = true, front = false))
        assertEquals(Light.SCREEN, light(FlashChoice.ON, flash = false, front = true))
        assertEquals(Light.NONE, light(FlashChoice.AUTO, flash = false, front = true))
        assertEquals(Light.SCREEN, light(FlashChoice.AUTO, flash = false, front = true, dark = true))
        assertEquals(Light.NONE, light(FlashChoice.ON, flash = false, front = false))
        assertEquals(Light.NONE, light(FlashChoice.ON, flash = true, front = false, torch = true))
    }

    @Test fun heatSlowsAnalysisBeforeStoppingVideo() {
        assertNull(heatPlan(0).message)
        assertTrue(heatPlan(3).analysisGapMs!! > heatPlan(2).analysisGapMs!!)
        assertFalse(heatPlan(3).stopRecording)
        assertTrue(heatPlan(4).stopRecording)
        assertNull(heatPlan(4).analysisGapMs)
    }

    @Test fun buttonsTurnUprightWithoutDithering() {
        assertEquals(0, nextTurn(0, 50)); assertEquals(0, nextTurn(0, 310))
        assertEquals(-90, nextTurn(0, 80)); assertEquals(-90, nextTurn(-90, 40))
        assertEquals(0, nextTurn(-90, 20)); assertEquals(90, nextTurn(0, 270))
        assertEquals(180, nextTurn(0, 180)); assertEquals(0, nextTurn(180, 359))
    }
}
