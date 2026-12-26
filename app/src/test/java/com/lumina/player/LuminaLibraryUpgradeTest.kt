package com.lumina.player
import org.junit.Assert.*
import org.junit.Test

class LuminaLibraryUpgradeTest {
    @Test fun renamePreservesExtensionAndRejectsPaths() {
        assertEquals("New title.MP4", luminaRename("Old title.MP4", " New title "))
        assertEquals("archive.final", luminaVideoStem("archive.final.mp4"))
        assertNull(luminaRename("clip.mp4", "../clip"))
        assertNull(luminaRename("clip.mp4", "bad\\name"))
        assertNull(luminaRename("clip.mp4", "clip"))
        assertNull(luminaRename("clip.mp4", ""))
        assertNull(luminaRename("clip.mp4", "a".repeat(260)))
    }
    @Test fun progressAndNewBadgeAreBounded() {
        assertEquals(.5f, luminaWatchFraction(500,1000),.001f)
        assertEquals(1f, luminaWatchFraction(2000,1000),.001f)
        assertEquals(0f, luminaWatchFraction(120,0),.001f)
        assertEquals(0f, luminaWatchFraction(-10,100),.001f)
        assertTrue(luminaIsNew(1000, 1001))
        assertFalse(luminaIsNew(1000, 1000 + 7*86400))
        assertFalse(luminaIsNew(1000, 999))
        assertFalse(luminaIsNew(0, 1000))
    }
    @Test fun panKeepsFocusWithinScreen() {
        assertEquals(.5f, luminaPanFocus(.5f,300f,500,1f),.001f)
        assertEquals(.25f, luminaPanFocus(.5f,125f,500,2f),.001f)
        assertEquals(0f, luminaPanFocus(.5f,5000f,500,2f),.001f)
        assertEquals(1f, luminaPanFocus(.5f,-5000f,500,2f),.001f)
        assertEquals(.5f, luminaPanFocus(.5f,10f,0,2f),.001f)
    }
}
