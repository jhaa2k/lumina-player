package com.lumina.player
import org.junit.Assert.*
import org.junit.Test

class LuminaPanelLayoutTest {
    @Test fun balancedRowsHaveNoUnusedCells() {
        assertEquals(listOf(3,2,2), luminaPanelRowSizes(7,3))
        assertEquals(listOf(2,2), luminaPanelRowSizes(4,3))
        assertEquals(listOf(3,3,2), luminaPanelRowSizes(8,3))
        for (count in 1..40) for (columns in 1..4) {
            val sizes = luminaPanelRowSizes(count, columns)
            assertEquals(count, sizes.sum())
            assertTrue(sizes.all { it in 1..columns })
            assertTrue(sizes.maxOrNull()!! - sizes.minOrNull()!! <= 1)
        }
    }
}
