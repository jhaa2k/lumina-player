package com.lumina.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class LuminaThemePolishTest {
    @Test fun videoOverlayContrastOverLightAndDarkFrames() {
        for (tint in listOf(Color.Black, Color.White, Color.Red, Color.Green, Color.Blue, Color.Gray, Color(0xFF8FE3FF)))
            for (accent in listOf(Color.Black, Color.White, Color.Yellow, Color.Magenta))
                for (opacity in 0..100 step 5)
                    for (foreground in listOf("Auto", "Dark", "Light")) {
                        val p = luminaOverlayPalette(tint, opacity / 100f, accent, foreground)
                        for (background in listOf(Color.Black, Color.White)) {
                            val composite = p.fill.compositeOver(background)
                            assertTrue(luminaContrast(composite.luminance(), p.ink.luminance()) >= 4.49f)
                            assertTrue(luminaContrast(composite.luminance(), p.accent.luminance()) >= 4.49f)
                        }
                    }
    }
    @Test fun exactInputsValidateRangeAndStep() {
        assertEquals(.73f, luminaNumericValue("73", 0f..1f, 0, 100f)!!, .001f)
        assertEquals(-4f, luminaNumericValue("-4", -10f..10f, 19, 1f)!!, .001f)
        assertEquals(1.25f, luminaNumericValue("1,24", .25f..4f, 74, 1f)!!, .001f)
        assertNull(luminaNumericValue("201", 0f..2f, 0, 100f))
        assertNull(luminaNumericValue("NaN", 0f..1f, 0, 1f))
        assertNull(luminaNumericValue("", 0f..1f, 0, 1f))
    }
    @Test fun allBuiltInPresetsHaveDifferentIcons() {
        assertEquals(luminaEqPresetNames.size, luminaEqPresetNames.map(::luminaEqMark).toSet().size)
    }
}
