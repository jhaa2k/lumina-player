package com.lumina.player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuminaContrastTest {
    @Test fun contrastIsSymmetric() {
        assertEquals(luminaContrast(.2f, .9f), luminaContrast(.9f, .2f), .0001f)
        assertEquals(21f, luminaContrast(0f, 1f), .001f)
        assertEquals(1f, luminaContrast(.4f, .4f), .0001f)
    }
    @Test fun blackOrWhiteCanReachReadableContrast() {
        for (i in 0..100) {
            val luminance = i / 100f
            assertTrue(maxOf(luminaContrast(0f, luminance), luminaContrast(1f, luminance)) >= 4.5f)
        }
    }
}
