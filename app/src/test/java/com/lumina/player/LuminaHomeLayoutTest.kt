package com.lumina.player
import org.junit.Assert.assertEquals
import org.junit.Test

class LuminaHomeLayoutTest {
    @Test fun folderTilesAdaptToNarrowScreensAndLargeText() {
        assertEquals(1, luminaHomeFolderColumns(240f, 1f))
        assertEquals(1, luminaHomeFolderColumns(295f, 1f))
        assertEquals(2, luminaHomeFolderColumns(296f, 1f))
        assertEquals(2, luminaHomeFolderColumns(400f, 1.25f))
        assertEquals(1, luminaHomeFolderColumns(400f, 1.3f))
    }
}
