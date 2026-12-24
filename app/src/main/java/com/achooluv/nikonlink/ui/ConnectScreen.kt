package com.achooluv.nikonlink.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.achooluv.nikonlink.ConnState
import com.achooluv.nikonlink.NikonLinkRepository
import com.achooluv.nikonlink.camera.formatBytes
import com.achooluv.nikonlink.data.ConnectMode
import com.achooluv.nikonlink.data.SettingsStore
import com.achooluv.nikonlink.geo.BleCamera
import com.achooluv.nikonlink.geo.BlePhase
import com.achooluv.nikonlink.geo.BluetoothCameraManager
import com.achooluv.nikonlink.geo.NikonBleManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Connection methods unified behind the single central dial. */
private enum class LinkMode(val label: String, val english: String) {
    BT("蓝牙", "BT"),
    AP("热点", "WIFI AP"),
    STA("同网", "WIFI STA"),
}

private sealed interface ConnectPending {
    data object Scan : ConnectPending
    data class Pair(val camera: BleCamera) : ConnectPending
}

@Composable
fun ConnectScreen(
    repo: NikonLinkRepository,
    onRemote: () -> Unit,
    onOpenConnectionMethod: () -> Unit,
) {
    val context = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val identity by repo.identity.collectAsStateWithLifecycle()
    val profile by repo.profile.collectAsStateWithLifecycle()
    val settings = repo.settings
    val chunkSize by settings.chunkSize.collectAsStateWithLifecycle()
    val extras by repo.extras.collectAsStateWithLifecycle()
    val reposMode by settings.mode.collectAsStateWithLifecycle()

    val ble = remember { NikonBleManager.get(context) }
    val bt = remember { BluetoothCameraManager.get(context) }
    val bleState by ble.state.collectAsStateWithLifecycle()
    val btState by bt.state.collectAsStateWithLifecycle()

    val connected = state is ConnState.Connected
    val wifiBusy = state is ConnState.Connecting || state is ConnState.Reconnecting
    val initialMode = remember {
        when {
            bleState.saved -> LinkMode.BT
            reposMode == ConnectMode.STA -> LinkMode.STA
            else -> LinkMode.AP
        }
    }
    var linkMode by remember { mutableStateOf(initialMode) }
    var manualDialog by remember { mutableStateOf(false) }
    var showPairing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<ConnectPending?>(null) }

    val blePermissions = remember {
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
    val enableBtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { res -> if (res.resultCode == android.app.Activity.RESULT_OK) ble.startScan() }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val granted = blePermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        val action = pending
        pending = null
        if (granted && action != null) runConnectAction(context, ble, action)
    }
    fun withPermissions(action: ConnectPending) {
        val missing = blePermissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) runConnectAction(context, ble, action)
        else {
            pending = action
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    // Bluetooth is passive receive only: once a camera is paired, keep the receiver armed.
    LaunchedEffect(linkMode, bleState.saved) {
        if (linkMode == LinkMode.BT && bleState.saved && !btState.autoReceive) {
            bt.setAutoReceive(true)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(6.dp))
        ScreenHeader("连接")

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(10.dp))

            // One central console dial for every connection mode.
            val dial = dialInfo(linkMode, state, bleState, btState, reposMode)
            ConnectDial(
                mode = linkMode,
                info = dial,
                clickable = linkMode != LinkMode.BT && (connected || dial.clickToRemote),
                onClick = onRemote,
            )

            Spacer(Modifier.height(16.dp))
            LinkModeSelector(selected = linkMode, onChange = { linkMode = it })
            Spacer(Modifier.height(14.dp))

            if (linkMode == LinkMode.BT) {
                BluetoothSection(
                    bleState = bleState,
                    btState = btState,
                    showPairing = showPairing,
                    onTogglePairing = {
                        showPairing = !showPairing
                        if (showPairing) {
                            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                            if (adapter != null && !adapter.isEnabled) {
                                runCatching { enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                            } else withPermissions(ConnectPending.Scan)
                        } else ble.stopScan()
                    },
                    onPair = { camera -> withPermissions(ConnectPending.Pair(camera)) },
                    onRetry = { ble.reconnectNow() },
                    onShare = { uri, name ->
                        runCatching {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "image/jpeg"
                                putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse(uri))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, "分享 $name"))
                        }
                    },
                )
            } else {
                val wifiMode = if (linkMode == LinkMode.STA) ConnectMode.STA else ConnectMode.AP
                LaunchedEffect(linkMode) {
                    if (settings.mode.value != wifiMode) settings.setMode(wifiMode)
                }
                WifiSection(
                    repo = repo,
                    mode = wifiMode,
                    state = state,
                    connected = connected,
                    wifiBusy = wifiBusy,
                    identity = identity,
                    profile = profile,
                    extras = extras,
                    chunkSize = chunkSize,
                    onRemote = onRemote,
                    onManual = { manualDialog = true },
                    onCopyDiagnostics = {
                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                "NikonLink diagnostics",
                                com.achooluv.nikonlink.Diagnostics.dump(context),
                            ),
                        )
                        Toast.makeText(context, "诊断信息已复制", Toast.LENGTH_SHORT).show()
                    },
                )
            }

            Spacer(Modifier.height(18.dp))
            Text(
                "// 连接方式查看",
                color = PaperDim,
                fontFamily = SairaFont,
                fontSize = 11.sp,
                letterSpacing = 0.6.sp,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clip(RectangleShape)
                    .clickable(onClick = onOpenConnectionMethod)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }

    if (manualDialog) {
        ManualConnectDialog(
            mode = reposMode,
            initialSsid = settings.lastSsid,
            initialPass = settings.lastPassphrase,
            initialHost = if (reposMode == ConnectMode.STA) settings.hostFor(reposMode) else "",
            onDismiss = { manualDialog = false },
            onConnect = { ssid, pass, host ->
                manualDialog = false
                repo.connect(ssid = ssid, passphrase = pass, host = host, mode = reposMode)
            },
        )
    }
}

