package com.lumina.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.*

@Composable
internal fun LuminaColorEditor(initial: Int, onColor: (Int) -> Unit) {
    val initialHsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    val latest by rememberUpdatedState(onColor)
    fun emit() { latest(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value))) }
    val color = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value)))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(172.dp)
            .pointerInput(Unit) {
                detectTapGestures { point ->
                    val dx = point.x - size.width / 2f; val dy = point.y - size.height / 2f
                    hue = ((atan2(dy, dx) * 180f / PI.toFloat()) + 360f) % 360f
                    saturation = (hypot(dx, dy) / (minOf(size.width, size.height) / 2f)).coerceIn(0f, 1f)
                    emit()
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val dx = change.position.x - size.width / 2f; val dy = change.position.y - size.height / 2f
                    hue = ((atan2(dy, dx) * 180f / PI.toFloat()) + 360f) % 360f
                    saturation = (hypot(dx, dy) / (minOf(size.width, size.height) / 2f)).coerceIn(0f, 1f)
                    emit()
                }
            }) {
            val radius = minOf(size.width, size.height) / 2f
            drawCircle(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)), radius)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), radius = radius), radius)
            val angle = hue * PI.toFloat() / 180f
            val point = center + Offset(cos(angle), sin(angle)) * (radius * saturation * .96f)
            drawCircle(Color.Black, 8.dp.toPx(), point, style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, 8.dp.toPx(), point, style = Stroke(1.5.dp.toPx()))
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(32.dp).background(color, CircleShape))
        Text(String.format(java.util.Locale.ROOT, "#%06X", android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value)) and 0xffffff))
    }
    Text("Hue")
    LuminaRulerSlider(hue, { hue = it; emit() }, valueRange = 0f..360f)
    Text("Saturation")
    LuminaRulerSlider(saturation, { saturation = it; emit() }, valueRange = 0f..1f)
    Text("Brightness")
    LuminaRulerSlider(value, { value = it; emit() }, valueRange = 0f..1f)
}
