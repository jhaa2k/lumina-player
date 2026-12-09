package com.lumina.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

internal val LocalLuminaRuler = staticCompositionLocalOf { true }

/** Reference marks do not quantize sliders: the native control keeps its exact step and semantics. */
@Composable
internal fun LuminaRulerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) .62f else .30f)
    Column(modifier.fillMaxWidth()) {
        Slider(value = value, onValueChange = onValueChange, enabled = enabled,
            valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished)
        if (LocalLuminaRuler.current) {
            Canvas(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(7.dp)) {
                for (index in 0..12) {
                    val x = size.width * index / 12f
                    val mark = if (index % 3 == 0) 6.dp else 3.dp
                    drawLine(tint, Offset(x, 0f), Offset(x, mark.toPx()), 1.dp.toPx())
                }
            }
        }
    }
}
