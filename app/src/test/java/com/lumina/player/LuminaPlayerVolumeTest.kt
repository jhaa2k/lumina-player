package com.lumina.player

import org.junit.Assert.assertEquals
import org.junit.Test

class LuminaPlayerVolumeTest {
    @Test fun nativeStepsStayAtMaxAboveTheBoundary() {
        assertEquals(LuminaVolumeTarget(0, 1f), luminaVolumeTarget(-1f, 2f, 0, 15))
        assertEquals(LuminaVolumeTarget(8, 1f), luminaVolumeTarget(.50f, 2f, 0, 15))
        assertEquals(LuminaVolumeTarget(15, 1f), luminaVolumeTarget(1f, 2f, 0, 15))
        assertEquals(LuminaVolumeTarget(15, 1.01f), luminaVolumeTarget(1.01f, 2f, 0, 15))
        assertEquals(LuminaVolumeTarget(15, 2f), luminaVolumeTarget(2.7f, 2f, 0, 15))
        assertEquals(LuminaVolumeTarget(14, 1f), luminaVolumeTarget(.90f, 2f, 0, 15))
    }

    @Test fun capsAndNonzeroDeviceMinimumAreRespected() {
        assertEquals(LuminaVolumeTarget(2, 1f), luminaVolumeTarget(0f, 2f, 2, 10))
        assertEquals(LuminaVolumeTarget(10, 1f), luminaVolumeTarget(2f, 1f, 2, 10))
        assertEquals(LuminaVolumeTarget(10, 1.5f), luminaVolumeTarget(2f, 1.5f, 2, 10))
        assertEquals(.5f, luminaVolumeFraction(6, 2, 10), .0001f)
        assertEquals(1.25f, luminaVolumeCap(125), .0001f)
        assertEquals(2f, luminaVolumeCap(240), .0001f)
    }

    @Test fun amplificationIsLimitedToSixDecibels() {
        assertEquals(0, luminaGainMillibels(0f))
        assertEquals(0, luminaGainMillibels(1f))
        assertEquals(352, luminaGainMillibels(1.5f))
        assertEquals(602, luminaGainMillibels(2f))
        assertEquals(602, luminaGainMillibels(4f))
    }
}
