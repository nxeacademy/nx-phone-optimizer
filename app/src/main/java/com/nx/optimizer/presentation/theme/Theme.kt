package com.nx.optimizer.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Typography
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val NxBg = Color(0xFF080D16)
val NxSurface = Color(0xFF111B2A)
val NxSurfaceAlt = Color(0xFF182639)
val NxCyan = Color(0xFF32D8FF)
val NxGreen = Color(0xFF36E59A)
val NxAmber = Color(0xFFFFB84D)
val NxRed = Color(0xFFFF5570)
val NxText = Color(0xFFF2F7FC)
val NxMuted = Color(0xFF8FA3B8)

private val DarkColors = darkColorScheme(
    primary = NxCyan, secondary = NxGreen, tertiary = NxAmber, error = NxRed,
    background = NxBg, surface = NxSurface, surfaceVariant = NxSurfaceAlt,
    onBackground = NxText, onSurface = NxText, onPrimary = Color(0xFF04222E)
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF00779E), secondary = Color(0xFF0B7A55), error = NxRed,
    background = Color(0xFFF2F6FA), surface = Color.White, onBackground = Color(0xFF0B1622), onSurface = Color(0xFF0B1622)
)
private val NxTypography = Typography(
    headlineMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 26.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 14.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 12.sp)
)
private val NxShapes = Shapes(
    small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp)
)

@Composable
fun NXOptimizerTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, typography = NxTypography, shapes = NxShapes, content = content)
}
