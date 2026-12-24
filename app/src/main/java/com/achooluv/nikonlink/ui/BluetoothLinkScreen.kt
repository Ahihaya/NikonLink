package com.achooluv.nikonlink.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.achooluv.nikonlink.geo.BleCamera
import com.achooluv.nikonlink.geo.BlePhase
import com.achooluv.nikonlink.geo.BluetoothCameraManager
import com.achooluv.nikonlink.geo.BtLinkPhase
import com.achooluv.nikonlink.geo.NikonBleManager
import com.achooluv.nikonlink.ptp.Ptp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface BtPending {
    data object Scan : BtPending
    data class Pair(val camera: BleCamera) : BtPending
    data object ConnectAll : BtPending
}

@Composable
fun BluetoothLinkScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val ble = remember { NikonBleManager.get(context) }
    val bt = remember { BluetoothCameraManager.get(context) }
    val bleState by ble.state.collectAsStateWithLifecycle()
    val btState by bt.state.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<BtPending?>(null) }
    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    val enableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) ble.startScan()
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val granted = requiredPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        val action = pending
        pending = null
        if (granted && action != null) runBtAction(context, ble, bt, action)
    }
    fun withPermissions(action: BtPending) {
        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) runBtAction(context, ble, bt, action)
        else {
            pending = action
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回", tint = Paper)
            }
            Text("蓝牙连接", color = Paper, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 48.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                "低功耗蓝牙（BLE）常连相机，用于接收拍照通知、遥控快门和握手；照片通过经典蓝牙（SPP）上的 PTP 通道传输 2MP 压缩 JPG，全程不需要切换 Wi-Fi。",
                color = PaperDim,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )

            Spacer(Modifier.height(12.dp))
            NikonCard {
                Text("① 相机蓝牙配对（BLE）", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        bleStatusText(bleState.phase, bleState.saved, bleState.message),
                        color = if (bleState.phase == BlePhase.Error) Ember else Paper,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (bleState.phase == BlePhase.Scanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = NikonYellow,
                        )
                    }
                }
                bleState.savedName?.let {
                    Spacer(Modifier.height(4.dp))
                    Text("已配对：$it  (${bleState.savedAddress ?: "-"})", color = PaperDim, fontSize = 11.sp)
                }
                bleState.classicAddress?.let {
                    Text("经典蓝牙：$it", color = PaperDim, fontSize = 11.sp)
                }
                bleState.feature?.let { f ->
                    Text(
                        "相机能力：BTC协作=${if (f.hasBtcCooperation) "✓" else "✗"} · 蓝牙遥控=${if (f.hasCameraControl) "✓" else "✗"} · " +
                            "图像传输=${if (f.hasImageTransfer) "✓" else "✗"} · Wi-Fi配置=${if (f.hasConfigWifi) "✓" else "✗"}",
                        color = PaperDim,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
                if (bleState.message.isNotBlank() && bleState.phase != BlePhase.Ready) {
                    Spacer(Modifier.height(4.dp))
                    Text(bleState.message, color = if (bleState.phase == BlePhase.Error) Ember else PaperDim, fontSize = 11.sp)
                }
                bleState.pairingCode?.let { code ->
                    Spacer(Modifier.height(8.dp))
                    Text("配对码 $code", color = NikonYellow, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "请在手机系统弹窗点「配对」，并在相机屏幕上按 OK 确认同一配对码。",
                        color = Paper, fontSize = 11.sp, lineHeight = 16.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (bleState.phase == BlePhase.Scanning) ble.stopScan()
                            else {
                                val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                                if (adapter != null && !adapter.isEnabled) {
                                    runCatching { enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                                } else withPermissions(BtPending.Scan)
                            }
                        },
                        enabled = !bleState.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text(if (bleState.phase == BlePhase.Scanning) "停止扫描" else "扫描相机", color = Paper, fontSize = 12.sp) }
                    if (bleState.saved) {
                        Button(
                            onClick = {
                                if (bleState.connected) ble.setEnabled(false) else withPermissions(BtPending.ConnectAll)
                            },
                            enabled = !bleState.busy,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = NikonYellow, contentColor = Color(0xFF161200)),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                when {
                                    bleState.connected -> "断开蓝牙"
                                    bleState.phase == BlePhase.Connecting -> "连接中…"
                                    else -> "连接已配对相机"
                                },
                                fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                bleState.devices.forEach { camera ->
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(camera.name, color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(camera.address, color = PaperDim, fontSize = 10.sp)
                        }
                        TextButton(
                            onClick = { withPermissions(BtPending.Pair(camera)) },
                            enabled = !bleState.busy,
                        ) { Text("配对", color = NikonYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "首次配对：相机进入「连接至智能设备 → 配对（蓝牙）→ 开始配对」。BLE 握手完成后会等待约 15 秒，然后手机弹出 6 位配对码，请在手机和相机上同时确认。",
                    color = PaperDim, fontSize = 10.sp, lineHeight = 15.sp,
                )
            }

            Spacer(Modifier.height(12.dp))
            NikonCard {
                Text("② 蓝牙直连与 PTP（经典蓝牙 SPP）", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                val phaseText = when (btState.phase) {
                    BtLinkPhase.Idle -> "未连接"
                    BtLinkPhase.Connecting -> "正在连接 BLE…"
                    BtLinkPhase.SppConnecting -> "正在打开经典蓝牙 PTP…"
                    BtLinkPhase.SppReady -> "已连接（SPP PTP 就绪）"
                    BtLinkPhase.Error -> "失败"
                }
                Text(
                    phaseText,
                    color = if (btState.ready) Mint else Paper,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                btState.model?.let {
                    Text("相机：$it · 固件 ${btState.firmware ?: "-"}", color = PaperDim, fontSize = 11.sp)
                }
                if (btState.sppMaxDataLength > 0) {
                    Text("SPP 最大数据块：${btState.sppMaxDataLength} 字节", color = PaperDim, fontSize = 11.sp)
                }
                if (btState.lastEvent != null) {
                    Text("最近事件：${btState.lastEvent}", color = NikonYellow, fontSize = 11.sp)
                }
                if (btState.message.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        btState.message,
                        color = if (btState.phase == BtLinkPhase.Error) Ember else PaperDim,
                        fontSize = 11.sp, lineHeight = 16.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { bt.setAutoReceive(true) },
                        enabled = !btState.autoReceive && !btState.busy,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = NikonYellow, contentColor = Color(0xFF161200)),
                        modifier = Modifier.weight(1f),
                    ) { Text(if (btState.autoReceive) "自动接收运行中" else "开启蓝牙自动接收", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    OutlinedButton(
                        onClick = { bt.setAutoReceive(false) },
                        enabled = btState.autoReceive && !btState.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text(if (btState.busy) "正在传输…" else "停止自动接收", color = Paper, fontSize = 12.sp) }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { bt.probeBleRemote() },
                        enabled = !btState.querying && !btState.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("探测 BLE 遥控", color = Paper, fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = { bt.enableBleRemote() },
                        enabled = !btState.querying && !btState.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text(if (btState.remoteActive) "已进入遥控模式" else "进入 BLE 遥控", color = Paper, fontSize = 12.sp) }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { bt.takePhotoBle() },
                        enabled = !btState.querying && !btState.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("BLE 单拍", color = NikonYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    OutlinedButton(
                        onClick = { bt.sendBleKey(com.achooluv.nikonlink.geo.NikonBleKey.SHUTTER_HALF, 1) },
                        enabled = !btState.querying && !btState.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("半按对焦", color = Paper, fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = { bt.sendBleKey(com.achooluv.nikonlink.geo.NikonBleKey.SHUTTER_RELEASE, 1) },
                        enabled = !btState.querying && !btState.busy,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("释放快门", color = Paper, fontSize = 12.sp) }
                }
            }

            if (bleState.saved) {
                Spacer(Modifier.height(12.dp))
                NikonCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("自动接收待传照片（蓝牙直传）", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "打开后 App 会一直待命：相机有待传照片时会通过经典蓝牙（SPP）连入并发送 2MP 压缩 JPG，直接存入相册，不需要连 Wi-Fi。",
                                color = PaperDim, fontSize = 11.sp, lineHeight = 16.sp,
                            )
                        }
                        Spacer(Modifier.size(8.dp))
                        Switch(
                            checked = btState.autoReceive,
                            onCheckedChange = { bt.setAutoReceive(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF161200),
                                checkedTrackColor = NikonYellow,
                                uncheckedThumbColor = PaperDim,
                                uncheckedTrackColor = InkLine,
                            ),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "相机上这样设置：设置 → 连接至智能设备 → 选择发送(蓝牙) → 自动选择发送：开启（或用手动选择发送勾选要传的照片）。" +
                            "想关机/休眠后继续接收，再打开同一菜单里的「关机时上传 / Send While Off」。设好后正常拍照即可，App 会自动收到压缩 JPG。",
                        color = Paper, fontSize = 11.sp, lineHeight = 17.sp,
                    )
                    if (btState.autoReceive) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "自动接收运行中：正在监听相机经典蓝牙连入与待传广播…",
                            color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            if (bleState.saved) {
                Spacer(Modifier.height(12.dp))
                NikonCard {
                    Text("③ 手动 PTP 操作（0x9522）", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "相机只在有待传照片时才会建立蓝牙 PTP 会话。通常用上面的「自动接收」即可；下面的按钮用于手动探测或会话已就绪时操作。",
                        color = PaperDim, fontSize = 11.sp, lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { bt.refreshPhotos() },
                            enabled = btState.ready && !btState.busy,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("读取照片列表", color = Paper, fontSize = 12.sp) }
                        Button(
                            onClick = {
                                val newest = btState.photos.firstOrNull()
                                if (newest != null) bt.downloadCompressed(newest.handle, 3)
                                else bt.refreshPhotos()
                            },
                            enabled = btState.ready && !btState.busy,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = NikonYellow, contentColor = Color(0xFF161200)),
                            modifier = Modifier.weight(1f),
                        ) { Text("下载最新张 2MP", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { bt.toggleAutoTransfer() },
                            enabled = btState.ready && !btState.busy,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text(if (btState.autoTransfer) "停止自动传输" else "开启自动传输(0x9520)", color = Paper, fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { bt.downloadAutoTransferList() },
                            enabled = btState.ready && !btState.busy,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("下载自动传输列表", color = Paper, fontSize = 11.sp) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("拍完自动下载压缩 JPG", color = Paper, fontSize = 12.sp)
                            Text("收到相机 0xC700 通知后自动拉取列表并保存", color = PaperDim, fontSize = 10.sp)
                        }
                        Switch(
                            checked = btState.autoDownload,
                            onCheckedChange = { bt.setAutoDownload(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF161200),
                                checkedTrackColor = NikonYellow,
                                uncheckedThumbColor = PaperDim,
                                uncheckedTrackColor = InkLine,
                            ),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { bt.setBtcCooperation(true) },
                            enabled = btState.ready && !btState.busy,
                        ) { Text("测试 0x9531 启用协作", color = PaperDim, fontSize = 10.sp) }
                        TextButton(
                            onClick = { bt.setBtcCooperation(false) },
                            enabled = btState.ready && !btState.busy,
                        ) { Text("测试 0x9531 关闭", color = PaperDim, fontSize = 10.sp) }
                    }
                }
            }

            if (btState.photos.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                NikonCard {
                    Text("相机上的 JPG（${btState.photos.size}）", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
                    btState.photos.forEach { photo ->
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(photo.filename, color = Paper, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    buildString {
                                        append(String.format(Locale.US, "%.1f MB", photo.sizeBytes / 1024.0 / 1024.0))
                                        photo.captureTime?.let { append(" · ").append(fmt.format(Date(it))) }
                                        append(" · #").append(photo.handle)
                                    },
                                    color = PaperDim, fontSize = 10.sp,
                                )
                            }
                            TextButton(
                                onClick = { bt.downloadCompressed(photo.handle, 3) },
                                enabled = btState.ready && !btState.busy,
                            ) { Text("下载 JPG", color = NikonYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }

            if (btState.savedImages.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                NikonCard {
                    Text("已保存到相册（${btState.savedImages.size}）", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                    btState.savedImages.forEach { img ->
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(img.filename, color = Paper, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    String.format(Locale.US, "%.0f KB · %s", img.sizeBytes / 1024.0, fmt.format(Date(img.savedAt))),
                                    color = PaperDim, fontSize = 10.sp,
                                )
                            }
                            TextButton(
                                onClick = {
                                    runCatching {
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "image/jpeg"
                                            putExtra(Intent.EXTRA_STREAM, Uri.parse(img.uri))
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(send, "分享压缩 JPG"))
                                    }.onFailure {
                                        Toast.makeText(context, "分享失败：${it.message}", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            ) { Text("分享", color = NikonYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            NikonCard {
                Text("说明", color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "· BLE 常连负责握手、相机状态和遥控按键；需要传输 JPG 时 App 会通过 BLE 0x2004/0x2005 通知相机打开经典蓝牙 SPP，再在 SPP 上跑 PTP。\n" +
                        "· 相机同一时间通常只记住一个智能设备；用 NikonLink 配对后，SnapBridge 可能需要重新配对。\n" +
                        "· 若配对失败：确认相机停在「开始配对」界面、手机弹窗和相机屏幕都按了 OK；取消手机蓝牙里相机旧的配对记录后重试。",
                    color = PaperDim, fontSize = 11.sp, lineHeight = 17.sp,
                )
            }
        }
    }
}

private fun bleStatusText(phase: BlePhase, saved: Boolean, message: String): String = when (phase) {
    BlePhase.Idle -> if (saved) "未连接（已保存配对）" else "尚未配对相机"
    BlePhase.Scanning -> "正在扫描配对模式的相机…"
    BlePhase.Pairing -> "正在 BLE 握手…"
    BlePhase.Bonding -> "等待经典蓝牙配对确认…"
    BlePhase.Connecting -> "正在重连相机蓝牙…"
    BlePhase.Ready -> "BLE 已连接"
    BlePhase.Error -> message.ifBlank { "连接异常" }
}

private fun runBtAction(context: android.content.Context, ble: NikonBleManager, bt: BluetoothCameraManager, action: BtPending) {
    when (action) {
        BtPending.Scan -> ble.startScan()
        is BtPending.Pair -> ble.pairNew(action.camera)
        BtPending.ConnectAll -> {
            if (!ble.state.value.saved) {
                Toast.makeText(context, "请先扫描并配对相机", Toast.LENGTH_SHORT).show()
            } else {
                ble.reconnectNow()
            }
        }
    }
}
