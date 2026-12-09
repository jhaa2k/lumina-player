package com.lumina.player

import org.junit.Assert.assertEquals
import org.junit.Test

class LuminaScreenModeTest {
    @Test fun portraitAndLandscapeMatchVideo() {
        assertEquals(ProScreenMode.Portrait, autoLuminaScreen(1080, 1920, 1f, 0))
        assertEquals(ProScreenMode.LandscapeLeft, autoLuminaScreen(1920, 1080, 1f, 0))
    }

    @Test fun anamorphicAndRotationMetadataAffectDisplayShape() {
        assertEquals(ProScreenMode.Portrait, autoLuminaScreen(1920, 1080, 1f, 90))
        assertEquals(ProScreenMode.LandscapeLeft, autoLuminaScreen(720, 576, 16f / 15, 0))
        assertEquals(ProScreenMode.Device, autoLuminaScreen(720, 720, 1f, 0))
        assertEquals(ProScreenMode.Device, autoLuminaScreen(0, 0, 1f, 0))
    }
}
