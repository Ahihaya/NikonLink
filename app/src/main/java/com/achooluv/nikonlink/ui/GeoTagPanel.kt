package com.achooluv.nikonlink.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import com.achooluv.nikonlink.geo.GeoBleState
import com.achooluv.nikonlink.geo.NikonBleManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface GeoPending {
    data object Scan : GeoPending
    data object Enable : GeoPending
    data class Pair(val camera: BleCamera) : GeoPending
}

@Composable
fun GeoTagPanel() {
    val context = LocalContext.current
    val manager = remember { NikonBleManager.get(context) }
    val state by manager.state.collectAsStateWithLifecycle()
    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    var pending by remember { mutableStateOf<GeoPending?>(null) }

    val enableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) manager.startScan()
    }

    fun runAction(action: GeoPending) {
        when (action) {
            GeoPending.Scan -> {
                val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter != null && !adapter.isEnabled) {
                    runCatching {
                        enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    }
                } else {
                    manager.startScan()
                }
            }
            GeoPending.Enable -> manager.setEnabled(true)
            is GeoPending.Pair -> manager.pairNew(action.camera)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val granted = requiredPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        val action = pending
        pending = null
        if (granted && action != null) {
            runAction(action)
        } else if (!granted) {
            android.widget.Toast.makeText(
                context,
                "需要蓝牙、定位和通知权限才能使用蓝牙定位",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun withPermissions(action: GeoPending) {
        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            runAction(action)
        } else {
            pending = action
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    Column(Modifier.fillMaxWidth()) {
        NikonCard {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("后台蓝牙定位", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "手机通过蓝牙把 GPS 位置发送给相机，拍出的 JPG / RAW 会直接写入坐标，和 SnapBridge 一样。",
                        color = PaperDim,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
                Switch(
                    checked = state.enabled,
                    onCheckedChange = { checked ->
                        if (checked) {
                            if (!state.saved) {
                                android.widget.Toast.makeText(
                                    context,
                                    "先在下方扫描并配对相机",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                withPermissions(GeoPending.Enable)
                            }
                        } else {
                            manager.setEnabled(false)
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF161200),
                        checkedTrackColor = NikonYellow,
                        uncheckedThumbColor = PaperDim,
                        uncheckedTrackColor = InkLine,
                    ),
                )
            }
            Spacer(Modifier.height(10.dp))
            GeoStatusLines(state)
            if (state.message.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    state.message,
                    color = if (state.phase == BlePhase.Error) Ember else PaperDim,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
            state.pairingCode?.let { code ->
                Spacer(Modifier.height(8.dp))
                Text(
                    "配对码 $code",
                    color = NikonYellow,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "请在手机弹窗点「配对」，并在相机屏幕上按 OK 确认同一个配对码；两处都确认后才会绑定成功。",
                    color = Paper,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.saved) {
                    if (state.connected) {
                        OutlinedButton(
                            onClick = { manager.disconnect() },
                            shape = endfieldCut(7.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("断开当前连接", color = Paper, fontSize = 12.sp)
                        }
                    } else {
                        Button(
                            onClick = { withPermissions(GeoPending.Enable) },
                            enabled = !state.busy,
                            shape = endfieldCut(7.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NikonYellow,
                                contentColor = Color(0xFF161200),
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("连接已配对相机", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        NikonCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("配对相机", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                if (state.phase == BlePhase.Scanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = NikonYellow,
                    )
                } else {
                    TextButton(
                        onClick = { withPermissions(GeoPending.Scan) },
                        enabled = !state.busy,
                    ) { Text("扫描相机", color = NikonYellow, fontSize = 12.sp) }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "相机进入「连接至智能设备 → 配对（蓝牙）→ 开始配对」后点「扫描相机」并点相机名称。配对分三步：① BLE 握手自动完成并保存身份；② 等待约 15 秒后手机弹出蓝牙配对码，请在手机弹窗点和相机屏幕上同时按 OK 确认；③ 绑定成功后配对即完成，App 会在后台自动连接相机 BLE 并进入待命。中途失败可重新点「配对」续上。",
                color = PaperDim,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
            if (state.devices.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                state.devices.forEach { camera ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(camera.name, color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(camera.address, color = PaperDim, fontSize = 10.sp)
                        }
                        TextButton(
                            onClick = { withPermissions(GeoPending.Pair(camera)) },
                            enabled = state.phase != BlePhase.Pairing && state.phase != BlePhase.Bonding,
                        ) {
                            Text("配对", color = NikonYellow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else if (state.phase == BlePhase.Scanning) {
                Spacer(Modifier.height(8.dp))
                Text("正在搜索附近的尼康相机…", color = PaperDim, fontSize = 11.sp)
            }
        }

        Spacer(Modifier.height(12.dp))
        NikonCard {
            Text("使用提示", color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "· 相机同一时间通常只记住一个智能设备；用 NikonLink 配对后，SnapBridge 可能需要重新配对才能连上。\n" +
                    "· 部分系统会限制后台蓝牙扫描，建议在系统设置里允许 NikonLink 自启动/后台运行并关闭电池优化。\n" +
                    "· 发送定位时需要系统定位开启；室内可先用网络定位，到户外会自动切到 GPS。\n" +
                    "· 退出本页或锁屏后由前台服务维持连接，通知栏会常驻显示定位状态。",
                color = PaperDim,
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun GeoStatusLines(state: GeoBleState) {
    val phaseText = when (state.phase) {
        BlePhase.Idle -> if (state.saved) "未连接" else "未配对"
        BlePhase.Scanning -> "正在扫描"
        BlePhase.Pairing -> "正在配对"
        BlePhase.Bonding -> "等待系统蓝牙配对确认"
        BlePhase.Connecting -> "正在连接"
        BlePhase.Ready -> "已连接，正在发送定位"
        BlePhase.Error -> "异常"
    }
    Text(
        "状态：$phaseText" + if (state.saved) " · ${state.savedName}" else "",
        color = if (state.connected) Mint else Paper,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
    )
    val fix = state.lastFix
    if (fix != null) {
        Spacer(Modifier.height(4.dp))
        Text(
            "手机定位：%.6f, %.6f · 海拔 %.0fm · 精度 ±%.0fm · ${fix.satellites} 星".format(
                fix.latitude, fix.longitude, fix.altitudeMeters, fix.accuracyMeters,
            ),
            color = PaperDim,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    } else {
        Spacer(Modifier.height(4.dp))
        Text("手机定位：等待获取…", color = PaperDim, fontSize = 11.sp)
    }
    state.lastSentAt?.let { ts ->
        Spacer(Modifier.height(2.dp))
        val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        Text("上次发送给相机：${fmt.format(Date(ts))}", color = PaperDim, fontSize = 11.sp)
    }
}
