@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.achooluv.nikonlink.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.achooluv.nikonlink.R

// Apple-style dark palette (iOS system colors).
val NikonYellow = Color(0xFFFFD60A) // systemYellow (dark)
val NikonYellowDim = Color(0xFF8A7100)
val Ink = Color(0xFF000000)
val InkRaised = Color(0xFF1C1C1E)
val InkCard = Color(0xFF1C1C1E)
val InkLine = Color(0xFF38383A)
val Paper = Color(0xFFFFFFFF)
val PaperDim = Color(0xFF8E8E93)
val Mint = Color(0xFF30D158) // systemGreen (dark)
val Ember = Color(0xFFFF453A) // systemRed (dark)
val EndfieldChip = Color(0xFF2C2C2E)
val SystemBlue = Color(0xFF0A84FF)
val EndfieldTriA = SystemBlue
val EndfieldTriB = NikonYellow
val EndfieldTriC = Mint

/** Chinese text: 思源黑体 / Noto Sans SC variable font. */
val SourceHanSans = FontFamily(
    Font(
        R.font.source_han_sans_sc,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400)),
    ),
    Font(
        R.font.source_han_sans_sc,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500)),
    ),
    Font(
        R.font.source_han_sans_sc,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)),
    ),
    Font(
        R.font.source_han_sans_sc,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700)),
    ),
)

/** Apple style uses the system font for Latin labels/numbers; keep the alias for call sites. */
val SairaFont = FontFamily.Default

private val AppTypography: Typography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.copy(fontFamily = SourceHanSans),
        displayMedium = t.displayMedium.copy(fontFamily = SourceHanSans),
        displaySmall = t.displaySmall.copy(fontFamily = SourceHanSans),
        headlineLarge = t.headlineLarge.copy(fontFamily = SourceHanSans),
        headlineMedium = t.headlineMedium.copy(fontFamily = SourceHanSans),
        headlineSmall = t.headlineSmall.copy(fontFamily = SourceHanSans),
        titleLarge = t.titleLarge.copy(fontFamily = SourceHanSans),
        titleMedium = t.titleMedium.copy(fontFamily = SourceHanSans),
        titleSmall = t.titleSmall.copy(fontFamily = SourceHanSans),
        bodyLarge = t.bodyLarge.copy(fontFamily = SourceHanSans),
        bodyMedium = t.bodyMedium.copy(fontFamily = SourceHanSans),
        bodySmall = t.bodySmall.copy(fontFamily = SourceHanSans),
        labelLarge = t.labelLarge.copy(fontFamily = SourceHanSans),
        labelMedium = t.labelMedium.copy(fontFamily = SourceHanSans),
        labelSmall = t.labelSmall.copy(fontFamily = SourceHanSans),
    )
}

private val AppleShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

private val scheme = darkColorScheme(
    primary = NikonYellow,
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF3A3200),
    onPrimaryContainer = NikonYellow,
    secondary = Paper,
    onSecondary = Ink,
    secondaryContainer = InkCard,
    onSecondaryContainer = Paper,
    tertiary = Mint,
    background = Ink,
    onBackground = Paper,
    surface = InkRaised,
    onSurface = Paper,
    surfaceVariant = EndfieldChip,
    onSurfaceVariant = PaperDim,
    outline = InkLine,
    outlineVariant = InkLine,
    error = Ember,
    onError = Color(0xFF1A0503),
)

data class NikonLinkColors(
    val card: Color = InkCard,
    val line: Color = InkLine,
    val dim: Color = PaperDim,
    val accent: Color = NikonYellow,
)

private val LocalColors = staticCompositionLocalOf { NikonLinkColors() }

object NikonLinkTheme {
    val colors: NikonLinkColors
        @Composable get() = LocalColors.current
}

@Composable
fun ProvideNikonLinkTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalColors provides NikonLinkColors(),
        androidx.compose.material3.LocalTextStyle provides TextStyle(
            fontFamily = SourceHanSans,
            color = Paper,
        ),
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = AppleShapes,
            content = content,
        )
    }
}
