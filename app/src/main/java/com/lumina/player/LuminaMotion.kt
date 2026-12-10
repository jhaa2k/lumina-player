package com.lumina.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

internal val LocalLuminaMotion = staticCompositionLocalOf { "Smooth" }
internal fun luminaMotionMillis(mode: String): Int = when (mode) {
    "Off" -> 0
    "Fast" -> 100
    else -> 180
}

/** Enter-only animation: does not retain two player or settings trees simultaneously. */
@Composable
internal fun Modifier.luminaEnter(identity: Any?, distance: Int = 6): Modifier {
    val duration = luminaMotionMillis(LocalLuminaMotion.current)
    val progress = remember(identity, duration) { Animatable(if (duration == 0) 1f else 0f) }
    val offset = with(LocalDensity.current) { distance.dp.toPx() }
    LaunchedEffect(progress) {
        if (duration > 0) progress.animateTo(1f, tween(duration, easing = FastOutSlowInEasing))
    }
    return graphicsLayer {
        val v = progress.value
        alpha = .72f + .28f * v
        translationY = offset * (1f - v)
    }
}
