package io.github.tpinchasi.perfectspouse.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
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

// A fixed palette rather than the wallpaper's (dynamic color), from the
// designer's screens (17.10.2026): an off-white ground, near-black text, grey
// for what's secondary, hairline dividers, and one colour, terracotta, only
// for what can be pressed. Overdue is still red. Every text pair is at least
// 4.5:1 (secondary grey on the ground: 5.4:1).
private val Light = lightColorScheme(
    primary = Color(0xFFA8432F), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFBEDE9), onPrimaryContainer = Color(0xFF1E1C1A),
    secondary = Color(0xFF6A6662), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF3F0EC), onSecondaryContainer = Color(0xFF1E1C1A),
    tertiary = Color(0xFF0F6A64), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE3ECE8), onTertiaryContainer = Color(0xFF1E1C1A),
    background = Color(0xFFFBFAF8), onBackground = Color(0xFF1E1C1A),
    surface = Color(0xFFFBFAF8), onSurface = Color(0xFF1E1C1A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF3F0EC), surfaceContainerLow = Color(0xFFF7F5F2),
    surfaceContainerHigh = Color(0xFFEFEBE6), surfaceContainerHighest = Color(0xFFE9E4DE),
    surfaceVariant = Color(0xFFF3F0EC), onSurfaceVariant = Color(0xFF6A6662),
    outline = Color(0xFF8C8782), outlineVariant = Color(0xFFECE8E3),
    error = Color(0xFFBA1A1A), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB4A3), onPrimary = Color(0xFF5F1506),
    primaryContainer = Color(0xFF3B2621), onPrimaryContainer = Color(0xFFF3E9E5),
    secondary = Color(0xFFABA49D), onSecondary = Color(0xFF1E1C1A),
    secondaryContainer = Color(0xFF2A2623), onSecondaryContainer = Color(0xFFECE7E2),
    tertiary = Color(0xFF8AD5CD), onTertiary = Color(0xFF003734),
    tertiaryContainer = Color(0xFF243330), onTertiaryContainer = Color(0xFFECE7E2),
    background = Color(0xFF161412), onBackground = Color(0xFFECE7E2),
    surface = Color(0xFF161412), onSurface = Color(0xFFECE7E2),
    surfaceContainerLowest = Color(0xFF1E1B19),
    surfaceContainer = Color(0xFF26221F), surfaceContainerLow = Color(0xFF1C1917),
    surfaceContainerHigh = Color(0xFF2E2A27), surfaceContainerHighest = Color(0xFF36312D),
    surfaceVariant = Color(0xFF2A2623), onSurfaceVariant = Color(0xFFABA49D),
    outline = Color(0xFF7D7670), outlineVariant = Color(0xFF2F2B28),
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

/**
 * The app's look, in Hebrew right-to-left whatever the phone's language.
 * Text and icons without a colour of their own take the theme's, not
 * Compose's black: outside a Surface (first start's pages) they were black
 * on the dark ground, gone, with the phone dark (Samsung's power saving
 * turns it dark; 17.10.2026).
 */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) Dark else Light
    MaterialTheme(colorScheme = colors, typography = Type) {
        CompositionLocalProvider(
            LocalLayoutDirection provides LayoutDirection.Rtl,
            LocalContentColor provides colors.onBackground,
            content = content,
        )
    }
}

/** Speaker colours in a transcript. */
@Composable
fun speakerColor(i: Int): Color {
    val light = listOf(0xFFA8432F, 0xFF0F6A64, 0xFF6B4BB0, 0xFF2563A8, 0xFFB23A62, 0xFF6B7A1E)
    val dark = listOf(0xFFFFB4A3, 0xFF8AD5CD, 0xFFB48AE6, 0xFF6EA2E0, 0xFFE57AA0, 0xFFA9B95A)
    return Color((if (isSystemInDarkTheme()) dark else light)[i % 6])
}