private fun runConnectAction(context: android.content.Context, ble: NikonBleManager, action: ConnectPending) {
    when (action) {
        ConnectPending.Scan -> ble.startScan()
        is ConnectPending.Pair -> ble.pairNew(action.camera)
    }
}

// ------------------------------------------------------------------ dial

private data class DialInfo(
    val eyebrow: String,
    val title: String,
    val subtitle: String,
    val progress: Float,
    val active: Boolean,
    val error: Boolean,
    val clickToRemote: Boolean = false,
)

private fun dialInfo(
    linkMode: LinkMode,
    state: ConnState,
    bleState: com.achooluv.nikonlink.geo.GeoBleState,
    btState: com.achooluv.nikonlink.geo.BtCameraState,
    reposMode: ConnectMode,
): DialInfo = when (linkMode) {
    LinkMode.BT -> when {
        btState.sppConnected || btState.busy && bleState.saved -> DialInfo(
            eyebrow = "// BT RECEIVE",
            title = "正在接收",
            subtitle = btState.message.ifBlank { "相机正在通过经典蓝牙发送压缩 JPG…" },
            progress = 0.9f,
            active = true,
            error = false,
        )
        !bleState.saved -> DialInfo(
            eyebrow = "// BLUETOOTH",
            title = if (bleState.phase == BlePhase.Scanning) "扫描中" else "未配对",
            subtitle = when (bleState.phase) {
                BlePhase.Scanning -> "正在寻找处于配对模式的相机…"
                BlePhase.Error -> bleState.message.ifBlank { "配对未完成" }
                else -> "配对后自动接收相机推送的 2MP JPG"
            },
            progress = if (bleState.phase == BlePhase.Scanning) 0.5f else 0f,
            active = bleState.phase == BlePhase.Scanning,
            error = bleState.phase == BlePhase.Error,
        )
        bleState.phase == BlePhase.Pairing || bleState.phase == BlePhase.Bonding -> DialInfo(
            eyebrow = "// BLUETOOTH",
            title = if (bleState.phase == BlePhase.Bonding) "等待确认" else "配对中",
            subtitle = bleState.message.ifBlank { "请按相机与手机屏幕提示确认配对码" },
            progress = 0.6f,
            active = true,
            error = false,
        )
        bleState.phase == BlePhase.Error -> DialInfo(
            eyebrow = "// BT STANDBY",
            title = "待命中",
            subtitle = bleState.message.ifBlank { "蓝牙接收会自动重试" },
            progress = 0.35f,
            active = true,
            error = false,
        )
        else -> DialInfo(
            eyebrow = "// BT STANDBY",
            title = "待命中",
            subtitle = (bleState.savedName ?: "相机") + " · 自动接收压缩 JPG",
            progress = 0.35f,
            active = true,
            error = false,
        )
    }
    LinkMode.AP, LinkMode.STA -> when (state) {
        is ConnState.Idle -> DialInfo(
            eyebrow = if (reposMode == ConnectMode.STA) "// WIFI STA" else "// WIFI AP",
            title = "未连接",
            subtitle = if (reposMode == ConnectMode.STA) "相机与手机同一路由器" else "连接相机 Wi-Fi 热点",
            progress = 0f,
            active = false,
            error = false,
        )
        is ConnState.Connecting -> DialInfo(
            eyebrow = if (reposMode == ConnectMode.STA) "// WIFI STA" else "// WIFI AP",
            title = "连接中",
            subtitle = state.step,
            progress = 0.55f,
            active = true,
            error = false,
        )
        is ConnState.Connected -> DialInfo(
            eyebrow = "// WIFI LINKED",
            title = state.model,
            subtitle = "轻触圆盘进入遥控拍摄",
            progress = 1f,
            active = true,
            error = false,
            clickToRemote = true,
        )
        is ConnState.Reconnecting -> DialInfo(
            eyebrow = "// WIFI LINK",
            title = "恢复中",
            subtitle = "第 ${state.attempt} 次重试，${state.waitSeconds} 秒后开始",
            progress = 0.4f,
            active = true,
            error = false,
        )
        is ConnState.Error -> DialInfo(
            eyebrow = "// WIFI LINK",
            title = "连接失败",
            subtitle = state.message,
            progress = 0f,
            active = false,
            error = true,
        )
    }
}

