package dev.shifter.mobile.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.TextStyle as DateStyle
import java.util.Locale

/** Mismos colores que la web (style.css :root y body.light). */
data class Palette(
    val weekend: Color,
    val weekendLetter: Color,
    val ok: Color,
    val warn: Color,
    val danger: Color,
    val cellEmpty: Color,
)

val LocalPalette = staticCompositionLocalOf {
    Palette(Color(0xFFF1C40F), Color(0xFFE74C3C), Color(0xFF2ECC71), Color(0xFFF1C40F), Color(0xFFE74C3C), Color(0xFF262A33))
}

private val Dark = darkColorScheme(
    primary = Color(0xFF4DA3FF),
    onPrimary = Color(0xFF041A33),
    primaryContainer = Color(0xFF1D3A5C),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFF8AB4F8),
    secondaryContainer = Color(0xFF1D3A5C),
    onSecondaryContainer = Color(0xFFD6E8FF),
    background = Color(0xFF14161A),
    onBackground = Color(0xFFE8EAED),
    surface = Color(0xFF14161A),
    onSurface = Color(0xFFE8EAED),
    surfaceVariant = Color(0xFF262A33),
    onSurfaceVariant = Color(0xFF9AA0A8),
    surfaceContainerLowest = Color(0xFF101215),
    surfaceContainerLow = Color(0xFF1A1D22),
    surfaceContainer = Color(0xFF1D2026),
    surfaceContainerHigh = Color(0xFF23262D),
    surfaceContainerHighest = Color(0xFF2A2E37),
    outline = Color(0xFF333842),
    outlineVariant = Color(0xFF2A2E36),
    error = Color(0xFFE74C3C),
)

private val Light = lightColorScheme(
    primary = Color(0xFF1F7AE0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E8FF),
    onPrimaryContainer = Color(0xFF0B2A4D),
    secondaryContainer = Color(0xFFD6E8FF),
    onSecondaryContainer = Color(0xFF0B2A4D),
    background = Color(0xFFF4F5F7),
    onBackground = Color(0xFF20242C),
    surface = Color(0xFFF4F5F7),
    onSurface = Color(0xFF20242C),
    surfaceVariant = Color(0xFFE9EBF0),
    onSurfaceVariant = Color(0xFF6A7078),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFAFBFC),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF0F2F5),
    surfaceContainerHighest = Color(0xFFE9EBF0),
    outline = Color(0xFFD5D9E0),
    outlineVariant = Color(0xFFE3E6EB),
    error = Color(0xFFD63A2B),
)

private val AppTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun ShifterTheme(theme: String, content: @Composable () -> Unit) {
    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val palette = if (dark) LocalPalette.current else LocalPalette.current.copy(cellEmpty = Color(0xFFE9EBF0))
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light,
            typography = AppTypography,
            shapes = Shapes(
                small = RoundedCornerShape(10.dp),
                medium = RoundedCornerShape(14.dp),
                large = RoundedCornerShape(20.dp),
            ),
            content = content,
        )
    }
}

val Spanish: Locale = Locale("es", "ES")

fun Long.toColor() = Color(this)

/** Texto blanco o negro según el fondo, como contrastColor() de la web. */
fun contrastOn(bg: Color): Color {
    val l = 0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue
    return if (l > 0.62f) Color(0xFF14161A) else Color.White
}

fun monthName(m: java.time.Month) = m.getDisplayName(DateStyle.FULL_STANDALONE, Spanish).replaceFirstChar { it.uppercase() }

fun dayName(d: java.time.DayOfWeek, short: Boolean = false) =
    d.getDisplayName(if (short) DateStyle.SHORT_STANDALONE else DateStyle.FULL_STANDALONE, Spanish)
        .replaceFirstChar { it.uppercase() }.removeSuffix(".")

val captionStyle = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
