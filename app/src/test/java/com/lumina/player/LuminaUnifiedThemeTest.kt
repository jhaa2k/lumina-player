package com.lumina.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class LuminaUnifiedThemeTest {
    @Test fun appRolesAndPlayerUseSameAccentForAllModesAndCustomColors() {
        val values = listOf(0,1,2,3,0xFF000000.toInt(),0xFFFFFFFF.toInt(),0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),0xFF0000FF.toInt(),0xFFFF00FF.toInt())
        val options = LuminaControlOptions(true,false,true,true,true,3,false, accent = 3, tint = 0xFFFF2200.toInt())
        for (mode in 1..3) for (accent in values) {
            val colors = luminaAppScheme(mode != 1, accent, mode == 3)
            if (mode == 3) assertEquals(Color.Black, colors.background)
            val surfaces = listOf(colors.background, colors.surface, colors.surfaceVariant, colors.surfaceContainerLow,
                colors.surfaceContainer, colors.surfaceContainerHigh, colors.surfaceContainerHighest)
            for (surface in surfaces) for (ink in listOf(colors.primary, colors.onSurface, colors.onSurfaceVariant)) {
                assertTrue("mode=$mode accent=$accent surface=$surface ink=$ink", luminaContrast(surface.luminance(), ink.luminance()) >= 4.49f)
            }
            assertTrue(luminaContrast(colors.primaryContainer.luminance(), colors.onPrimaryContainer.luminance()) >= 4.49f)
            assertTrue(luminaContrast(colors.primary.luminance(), colors.onPrimary.luminance()) >= 4.49f)
            for (opacity in 0..100 step 10) {
                val player = luminaPlayerPalette(colors, options.copy(opacity = opacity), true)
                val popup = luminaThemeOverlay(colors, opacity / 100f, colors.surfaceContainerLow)
                assertEquals(colors.primary, player.accent)
                assertEquals(colors.primary, popup.accent)
                assertEquals(colors.surfaceContainer, player.fill.copy(alpha = 1f))
                for (overlay in listOf(player,popup)) for (video in listOf(Color.Black, Color.White)) {
                    val composited = overlay.fill.compositeOver(video)
                    assertTrue(luminaContrast(composited.luminance(), overlay.ink.luminance()) >= 4.48f)
                    assertTrue(luminaContrast(composited.luminance(), overlay.accent.luminance()) >= 4.48f)
                }
            }
        }
    }
}
