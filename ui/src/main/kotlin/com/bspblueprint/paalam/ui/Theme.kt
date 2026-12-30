package com.bspblueprint.paalam.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bspblueprint.paalam.core.Kind

private val Light = lightColorScheme(
    primary = Color(0xFF0B6E6E), onPrimary = Color.White,
    primaryContainer = Color(0xFFB9EDEA), onPrimaryContainer = Color(0xFF00302F),
    secondary = Color(0xFFB4611B), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5ECEA), onSecondaryContainer = Color(0xFF0E3635),
    tertiaryContainer = Color(0xFFFFE1C2), onTertiaryContainer = Color(0xFF3A1E00),
    background = Color(0xFFF5F8F7), onBackground = Color(0xFF111C1C),
    surface = Color(0xFFF5F8F7), onSurface = Color(0xFF111C1C),
    surfaceVariant = Color(0xFFFFFFFF), onSurfaceVariant = Color(0xFF51605F),
    outline = Color(0xFF8A9998), outlineVariant = Color(0xFFDDE6E5),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF63D6CF), onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF0F4B4A), onPrimaryContainer = Color(0xFFB9EDEA),
    secondary = Color(0xFFFFB86B), onSecondary = Color(0xFF4A2800),
    secondaryContainer = Color(0xFF1D3F3E), onSecondaryContainer = Color(0xFFD5ECEA),
    tertiaryContainer = Color(0xFF573200), onTertiaryContainer = Color(0xFFFFE1C2),
    background = Color(0xFF0C1414), onBackground = Color(0xFFE1ECEB),
    surface = Color(0xFF0C1414), onSurface = Color(0xFFE1ECEB),
    surfaceVariant = Color(0xFF16211F), onSurfaceVariant = Color(0xFFA9BAB8),
    outline = Color(0xFF6F807E), outlineVariant = Color(0xFF243332),
    error = Color(0xFFFFB4AB),
)

/** Each kind of file keeps one colour everywhere. */
fun kindColor(kind: Kind): Color = when (kind) {
    Kind.FOLDER -> Color(0xFFE59A2F)
    Kind.IMAGE -> Color(0xFF2E9E6B)
    Kind.VIDEO -> Color(0xFFD9534F)
    Kind.AUDIO -> Color(0xFF8E5CC9)
    Kind.DOCUMENT -> Color(0xFF3B7DD8)
    Kind.ARCHIVE -> Color(0xFFA0744A)
    Kind.APK -> Color(0xFF5A9E3A)
    Kind.OTHER -> Color(0xFF6F807E)
}

private val Type = Typography().let {
    it.copy(
        headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        titleLarge = it.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = it.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun PaalamTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = Type,
        shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp)),
        content = content,
    )
}
