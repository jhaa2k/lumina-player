package com.lumina.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt

internal val LocalLuminaRuler = staticCompositionLocalOf { true }

internal fun luminaNumericValue(text: String, range: ClosedFloatingPointRange<Float>, steps: Int, displayScale: Float): Float? {
    val raw = text.trim().replace(',', '.').toFloatOrNull()?.div(displayScale) ?: return null
    if (!raw.isFinite() || raw !in range) return null
    if (steps <= 0) return raw
    val step = (range.endInclusive - range.start) / (steps + 1)
    return (range.start + ((raw - range.start) / step).roundToInt() * step).coerceIn(range)
}
private fun displayNumber(value: Float) = String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')

/** Native slider gestures, keyboard and accessibility with a 2dp rail and editable numeric value. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LuminaRulerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    displayScale: Float = 1f,
    unit: String = "",
    exactValueRange: ClosedFloatingPointRange<Float> = valueRange,
    exactSteps: Int = steps,
    onExactValueChange: (Float) -> Unit = onValueChange,
) {
    val colors = MaterialTheme.colorScheme
    val active = if (enabled) colors.primary else colors.onSurface.copy(alpha = .38f)
    val inactive = colors.onSurface.copy(alpha = if (enabled) .26f else .12f)
    val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
    val ticks = LocalLuminaRuler.current
    var editing by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Slider(value = value.coerceIn(valueRange), onValueChange = onValueChange,
                modifier = Modifier.weight(1f), enabled = enabled, valueRange = valueRange,
                steps = steps, onValueChangeFinished = onValueChangeFinished,
                // Material3 measures the thumb with a minimum height. A tiny
                // top-aligned child can sit above the rail inside that slot.
                // Both slots use the same 24dp box and their actual draw centers.
                thumb = { Canvas(Modifier.size(24.dp)) { drawCircle(active, radius = 5.dp.toPx(), center = center) } },
                track = {
                    Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                        val y = center.y
                        val rtl = layoutDirection == LayoutDirection.Rtl
                        fun xAt(f: Float) = size.width * if (rtl) 1f - f else f
                        drawLine(inactive, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round)
                        if (fraction > 0f) drawLine(active, Offset(xAt(0f), y), Offset(xAt(fraction), y), 2.dp.toPx(), StrokeCap.Round)
                        if (ticks) {
                            for (index in 0..12) {
                                val x = xAt(index / 12f)
                                val start = y + 7.dp.toPx()
                                val end = y + (if (index % 3 == 0) 11.dp else 9.dp).toPx()
                                drawLine(inactive, Offset(x, start), Offset(x, end), 1.dp.toPx())
                            }
                        }
                    }
                })
            TextButton(onClick = { input = displayNumber(value * displayScale); editing = true }, enabled = enabled,
                modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = "Enter exact value" },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                Text(displayNumber(value * displayScale) + unit, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    if (editing) {
        val parsed = luminaNumericValue(input, exactValueRange, exactSteps, displayScale)
        AlertDialog(onDismissRequest = { editing = false }, title = { Text("Enter value") },
            text = { OutlinedTextField(input, { input = it.take(18) }, singleLine = true,
                label = { Text("${displayNumber(exactValueRange.start * displayScale)} – ${displayNumber(exactValueRange.endInclusive * displayScale)}$unit") },
                keyboardOptions = KeyboardOptions(keyboardType = if (exactValueRange.start < 0f) KeyboardType.Text else KeyboardType.Decimal), isError = parsed == null) },
            confirmButton = { TextButton(enabled = parsed != null, onClick = {
                parsed?.let { onExactValueChange(it); onValueChangeFinished?.invoke(); editing = false }
            }) { Text("Apply") } }, dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } })
    }
}
