package com.lumina.player
import org.junit.Assert.*
import org.junit.Test

class LuminaApprovedUpgradeTest {
    @Test fun sharedSortIdentifiersAndDefaults() {
        assertEquals(8, VideoOrder.entries.size)
        val sort = proBackupGroups.first { it.id == "player" }.settings.first { it.key == "library_sort" }
        for (value in VideoOrder.entries) {
            assertEquals(value, luminaVideoOrder(value.name))
            assertEquals(value.name, proBackupValue(sort, value.name))
        }
        assertEquals("Recent", proBackupValue(sort, "Invalid"))
        assertEquals(VideoOrder.Name, luminaVideoOrder("Name"))
        assertFalse(VideoOrder.Name.defaultDescending)
        assertTrue(VideoOrder.Resolution.defaultDescending)
    }
    @Test fun readableColumnsAndBalancedRows() {
        for (width in listOf(200f, 232f, 280f, 360f, 440f, 700f))
            for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
                val columns = luminaPanelColumns(width, scale)
                assertTrue(columns in 1..4)
                assertTrue(columns <= luminaPanelColumns(width, 1f))
                assertEquals(11, luminaPanelRowSizes(11, columns).sum())
            }
        assertEquals(1, luminaPanelColumns(280f, 2f))
    }
    @Test fun subtitleRangesContainExactOffset() {
        for (offset in -60_000..60_000 step 137) for (preferred in luminaSubtitleSyncRanges) {
            val range = luminaSubtitleRange(offset, preferred)
            assertTrue(range in luminaSubtitleSyncRanges)
            assertTrue(kotlin.math.abs(offset) <= range)
            assertTrue(range >= preferred)
            assertEquals(0, range % luminaSubtitleStep(range))
        }
        assertEquals(60_000, luminaSubtitleRange(55_555, 2_000))
    }
}
