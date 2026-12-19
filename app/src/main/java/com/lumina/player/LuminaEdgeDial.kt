package com.lumina.player

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class LuminaDialSide(val title: String, val mark: Mark) {
    Brightness("Brightness", Mark.Brightness),
    Volume("Volume", Mark.Sound),
}

internal fun luminaDialAngle(onLeft: Boolean, fraction: Float): Float {
    val value = fraction.coerceIn(0f, 1f)
    return if (onLeft) 56f - value * 112f else 124f + value * 112f
}

/** Mirrored, read-only gauge. The player still receives the vertical swipe. */
@Composable
internal fun LuminaEdgeDial(side: LuminaDialSide, value: Float, accent: Color, modifier: Modifier = Modifier, maximum: Float = 1f) {
    val left = side == LuminaDialSide.Brightness
    val cap = if (left) 1f else maximum.coerceIn(1f, 2f)
    val currentValue = value.coerceIn(0f, cap)
    val level = currentValue / cap
    val percent = (currentValue * 100).roundToInt()
    val glow = luminaReadableAccent(accent, Color.Black, 4.5f)
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
    }
    val badgeAlign = if (left) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight

    BoxWithConstraints(modifier) {
        val dialHeight = (maxHeight * .64f).coerceIn(86.dp, 230.dp).coerceAtMost(maxHeight)
        val dialWidth = (dialHeight * .47f).coerceIn(72.dp, 112.dp).coerceAtMost(maxWidth)
        Box(
            Modifier.align(badgeAlign).width(dialWidth).height(dialHeight)
                .clearAndSetSemantics {
                    contentDescription = "${side.title} $percent percent${if (percent > 100) ", Lumina boost" else ""}"
                    progressBarRangeInfo = ProgressBarRangeInfo(currentValue, 0f..cap)
                },
        ) {
            Canvas(Modifier.matchParentSize()) {
                val radius = size.height * .50f
                val center = Offset(if (left) -radius * .42f else size.width + radius * .42f, size.height / 2f)
                val outer = radius + 4.dp.toPx()
                val rectSize = Size(outer * 2, outer * 2)
                val rectOffset = center - Offset(outer, outer)
                val start = luminaDialAngle(left, 0f)
                fun point(degrees: Float, r: Float): Offset {
                    val radians = Math.toRadians(degrees.toDouble())
                    return center + Offset(cos(radians).toFloat() * r, sin(radians).toFloat() * r)
                }
                fun rail(from: Float, to: Float, color: Color, width: Float) {
                    val a = luminaDialAngle(left, from)
                    val b = luminaDialAngle(left, to)
                    drawArc(color, minOf(a, b), abs(a - b), false, rectOffset, rectSize,
                        style = Stroke(width))
                }
                for (segment in 0 until 4) {
                    val from = segment / 4f + .009f
                    val to = (segment + 1) / 4f - .009f
                    rail(from, to, Color.Black.copy(alpha = .75f), 4.dp.toPx())
                    rail(from, to, Color.White.copy(alpha = .72f), 1.dp.toPx())
                    if (level > from) rail(from, minOf(level, to), glow, 1.8.dp.toPx())
                }
                for (step in 0..40) {
                    val fraction = step / 40f
                    val angle = luminaDialAngle(left, fraction)
                    val major = step % 10 == 0
                    val inner = point(angle, radius - (if (major) 10.dp else 5.dp).toPx())
                    val tip = point(angle, radius)
                    drawLine(Color.Black.copy(alpha = .8f), inner, tip, (if (major) 3.dp else 2.4.dp).toPx())
                    drawLine(
                        if (fraction <= level) glow else Color.White.copy(alpha = if (major) .88f else .55f),
                        inner, tip, (if (major) 1.25.dp else .65.dp).toPx(),
                    )
                }
                // Keep numeric calibration outside the rail and upright, including in RTL.
                paint.textSize = 8.sp.toPx().coerceAtMost(10.dp.toPx())
                for (step in 0..4) {
                    val label = (step * 25f * cap).roundToInt().toString()
                    val location = point(luminaDialAngle(left, step / 4f), outer + 8.dp.toPx())
                    val x = location.x.coerceIn(10.dp.toPx(), (size.width - 10.dp.toPx()).coerceAtLeast(10.dp.toPx()))
                    val y = (location.y - (paint.ascent() + paint.descent()) / 2).coerceIn(
                        8.dp.toPx(), (size.height - 2.dp.toPx()).coerceAtLeast(8.dp.toPx()),
                    )
                    drawIntoCanvas {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = 2.dp.toPx()
                        paint.color = Color.Black.toArgb()
                        it.nativeCanvas.drawText(label, x, y, paint)
                        paint.style = Paint.Style.FILL
                        paint.color = Color.White.toArgb()
                        it.nativeCanvas.drawText(label, x, y, paint)
                    }
                }
                if (cap > 1f) {
                    val transition = luminaDialAngle(left, 1f / cap)
                    drawLine(Color.White, point(transition, radius - 12.dp.toPx()), point(transition, outer + 3.dp.toPx()), 2.dp.toPx())
                }
                val current = point(if (level == 0f) start else luminaDialAngle(left, level), outer)
                drawCircle(Color.Black, 4.dp.toPx(), current)
                drawCircle(glow, 2.8.dp.toPx(), current)
            }
            Column(
                Modifier.align(badgeAlign)
                    .absolutePadding(left = if (left) 4.dp else 0.dp, right = if (left) 0.dp else 4.dp)
                    .background(Color(0xE3181C20), RoundedCornerShape(14.dp))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                LuminaMark(side.mark, glow, Modifier.size(17.dp))
                Text("$percent%", color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                if (percent > 100) Text("BOOST", color = glow, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}
