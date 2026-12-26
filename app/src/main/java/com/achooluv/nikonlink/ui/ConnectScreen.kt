package com.achooluv.nikonlink.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

/** Connection methods behind one segmented control. */
private enum class LinkMode(val label: String) {
    BT("蓝牙"),
    AP("热点"),
    STA("同网"),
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
    onOpenLocal: (String?) -> Unit = {},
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
    var showUnpairDialog by remember { mutableStateOf(false) }
    var showWakeWifiDialog by remember { mutableStateOf(false) }
    var wakeSsid by remember { mutableStateOf("") }
    var wakePass by remember { mutableStateOf("") }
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
    ) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) {
            ble.startScan()
            showPairing = true
        }
    }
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

    // Observe the system Bluetooth adapter so the status card never says "待命中" while BT is off.
    val btAdapter = remember { context.getSystemService(BluetoothManager::class.java)?.adapter }
    var btEnabled by remember { mutableStateOf(runCatching { btAdapter?.isEnabled == true }.getOrDefault(false)) }
    DisposableEffect(btAdapter) {
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, intent: Intent?) {
                btEnabled = runCatching { btAdapter?.isEnabled == true }.getOrDefault(false)
            }
        }
        runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    LaunchedEffect(linkMode, bleState.saved) {
        if (linkMode == LinkMode.BT && bleState.saved) {
            // Respect a user-paused preference: only start the receiver if it is not paused.
            bt.ensureAutoReceiveStarted()
        }
        if (linkMode != LinkMode.BT) showPairing = false
    }
    LaunchedEffect(linkMode) {
        val wifiMode = if (linkMode == LinkMode.STA) ConnectMode.STA else ConnectMode.AP
        if (linkMode != LinkMode.BT && settings.mode.value != wifiMode) settings.setMode(wifiMode)
    }
    // Once a BLE-woken (or manual) Wi-Fi connection is up, show the Wi-Fi panel with its
    // download / remote / disconnect controls instead of the passive Bluetooth card.
    LaunchedEffect(connected) {
        if (connected && linkMode == LinkMode.BT) linkMode = LinkMode.AP
    }
    LaunchedEffect(state) {
        val err = state as? ConnState.Error
        if (err != null && err.message.contains("蓝牙唤醒")) {
            Toast.makeText(context, err.message, Toast.LENGTH_LONG).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("连接")

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Spacer(Modifier.height(14.dp))
            IosSegmentedControl(
                options = LinkMode.entries.map { it.label },
                selectedIndex = linkMode.ordinal,
                onSelect = { linkMode = LinkMode.entries[it] },
            )
            Spacer(Modifier.height(16.dp))

            AnimatedContent(
                targetState = linkMode,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val dir = if (forward) 1 else -1
                    (slideInHorizontally(tween(260)) { it * dir / 8 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(200)) { -it * dir / 10 } + fadeOut(tween(160)))
                },
                label = "linkModeContent",
            ) { mode ->
                when (mode) {
                    LinkMode.BT -> BluetoothSection(
                        bleState = bleState,
                        btState = btState,
                        btEnabled = btEnabled,
                        showPairing = showPairing,
                        onTogglePairing = {
                            if (showPairing || bleState.phase == BlePhase.Scanning) {
                                ble.stopScan()
                                showPairing = false
                            } else {
                                showPairing = true
                                val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                                if (adapter != null && !runCatching { adapter.isEnabled }.getOrDefault(true)) {
                                    runCatching { enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                                } else withPermissions(ConnectPending.Scan)
                            }
                        },
                        onPair = { camera -> withPermissions(ConnectPending.Pair(camera)) },
                        onRetry = { ble.reconnectNow() },
                        onCancelPairing = { ble.cancelPairing() },
                        onUnpair = { showUnpairDialog = true },
                        onEnableBluetooth = {
                            runCatching { enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                        },
                        onDisconnect = {
                            bt.setAutoReceive(false)
                            ble.disconnect()
                        },
                        onResumeReceive = {
                            // Restore the persistent BLE link (also resumes GPS geotagging) and auto receive.
                            bt.setAutoReceive(true)
                            ble.setEnabled(true)
                        },
                        onOpenRecent = onOpenLocal,
                        onWakeWifi = {
                            // Always confirm SSID/password once: a stale saved passphrase would
                            // otherwise fail silently with no way to correct it.
                            wakeSsid = repo.wifi.baseCameraSsid(settings.lastSsid.trim())
                            wakePass = settings.lastPassphrase
                            showWakeWifiDialog = true
                        },
                    )
                    LinkMode.AP, LinkMode.STA -> WifiSection(
                        repo = repo,
                        mode = if (mode == LinkMode.STA) ConnectMode.STA else ConnectMode.AP,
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
            }

            Spacer(Modifier.height(20.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    "连接方式查看",
                    color = SystemBlue,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenConnectionMethod)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }

    if (manualDialog) {
        ManualConnectDialog(
            mode = reposMode,
            initialSsid = repo.wifi.baseCameraSsid(settings.lastSsid),
            initialPass = settings.lastPassphrase,
            initialHost = if (reposMode == ConnectMode.STA) settings.hostFor(reposMode) else "",
            onDismiss = { manualDialog = false },
            onConnect = { ssid, pass, host ->
                manualDialog = false
                repo.connect(ssid = ssid, passphrase = pass, host = host, mode = reposMode)
            },
        )
    }

    if (showUnpairDialog) {
        AlertDialog(
            onDismissRequest = { showUnpairDialog = false },
            containerColor = InkRaised,
            shape = RoundedCornerShape(22.dp),
            title = { Text("解除蓝牙配对？", color = Paper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "会移除手机系统里相机的经典蓝牙配对、清除 App 内保存的相机身份，并停止蓝牙自动接收。",
                        color = Paper,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                    Text(
                        "相机上仍可能记着本机。重新配对前，请在相机菜单进入「连接至智能设备 → 配对（蓝牙）→ 解除配对」，然后点「开始配对」。",
                        color = PaperDim,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showUnpairDialog = false
                    showPairing = false
                    ble.unpair()
                }) { Text("解除配对", color = Ember, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showUnpairDialog = false }) { Text("取消", color = PaperDim) }
            },
        )
    }
    if (showWakeWifiDialog) {
        AlertDialog(
            onDismissRequest = { showWakeWifiDialog = false },
            containerColor = InkRaised,
            shape = RoundedCornerShape(22.dp),
            title = { Text("通过蓝牙开启相机 Wi-Fi", color = Paper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "App 会通过 BLE 让相机启动自己的 Wi-Fi 热点（0x2005=0x01），再自动加入该热点，用 Wi-Fi 速度下载原图/RAW 或进入遥控拍摄。结束后会自动通知相机关闭热点并恢复蓝牙待命。",
                        color = PaperDim,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    OutlinedTextField(
                        value = wakeSsid,
                        onValueChange = { wakeSsid = it },
                        label = { Text("相机热点 SSID", fontSize = 12.sp) },
                        placeholder = { Text("NIKON_Z6II_12345678", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = wakePass,
                        onValueChange = { wakePass = it },
                        label = { Text("相机热点密码（8 位数字）", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "在相机菜单「连接至智能设备 → Wi-Fi 连接」界面可以看到 SSID 与密码（只需填一次，之后会记住）。" +
                            "蓝牙唤醒时相机会把热点名改成「SSID_SnapBridge」，App 会自动补上这个后缀；手动开 Wi-Fi 时仍用不带后缀的原名。",
                        color = PaperDim,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = wakeSsid.isNotBlank() && wakePass.isNotBlank(),
                    onClick = {
                        val ssid = wakeSsid.trim()
                        val pass = wakePass.trim()
                        showWakeWifiDialog = false
                        settings.lastSsid = repo.wifi.baseCameraSsid(ssid)
                        settings.lastPassphrase = pass
                        // Show the Wi-Fi panel right away so the wake/join progress and any
                        // error message are visible instead of the passive Bluetooth card.
                        linkMode = LinkMode.AP
                        repo.connectViaBleWifi(ssid, pass)
                    },
                ) { Text("开启并连接", color = NikonYellow, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showWakeWifiDialog = false }) { Text("取消", color = PaperDim) }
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

// ------------------------------------------------------------------ iOS segmented control

@Composable
private fun SegmentedLinkMode(selected: LinkMode, onChange: (LinkMode) -> Unit) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(EndfieldChip)
            .padding(2.dp),
    ) {
        val count = LinkMode.entries.size
        val itemWidth = maxWidth / count
        val offset by animateDpAsState(
            targetValue = itemWidth * selected.ordinal,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
            label = "segOffset",
        )
        Box(
            Modifier
                .offset(x = offset)
                .width(itemWidth)
                .height(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color(0xFF636366)),
        )
        Row(Modifier.fillMaxSize()) {
            LinkMode.entries.forEach { option ->
                val active = option == selected
                val textColor by animateColorAsState(
                    targetValue = if (active) Color.White else PaperDim,
                    animationSpec = tween(180),
                    label = "segText",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onChange(option) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        option.label,
                        color = textColor,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Bluetooth (passive receive)

@Composable
private fun BluetoothSection(
    bleState: com.achooluv.nikonlink.geo.GeoBleState,
    btState: com.achooluv.nikonlink.geo.BtCameraState,
    btEnabled: Boolean,
    showPairing: Boolean,
    onTogglePairing: () -> Unit,
    onPair: (BleCamera) -> Unit,
    onRetry: () -> Unit,
    onCancelPairing: () -> Unit,
    onUnpair: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onDisconnect: () -> Unit,
    onResumeReceive: () -> Unit,
    onOpenRecent: (String?) -> Unit,
    onWakeWifi: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        val scanning = bleState.phase == BlePhase.Scanning
        val pairing = bleState.phase == BlePhase.Pairing || bleState.phase == BlePhase.Bonding
        val receiving = btEnabled && (btState.sppConnected || (btState.busy && bleState.saved && btState.autoReceive))
        val paused = bleState.saved && !btState.autoReceive
        val title = when {
            !btEnabled -> "蓝牙已关闭"
            !bleState.saved && scanning -> "正在扫描"
            !bleState.saved && pairing -> "正在配对"
            !bleState.saved -> "未配对"
            receiving -> "正在接收"
            pairing -> "正在配对"
            scanning -> "正在扫描"
            paused -> "已断开"
            bleState.pairingIncomplete -> "配对未完成"
            bleState.phase == BlePhase.Connecting -> "正在连接"
            bleState.phase == BlePhase.Error -> "未连接"
            else -> "待命中"
        }
        val subtitle = when {
            !btEnabled -> "开启蓝牙后自动恢复待命"
            !bleState.saved && scanning -> "正在查找附近的相机"
            !bleState.saved && pairing -> bleState.message.ifBlank { "等待确认配对码" }
            !bleState.saved -> "尚未连接相机"
            receiving -> btState.message.ifBlank { "正在接收照片" }
            pairing -> bleState.message.ifBlank { "等待确认配对码" }
            scanning -> "正在查找附近的相机"
            paused -> "自动接收已关闭"
            bleState.pairingIncomplete -> bleState.message.ifBlank { "配对未完成，点「重新配对相机」继续" }
            bleState.phase == BlePhase.Connecting -> bleState.message.ifBlank { "正在连接相机蓝牙…" }
            bleState.phase == BlePhase.Error -> bleState.message.ifBlank { "点「重新连接蓝牙」重试" }
            else -> bleState.savedName ?: "相机"
        }
        val icon: ImageVector = when {
            receiving -> Icons.Rounded.BluetoothSearching
            btEnabled && bleState.phase == BlePhase.Ready && bleState.saved && !pairing && !paused -> Icons.Rounded.CheckCircle
            btEnabled && bleState.saved && (pairing || bleState.phase == BlePhase.Connecting || bleState.phase == BlePhase.Error || bleState.pairingIncomplete) -> Icons.Rounded.BluetoothSearching
            else -> Icons.Rounded.Bluetooth
        }
        val tint = when {
            !btEnabled -> PaperDim
            receiving -> NikonYellow
            bleState.phase == BlePhase.Ready && bleState.saved && !pairing && !paused -> Mint
            pairing || scanning -> NikonYellow
            bleState.pairingIncomplete || bleState.phase == BlePhase.Error || bleState.phase == BlePhase.Connecting -> NikonYellow
            else -> PaperDim
        }

        AnimatedContent(
            targetState = title to subtitle,
            transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(140)) },
            label = "btStatus",
        ) { pair ->
            StatusCard(
                icon = icon,
                tint = tint,
                title = pair.first,
                subtitle = pair.second,
                busy = btEnabled && (scanning || pairing || (receiving && btState.rxExpected == 0)),
            )
        }
        AnimatedVisibility(visible = receiving) {
            Column {
                Spacer(Modifier.height(10.dp))
                if (btState.rxExpected > 0) {
                    val fraction = (btState.rxReceived.toFloat() / btState.rxExpected).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = NikonYellow,
                        trackColor = InkLine,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "已接收 ${btState.rxReceived / 1024} KB / ${btState.rxExpected / 1024} KB" +
                                if (btState.rxSpeedKbps > 0) " · ${btState.rxSpeedKbps} KB/s" else "",
                            color = PaperDim,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${(fraction * 100).toInt()}%",
                            color = NikonYellow,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = NikonYellow,
                        trackColor = InkLine,
                    )
                }
            }
        }

        if (btEnabled && bleState.pairingCode != null) {
            Spacer(Modifier.height(14.dp))
            PairingCodeCard(bleState.pairingCode)
        }

        Spacer(Modifier.height(14.dp))
        when {
            !btEnabled -> {
                IosPrimaryButton(text = "开启蓝牙", enabled = true, onClick = onEnableBluetooth)
            }
            !bleState.saved -> {
                IosPrimaryButton(
                    text = if (scanning) "停止扫描" else if (pairing) "取消配对" else "扫描并配对相机",
                    enabled = true,
                    onClick = {
                        if (pairing) onCancelPairing() else onTogglePairing()
                    },
                )
            }
            else -> {
                if (btState.savedImages.isNotEmpty() && !receiving && !paused) {
                    Spacer(Modifier.height(14.dp))
                    RecentBtPhotos(btState.savedImages, onOpen = onOpenRecent)
                    Spacer(Modifier.height(12.dp))
                }
                if (pairing) {
                    IosPrimaryButton(text = "取消配对", enabled = true, onClick = onCancelPairing)
                } else if (paused) {
                    IosPrimaryButton(text = "开启蓝牙自动接收", enabled = true, onClick = onResumeReceive)
                } else {
                    IosSecondaryButton(text = "断开蓝牙", enabled = true, onClick = onDisconnect)
                }
                if (!pairing && !paused && bleState.phase == BlePhase.Error) {
                    Spacer(Modifier.height(10.dp))
                    IosSecondaryButton(text = "重新连接蓝牙", enabled = true, onClick = onRetry)
                }
                if (!pairing) {
                    Spacer(Modifier.height(10.dp))
                    IosSecondaryButton(
                        text = "通过蓝牙开启相机 Wi-Fi 传图",
                        enabled = true,
                        onClick = onWakeWifi,
                    )
                    Spacer(Modifier.height(10.dp))
                    IosSecondaryButton(
                        text = if (showPairing || scanning) "收起配对" else if (bleState.pairingIncomplete) "继续配对 / 重新配对" else "重新配对相机",
                        enabled = !pairing || showPairing || scanning,
                        onClick = onTogglePairing,
                    )
                    Spacer(Modifier.height(10.dp))
                    IosSecondaryButton(text = "解除配对…", enabled = true, onClick = onUnpair)
                }
            }
        }

        if (btEnabled && (showPairing || scanning || (pairing && !bleState.saved))) {
            Spacer(Modifier.height(12.dp))
            val canPickCamera = bleState.phase != BlePhase.Pairing && bleState.phase != BlePhase.Bonding
            if (bleState.devices.isNotEmpty()) {
                NikonCard(contentPadding = 6) {
                    bleState.devices.forEachIndexed { index, camera ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = canPickCamera) { onPair(camera) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(camera.name, color = Paper, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text(camera.address, color = PaperDim, fontSize = 11.sp)
                            }
                            Text(
                                "配对",
                                color = if (canPickCamera) Color.Black else PaperDim,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (canPickCamera) NikonYellow else EndfieldChip)
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                        if (index != bleState.devices.lastIndex) HorizontalDivider(color = InkLine, modifier = Modifier.padding(horizontal = 10.dp))
                    }
                }
            } else if (scanning) {
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = NikonYellow)
                    Spacer(Modifier.width(8.dp))
                    Text("正在搜索附近的相机…", color = PaperDim, fontSize = 12.sp)
                }
            }
        }
    }
}
@Composable
private fun RecentBtPhotos(
    images: List<com.achooluv.nikonlink.geo.BtSavedImage>,
    onOpen: (String?) -> Unit,
) {
    val context = LocalContext.current
    NikonCard(contentPadding = 14) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onOpen(null) }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "最近收到",
                color = Paper,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${images.size} 张 · 查看全部 ›",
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
            images.forEach { image ->
                val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(
                    initialValue = null,
                    image.uri,
                ) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            // Decode the received 2MP JPG itself at thumbnail resolution so the
                            // "最近收到" strip stays sharp instead of using MediaStore's tiny thumb.
                            decodeFullBitmap(context, android.net.Uri.parse(image.uri), 480)
                        }.getOrNull()
                    }
                }
                Box(
                    Modifier
                        .size(86.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpen(image.uri) },
                ) {
                    val bitmap = bmp
                    if (bitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = image.filename,
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(10.dp)),
                        )
                    } else {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(EndfieldChip),
                        )
                    }
                }
            }
        }
    }
}
@Composable
private fun StatusCard(icon: ImageVector, tint: Color, title: String, subtitle: String, busy: Boolean = false) {
    NikonCard(contentPadding = 16) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Paper, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = PaperDim, fontSize = 12.sp, lineHeight = 17.sp)
            }
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = NikonYellow)
            }
        }
    }
}

