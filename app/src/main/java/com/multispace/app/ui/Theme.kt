package com.multispace.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Refined flagship Material 3 Light color system for MultiSpace V6.
 * Crisp cool-porcelain canvas, pure elevated white cards, vibrant royal-blue primary,
 * and semantic pastel badges for clear visual hierarchy and effortless readability.
 */
object MsColors {
    val Canvas = Color(0xFFF3F6FB)
    val CardSurface = Color(0xFFFFFFFF)
    val CardBorder = Color(0xFFE3EAF4)
    val Primary = Color(0xFF2563EB)
    val PrimaryDark = Color(0xFF1D4ED8)
    val PrimarySoft = Color(0xFFEFF6FF)
    val Sky = Color(0xFF0EA5E9)
    val SkySoft = Color(0xFFE0F2FE)
    val Emerald = Color(0xFF059669)
    val EmeraldSoft = Color(0xFFECFDF5)
    val Violet = Color(0xFF7C3AED)
    val VioletSoft = Color(0xFFF3E8FF)
    val Amber = Color(0xFFD97706)
    val AmberSoft = Color(0xFFFFFBEB)
    val Rose = Color(0xFFE11D48)
    val RoseSoft = Color(0xFFFFF1F2)
    val TextPrimary = Color(0xFF0F172A)
    val TextSecondary = Color(0xFF64748B)
    val Divider = Color(0xFFE2E8F0)
}

private val MultiSpaceLightColorScheme = lightColorScheme(
    primary = MsColors.Primary,
    onPrimary = Color.White,
    primaryContainer = MsColors.PrimarySoft,
    onPrimaryContainer = MsColors.PrimaryDark,
    secondary = MsColors.Sky,
    onSecondary = Color.White,
    secondaryContainer = MsColors.SkySoft,
    onSecondaryContainer = Color(0xFF0369A1),
    tertiary = MsColors.Violet,
    onTertiary = Color.White,
    tertiaryContainer = MsColors.VioletSoft,
    onTertiaryContainer = Color(0xFF5B21B6),
    background = MsColors.Canvas,
    onBackground = MsColors.TextPrimary,
    surface = MsColors.CardSurface,
    onSurface = MsColors.TextPrimary,
    surfaceVariant = MsColors.CardSurface,
    onSurfaceVariant = MsColors.TextSecondary,
    outline = MsColors.CardBorder,
    error = MsColors.Rose,
    onError = Color.White
)

@Composable
fun MultiSpaceTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MultiSpaceLightColorScheme,
        content = content
    )
}
