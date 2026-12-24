@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.achooluv.nikonlink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Endfield corner cut: only pressable things get their bottom-right corner cut off. */
fun endfieldCut(cut: Dp = 8.dp) = CutCornerShape(bottomEnd = cut)

/** 3-color strip marking the start of a screen. */
@Composable
fun ThreeColorStrip(modifier: Modifier = Modifier, width: Dp = 64.dp) {
    Row(modifier.width(width).height(3.dp)) {
        Box(Modifier.weight(1f).height(3.dp).background(EndfieldTriA))
        Box(Modifier.weight(1f).height(3.dp).background(EndfieldTriB))
        Box(Modifier.weight(1f).height(3.dp).background(EndfieldTriC))
    }
}

/** Wide uppercase Latin eyebrow, e.g. "// CONNECTION". */
@Composable
fun Eyebrow(text: String, color: Color = PaperDim, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = color,
        fontFamily = SairaFont,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.6.sp,
        modifier = modifier,
    )
}

/** Flat hairline panel — square corners, no shadow/gradient. */
@Composable
fun NikonCard(
    modifier: Modifier = Modifier,
    contentPadding: Int = 16,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val colors = NikonLinkTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RectangleShape,
        color = colors.card,
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.line),
    ) {
        Column(Modifier.padding(contentPadding.dp), content = content)
    }
}

/** Small label used above values. */
@Composable
fun Caption(text: String, color: Color = NikonLinkTheme.colors.dim) {
    Text(
        text = text,
        color = color,
        fontSize = 10.sp,
        letterSpacing = 0.4.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
fun SectionTitle(text: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text,
            color = Paper,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Compact tag with a cut bottom-right corner. */
@Composable
fun Badge(text: String, filled: Boolean = false) {
    val colors = NikonLinkTheme.colors
    Box(
        Modifier
            .height(17.dp)
            .widthIn(min = 32.dp)
            .clip(endfieldCut(5.dp))
            .background(if (filled) colors.accent else EndfieldChip)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.uppercase(),
            color = if (filled) Color(0xFF161616) else Paper,
            fontFamily = SairaFont,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** Thin squared progress bar (signal yellow fill on a rule-colored track). */
@Composable
fun ThinProgress(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(InkLine),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(3.dp)
                .background(NikonYellow),
        )
    }
}

private fun screenEyebrow(title: String): String = when (title) {
    "连接" -> "// CONNECTION"
    "浏览" -> "// LIBRARY"
    "遥控" -> "// REMOTE"
    "云创" -> "// CLOUD"
    "设置" -> "// SETTINGS"
    else -> "// NIKONLINK"
}

@Composable
fun ScreenHeader(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        ThreeColorStrip()
        Spacer(Modifier.height(8.dp))
        Eyebrow(screenEyebrow(title))
        Spacer(Modifier.height(2.dp))
        Text(
            title,
            color = Paper,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.sp,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = NikonLinkTheme.colors.dim, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
fun Mono(text: String, color: Color = Paper, size: Int = 13) {
    Text(
        text = text,
        color = color,
        fontSize = size.sp,
        fontFamily = SairaFont,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Hairline key/value row used for camera metadata. */
@Composable
fun MetaRow(label: String, value: String, accent: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = PaperDim, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(
            value,
            color = if (accent) NikonYellow else Paper,
            fontFamily = SairaFont,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
        )
    }
}

/** Segmented selector: the current segment flips to a filled paper block (not yellow). */
@Composable
fun ModeSelectorRow(
    mode: com.achooluv.nikonlink.data.ConnectMode,
    onChange: (com.achooluv.nikonlink.data.ConnectMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(Ink, RectangleShape)
            .border(1.dp, InkLine)
            .alpha(if (enabled) 1f else 0.45f),
    ) {
        com.achooluv.nikonlink.data.ConnectMode.entries.forEach { option ->
            val selected = option == mode
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .background(if (selected) Paper else Color.Transparent)
                    .clickable(enabled = enabled) { onChange(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option.shortLabel,
                    color = if (selected) Ink else PaperDim,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}
