package com.achooluv.nikonlink.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable

@Composable
fun ConnectPage(
    mode: Int,
    onMode: (Int) -> Unit,
    onOpenRecent: (ViewerState) -> Unit,
    onOpenLocal: () -> Unit,
    onRemote: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        ScreenTitle("连接")
        Spacer(Modifier.height(14.dp))
        Segment(listOf("蓝牙", "热点", "同网"), mode, onMode)
        Spacer(Modifier.height(16.dp))
        when (mode) {
            0 -> BluetoothPanel(onOpenRecent, onOpenLocal)
            1 -> HotspotPanel(onRemote)
            else -> SameLanPanel()
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun BluetoothPanel(onOpenRecent: (ViewerState) -> Unit, onOpenLocal: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        StatusCard(Icons.Rounded.CheckCircle, Mint, "待命中", "DDDD_8046919")
        Spacer(Modifier.height(12.dp))
        RecentPhotosCard(onOpenRecent, onOpenLocal)
        Spacer(Modifier.height(14.dp))
        SecondaryButton("断开蓝牙")
        Spacer(Modifier.height(10.dp))
        SecondaryButton("通过蓝牙开启相机 Wi-Fi 传图")
        Spacer(Modifier.height(10.dp))
        SecondaryButton("重新配对相机")
        Spacer(Modifier.height(10.dp))
        SecondaryButton("解除配对…")
    }
}

private val recentAssets = listOf(
    "recent-01.jpg" to "_AHI1228_2MP.jpg",
    "recent-02.jpg" to "_AHI1229_2MP.jpg",
    "recent-03.jpg" to "_AHI1230_2MP.jpg",
    "recent-04.jpg" to "_AHI1231_2MP.jpg",
    "recent-05.jpg" to "_AHI1232_2MP.jpg",
)

@Composable
private fun RecentPhotosCard(onOpenRecent: (ViewerState) -> Unit, onOpenLocal: () -> Unit) {
    DemoCard(padding = 14) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenLocal)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "最近收到",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${recentAssets.size} 张 · 查看全部 ›",
                color = SystemBlue,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            recentAssets.forEach { (asset, name) ->
                Box(
                    Modifier
                        .size(86.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            onOpenRecent(ViewerState(asset, name, "5 / 50 · 529 KB · 已接收"))
                        },
                ) {
                    DemoImage(asset, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun HotspotPanel(onRemote: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        StatusCard(Icons.Rounded.CheckCircle, Mint, "Z6II", "已连接相机 Wi-Fi")
        Spacer(Modifier.height(14.dp))
        DemoCard(padding = 16) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Z6II", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text("固件 V1.70", color = PaperDim, fontSize = 12.sp)
                }
                Icon(Icons.Rounded.BatteryFull, contentDescription = null, tint = Mint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("60%", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            HorizontalDivider(color = InkLine, modifier = Modifier.padding(vertical = 8.dp))
            MetaRow("序列号", "6041234")
            MetaRow("镜头", "NIKKOR Z 24-70/4 S")
            MetaRow("光圈/焦距", "f/4.5 · 24mm")
            MetaRow("传输分块", "16 MiB")
            MetaRow("断点续传", "支持")
            MetaRow("存储卡剩余", "113.62 / 116.3 GB")
        }
        Spacer(Modifier.height(14.dp))
        PrimaryButton("进入遥控拍摄", onClick = onRemote)
        Spacer(Modifier.height(10.dp))
        SecondaryButton("断开连接")
    }
}

@Composable
private fun SameLanPanel() {
    Column(Modifier.fillMaxWidth()) {
        StatusCard(Icons.Rounded.Wifi, PaperDim, "未连接", "相机与手机连接同一 Wi-Fi")
        Spacer(Modifier.height(14.dp))
        PrimaryButton("扫描并连接")
        Spacer(Modifier.height(10.dp))
        SecondaryButton("手动 IP")
    }
}
