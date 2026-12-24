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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.achooluv.nikonlink.R

// Endfield-style industrial palette (dark theme tokens).
// The single accent is an acid yellow used only as a fill; ink text sits on it.
val NikonYellow = Color(0xFFFFFA00)
val NikonYellowDim = Color(0xFF6B6600)

val Ink = Color(0xFF191919)
val InkRaised = Color(0xFF222222)
val InkCard = Color(0xFF222222)
val InkLine = Color(0xFF353535)
val Paper = Color(0xFFEDEDED)
val PaperDim = Color(0xFFA3A3A3)
val Mint = Color(0xFFFFFA00)
val Ember = Color(0xFFFF8A7A)
val EndfieldChip = Color(0xFF2E2E2E)
val EndfieldTriA = Color(0xFFFF00F0)
val EndfieldTriB = Color(0xFFFFFA00)
val EndfieldTriC = Color(0xFF00FFA2)

/**
 * 思源黑体 / Source Han Sans (Google's Noto Sans SC variable build) for Chinese text.
 */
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

/** Wide geometric Latin face for labels, numbers and English eyebrows (Saira, SIL OFL). */
val SairaFont = FontFamily(
    Font(
        R.font.saira,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400)),
    ),
    Font(
        R.font.saira,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500)),
    ),
    Font(
        R.font.saira,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)),
    ),
    Font(
        R.font.saira,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700)),
    ),
    Font(
        R.font.saira,
        weight = FontWeight.ExtraBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(800)),
    ),
)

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

private val EndfieldShapes = Shapes(
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(0.dp),
    medium = RoundedCornerShape(0.dp),
    large = RoundedCornerShape(0.dp),
    extraLarge = RoundedCornerShape(0.dp),
)

private val scheme = darkColorScheme(
    primary = NikonYellow,
    onPrimary = Color(0xFF161616),
    primaryContainer = Color(0xFF3D3A00),
    onPrimaryContainer = NikonYellow,
    secondary = Paper,
    onSecondary = Ink,
    secondaryContainer = InkCard,
    onSecondaryContainer = Paper,
    tertiary = EndfieldTriC,
    background = Ink,
    onBackground = Paper,
    surface = InkRaised,
    onSurface = Paper,
    surfaceVariant = InkCard,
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
            shapes = EndfieldShapes,
            content = content,
        )
    }
}
