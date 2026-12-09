package com.lumina.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class LuminaPopupBlurTest {
    @Test fun constantColorRemainsConstant() {
        val pixels = IntArray(12) { 0xff336699.toInt() }
        assertArrayEquals(pixels, luminaBlurPixels(pixels, 4, 3, 5))
    }
    @Test fun zeroRadiusPreservesPixels() {
        val pixels = intArrayOf(0xff000000.toInt(), 0xffffffff.toInt())
        assertArrayEquals(pixels, luminaBlurPixels(pixels, 2, 1, 0))
    }
    @Test fun mixesAdjacentColors() {
        val pixels = intArrayOf(0xff000000.toInt(), 0xffffffff.toInt(), 0xff000000.toInt())
        assertEquals(85, luminaBlurPixels(pixels, 3, 1, 1)[1] and 255)
    }
}
