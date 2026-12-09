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
    primary = Color(0xFFC7F4A8), onPrimary = Color(0xFF142018),
    primaryContainer = Color(0xFF273C2C), onPrimaryContainer = Color(0xFFD9F8C6),
    background = Color(0xFF101512), onBackground = Color(0xFFF0F5EF),
    surface = Color(0xFF1B231E), onSurface = Color(0xFFEFF5F0),
    surfaceVariant = Color(0xFF28342D), onSurfaceVariant = Color(0xFFBDCBC0),
    outline = Color(0xFF8B9D90), outlineVariant = Color(0xFF3B4B40),
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF275940), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8EBD9), onPrimaryContainer = Color(0xFF173522),
    background = Color(0xFFF5F6F2), onBackground = Color(0xFF17231C),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF18251C),
    surfaceVariant = Color(0xFFE4EBE3), onSurfaceVariant = Color(0xFF45554A),
    outline = Color(0xFF66776B), outlineVariant = Color(0xFFD5E0D6),
)

@Composable
fun LuminaTheme(dark: Boolean, content: @Composable () -> Unit) {
    val b = Typography()
    val typography = Typography(
        headlineMedium = b.headlineMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold),
        titleLarge = b.titleLarge.copy(fontFamily = Poppins, fontWeight = FontWeight.SemiBold),
        titleSmall = b.titleSmall.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
        labelMedium = b.labelMedium.copy(fontFamily = Poppins, fontWeight = FontWeight.Medium),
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
