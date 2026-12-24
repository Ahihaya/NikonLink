package com.achooluv.nikonlink.geo

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.achooluv.nikonlink.Diagnostics
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class BlePhase { Idle, Scanning, Pairing, Bonding, Connecting, Ready, Error }

data class BleCamera(val name: String, val address: String)

data class GeoBleState(
    val phase: BlePhase = BlePhase.Idle,
    val message: String = "",
    val devices: List<BleCamera> = emptyList(),
    val savedName: String? = null,
    val savedAddress: String? = null,
    val enabled: Boolean = false,
    val serviceActive: Boolean = false,
    val lastFix: PhoneFix? = null,
    val lastSentAt: Long? = null,
    val bluetoothEnabled: Boolean = true,
) {
    val saved: Boolean get() = !savedName.isNullOrBlank()
    val busy: Boolean
        get() = phase == BlePhase.Pairing || phase == BlePhase.Bonding ||
            phase == BlePhase.Connecting || phase == BlePhase.Scanning
    val connected: Boolean get() = phase == BlePhase.Ready
}

/**
 * Owns Nikon's BLE smart-device pairing/reconnect session and the optional
 * background geotag service. A single process-wide instance is shared by the
 * Settings UI and [GeotagService].
 */
@SuppressLint("MissingPermission")
class NikonBleManager private constructor(private val app: Context) {

