package io.github.tpinchasi.calltranscripts.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

/** Speaker colours, matching the desktop web UI's palette. */
@Composable
fun speakerColor(i: Int): Color {
    val light = listOf(0xFF2563A8, 0xFFB4561E, 0xFF7A4BB0, 0xFF1F7F86, 0xFFB23A62, 0xFF6B7A1E)
    val dark = listOf(0xFF6EA2E0, 0xFFE89259, 0xFFB48AE6, 0xFF5CC0C6, 0xFFE57AA0, 0xFFA9B95A)
    return Color((if (isSystemInDarkTheme()) dark else light)[i % 6])
}