@Composable
private fun ConnectDial(
    mode: LinkMode,
    info: DialInfo,
    clickable: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(236.dp)
            .clip(RectangleShape)
            .clickable(enabled = clickable, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val outer = size.minDimension / 2f - 5.dp.toPx()
            val inner = outer - 22.dp.toPx()
            drawCircle(color = InkLine, radius = outer, style = Stroke(1.dp.toPx()))
            drawCircle(color = InkLine, radius = inner, style = Stroke(1.dp.toPx()))
            // Dial ticks: 60 marks, every 5th longer; active arc takes the accent fill.
            for (i in 0 until 60) {
                val angle = Math.toRadians(i * 6.0 - 90.0)
                val long = i % 5 == 0
                val r1 = outer + 5.dp.toPx()
                val r2 = outer + if (long) 12.dp.toPx() else 8.dp.toPx()
                val cos = kotlin.math.cos(angle).toFloat()
                val sin = kotlin.math.sin(angle).toFloat()
                val filled = info.active && i < (info.progress * 60f).toInt() && i % 2 == 0
                drawLine(
                    color = if (filled) NikonYellow else InkLine,
                    start = Offset(c.x + cos * r1, c.y + sin * r1),
                    end = Offset(c.x + cos * r2, c.y + sin * r2),
                    strokeWidth = if (long) 2.dp.toPx() else 1.dp.toPx(),
                )
            }
            if (info.active) {
                drawArc(
                    color = NikonYellow,
                    startAngle = -90f,
                    sweepAngle = 360f * info.progress.coerceIn(0.08f, 1f),
                    useCenter = false,
                    topLeft = Offset(c.x - inner + 9.dp.toPx(), c.y - inner + 9.dp.toPx()),
                    size = Size((inner - 9.dp.toPx()) * 2f, (inner - 9.dp.toPx()) * 2f),
                    style = Stroke(3.dp.toPx()),
                )
            }
            // Solid edge blocks (industrial dial markers, no glow).
            drawRect(
                color = if (info.active) NikonYellow else InkLine,
                topLeft = Offset(c.x - 5.dp.toPx(), c.y - outer - 15.dp.toPx()),
                size = Size(10.dp.toPx(), 4.dp.toPx()),
            )
            drawRect(
                color = InkLine,
                topLeft = Offset(c.x - 5.dp.toPx(), c.y + outer + 11.dp.toPx()),
                size = Size(10.dp.toPx(), 4.dp.toPx()),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 48.dp)) {
            Eyebrow(info.eyebrow, color = if (info.active) NikonYellow else PaperDim)
            Spacer(Modifier.height(4.dp))
            Text(
                info.title,
                color = if (info.error) Ember else Paper,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                info.subtitle,
                color = PaperDim,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                textAlign = TextAlign.Center,
                maxLines = 3,
            )
            if (info.clickToRemote) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "OPEN REMOTE →",
                    color = NikonYellow,
                    fontFamily = SairaFont,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.2.sp,
                )
            }
        }
    }
}

