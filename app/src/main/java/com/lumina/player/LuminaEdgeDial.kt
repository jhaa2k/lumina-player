package com.lumina.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal enum class LuminaDialSide(val title: String, val mark: Mark) {
    Brightness("Brightness", Mark.Brightness),
    Volume("Volume", Mark.Sound),
}

internal fun luminaDialAngle(onLeft: Boolean, fraction: Float): Float {
    val value = fraction.coerceIn(0f, 1f)
    return if (onLeft) 56f - value * 112f else 124f + value * 112f
}

/** Read-only top-centre pill. The player still receives the vertical swipe. */
@Composable
internal fun LuminaEdgeDial(side: LuminaDialSide, value: Float, accent: Color, modifier: Modifier = Modifier, maximum: Float = 1f, palette: LuminaOverlayPalette = luminaThemeOverlay(MaterialTheme.colorScheme, .92f)) {
    val cap = if (side == LuminaDialSide.Brightness) 1f else maximum.coerceIn(1f, 2f)
    val currentValue = value.coerceIn(0f, cap)
    val percent = (currentValue * 100).roundToInt()
    val boosted = percent > 100

    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Row(
            Modifier
                .padding(top = 16.dp)
                .background(Color(0xE0282828), CircleShape)
                .padding(start = 8.dp, top = 8.dp, end = 20.dp, bottom = 8.dp)
                .clearAndSetSemantics {
                    contentDescription = "${side.title} $percent percent${if (boosted) ", Lumina boost" else ""}"
                    progressBarRangeInfo = ProgressBarRangeInfo(currentValue, 0f..cap)
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(32.dp).background(Color(0x1AFFFFFF), CircleShape), contentAlignment = Alignment.Center) {
                LuminaVideoMark(side.mark, Color.White, Modifier.size(18.dp))
            }
            Text(
                "${side.title} $percent%",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}
