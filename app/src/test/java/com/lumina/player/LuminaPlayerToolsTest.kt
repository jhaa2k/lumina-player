package com.lumina.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LuminaPlayerToolsTest {
    @Test fun parsesTimeFormats() {
        assertEquals(9000L, luminaParseTime("9"))
        assertEquals(83000L, luminaParseTime("01:23"))
        assertEquals(3723000L, luminaParseTime("1:02:03"))
    }
    @Test fun rejectsInvalidInput() {
        listOf("", "1:60", "1::2", "-2", "abc", "1:2:3:4").forEach { assertNull(luminaParseTime(it)) }
    }
}
