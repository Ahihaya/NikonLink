@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.achooluv.nikonlink.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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

/** Apple-style continuous corner radius (kept under the historical helper name). */
fun endfieldCut(cut: Dp = 8.dp): RoundedCornerShape {
    val radius = (cut.value + 4f).coerceIn(6f, 18f)
    return RoundedCornerShape(radius.dp)
}

/** No-op retained for old call sites; Apple style uses plain large titles. */
@Composable
fun ThreeColorStrip(modifier: Modifier = Modifier, width: Dp = 64.dp) = Unit

/** Small secondary label, iOS grouped-section style. */
@Composable
fun Eyebrow(text: String, color: Color = PaperDim, modifier: Modifier = Modifier) {
    Text(
        text = text.removePrefix("// ").uppercase(),
        color = color,
        fontFamily = SairaFont,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = modifier,
    )
}

/** Rounded grouped card (iOS inset grouped style). */
@Composable
fun NikonCard(
    modifier: Modifier = Modifier,
    contentPadding: Int = 16,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = InkCard,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
    ) {
        Column(Modifier.padding(contentPadding.dp), content = content)
    }
}

/** Small label used above values. */
@Composable
fun Caption(text: String, color: Color = PaperDim) {
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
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
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
        )
    }
}

/** Tiny rounded format tag (RAW / JPG / MOV); auto width so nothing is clipped. */
@Composable
fun Badge(text: String, filled: Boolean = false) {
    Box(
        Modifier
            .heightIn(min = 15.dp)
            .widthIn(min = 24.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (filled) NikonYellow else Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (filled) Color.Black else Color.White.copy(alpha = 0.92f),
            fontFamily = SairaFont,
            fontSize = 7.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.1.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Thin progress bar with rounded ends. */
@Composable
fun ThinProgress(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(InkLine),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(NikonYellow),
        )
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(8.dp))
        Text(
            title,
            color = Paper,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = PaperDim, fontSize = 13.sp, lineHeight = 18.sp)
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
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
    )
}

/** Hairline key/value row used for camera metadata. */
@Composable
fun MetaRow(label: String, value: String, accent: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = PaperDim,
            fontSize = 13.sp,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.34f),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            value,
            color = if (accent) NikonYellow else Paper,
            fontFamily = SairaFont,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.66f),
        )
    }
}

/** iOS-style segmented control with a sliding selection pill. */
@Composable
fun IosSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
) {
    if (options.isEmpty()) return
    val radius = height * 0.28f
    val innerRadius = (height - 4.dp) * 0.24f
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(radius))
            .background(EndfieldChip)
            .padding(2.dp),
    ) {
        val count = options.size
        val itemWidth = maxWidth / count
        val offset by animateDpAsState(
            targetValue = itemWidth * selectedIndex.coerceIn(0, count - 1),
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
            label = "iosSegOffset",
        )
        Box(
            Modifier
                .offset(x = offset)
                .width(itemWidth)
                .height(height - 4.dp)
                .clip(RoundedCornerShape(innerRadius))
                .background(Color(0xFF636366)),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { index, label ->
                val active = index == selectedIndex
                val textColor by animateColorAsState(
                    targetValue = if (active) Color.White else PaperDim,
                    animationSpec = tween(180),
                    label = "iosSegText",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = textColor,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** iOS-style segmented control with animated selection fill. */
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
            .clip(RoundedCornerShape(11.dp))
            .background(EndfieldChip)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(2.dp),
    ) {
        com.achooluv.nikonlink.data.ConnectMode.entries.forEach { option ->
            val selected = option == mode
            val bg by animateColorAsState(
                targetValue = if (selected) Color(0xFF636366) else Color.Transparent,
                label = "modeSeg",
            )
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(bg)
                    .clickable(
                        enabled = enabled,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onChange(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option.shortLabel,
                    color = if (selected) Color.White else PaperDim,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

/** iOS 26 style translucent glass circle button (top-right page actions). */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Paper,
    loading: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 600f),
        label = "glassBtn",
    )
    Box(
        modifier
            .size(40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(Color(0x24FFFFFF))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = tint)
        } else {
            Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(20.dp))
        }
    }
}