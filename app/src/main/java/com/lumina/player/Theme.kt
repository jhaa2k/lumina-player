package com.lumina.player

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

val Poppins = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_semibold, FontWeight.SemiBold),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8B7CFF), background = Color(0xFF0B0B14),
    surface = Color(0xFF1A1A30), onSurface = Color(0xFFEDEDF7),
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF5B4BE0), background = Color(0xFFF1F0FF),
    surface = Color.White, onSurface = Color(0xFF14142B),
)

@Composable
fun LuminaTheme(dark: Boolean, content: @Composable () -> Unit) {
    val b = Typography()
    val typography = Typography(
        headlineMedium = b.headlineMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold),
        titleMedium = b.titleMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        bodyLarge = b.bodyLarge.copy(fontFamily = Poppins),
        bodyMedium = b.bodyMedium.copy(fontFamily = Poppins),
        labelLarge = b.labelLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
    )
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = typography,
        content = content,
    )
}