    private val prefs = app.getSharedPreferences("nikonlink_ble_gps", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendMutex = Mutex()

    private val bluetoothManager by lazy {
        app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    }
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter
    private val scanner: BluetoothLeScanner?
        get() = runCatching { adapter?.bluetoothLeScanner }.getOrNull()

    private val _state = MutableStateFlow(
        GeoBleState(
            savedName = prefs.getString(KEY_NAME, null),
            savedAddress = prefs.getString(KEY_ADDRESS, null),
            enabled = prefs.getBoolean(KEY_ENABLED, false),
        ),
    )
    val state: StateFlow<GeoBleState> = _state.asStateFlow()

    @Volatile private var activeSession: GattSession? = null
    @Volatile private var scanCallback: ScanCallback? = null
    private var scanTimeoutJob: Job? = null
    private var reconnectJob: Job? = null
    private var pairingJob: Job? = null
    private var locationRegistered = false
    private var locationManager: LocationManager? = null
    private var locationListenerRef: LocationListener? = null
    private var gnssCallback: GnssStatus.Callback? = null
    private var usedSatellites = 4
    private var lastLocationSentAt = 0L
    private val discoveredMap = LinkedHashMap<String, BleCamera>()

    // ------------------------------------------------------------- public UI API

    fun startScan() {
        scope.launch {
            if (_state.value.busy) return@launch
            val ad = adapter
            if (ad == null || !ad.isEnabled) {
                _state.update { it.copy(phase = BlePhase.Error, message = "请先打开手机蓝牙", bluetoothEnabled = false) }
                return@launch
            }
            if (!hasBlePermission()) {
                _state.update { it.copy(phase = BlePhase.Error, message = "缺少蓝牙或定位权限") }
                return@launch
            }
            stopScanInternal()
            discoveredMap.clear()
            _state.update {
                it.copy(
                    phase = BlePhase.Scanning,
                    message = "正在扫描处于配对模式的相机…",
                    devices = emptyList(),
                    bluetoothEnabled = true,
                )
            }
            val le = scanner
            if (le == null) {
                _state.update { it.copy(phase = BlePhase.Error, message = "蓝牙扫描不可用") }
                return@launch
            }
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult?) {
                    handlePairingScanResult(result)
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>?) {
                    results?.forEach { handlePairingScanResult(it) }
                }

                override fun onScanFailed(errorCode: Int) {
                    Diagnostics.log("BLE 扫描失败 code=$errorCode")
                    _state.update { it.copy(phase = BlePhase.Error, message = "蓝牙扫描失败（$errorCode）") }
                }
            }
            scanCallback = cb
            val filter = ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(NikonBleUuids.SERVICE))
                .build()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            try {
                le.startScan(listOf(filter), settings, cb)
            } catch (e: Exception) {
                scanCallback = null
                _state.update { it.copy(phase = BlePhase.Error, message = "无法开始扫描：${e.message}") }
                return@launch
            }
            scanTimeoutJob?.cancel()
            scanTimeoutJob = scope.launch {
                delay(20_000)
                if (_state.value.phase == BlePhase.Scanning) {
                    stopScanInternal()
                    _state.update {
                        it.copy(phase = BlePhase.Idle, message = if (it.devices.isEmpty()) "没有发现相机，确认相机处于蓝牙配对模式后重试" else "")
                    }
                }
            }
        }
    }

    fun stopScan() {
        scope.launch {
            stopScanInternal()
            if (_state.value.phase == BlePhase.Scanning) {
                _state.update { it.copy(phase = BlePhase.Idle, message = "") }
            }
        }
    }

    /** Pairs a brand-new camera (or replaces the previous smart-device pairing). */
    fun pairNew(camera: BleCamera) {
        if (pairingJob?.isActive == true) return
        pairingJob = scope.launch {
            try {
                pairNewInternal(camera)
            } catch (e: Exception) {
                Diagnostics.log("BLE 配对失败：${e.message}")
                closeActiveSession()
                _state.update {
                    it.copy(
                        phase = BlePhase.Error,
                        message = e.message?.takeIf { m -> m.isNotBlank() } ?: "蓝牙配对失败",
                    )
                }
            }
        }
    }

    /** Reconnects the saved camera over BLE (used manually from the UI). */
    fun reconnectNow() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch { connectSavedWithRetry(singleShot = true) }
    }

    fun disconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        prefs.edit().putBoolean(KEY_ENABLED, false).apply()
        GeotagService.stop(app)
        stopLocationUpdates()
        closeActiveSession()
        _state.update {
            it.copy(phase = BlePhase.Idle, enabled = false, message = "已断开蓝牙定位")
        }
    }

    /** Enables/disables the persistent foreground geotag service. */
    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _state.update { it.copy(enabled = enabled) }
        if (enabled) {
            if (!_state.value.saved) {
                _state.update { it.copy(message = "请先配对一台相机") }
            }
            GeotagService.start(app)
        } else {
            GeotagService.stop(app)
            releaseRuntime()
        }
    }

    fun clearError() {
        if (_state.value.phase == BlePhase.Error) {
            _state.update { it.copy(phase = BlePhase.Idle, message = "") }
        }
    }

    // ------------------------------------------------------------ service hooks

    internal fun onServiceStarted() {
        _state.update { it.copy(serviceActive = true, enabled = prefs.getBoolean(KEY_ENABLED, false)) }
        if (!prefs.getBoolean(KEY_ENABLED, false)) return
        startLocationUpdates()
        if (activeSession?.isOpen == true) {
            _state.update { it.copy(phase = BlePhase.Ready) }
            return
        }
        if (_state.value.phase == BlePhase.Pairing || _state.value.phase == BlePhase.Bonding ||
            _state.value.phase == BlePhase.Connecting
        ) return
        if (_state.value.saved && reconnectJob?.isActive != true) {
            reconnectJob = scope.launch { connectSavedWithRetry(singleShot = false) }
        } else if (!_state.value.saved) {
            _state.update { it.copy(message = "请先扫描并配对相机") }
        }
    }

    internal fun onServiceStopped() {
        _state.update { it.copy(serviceActive = false) }
        stopLocationUpdates()
        closeActiveSession()
    }

    private fun releaseRuntime() {
        reconnectJob?.cancel()
        reconnectJob = null
        stopLocationUpdates()
        scope.launch { stopScanInternal() }
        closeActiveSession()
        _state.update { it.copy(phase = BlePhase.Idle, message = "") }
    }

    // --------------------------------------------------------------- pairing flow

    private suspend fun pairNewInternal(camera: BleCamera) {
        stopScanInternal()
        val ad = adapter ?: throw IOException("设备不支持蓝牙")
        if (!ad.isEnabled) throw IOException("请先打开手机蓝牙")
        _state.update { it.copy(phase = BlePhase.Pairing, message = "正在连接相机蓝牙…", devices = emptyList()) }
        val controllerName = controllerName()
        val bleDevice = runCatching { ad.getRemoteDevice(camera.address) }.getOrNull()
            ?: throw IOException("蓝牙地址无效")
        val engine = NikonPairingEngine()
        val stage1 = engine.createStage1()
        val first = GattSession(app, bleDevice)
        try {
            if (!first.open()) throw IOException("连接相机蓝牙失败")
            _state.update { it.copy(message = "正在配对（Bluetooth）…") }
            performHandshake(first, engine, stage1, writeControllerId = true, controllerName = controllerName)
        } finally {
            first.close()
        }

        _state.update {
            it.copy(
                phase = BlePhase.Bonding,
                message = "请在手机系统弹窗确认蓝牙配对码（相机屏幕会显示相同数字）",
            )
        }
        val classic = bondClassic(camera.name, controllerName)
        Diagnostics.log("BLE 经典蓝牙已绑定：${classic.address}")
        delay(1200)

        _state.update { it.copy(phase = BlePhase.Connecting, message = "正在重新连接相机蓝牙…") }
        val currentBle = findBleForReconnect(camera.name, stage1.device, timeoutMs = 15_000)
            ?: throw IOException("经典蓝牙已绑定，但没重新找到相机蓝牙广播；请靠近相机重试")
        val second = GattSession(app, currentBle)
        if (!second.open()) throw IOException("重新连接相机蓝牙失败")
        try {
            val reconnectEngine = NikonPairingEngine()
            val reconnectStage1 = reconnectEngine.createStage1(stage1.device, stage1.nonce)
            performHandshake(second, reconnectEngine, reconnectStage1, writeControllerId = false, controllerName = controllerName)
        } catch (e: Exception) {
            second.close()
            throw e
        }
        activeSession = second
        val bleName = runCatching { currentBle.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: camera.name
        saveCamera(bleName, currentBle.address, stage1.device, stage1.nonce, controllerName)
        prefs.edit().putBoolean(KEY_ENABLED, true).apply()
        _state.update {
            it.copy(
                phase = BlePhase.Ready,
                message = "已连接，正在等待手机定位…",
                savedName = bleName,
                savedAddress = currentBle.address,
                enabled = true,
            )
        }
        Diagnostics.log("BLE 配对完成：$bleName [${currentBle.address}]")
        startLocationUpdates()
        GeotagService.start(app)
        maybeSendLastFix()
    }

    private suspend fun performHandshake(
        session: GattSession,
        engine: NikonPairingEngine,
        stage1: PairingFrame,
        writeControllerId: Boolean,
        controllerName: String,
    ) {
        val w1 = session.write(NikonBleUuids.PAIR, stage1.encode())
        if (w1 != 0) throw IOException("写入配对请求失败（status=${w1 ?: "超时"}）")
        val stage2 = session.awaitPairFrame(8_000) ?: throw IOException("相机没有返回配对挑战")
        if (stage2.stage != 2) throw IOException("相机配对步骤异常（stage=${stage2.stage}）")
        val stage3 = engine.buildStage3(stage1, stage2)
            ?: throw IOException("相机配对挑战校验失败（请重试或重启相机蓝牙）")
        val w3 = session.write(NikonBleUuids.PAIR, stage3.encode())
        if (w3 != 0) throw IOException("写入配对响应失败（status=${w3 ?: "超时"}）")
        val stage4 = session.awaitPairFrame(8_000) ?: throw IOException("相机没有确认配对")
        if (stage4.stage != 4) throw IOException("相机配对确认异常（stage=${stage4.stage}）")
        if (writeControllerId) {
            session.awaitNot1Success(2_000)
            val name = controllerName.toByteArray(Charsets.US_ASCII).copyOf(32)
            val status = session.write(NikonBleUuids.ID, name, timeoutMs = 3_000)
            if (status != null && status != 0) {
                Diagnostics.log("BLE ID 写入返回 status=$status，继续尝试")
            }
        }
    }

    private data class BondEvent(
        val kind: Int,
        val device: BluetoothDevice? = null,
        val name: String? = null,
        val bondState: Int = BluetoothDevice.BOND_NONE,
    )

    private suspend fun bondClassic(bleName: String, controllerName: String): BluetoothDevice {
        val ad = adapter ?: throw IOException("设备不支持蓝牙")
        ad.bondedDevices?.firstOrNull {
            bleNamesMatch(it.name, bleName) || bleNamesMatch(it.name, controllerName)
        }?.let { return it }
        val events = Channel<BondEvent>(Channel.UNLIMITED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                        val name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME)
                            ?: runCatching { device?.name }.getOrNull()
                        events.trySend(BondEvent(1, device, name))
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED ->
                        events.trySend(BondEvent(2))
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                        val state = intent.getIntExtra(
                            BluetoothDevice.EXTRA_BOND_STATE,
                            BluetoothDevice.BOND_NONE,
                        )
                        events.trySend(BondEvent(3, device, bondState = state))
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        var target: BluetoothDevice? = null
        try {
            val deadline = System.currentTimeMillis() + 90_000
            var discovering = false
            while (System.currentTimeMillis() < deadline) {
                if (!discovering && target == null) {
                    runCatching { if (ad.isDiscovering) ad.cancelDiscovery() }
                    discovering = runCatching { ad.startDiscovery() }.getOrDefault(false)
                    if (!discovering) delay(1200)
                }
                val ev = withTimeoutOrNull(900) { events.receive() } ?: continue
                when (ev.kind) {
                    1 -> {
                        val device = ev.device ?: continue
                        val name = ev.name
                        if (bleNamesMatch(name, bleName) || bleNamesMatch(name, controllerName)) {
                            runCatching { ad.cancelDiscovery() }
                            discovering = false
                            if (device.bondState == BluetoothDevice.BOND_BONDED) return device
                            if (device.bondState != BluetoothDevice.BOND_BONDING) {
                                target = device
                                val created = runCatching { device.createBond() }.getOrDefault(false)
                                Diagnostics.log("BLE 请求经典蓝牙绑定 ${device.address} → $created")
                                if (!created) {
                                    target = null
                                    delay(1200)
                                }
                            } else {
                                target = device
                            }
                        }
                    }
                    2 -> {
                        discovering = false
                        if (target == null) delay(400)
                    }
                    3 -> {
                        val device = ev.device
                        if (target != null && device != null &&
                            (device.address == target!!.address || bleNamesMatch(device.name, target!!.name))
                        ) {
                            when (ev.bondState) {
                                BluetoothDevice.BOND_BONDED -> return device
                                BluetoothDevice.BOND_NONE -> {
                                    Diagnostics.log("BLE 经典蓝牙绑定失败/取消：${device.address}")
                                    target = null
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            runCatching { app.unregisterReceiver(receiver) }
            runCatching { if (ad.isDiscovering) ad.cancelDiscovery() }
        }
        throw IOException("经典蓝牙配对超时，请确认手机系统弹窗已确认配对码")
    }

    // ------------------------------------------------------------- reconnect / send

    private suspend fun connectSavedWithRetry(singleShot: Boolean) {
        if (!prefs.getBoolean(KEY_ENABLED, false)) return
        val savedName = prefs.getString(KEY_NAME, null) ?: return
        val savedAddress = prefs.getString(KEY_ADDRESS, null).orEmpty()
        val deviceId = prefs.getLong(KEY_DEVICE, 0L)
        val nonce = prefs.getLong(KEY_NONCE, 0L)
        val controllerName = prefs.getString(KEY_CONTROLLER, null) ?: controllerName()
        var attempt = 0
        while (prefs.getBoolean(KEY_ENABLED, false)) {
            val phase = _state.value.phase
            if (phase == BlePhase.Pairing || phase == BlePhase.Bonding) return
            attempt++
            try {
                _state.update { it.copy(phase = BlePhase.Connecting, message = "正在连接已配对相机…") }
                val bleDevice = findBleForReconnect(savedName, deviceId, 15_000)
                    ?: (if (savedAddress.isNotBlank()) {
                        runCatching { adapter?.getRemoteDevice(savedAddress) }.getOrNull()
                    } else {
                        null
                    })
                    ?: throw IOException("没有找到相机的蓝牙广播（相机蓝牙是否开启？）")
                val session = GattSession(app, bleDevice)
                if (!session.open()) throw IOException("连接相机蓝牙失败")
                try {
                    val engine = NikonPairingEngine()
                    val stage1 = engine.createStage1(deviceId, nonce)
                    performHandshake(session, engine, stage1, writeControllerId = false, controllerName = controllerName)
                } catch (e: Exception) {
                    session.close()
                    throw e
                }
                activeSession = session
                val name = runCatching { bleDevice.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: savedName
                saveCamera(name, bleDevice.address, deviceId, nonce, controllerName)
                _state.update {
                    it.copy(
                        phase = BlePhase.Ready,
                        message = "已连接，等待定位…",
                        savedName = name,
                        savedAddress = bleDevice.address,
                    )
                }
                Diagnostics.log("BLE 重连成功：$name [${bleDevice.address}]")
                maybeSendLastFix()
                return
            } catch (e: Exception) {
                Diagnostics.log("BLE 重连第 $attempt 次失败：${e.message}")
                _state.update { it.copy(phase = BlePhase.Error, message = e.message ?: "重连失败") }
                if (singleShot || !prefs.getBoolean(KEY_ENABLED, false)) return
                delay((attempt.coerceAtMost(6) * 5_000L))
            }
        }
    }

    private suspend fun findBleForReconnect(name: String, deviceId: Long, timeoutMs: Long): BluetoothDevice? {
        val le = scanner ?: return null
        val found = CompletableDeferred<BluetoothDevice>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val r = result ?: return
                val record = r.scanRecord
                val advertName = record?.deviceName ?: runCatching { r.device.name }.getOrNull()
                val advertisedId = record?.manufacturerSpecificData?.let { data ->
                    val bytes = runCatching { data.get(NikonBleUuids.NIKON_COMPANY_ID) }.getOrNull()
                    if (bytes != null && bytes.size >= 4) {
                        (bytes[0].toLong() and 0xFF) or ((bytes[1].toLong() and 0xFF) shl 8) or
                            ((bytes[2].toLong() and 0xFF) shl 16) or ((bytes[3].toLong() and 0xFF) shl 24)
                    } else null
                }
                val nameMatched = bleNamesMatch(advertName, name)
                val idMatched = deviceId != 0L && advertisedId == deviceId
                if ((nameMatched || idMatched) && !found.isCompleted) {
                    runCatching { le.stopScan(this) }
                    found.complete(r.device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                if (!found.isCompleted) found.completeExceptionally(IOException("扫描失败 $errorCode"))
            }
        }
        val filters = buildList {
            add(ScanFilter.Builder().setServiceUuid(ParcelUuid(NikonBleUuids.SERVICE)).build())
            runCatching {
                add(ScanFilter.Builder().setManufacturerData(NikonBleUuids.NIKON_COMPANY_ID, byteArrayOf()).build())
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        return try {
            le.startScan(filters, settings, cb)
            val result = withTimeoutOrNull(timeoutMs) { found.await() }
            runCatching { le.stopScan(cb) }
            result
        } catch (e: Exception) {
            runCatching { le.stopScan(cb) }
            Diagnostics.log("BLE 重连扫描失败：${e.message}")
            null
        }
    }

    private fun handlePairingScanResult(result: ScanResult?) {
        val r = result ?: return
        val name = r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull() ?: return
        if (name.isBlank()) return
        val cam = BleCamera(name, r.device.address)
        val existing = discoveredMap[cam.address]
        if (existing == null) {
            discoveredMap[cam.address] = cam
            _state.update { it.copy(devices = discoveredMap.values.toList()) }
        }
    }

    private suspend fun stopScanInternal() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        val cb = scanCallback
        scanCallback = null
        if (cb != null) runCatching { scanner?.stopScan(cb) }
    }

    private fun maybeSendLastFix() {
        val fix = _state.value.lastFix ?: return
        sendFix(fix)
    }

    private fun sendFix(fix: PhoneFix) {
        if (_state.value.phase != BlePhase.Ready) return
        scope.launch {
            sendMutex.withLock {
                val session = activeSession ?: return@withLock
                if (_state.value.phase != BlePhase.Ready) return@withLock
                val now = System.currentTimeMillis()
                if (now - lastLocationSentAt < 2_000L) return@withLock
                val payload = NikonGeoPayload.encode(fix)
                val status = session.write(NikonBleUuids.GEO, payload, timeoutMs = 5_000)
                if (status == 0) {
                    lastLocationSentAt = System.currentTimeMillis()
                    _state.update {
                        it.copy(lastSentAt = lastLocationSentAt, message = "正在给相机发送定位")
                    }
                } else {
                    Diagnostics.log("BLE GEO 写入失败 status=$status")
                    onLinkLost("定位写入失败（status=${status ?: "超时"}）")
                }
            }
        }
    }

    private fun onLinkLost(reason: String) {
        Diagnostics.log("BLE 连接断开：$reason")
        closeActiveSession()
        _state.update { it.copy(phase = BlePhase.Error, message = reason) }
        if (_state.value.enabled && reconnectJob?.isActive != true) {
            reconnectJob = scope.launch { connectSavedWithRetry(singleShot = false) }
        }
    }

    private fun closeActiveSession() {
        val s = activeSession
        activeSession = null
        s?.close()
    }

    // ------------------------------------------------------------------ location

    private fun startLocationUpdates() {
        if (locationRegistered) return
        if (!hasLocationPermission()) {
            _state.update { it.copy(message = "缺少定位权限，无法发送位置") }
            return
        }
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locationManager = lm
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                handleLocation(location)
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {
                Diagnostics.log("BLE 定位提供者关闭：$provider")
            }
        }
        locationListenerRef = listener
        var ok = false
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (!runCatching { lm.allProviders.contains(provider) }.getOrDefault(false)) continue
            ok = runCatching {
                lm.requestLocationUpdates(provider, 3_000L, 2f, listener, Looper.getMainLooper())
                true
            }.getOrDefault(false) || ok
            val last = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            if (last != null) handleLocation(last)
        }
        val gnss = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
                usedSatellites = used.coerceIn(1, 40)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { lm.registerGnssStatusCallback(gnss, Handler(Looper.getMainLooper())) }
            gnssCallback = gnss
        }
        locationRegistered = ok
        if (!ok) _state.update { it.copy(message = "无法获取手机定位，请确认系统定位已开启") }
    }

    private fun handleLocation(location: Location) {
        val fix = PhoneFix(
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeMeters = if (location.hasAltitude()) location.altitude else 0.0,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else 0f,
            timeMillis = if (location.time > 0) location.time else System.currentTimeMillis(),
            satellites = usedSatellites,
        )
        _state.update {
            it.copy(
                lastFix = fix,
                message = if (it.phase == BlePhase.Ready) "正在给相机发送定位" else it.message,
            )
        }
        if (_state.value.phase == BlePhase.Ready) sendFix(fix)
    }

    private fun stopLocationUpdates() {
        val lm = locationManager
        val listener = locationListenerRef
        if (lm != null && listener != null) {
            runCatching { lm.removeUpdates(listener) }
        }
        gnssCallback?.let { runCatching { lm?.unregisterGnssStatusCallback(it) } }
        gnssCallback = null
        locationListenerRef = null
        locationRegistered = false
    }

    // ------------------------------------------------------------------- helpers

    private fun controllerName(): String {
        prefs.getString(KEY_CONTROLLER, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val name = nikonControllerName(Build.MODEL ?: "Android")
        prefs.edit().putString(KEY_CONTROLLER, name).apply()
        return name
    }

    private fun saveCamera(
        name: String,
        address: String,
        device: Long,
        nonce: Long,
        controller: String,
    ) {
        prefs.edit()
            .putString(KEY_NAME, name)
            .putString(KEY_ADDRESS, address)
            .putLong(KEY_DEVICE, device)
            .putLong(KEY_NONCE, nonce)
            .putString(KEY_CONTROLLER, controller)
            .apply()
    }

    private fun hasBlePermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return hasPermission(Manifest.permission.BLUETOOTH_SCAN) &&
                hasPermission(Manifest.permission.BLUETOOTH_CONNECT)
        }
        return hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun hasLocationPermission(): Boolean =
        hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ GATT impl

    private class GattSession(private val context: Context, private val device: BluetoothDevice) {

        @Volatile private var gatt: BluetoothGatt? = null
        @Volatile private var connected: CompletableDeferred<Boolean>? = null
        @Volatile private var mtuDone: CompletableDeferred<Boolean>? = null
        @Volatile private var services: CompletableDeferred<Boolean>? = null
        @Volatile private var descriptorWrite: CompletableDeferred<Boolean>? = null
        @Volatile private var characteristicWrite: CompletableDeferred<Int>? = null
        @Volatile private var openFlag = false
        private val pairChannel = Channel<ByteArray>(Channel.UNLIMITED)
        private val not1Channel = Channel<ByteArray>(Channel.UNLIMITED)

        val isOpen: Boolean get() = openFlag && gatt != null

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (g !== gatt) return
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    val d = CompletableDeferred<Boolean>()
                    mtuDone = d
                    connected?.complete(true)
                    val started = runCatching { g.requestMtu(517) }.getOrDefault(false)
                    if (!started) d.complete(false)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                    openFlag = false
                    connected?.complete(false)
                    mtuDone?.complete(false)
                    services?.complete(false)
                    descriptorWrite?.complete(false)
                    characteristicWrite?.complete(-1)
                    if (newState == BluetoothProfile.STATE_DISCONNECTED) runCatching { g.close() }
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                if (g !== gatt) return
                mtuDone?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (g !== gatt) return
                services?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onDescriptorWrite(
                g: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
            ) {
                if (g !== gatt) return
                descriptorWrite?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            override fun onCharacteristicWrite(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (g !== gatt) return
                characteristicWrite?.complete(status)
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                if (g !== gatt) return
                dispatchChanged(characteristic.uuid, value)
            }

            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                if (g !== gatt) return
                dispatchChanged(characteristic.uuid, characteristic.value ?: byteArrayOf())
            }

            private fun dispatchChanged(uuid: UUID, value: ByteArray) {
                when (uuid) {
                    NikonBleUuids.PAIR -> pairChannel.trySend(value)
                    NikonBleUuids.NOT1 -> not1Channel.trySend(value)
                }
            }
        }

        suspend fun open(timeoutMs: Long = 15_000L): Boolean {
            close()
            val d = CompletableDeferred<Boolean>()
            connected = d
            val g = runCatching {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            }.getOrNull() ?: return false
            gatt = g
            val ok = withTimeoutOrNull(timeoutMs) { d.await() } ?: false
            if (!ok) {
                close()
                return false
            }
            withTimeoutOrNull(2_000L) { mtuDone?.await() }
            delay(80)
            val sd = CompletableDeferred<Boolean>()
            services = sd
            if (!runCatching { g.discoverServices() }.getOrDefault(false)) {
                close()
                return false
            }
            if (withTimeoutOrNull(timeoutMs) { sd.await() } != true) {
                close()
                return false
            }
            val service = g.getService(NikonBleUuids.SERVICE) ?: run {
                close()
                return false
            }
            val pair = service.getCharacteristic(NikonBleUuids.PAIR) ?: run {
                close()
                return false
            }
            val not1 = service.getCharacteristic(NikonBleUuids.NOT1) ?: run {
                close()
                return false
            }
            if (!setNotify(g, pair, indication = true) || !setNotify(g, not1, indication = false)) {
                close()
                return false
            }
            openFlag = true
            return true
        }

        private suspend fun setNotify(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            indication: Boolean,
        ): Boolean {
            if (!runCatching { g.setCharacteristicNotification(characteristic, true) }.getOrDefault(false)) {
                return false
            }
            val cccd = characteristic.getDescriptor(NikonBleUuids.CCCD) ?: return false
            val d = CompletableDeferred<Boolean>()
            descriptorWrite = d
            val value = if (indication) {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            val started = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, value) == 0
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = value
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
            }.getOrDefault(false)
            if (!started) return false
            return withTimeoutOrNull(5_000L) { d.await() } == true
        }

        suspend fun write(uuid: UUID, data: ByteArray, timeoutMs: Long = 5_000L): Int? {
            val g = gatt ?: return null
            val service = g.getService(NikonBleUuids.SERVICE) ?: return null
            val characteristic = service.getCharacteristic(uuid) ?: return null
            val d = CompletableDeferred<Int>()
            characteristicWrite = d
            val started = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(
                        characteristic,
                        data,
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
                    ) == 0
                } else {
                    @Suppress("DEPRECATION")
                    characteristic.value = data
                    @Suppress("DEPRECATION")
                    g.writeCharacteristic(characteristic)
                }
            }.getOrDefault(false)
            if (!started) return null
            return withTimeoutOrNull(timeoutMs) { d.await() }
        }

        suspend fun awaitPairFrame(timeoutMs: Long = 8_000L): PairingFrame? {
            val bytes = withTimeoutOrNull(timeoutMs) { pairChannel.receive() } ?: return null
            return runCatching { PairingFrame.decode(bytes) }.getOrNull()
        }

        suspend fun awaitNot1Success(timeoutMs: Long = 3_000L): Boolean {
            val bytes = withTimeoutOrNull(timeoutMs) { not1Channel.receive() } ?: return false
            return bytes.size >= 2 && bytes[0] == 0x01.toByte() && bytes[1] == 0x00.toByte()
        }

        fun close() {
            openFlag = false
            val g = gatt
            gatt = null
            connected?.complete(false)
            mtuDone?.complete(false)
            services?.complete(false)
            descriptorWrite?.complete(false)
            characteristicWrite?.complete(-1)
            connected = null
            mtuDone = null
            services = null
            descriptorWrite = null
            characteristicWrite = null
            if (g != null) {
                runCatching { g.disconnect() }
                runCatching { g.close() }
            }
        }
    }

    companion object {
        private const val KEY_CONTROLLER = "controller_name"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_NAME = "paired_name"
        private const val KEY_ADDRESS = "paired_address"
        private const val KEY_DEVICE = "paired_device"
        private const val KEY_NONCE = "paired_nonce"

        @Volatile private var instance: NikonBleManager? = null

        fun get(context: Context): NikonBleManager =
            instance ?: synchronized(this) {
                instance ?: NikonBleManager(context.applicationContext).also { instance = it }
            }
    }
}