@Composable
private fun PairingCodeCard(code: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(NikonYellow)
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text("配对码", color = Color.Black.copy(alpha = 0.65f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Text(
            code,
            color = Color.Black,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 3.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "在相机上确认同一配对码",
            color = Color.Black.copy(alpha = 0.78f),
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

// ------------------------------------------------------------------ Wi-Fi (existing functions)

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
        val title = when (state) {
            is ConnState.Idle -> "未连接"
            is ConnState.Connecting -> "连接中"
            is ConnState.Connected -> state.model
            is ConnState.Reconnecting -> "正在恢复连接"
            is ConnState.Error -> "连接失败"
        }
        val subtitle = when (state) {
            is ConnState.Idle -> if (mode == ConnectMode.STA) "相机与手机连接同一 Wi-Fi" else "连接相机的 Wi-Fi 热点"
            is ConnState.Connecting -> state.step
            is ConnState.Connected -> "已连接相机 Wi-Fi"
            is ConnState.Reconnecting -> "第 ${state.attempt} 次重试，${state.waitSeconds} 秒后开始"
            is ConnState.Error -> state.message
        }
        val icon = when (state) {
            is ConnState.Connected -> Icons.Rounded.CheckCircle
            is ConnState.Error -> Icons.Rounded.ErrorOutline
            is ConnState.Connecting, is ConnState.Reconnecting -> Icons.Rounded.Wifi
            else -> Icons.Rounded.Wifi
        }
        val tint = when (state) {
            is ConnState.Connected -> Mint
            is ConnState.Error -> Ember
            is ConnState.Connecting, is ConnState.Reconnecting -> NikonYellow
            else -> PaperDim
        }
        StatusCard(
            icon = icon,
            tint = tint,
            title = title,
            subtitle = subtitle,
            busy = state is ConnState.Connecting || state is ConnState.Reconnecting,
        )

        if (!connected) {
            Spacer(Modifier.height(14.dp))
            IosPrimaryButton(
                text = when {
                    state is ConnState.Reconnecting -> "停止重连"
                    state is ConnState.Connecting -> "取消连接"
                    mode == ConnectMode.STA -> "扫描并连接"
                    else -> "连接相机"
                },
                enabled = true,
                onClick = { if (wifiBusy) repo.cancelConnect() else repo.connect(mode = mode) },
            )
            Spacer(Modifier.height(10.dp))
            IosSecondaryButton(
                text = if (mode == ConnectMode.STA) "手动 IP" else "手动 SSID",
                enabled = true,
                onClick = onManual,
            )
            if (state is ConnState.Error) {
                Spacer(Modifier.height(10.dp))
                IosSecondaryButton(text = "复制诊断信息", enabled = true, onClick = onCopyDiagnostics)
            }
        } else if (identity != null) {
            Spacer(Modifier.height(14.dp))
            NikonCard(contentPadding = 16) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(identity.model, color = Paper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text("固件 ${identity.firmware.ifBlank { "—" }}", color = PaperDim, fontSize = 12.sp)
                    }
                    Icon(
                        Icons.Rounded.BatteryFull,
                        contentDescription = null,
                        tint = if ((identity.battery ?: 100) > 20) Mint else Ember,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        identity.battery?.let { "$it%" } ?: "—",
                        color = Paper,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                HorizontalDivider(color = InkLine, modifier = Modifier.padding(vertical = 8.dp))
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
            }
            Spacer(Modifier.height(14.dp))
            IosPrimaryButton(text = "进入遥控拍摄", enabled = true, onClick = onRemote)
            Spacer(Modifier.height(10.dp))
            IosSecondaryButton(text = "断开连接", enabled = true, onClick = { repo.disconnect() })
        }
    }
}

@Composable
private fun IosPrimaryButton(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "btnScale",
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(50.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(15.dp))
            .background(if (enabled) NikonYellow else EndfieldChip)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) Color.Black else PaperDim,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun IosSecondaryButton(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "secBtnScale",
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(15.dp))
            .background(EndfieldChip)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) Paper else PaperDim,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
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
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                if (mode == ConnectMode.STA) "手动 IP" else "手动连接",
                color = Paper,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column {
                Text(
                    if (mode == ConnectMode.STA) {
                        "填写相机在局域网里的 IP 地址。"
                    } else {
                        "填写相机屏幕显示的 Wi-Fi 名称与密码。"
                    },
                    color = PaperDim,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(14.dp))
                if (mode == ConnectMode.AP) {
                    OutlinedTextField(
                        value = ssid,
                        onValueChange = { ssid = it },
                        label = { Text("SSID", fontSize = 12.sp) },
                        placeholder = { Text("NIKON_Z50II_12345678", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("密码", fontSize = 12.sp) },
                        placeholder = { Text("8 位数字", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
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
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConnect(ssid.trim(), pass, host.trim().takeIf { it.isNotBlank() }) }) {
                Text("连接", color = SystemBlue, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = PaperDim) }
        },
    )
}
