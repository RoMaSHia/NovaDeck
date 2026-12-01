package io.novadeck.control.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val NovaDeckDarkScheme = darkColorScheme(
    primary = BrutalistColors.SignalAccent,
    onPrimary = BrutalistColors.ObsidianBg,
    secondary = BrutalistColors.TitaniumTrace,
    onSecondary = BrutalistColors.ObsidianBg,
    background = BrutalistColors.ObsidianBg,
    onBackground = BrutalistColors.BoneInk,
    surface = BrutalistColors.CarbonSurface,
    onSurface = BrutalistColors.BoneInk,
    surfaceVariant = BrutalistColors.SteelElevated,
    onSurfaceVariant = BrutalistColors.TungstenMute,
    outline = BrutalistColors.HairlineBorder,
    error = BrutalistColors.StatusFault,
    onError = BrutalistColors.BoneInk
)

private val ModernDarkShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

object DeckType {
    val DisplayMono = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        letterSpacing = (-0.4).sp,
        color = BrutalistColors.BoneInk
    )
    val MetricMono = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        letterSpacing = (-0.2).sp,
        color = BrutalistColors.BoneInk
    )
    val DataMono = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        color = BrutalistColors.BoneInk
    )
    val IndexTag = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        letterSpacing = 0.15.sp,
        color = BrutalistColors.BoneInk
    )
    val Label = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        color = BrutalistColors.BoneInk
    )
    val Body = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = BrutalistColors.TungstenMute
    )
    val Caption = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = BrutalistColors.TungstenMute
    )
}

private val ModernTypography = Typography(
    titleLarge = DeckType.DisplayMono,
    titleMedium = DeckType.MetricMono,
    titleSmall = DeckType.IndexTag,
    bodyLarge = DeckType.Body,
    bodyMedium = DeckType.DataMono,
    labelMedium = DeckType.Label,
    labelSmall = DeckType.Caption
)

@Composable
fun NovaDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NovaDeckDarkScheme,
        shapes = ModernDarkShapes,
        typography = ModernTypography,
        content = content
    )
}