@Composable
private fun LinkModeSelector(selected: LinkMode, onChange: (LinkMode) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(Ink, RectangleShape)
            .border(1.dp, InkLine),
    ) {
        LinkMode.entries.forEach { option ->
            val active = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .background(if (active) Paper else Color.Transparent)
                    .clickable { onChange(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option.label,
                    color = if (active) Ink else PaperDim,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ Bluetooth (passive receive only)

@Composable
private fun BluetoothSection(
    bleState: com.achooluv.nikonlink.geo.GeoBleState,
    btState: com.achooluv.nikonlink.geo.BtCameraState,
    showPairing: Boolean,
    onTogglePairing: () -> Unit,
    onPair: (BleCamera) -> Unit,
    onRetry: () -> Unit,
    onShare: (String, String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (!bleState.saved) {
            EndfieldPrimaryButton(
                text = if (bleState.phase == BlePhase.Scanning) "停止扫描" else "扫描并配对相机",
                enabled = !bleState.busy || bleState.phase == BlePhase.Scanning,
                onClick = onTogglePairing,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "相机进入「连接至智能设备 → 配对（蓝牙）→ 开始配对」后扫描；配对完成后无需其他设置，相机会把标记的照片自动推到手机。",
                color = PaperDim,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        } else {
            // Paired: automatic listener, no controls beyond re-pair and retry on error.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Caption("BLUETOOTH CAMERA")
                    Spacer(Modifier.height(2.dp))
                    Text(bleState.savedName ?: "相机", color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    if (btState.autoReceive) "AUTO · ON" else "AUTO · OFF",
                    color = if (btState.autoReceive) NikonYellow else PaperDim,
                    fontFamily = SairaFont,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (btState.sppConnected) btState.message.ifBlank { "正在通过经典蓝牙接收压缩 JPG…" }
                else "在相机上标记要发送的照片（自动/手动选择发送，或关机时上传），App 会自动通过蓝牙收到 2MP JPG。",
                color = if (btState.sppConnected) NikonYellow else PaperDim,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
            if (bleState.pairingCode != null) {
                PairingCodeBlock(bleState.pairingCode, bleState.message)
            } else if (bleState.phase == BlePhase.Error && bleState.message.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(bleState.message, color = Paper, fontSize = 11.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.height(12.dp))
            if (btState.message.isNotBlank() && !btState.sppConnected) {
                Text(btState.message, color = PaperDim, fontSize = 11.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(10.dp))
            }
            if (btState.savedImages.isNotEmpty()) {
                HorizontalDivider(color = InkLine)
                Spacer(Modifier.height(10.dp))
                Caption("最近收到 · ${btState.savedImages.size} 张")
                Spacer(Modifier.height(6.dp))
                val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                btState.savedImages.take(4).forEach { img ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(img.filename, color = Paper, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Text(
                                "${img.sizeBytes / 1024} KB · ${fmt.format(Date(img.savedAt))}",
                                color = PaperDim,
                                fontFamily = SairaFont,
                                fontSize = 10.sp,
                            )
                        }
                        Text(
                            "分享",
                            color = NikonYellow,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(endfieldCut(6.dp))
                                .clickable { onShare(img.uri, img.filename) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("更多照片和预览在「浏览 → 本机」里查看。", color = PaperDim, fontSize = 10.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onTogglePairing,
                    shape = endfieldCut(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, InkLine),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (showPairing) "收起配对" else "重新配对相机", color = Paper, fontSize = 12.sp)
                }
                if (bleState.phase == BlePhase.Error || !btState.autoReceive) {
                    Button(
                        onClick = onRetry,
                        shape = endfieldCut(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = NikonYellow, contentColor = Ink),
                        modifier = Modifier.weight(1f),
                    ) { Text("重新连接蓝牙", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
            }
            if (bleState.pairingCode == null && bleState.phase == BlePhase.Bonding) {
                Spacer(Modifier.height(8.dp))
                Text(bleState.message, color = Paper, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }

        if (showPairing || (!bleState.saved && bleState.phase != BlePhase.Idle)) {
            if (bleState.devices.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = InkLine)
                blStateDevices(bleState.devices, bleState.busy, onPair)
            } else if (bleState.phase == BlePhase.Scanning) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = NikonYellow)
                    Spacer(Modifier.width(8.dp))
                    Text("正在搜索附近的尼康相机…", color = PaperDim, fontSize = 11.sp)
                }
            }
        }
        if (bleState.pairingCode != null && bleState.saved) {
            Spacer(Modifier.height(10.dp))
            PairingCodeBlock(bleState.pairingCode, bleState.message)
        }
    }
}

@Composable
private fun blStateDevices(
    devices: List<BleCamera>,
    busy: Boolean,
    onPair: (BleCamera) -> Unit,
) {
    devices.forEachIndexed { index, camera ->
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !busy) { onPair(camera) }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "%02d".format(index + 1),
                color = PaperDim,
                fontFamily = SairaFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(30.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(camera.name, color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(
                    camera.address,
                    color = PaperDim,
                    fontFamily = SairaFont,
                    fontSize = 10.sp,
                )
            }
            Text(
                "配对",
                color = Ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(endfieldCut(6.dp))
                    .background(if (busy) InkLine else NikonYellow)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
        HorizontalDivider(color = InkLine)
    }
}

@Composable
private fun PairingCodeBlock(code: String, message: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(NikonYellow)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            "PAIRING CODE",
            color = Ink,
            fontFamily = SairaFont,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp,
        )
        Text(
            code,
            color = Ink,
            fontFamily = SairaFont,
            fontSize = 30.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 4.sp,
        )
        Text(
            "在手机系统弹窗点「配对」，并在相机屏幕上按 OK 确认同一配对码；两处都需要确认。",
            color = Ink,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

// ------------------------------------------------------------------ Wi-Fi (unchanged functions, Endfield styling)

@Composable
private fun WifiSection(
    repo: NikonLinkRepository,
    mode: ConnectMode,
    state: ConnState,
    connected: Boolean,
    wifiBusy: Boolean,
    identity: com.achooluv.nikonlink.camera.CameraIdentity?,
    profile: com.achooluv.nikonlink.camera.CameraProfile?,
    extras: com.achooluv.nikonlink.CameraExtras?,
    chunkSize: Int,
    onRemote: () -> Unit,
    onManual: () -> Unit,
    onCopyDiagnostics: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (wifiBusy) {
            Text(
                (state as? ConnState.Connecting)?.step ?: "正在恢复连接…",
                color = PaperDim,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        } else if (state is ConnState.Error) {
            Text(
                state.message,
                color = Ember,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }

        if (!connected) {
            EndfieldPrimaryButton(
                text = when {
                    state is ConnState.Reconnecting -> "停止重连"
                    state is ConnState.Connecting -> "取消连接"
                    mode == ConnectMode.STA -> "扫描并连接"
                    else -> "连接相机"
                },
                enabled = true,
                onClick = {
                    if (wifiBusy) repo.cancelConnect() else repo.connect(mode = mode)
                },
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onManual,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = endfieldCut(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, InkLine),
            ) {
                Text(if (mode == ConnectMode.STA) "手动 IP" else "手动 SSID", color = Paper, fontSize = 12.sp)
            }
            if (state is ConnState.Error) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onCopyDiagnostics,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    shape = endfieldCut(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, InkLine),
                ) { Text("复制诊断信息", color = PaperDim, fontSize = 11.sp) }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (mode == ConnectMode.STA) "相机与手机连接同一路由器；App 会扫描当前网段，找不到时可用手动 IP。"
                else "相机菜单打开「连接至智能设备 → Wi-Fi 连接」，手机连接相机热点后点「连接相机」。",
                color = PaperDim,
                fontSize = 10.sp,
                lineHeight = 15.sp,
            )
        } else if (identity != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("// CONNECTED CAMERA", color = NikonYellow)
                    Spacer(Modifier.height(2.dp))
                    Text(identity.model, color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                Icon(Icons.Rounded.BatteryFull, contentDescription = null, tint = if ((identity.battery ?: 100) > 20) Paper else Ember, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    identity.battery?.let { "$it%" } ?: "—",
                    color = Paper,
                    fontFamily = SairaFont,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = InkLine)
            MetaRow("固件", identity.firmware.ifBlank { "—" })
            HorizontalDivider(color = InkLine)
            MetaRow("序列号", serialLabel(identity.serial))
            extras?.lens?.let { MetaRow("镜头", it) }
            extras?.exposure?.let { MetaRow("光圈/焦距", it) }
            extras?.shutterCount?.let { MetaRow("快门数", "%,d".format(it)) }
            MetaRow("传输分块", SettingsStore.chunkLabel(chunkSize))
            MetaRow("断点续传", if (profile?.supportsPartialObject == true) "支持" else "相机不支持")
            val free = identity.storageFree
            if (free != null) {
                MetaRow(
                    "存储卡剩余",
                    buildString {
                        append(formatBytes(free))
                        identity.storageTotal?.let { append(" / ").append(formatBytes(it)) }
                    },
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EndfieldPrimaryButton(
                    text = "进入遥控拍摄",
                    enabled = true,
                    modifier = Modifier.weight(1f),
                    onClick = onRemote,
                )
                OutlinedButton(
                    onClick = { repo.disconnect() },
                    shape = endfieldCut(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, InkLine),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text("断开连接", color = Paper, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun EndfieldPrimaryButton(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(endfieldCut(9.dp))
            .background(if (enabled) NikonYellow else EndfieldChip)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) Ink else PaperDim,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Nikon pads the serial with a long run of zeros over PTP; only the tail is the
 * actual number, so drop the padding instead of showing 26 characters.
 */
internal fun serialLabel(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "—"
    val stripped = trimmed.trimStart('0')
    return stripped.ifEmpty { "—" }
}

@Composable
private fun ManualConnectDialog(
    mode: ConnectMode,
    initialSsid: String,
    initialPass: String,
    initialHost: String,
    onDismiss: () -> Unit,
    onConnect: (String, String, String?) -> Unit,
) {
    var ssid by remember { mutableStateOf(initialSsid) }
    var pass by remember { mutableStateOf(initialPass) }
    var host by remember { mutableStateOf(initialHost) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = InkRaised,
        shape = RectangleShape,
        title = {
            Text(
                if (mode == ConnectMode.STA) "手动 IP" else "手动连接",
                color = Paper,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column {
                Text(
                    if (mode == ConnectMode.STA) {
                        "填相机在局域网里的地址。可以在相机的 STA 连接设置里看到它分配到（或手动设置）的 IP。"
                    } else {
                        "相机屏幕上的网络名与密码。留空密码会直接连接已保存的网络。"
                    },
                    color = PaperDim,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(14.dp))
                if (mode == ConnectMode.AP) {
                    OutlinedTextField(
                        value = ssid,
                        onValueChange = { ssid = it },
                        label = { Text("SSID", fontSize = 12.sp) },
                        placeholder = { Text("NIKON_Z50II_12345678", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("密码", fontSize = 12.sp) },
                        placeholder = { Text("8 位数字", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                }
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(if (mode == ConnectMode.STA) "相机 IP" else "相机 IP（可选）", fontSize = 12.sp) },
                    placeholder = { Text("192.168.1.50", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (mode == ConnectMode.STA) "STA 模式下相机通常由路由器分配地址，形如 192.168.1.x。"
                    else "通常留空即可自动查找；相机不在 192.168.1.x 网段时，再填实际地址。",
                    color = PaperDim.copy(alpha = 0.8f),
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConnect(ssid.trim(), pass, host.trim().takeIf { it.isNotBlank() }) }) {
                Text("连接", color = NikonYellow, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = PaperDim) }
        },
    )
}
