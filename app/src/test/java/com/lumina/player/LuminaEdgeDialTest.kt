package com.lumina.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuminaEdgeDialTest {
    @Test fun mirroredSidesUseTheSameVerticalProgress() {
        for (step in 0..100) {
            val percentage = step / 100f
            val left = luminaDialAngle(true, percentage)
            val right = luminaDialAngle(false, percentage)
            assertEquals(180f, left + right, .001f)
        }
        assertTrue(luminaDialAngle(true, 0f) > luminaDialAngle(true, 1f))
        assertTrue(luminaDialAngle(false, 0f) < luminaDialAngle(false, 1f))
    }

    @Test fun invalidGestureOvershootStopsAtTheEnds() {
        for (side in listOf(true, false)) {
            assertEquals(luminaDialAngle(side, 0f), luminaDialAngle(side, -.5f), .001f)
            assertEquals(luminaDialAngle(side, 1f), luminaDialAngle(side, 1.5f), .001f)
        }
    }
}
