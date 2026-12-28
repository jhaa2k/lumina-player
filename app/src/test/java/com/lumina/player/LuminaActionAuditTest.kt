package com.lumina.player

import org.junit.Assert.*
import org.junit.Test

class LuminaActionAuditTest {
    @Test fun shortcutsAreUniqueAndUseCanonicalLabels() {
        val labels = luminaQuickOptions.map(::luminaQuickLabel)
        assertEquals(labels.size, labels.toSet().size)
        for (first in luminaQuickOptions + "invalid") for (second in luminaQuickOptions + "invalid") {
            val selected = luminaActiveQuickTools(first, second)
            assertEquals(selected.size, selected.distinct().size)
            assertTrue(selected.all { it != "Off" && it in luminaQuickOptions })
            assertEquals(selected.size, selected.map(::luminaQuickLabel).toSet().size)
        }
        assertEquals("Audio tracks", luminaQuickLabel("Audio"))
        assertEquals("Video information", luminaQuickLabel("Video info"))
    }

    @Test fun durationNeverAppearsTwice() {
        for (details in listOf(false,true)) for (badge in listOf(false,true)) for (thumbs in listOf(false,true)) {
            val inDetails = luminaDurationInDetails(details,badge,thumbs)
            assertFalse(inDetails && badge && thumbs)
            assertEquals(details && !(badge && thumbs), inDetails)
        }
    }

    @Test fun manualSubtitleInputCanReachFullPrecision() {
        assertEquals(55555f, luminaNumericValue("55555", -60000f..60000f, 0, 1f)!!, .001f)
        assertEquals(-12345f, luminaNumericValue("-12345", -60000f..60000f, 0, 1f)!!, .001f)
        assertNull(luminaNumericValue("60001", -60000f..60000f, 0, 1f))
    }

    @Test fun maximumDraggingThumbNeverClips() {
        for (thumb in 3..9) {
            val pad = luminaTimelineInset(thumb)
            assertTrue(pad >= thumb + 2f)
            assertEquals(0f, luminaPreviewOffset(360f,160f,0f,pad),.001f)
            assertEquals(200f, luminaPreviewOffset(360f,160f,1f,pad),.001f)
        }
    }

    @Test fun backupSchemaHasOneEntryPerKeyAndValidDefaults() {
        for (group in proBackupGroups) {
            assertEquals(group.settings.size, group.settings.map { it.key }.toSet().size)
            group.settings.filterNot { it.key == "user_presets" }.forEach { assertTrue(it.key, it.allowed(it.default)) }
        }
        val keys = proBackupGroups.first { it.id == "player" }.settings.map { it.key }.toSet()
        LibraryFacet.entries.forEach { assertTrue("library_facet_${it.name}" in keys) }
        assertTrue("pro_gesture_hold_millis" in keys)
        assertTrue("pro_gesture_skip_seconds" in keys)
        assertFalse("overlay_blur" in keys)
    }
}
