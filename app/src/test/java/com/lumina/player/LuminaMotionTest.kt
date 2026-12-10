package com.lumina.player
import org.junit.Assert.assertEquals
import org.junit.Test
class LuminaMotionTest {
    @Test fun modesUseShortDurations() {
        assertEquals(180, luminaMotionMillis("Smooth"))
        assertEquals(100, luminaMotionMillis("Fast"))
        assertEquals(0, luminaMotionMillis("Off"))
        assertEquals(180, luminaMotionMillis("unknown"))
    }
}
