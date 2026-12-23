package com.kalprix.perfectshot.camera

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraMathTest {
    @Test
    fun rotationFollowsHowThePhoneIsHeld() {
        assertEquals(Surface.ROTATION_0, surfaceRotationFor(0))
        assertEquals(Surface.ROTATION_0, surfaceRotationFor(359))
        assertEquals(Surface.ROTATION_270, surfaceRotationFor(90))
        assertEquals(Surface.ROTATION_180, surfaceRotationFor(180))
        assertEquals(Surface.ROTATION_90, surfaceRotationFor(270))
    }

    @Test
    fun pinchStaysInsideTheCameraRange() {
        assertEquals(2f, zoomAfterPinch(1f, 2f, 0.5f, 8f), 0.001f)
        assertEquals(8f, zoomAfterPinch(6f, 2f, 0.5f, 8f), 0.001f)
        assertEquals(0.5f, zoomAfterPinch(1f, 0.1f, 0.5f, 8f), 0.001f)
    }

    @Test
    fun pinchIsSafeWhenTheCameraCannotZoom() {
        assertEquals(1f, zoomAfterPinch(1f, 3f, 1f, 1f), 0.001f)
        assertEquals(1f, zoomAfterPinch(1f, 3f, 1f, 0f), 0.001f)
    }

    @Test
    fun zoomLabelIsShort() {
        assertEquals("1.0x", zoomLabel(1f))
        assertEquals("2.4x", zoomLabel(2.36f))
    }
}
