package com.lumina.player

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

val Poppins = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_semibold, FontWeight.SemiBold),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFC7F4A8), onPrimary = Color(0xFF142018),
    primaryContainer = Color(0xFF273C2C), onPrimaryContainer = Color(0xFFD9F8C6),
    background = Color(0xFF121212), onBackground = Color.White,
    surface = Color(0xFF191919), onSurface = Color.White,
    surfaceVariant = Color(0xFF262626), onSurfaceVariant = Color(0xFFB0B3B8),
    surfaceContainer = Color(0xFF202020), surfaceContainerLow = Color(0xFF191919),
    surfaceContainerHigh = Color(0xFF262626), surfaceContainerHighest = Color(0xFF303030),
    surfaceContainerLowest = Color(0xFF121212),
    outline = Color(0xFF85888C), outlineVariant = Color(0xFF36383B),
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF275940), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8EBD9), onPrimaryContainer = Color(0xFF173522),
    background = Color(0xFFF5F6F2), onBackground = Color(0xFF17231C),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF18251C),
    surfaceVariant = Color(0xFFE4EBE3), onSurfaceVariant = Color(0xFF45554A),
    outline = Color(0xFF66776B), outlineVariant = Color(0xFFD5E0D6),
)

internal fun luminaAccent(index: Int, dark: Boolean): Color = when (index) {
    1 -> if (dark) Color(0xFFD1BCFF) else Color(0xFF5B37AA)
    2 -> if (dark) Color(0xFF9CDAFF) else Color(0xFF14598B)
    3 -> if (dark) Color(0xFFFFD994) else Color(0xFF785111)
    else -> if (index < 0) Color(index) else if (dark) DarkColors.primary else LightColors.primary
}

internal fun luminaContrast(a: Float, b: Float): Float = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)

internal fun luminaReadableInk(background: Color): Color = if (background.luminance() >= .17913f) Color.Black else Color.White

internal fun luminaReadableAccent(accent: Color, background: Color, minimum: Float = 3f): Color {
    if (luminaContrast(accent.luminance(), background.luminance()) >= minimum) return accent
    val ink = luminaReadableInk(background)
    for (step in 1..10) {
        val candidate = lerp(accent, ink, step / 10f)
        if (luminaContrast(candidate.luminance(), background.luminance()) >= minimum) return candidate
    }
    return ink
}

@Composable
fun LuminaTheme(dark: Boolean, accent: Int = 0, amoled: Boolean = false, content: @Composable () -> Unit) {
    val b = Typography()
    val typography = Typography(
        headlineSmall = b.headlineSmall.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold),
        bodySmall = b.bodySmall.copy(fontFamily = Poppins),
        labelSmall = b.labelSmall.copy(fontFamily = Poppins),
        headlineMedium = b.headlineMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold),
        titleLarge = b.titleLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold),
        titleSmall = b.titleSmall.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        labelMedium = b.labelMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        titleMedium = b.titleMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        bodyLarge = b.bodyLarge.copy(fontFamily = Poppins),
        bodyMedium = b.bodyMedium.copy(fontFamily = Poppins),
        labelLarge = b.labelLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
    )
    val base = when {
        amoled -> DarkColors.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0D0D0D),
        )
        dark -> DarkColors
        else -> LightColors
    }
    val hue = luminaReadableAccent(luminaAccent(accent, dark), base.surface, 4.5f)
    MaterialTheme(
        colorScheme = if (accent == 0) base else base.copy(
            primary = hue, onPrimary = luminaReadableInk(hue),
            secondaryContainer = androidx.compose.ui.graphics.lerp(base.surface, hue, .20f),
            onSecondaryContainer = base.onSurface,
            primaryContainer = androidx.compose.ui.graphics.lerp(base.surface, hue, if (dark) .20f else .14f),
            onPrimaryContainer = base.onSurface,
            inversePrimary = luminaAccent(accent, !dark),
        ),
        typography = typography,
        content = {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
        },
    )
}
