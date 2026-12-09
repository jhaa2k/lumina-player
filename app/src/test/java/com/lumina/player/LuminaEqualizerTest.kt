package com.lumina.player

import org.junit.Assert.assertEquals
import org.junit.Test

class LuminaEqualizerTest {
    @Test fun flatCurveStaysFlatAcrossFrequencyRange() {
        listOf(20.0, 60.0, 120.0, 910.0, 14000.0, 21000.0).forEach {
            assertEquals(0, luminaEqMillibels(List(5) { 0 }, it))
        }
    }
    @Test fun customBandsMatchTheirCentersAndExtrapolateLastValue() {
        val gains = listOf(6, 3, 0, -1, -2)
        assertEquals(600, luminaEqMillibels(gains, 60.0))
        assertEquals(300, luminaEqMillibels(gains, 230.0))
        assertEquals(0, luminaEqMillibels(gains, 910.0))
        assertEquals(-100, luminaEqMillibels(gains, 3600.0))
        assertEquals(-200, luminaEqMillibels(gains, 21000.0))
    }
}
