package com.lumina.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    fun current() = android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value))
    fun hexOf(c: Int) = String.format(java.util.Locale.ROOT, "%06X", c and 0xffffff)
    var hex by remember { mutableStateOf(hexOf(initial)) }
    fun emit() { val c = current(); hex = hexOf(c); latest(c) }
    fun choose(c: Int) { val hsv = FloatArray(3); android.graphics.Color.colorToHSV(c, hsv); hue = hsv[0]; saturation = hsv[1]; value = hsv[2]; emit() }
    LaunchedEffect(initial) {
        if (current() != initial) { val hsv = FloatArray(3); android.graphics.Color.colorToHSV(initial, hsv); hue = hsv[0]; saturation = hsv[1]; value = hsv[2]; hex = hexOf(initial) }
    }
    val color = Color(current())
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(184.dp).semantics { contentDescription = "Hue and saturation color wheel" }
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
            drawCircle(Color.Black.copy(alpha = 1f - value), radius)
            val angle = hue * PI.toFloat() / 180f
            val point = center + Offset(cos(angle), sin(angle)) * (radius * saturation * .96f)
            drawCircle(color, 7.dp.toPx(), point)
            drawCircle(Color.Black, 8.dp.toPx(), point, style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, 8.dp.toPx(), point, style = Stroke(1.5.dp.toPx()))
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0xFFFFFFFF, 0xFF000000, 0xFF171B1D, 0xFFC7F4A8, 0xFFD1BCFF, 0xFF9CDAFF, 0xFFFFD994, 0xFFFF8585).forEach { raw ->
            val swatch = raw.toInt()
            Box(Modifier.size(48.dp).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                .background(Color(swatch), CircleShape).clickable { choose(swatch) }
                .semantics { contentDescription = "Color #" + hexOf(swatch) }, contentAlignment = Alignment.Center) {
                if (current() == swatch) LuminaMark(Mark.Check, if (android.graphics.Color.luminance(swatch) >= .17913f) Color.Black else Color.White)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(44.dp).background(color, RoundedCornerShape(10.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)))
        OutlinedTextField(hex, { hex = it.uppercase().filter { c -> c in "0123456789ABCDEF" }.take(6) }, modifier = Modifier.weight(1f),
            singleLine = true, label = { Text("HEX") }, prefix = { Text("#") }, isError = hex.length != 6)
        TextButton(enabled = hex.length == 6, onClick = { hex.toLongOrNull(16)?.let { choose((it or 0xFF000000L).toInt()) } }) { Text("Apply") }
    }
    Text("Hue · ${hue.roundToInt()}°", style = MaterialTheme.typography.labelLarge)
    LuminaRulerSlider(hue, { hue = it; emit() }, valueRange = 0f..360f)
    Text("Saturation · ${(saturation * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
    LuminaRulerSlider(saturation, { saturation = it; emit() }, valueRange = 0f..1f)
    Text("Brightness · ${(value * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
    LuminaRulerSlider(value, { value = it; emit() }, valueRange = 0f..1f)
}
