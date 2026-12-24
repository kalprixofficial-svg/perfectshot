package com.kalprix.perfectshot.camera

import com.kalprix.perfectshot.processing.LiveTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolMaskTest {
    private fun mask(tools: LiveTools, light: (Int, Int) -> Int) = ToolMask.of(20, 20, tools, { c, r -> c to r }, light)

    @Test fun zebraStripesOnlyBrightParts() {
        val m = mask(LiveTools(zebraFrom = .7f)) { x, _ -> if (x < 10) 220 else 100 }
        assertTrue(m.colours.withIndex().none { (i, c) -> i % 20 >= 10 && c != 0 })
        assertEquals(80, m.colours.count { it == ToolMask.STRIPE })
    }

    @Test fun clippingMarksBothEnds() {
        val m = mask(LiveTools(clipping = true)) { x, _ -> if (x < 5) 0 else if (x < 15) 128 else 255 }
        assertEquals(100, m.colours.count { it == ToolMask.DARK }); assertEquals(100, m.colours.count { it == ToolMask.BRIGHT })
    }

    @Test fun peakingMarksSharpEdgesOnly() {
        assertTrue(mask(LiveTools(peakingAbove = .3f)) { x, _ -> if (x < 10) 20 else 220 }.colours.any { it == ToolMask.EDGE })
        assertTrue(mask(LiveTools(peakingAbove = .3f)) { x, _ -> x * 10 }.colours.all { it == 0 })
    }
}
