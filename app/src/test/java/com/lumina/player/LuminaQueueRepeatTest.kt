package com.lumina.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LuminaQueueRepeatTest {
    @Test fun wrapsOnlyWhenQueueRepeatIsOn() {
        assertEquals(0, nextLuminaQueueIndex(2, 3, false, true))
        assertNull(nextLuminaQueueIndex(2, 3, true, false))
    }

    @Test fun repeatQueueOverridesDisabledAutoNextButOffDoesNot() {
        assertEquals(1, nextLuminaQueueIndex(0, 3, false, true))
        assertNull(nextLuminaQueueIndex(0, 3, false, false))
        assertEquals(1, nextLuminaQueueIndex(0, 3, true, false))
    }

    @Test fun invalidOrSingleItemQueuesDoNotAdvance() {
        assertNull(nextLuminaQueueIndex(-1, 3, true, true))
        assertNull(nextLuminaQueueIndex(3, 3, true, true))
        assertNull(nextLuminaQueueIndex(0, 1, true, true))
    }
}
