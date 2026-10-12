package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.github.tpinchasi.perfectspouse.R

// A fixed, warm palette rather than the wallpaper's (dynamic color): what
// the colors mean has to stay put — overdue is red, events are teal, the
// brand is terracotta. Every text pair is at least 5.7:1.
private val Light = lightColorScheme(
    primary = Color(0xFFA8432F), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDAD2), onPrimaryContainer = Color(0xFF3D0700),
    secondary = Color(0xFF775650), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDAD3), onSecondaryContainer = Color(0xFF2C1511),
    tertiary = Color(0xFF0F6A64), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFA6F1E8), onTertiaryContainer = Color(0xFF00201E),
    background = Color(0xFFFFF8F6), onBackground = Color(0xFF231917),
    surface = Color(0xFFFFF8F6), onSurface = Color(0xFF231917),
    surfaceContainer = Color(0xFFFCEAE6), surfaceContainerLow = Color(0xFFFFF0ED),
    surfaceContainerHigh = Color(0xFFF7E4E0), surfaceContainerHighest = Color(0xFFF1DEDA),
    surfaceVariant = Color(0xFFF5DED9), onSurfaceVariant = Color(0xFF534341),
    outline = Color(0xFF85736F), outlineVariant = Color(0xFFD8C2BD),
    error = Color(0xFFBA1A1A), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB4A3), onPrimary = Color(0xFF5F1506),
    primaryContainer = Color(0xFF86301C), onPrimaryContainer = Color(0xFFFFDAD2),
    secondary = Color(0xFFE7BDB4), onSecondary = Color(0xFF442A24),
    secondaryContainer = Color(0xFF5D3F39), onSecondaryContainer = Color(0xFFFFDAD3),
    tertiary = Color(0xFF8AD5CD), onTertiary = Color(0xFF003734),
    tertiaryContainer = Color(0xFF00504C), onTertiaryContainer = Color(0xFFA6F1E8),
    background = Color(0xFF1A1110), onBackground = Color(0xFFF1DFDB),
    surface = Color(0xFF1A1110), onSurface = Color(0xFFF1DFDB),
    surfaceContainer = Color(0xFF271D1C), surfaceContainerLow = Color(0xFF231918),
    surfaceContainerHigh = Color(0xFF322827), surfaceContainerHighest = Color(0xFF3D3231),
    surfaceVariant = Color(0xFF534341), onSurfaceVariant = Color(0xFFD8C2BD),
    outline = Color(0xFFA08C88), outlineVariant = Color(0xFF534341),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

/** Rubik (bundled: the app works offline), Hebrew and Latin, one variable font. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun rubik(weight: Int) = Font(
    R.font.rubik, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

private val Rubik = FontFamily(rubik(400), rubik(500), rubik(600), rubik(700))

// Material's sizes, in Rubik; no letter spacing (Material's label tracking
// looks wrong in Hebrew) and no italics (Hebrew has none).
private fun style(size: Int, line: Int, weight: Int = 400) =
    TextStyle(fontFamily = Rubik, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = 0.sp)

private val Type = Typography(
    displaySmall = style(32, 40, 500),
    headlineMedium = style(26, 34, 500),
    headlineSmall = style(24, 32, 500),
    titleLarge = style(22, 28, 500),
    titleMedium = style(18, 26, 500),
    titleSmall = style(16, 22, 500),
    bodyLarge = style(17, 26),
    bodyMedium = style(15, 22),
    bodySmall = style(13, 18),
    labelLarge = style(15, 20, 500),
    labelMedium = style(13, 18, 500),
    labelSmall = style(12, 16, 500),
)

/** The app's look, in Hebrew right-to-left whatever the phone's language. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)
    }
}

/** Speaker colours in a transcript. */
@Composable
fun speakerColor(i: Int): Color {
    val light = listOf(0xFFA8432F, 0xFF0F6A64, 0xFF6B4BB0, 0xFF2563A8, 0xFFB23A62, 0xFF6B7A1E)
    val dark = listOf(0xFFFFB4A3, 0xFF8AD5CD, 0xFFB48AE6, 0xFF6EA2E0, 0xFFE57AA0, 0xFFA9B95A)
    return Color((if (isSystemInDarkTheme()) dark else light)[i % 6])
}
