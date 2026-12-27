package com.lumina.player

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Poppins = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_semibold, FontWeight.SemiBold),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FE3FF), onPrimary = Color(0xFF09202D),
    secondary = Color(0xFFB7A2FF), onSecondary = Color(0xFF23194B),
    primaryContainer = Color(0xFF1D3547), onPrimaryContainer = Color(0xFFC4F0FF),
    secondaryContainer = Color(0xFF312943), onSecondaryContainer = Color(0xFFE4D9FF),
    background = Color(0xFF0B0D18), onBackground = Color(0xFFF3F5FC),
    surface = Color(0xFF121525), onSurface = Color(0xFFF3F5FC),
    surfaceVariant = Color(0xFF202539), onSurfaceVariant = Color(0xFFADB6D0),
    surfaceContainer = Color(0xFF171B2D), surfaceContainerLow = Color(0xFF121525),
    surfaceContainerHigh = Color(0xFF202539), surfaceContainerHighest = Color(0xFF282E45),
    surfaceContainerLowest = Color(0xFF0B0D18),
    outline = Color(0xFF929CB7), outlineVariant = Color(0xFF343B50),
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF2942C7), onPrimary = Color.White,
    secondary = Color(0xFF6A45C9), onSecondary = Color.White,
    primaryContainer = Color(0xFFE3E8FF), onPrimaryContainer = Color(0xFF182887),
    secondaryContainer = Color(0xFFEDE5FF), onSecondaryContainer = Color(0xFF392276),
    background = Color(0xFFF3F5FC), onBackground = Color(0xFF171D35),
    surface = Color.White, onSurface = Color(0xFF171D35),
    surfaceVariant = Color(0xFFE5E9F5), onSurfaceVariant = Color(0xFF515D7A),
    surfaceContainer = Color(0xFFEDF0FA), surfaceContainerLow = Color(0xFFF5F7FD),
    surfaceContainerHigh = Color(0xFFE8ECF7), surfaceContainerHighest = Color(0xFFE0E5F2), surfaceContainerLowest = Color.White,
    outline = Color(0xFF64708C), outlineVariant = Color(0xFFD7DEEC),
)

internal fun luminaAccent(index: Int, dark: Boolean): Color = when (index) {
    1 -> if (dark) Color(0xFFD1BCFF) else Color(0xFF5B37AA)
    2 -> if (dark) Color(0xFF9CDAFF) else Color(0xFF14598B)
    3 -> if (dark) Color(0xFFFFD994) else Color(0xFF785111)
    else -> if (index < 0) Color(index) else if (dark) DarkColors.primary else LightColors.primary
}

internal fun luminaContrast(a: Float, b: Float): Float = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)

internal fun luminaReadableInk(background: Color): Color = if (background.luminance() >= .17913f) Color.Black else Color.White

internal fun luminaReadableAccent(accent: Color, background: Color, minimum: Float = 4.5f): Color {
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
        displayLarge = b.displayLarge.copy(fontFamily = Poppins),
        displayMedium = b.displayMedium.copy(fontFamily = Poppins),
        displaySmall = b.displaySmall.copy(fontFamily = Poppins),
        headlineLarge = b.headlineLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold),
        headlineSmall = b.headlineSmall.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 28.sp),
        bodySmall = b.bodySmall.copy(fontFamily = Poppins, fontSize = 11.sp, lineHeight = 16.sp),
        labelSmall = b.labelSmall.copy(fontFamily = Poppins),
        headlineMedium = b.headlineMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 27.sp, lineHeight = 35.sp),
        titleLarge = b.titleLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 26.sp),
        titleSmall = b.titleSmall.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = b.labelMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        titleMedium = b.titleMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        bodyLarge = b.bodyLarge.copy(fontFamily = Poppins, fontSize = 14.sp, lineHeight = 21.sp),
        bodyMedium = b.bodyMedium.copy(fontFamily = Poppins, fontSize = 13.sp, lineHeight = 19.sp),
        labelLarge = b.labelLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
    )
    val base = when {
        amoled -> DarkColors.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0D0D0D),
            surfaceContainer = Color(0xFF151515), surfaceContainerHigh = Color(0xFF1A1A1A),
            surfaceContainerHighest = Color(0xFF242424), surfaceVariant = Color(0xFF222222),
        )
        dark -> DarkColors
        else -> LightColors
    }
    val hue = luminaReadableAccent(luminaAccent(accent, dark), if (dark) base.surfaceContainerHighest else base.surfaceVariant, 4.5f)
    MaterialTheme(
        colorScheme = luminaScheme(base, hue, accent != 0),
        typography = typography,
        content = {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
        },
    )
}

/** Use theme hue everywhere, including component containers, with semantic ink pairs. */
internal fun luminaScheme(base: ColorScheme, hue: Color, custom: Boolean): ColorScheme {
    val surface = base.surface
    val dark = surface.luminance() < .18f
    val primary = luminaReadableAccent(hue, base.surfaceContainerHighest, 4.5f)
    val secondary = if (custom) primary else luminaReadableAccent(base.secondary, base.surfaceContainerHighest, 4.5f)
    val pc = lerp(surface, primary, if (dark) .18f else .12f)
    val sc = lerp(surface, secondary, if (dark) .16f else .10f)
    return base.copy(primary = primary, onPrimary = luminaReadableInk(primary),
        secondary = secondary, onSecondary = luminaReadableInk(secondary),
        tertiary = secondary, onTertiary = luminaReadableInk(secondary),
        primaryContainer = pc, onPrimaryContainer = luminaReadableInk(pc),
        secondaryContainer = sc, onSecondaryContainer = luminaReadableInk(sc),
        tertiaryContainer = sc, onTertiaryContainer = luminaReadableInk(sc),
        surfaceTint = primary)
}

/** Video backdrops can be black or white in adjacent frames. Keep a contrast floor
 * while honoring the user tint and providing safe translucency. */
internal data class LuminaOverlayPalette(val fill: Color, val ink: Color, val accent: Color)
internal fun luminaOverlayPalette(tint: Color, opacity: Float, accent: Color, foreground: String = "Auto"): LuminaOverlayPalette {
    val ink = when (foreground) { "Light" -> Color.White; "Dark" -> Color.Black; else -> luminaReadableInk(tint) }
    val backing = if (ink == Color.White) Color.Black else Color.White
    val solid = luminaReadableAccent(tint, ink, 9f)
    val alpha = opacity.coerceIn(.76f, 1f)
    // Contrast for both extreme video frames, including transparent settings.
    val worst = solid.copy(alpha = alpha).compositeOver(ink)
    val safe = if (luminaContrast(worst.luminance(), ink.luminance()) >= 4.5f) solid else backing
    val effective = if (luminaContrast(safe.copy(alpha = alpha).compositeOver(ink).luminance(), ink.luminance()) >= 4.5f) alpha else .92f
    val minBg = safe.copy(alpha = effective).compositeOver(Color.Black)
    val maxBg = safe.copy(alpha = effective).compositeOver(Color.White)
    val foregroundAccent = (0..20).map { lerp(accent, ink, it / 20f) }.firstOrNull {
        luminaContrast(it.luminance(), minBg.luminance()) >= 4.5f &&
            luminaContrast(it.luminance(), maxBg.luminance()) >= 4.5f
    } ?: ink
    return LuminaOverlayPalette(safe.copy(alpha = effective), ink, foregroundAccent)
}
