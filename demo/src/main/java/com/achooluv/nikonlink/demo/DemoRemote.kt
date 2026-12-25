package com.achooluv.nikonlink.demo

import android.app.Activity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Landscape remote-capture screen, drawn like RemoteCaptureScreen: 104dp left rail with
 * the pro-mode parameter chips, viewfinder in the middle, 116dp right rail with
 * self-timer (top), shutter (middle) and tools (bottom).
 */
@Composable
fun RemotePage(onExit: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    Row(Modifier.fillMaxSize().background(Color.Black)) {
        // ---------------- Left rail: back + parameter chips ----------------
        Column(
            Modifier
                .fillMaxHeight()
                .background(Color(0xFF0C0C0E))
                .width(104.dp)
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color(0x22FFFFFF))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable(onClick = onExit),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                RailChip("Auto", "挡位")
                RailChip("1/400", "快门", active = true)
                RailChip("2500", "ISO")
                RailChip("f/4.0", "光圈")
                RailChip("+0.0", "曝光补偿")
                RailChip("自动", "白平衡")
                RailChip("AF-C", "对焦模式")
                RailChip("宽L (人)", "对焦区域")
                RailChip("开", "人脸检测")
                RailChip("单张", "驱动模式")
            }
        }

        // ---------------- Centre: viewfinder only ----------------
        Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black)) {
            // Fill the whole viewfinder area so the screenshot has no black letterbox bars.
            DemoImage("liveview.jpg", Modifier.fillMaxSize(), ContentScale.Crop)
            Canvas(Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                val stroke = 1.dp.toPx()
                for (i in 1..2) {
                    val x = w * i / 3f
                    val y = h * i / 3f
                    drawLine(Color.White.copy(alpha = 0.28f), Offset(x, 0f), Offset(x, h), stroke)
                    drawLine(Color.White.copy(alpha = 0.28f), Offset(0f, y), Offset(w, y), stroke)
                }
            }
        }

        // ---------------- Right rail: timer, shutter, tools ----------------
        Column(
            Modifier
                .fillMaxHeight()
                .background(Color(0xFF0C0C0E))
                .width(116.dp)
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color(0x22FFFFFF))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Timer, contentDescription = "延迟拍摄", tint = Color.White, modifier = Modifier.size(21.dp))
            }
            Box(
                Modifier
                    .size(82.dp)
                    .clip(CircleShape)
                    .border(4.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(Color.White))
            }
            Box(
                Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(Color(0x22FFFFFF))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Tune, contentDescription = "工具", tint = Color.White, modifier = Modifier.size(23.dp))
            }
        }
    }
}

@Composable
private fun RailChip(value: String, label: String, active: Boolean = false) {
    Column(
        Modifier
            .width(92.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Yellow else Color(0xFF1F1F22))
            .border(1.dp, if (active) Color.Transparent else Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            value,
            color = if (active) Color.Black else Color.White,
            fontSize = 16.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.height(1.dp))
        Text(
            label,
            color = if (active) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.56f),
            fontSize = 10.sp,
            lineHeight = 12.sp,
            maxLines = 1,
        )
    }
}
