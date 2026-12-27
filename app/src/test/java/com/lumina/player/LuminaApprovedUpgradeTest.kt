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
    @Test fun seekPreviewStaysInsideTrackAndFollowsThumb() {
        for (width in listOf(80f, 120f, 240f, 360f, 720f))
            for (card in listOf(96f, 120f, 160f)) {
                var prior = -1f
                for (step in 0..100) {
                    val offset = luminaPreviewOffset(width, card, step / 100f, 9f)
                    assertTrue(offset >= 0f && offset <= width - card.coerceAtMost(width))
                    assertTrue(offset >= prior)
                    prior = offset
                }
            }
        assertEquals(0f, luminaPreviewOffset(360f, 160f, 0f, 9f), .001f)
        assertEquals(100f, luminaPreviewOffset(360f, 160f, .5f, 9f), .001f)
        assertEquals(200f, luminaPreviewOffset(360f, 160f, 1f, 9f), .001f)
    }
    @Test fun homeGridNeverSqueezesRequestedColumns() {
        assertEquals(2, luminaReadableGridColumns(4, 320, 1f))
        assertEquals(1, luminaReadableGridColumns(4, 320, 2f))
        assertEquals(4, luminaReadableGridColumns(4, 720, 1f))
        assertEquals(2, luminaReadableGridColumns(2, 720, 1f))
        for (width in 240..1000 step 10) for (scale in listOf(1f, 1.3f, 2f)) {
            assertTrue(luminaReadableGridColumns(4, width, scale) in 1..4)
            assertTrue(luminaReadableGridColumns(4, width, scale) <= luminaReadableGridColumns(4, width, 1f))
        }
    }
}
