package com.achooluv.nikonlink.geo

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelUuid
import android.provider.MediaStore
import com.achooluv.nikonlink.Diagnostics
import com.achooluv.nikonlink.ptp.Ptp
import com.achooluv.nikonlink.ptp.PtpSppClient
import com.achooluv.nikonlink.ptp.SppPacket
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class BtLinkPhase { Idle, Connecting, SppConnecting, SppReady, Error }

/** One image available on the camera over the Bluetooth PTP link. */
data class BtPhoto(
    val handle: Int,
    val filename: String,
    val sizeBytes: Long,
    val captureTime: Long?,
    val jpeg: Boolean,
)

/** A compressed JPEG already saved into the phone gallery by this app. */
data class BtSavedImage(
    val handle: Int,
    val filename: String,
    val uri: String,
    val sizeBytes: Long,
    val savedAt: Long,
)

data class BtCameraState(
    val phase: BtLinkPhase = BtLinkPhase.Idle,
    val message: String = "",
    val bleConnected: Boolean = false,
    val sppConnected: Boolean = false,
    val busy: Boolean = false,
    val querying: Boolean = false,
    val remoteSupported: Boolean? = null,
    val remoteActive: Boolean = false,
    val sppMaxDataLength: Int = -1,
    val model: String? = null,
    val firmware: String? = null,
    val autoTransfer: Boolean = false,
    val autoDownload: Boolean = false,
    /** Persistent Bluetooth receiver: listens for camera dial-ins and auto-transfer adverts. */
    val autoReceive: Boolean = false,
    val photos: List<BtPhoto> = emptyList(),
    val savedImages: List<BtSavedImage> = emptyList(),
    val lastEvent: String? = null,
    /** Live byte progress of the photo currently arriving over Classic Bluetooth SPP. */
    val rxReceived: Int = 0,
    val rxExpected: Int = 0,
    val rxSpeedKbps: Int = 0,
) {
    val ready: Boolean get() = phase == BtLinkPhase.SppReady
}

/**
 * Owns the "Bluetooth connection" mode: keeps the authenticated BLE link alive,
 * uses the BLE control point for remote release, opens the Classic Bluetooth SPP
 * PTP channel and pulls compressed JPEGs (0x9522) without joining camera Wi-Fi.
 */
class BluetoothCameraManager private constructor(private val app: Context) {

    private val ble = NikonBleManager.get(app)
    private val prefs = app.getSharedPreferences("nikonlink_bt_link", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(
        BtCameraState(
            autoReceive = prefs.getBoolean(KEY_AUTO_RECEIVE, true),
            savedImages = loadSavedImages(),
        ),
    )
    val state: StateFlow<BtCameraState> = _state.asStateFlow()

    @Volatile private var spp: PtpSppClient? = null
    private var autoJob: Job? = null
    private var autoDownloadJob: Job? = null
    private val sessionMutex = Mutex()
    @Volatile private var idleServer: BluetoothServerSocket? = null
    @Volatile private var autoScanCallback: ScanCallback? = null
    /** True while Wi-Fi is connected/transferring: BLE scanning would steal 2.4 GHz throughput. */
    /** Listen window per cycle; between windows the scanner is stopped to save battery. */
    private val POLL_INTERVAL_MS = 2_500L
    private val SCAN_WINDOW_MS = 5_000L
    private val SCAN_REST_MS = 2_000L

    @Volatile private var wifiHold = false
    /** After a Classic Bluetooth handover, try BLE reconnect before a scan window. */
    @Volatile private var preferBleReconnect = false
    @Volatile private var rxLastAt = 0L
    @Volatile private var rxLastBytes = 0

    /** Called from the SPP reader thread for every DataProgress chunk (throttled UI updates). */
    private fun onSppDataProgress(received: Int, expected: Int) {
        // Ignore tiny metadata responses (0x9521 list, object info, ...): only a real
        // photo transfer should drive the "receiving" UI and progress notification.
        if (received <= 0 || expected < 8 * 1024) return
        val now = System.currentTimeMillis()
        val st = _state.value
        val newImage = expected != st.rxExpected || received < st.rxReceived
        if (newImage) {
            rxLastAt = now
            rxLastBytes = 0
        }
        if (!newImage && received != expected && now - rxLastAt < 150L) return
        val elapsed = (now - rxLastAt).coerceAtLeast(1)
        val inst = (received - rxLastBytes).coerceAtLeast(0) * 1000L / elapsed
        val prev = st.rxSpeedKbps * 1024L
        val speed = if (newImage || prev <= 0) inst else (prev * 2 + inst) / 3
        rxLastAt = now
        rxLastBytes = received
        _state.update {
            it.copy(
                rxReceived = received,
                rxExpected = expected,
                rxSpeedKbps = (speed / 1024).toInt(),
            )
        }
    }

    private fun clearRxProgress() {
        rxLastAt = 0L
        rxLastBytes = 0
        val st = _state.value
        if (st.rxReceived != 0 || st.rxExpected != 0 || st.rxSpeedKbps != 0) {
            _state.update { it.copy(rxReceived = 0, rxExpected = 0, rxSpeedKbps = 0) }
        }
    }

    fun setWifiHold(hold: Boolean) {
        wifiHold = hold
        if (hold) {
            autoScanCallback?.let { cb -> runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) } }
        }
    }

    init {
        if (_state.value.autoReceive && ble.state.value.saved) startAutoReceive()
    }

    fun connect() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, phase = BtLinkPhase.Connecting, message = "正在连接相机蓝牙…") }
        scope.launch {
            try {
                connectInternal()
            } catch (e: Exception) {
                Diagnostics.log("蓝牙模式连接失败：${e.message}")
                closeSpp()
                _state.update {
                    it.copy(
                        busy = false,
                        phase = BtLinkPhase.Error,
                        bleConnected = ble.isSessionOpen,
                        sppConnected = false,
                        message = e.message?.takeIf { m -> m.isNotBlank() } ?: "蓝牙连接失败",
                    )
                }
            }
        }
    }

    fun disconnect() {
        stopAutoReceive()
        prefs.edit().putBoolean(KEY_AUTO_RECEIVE, false).apply()
        BluetoothLinkService.stop(app)
        autoDownloadJob?.cancel()
        closeSpp()
        _state.update {
            it.copy(
                phase = BtLinkPhase.Idle,
                sppConnected = false,
                bleConnected = ble.isSessionOpen,
                remoteActive = false,
                autoTransfer = false,
                autoReceive = false,
                busy = false,
                message = "已断开蓝牙图像连接",
            )
        }
    }

    /** Invalidate cached BLE/S nervous state after the BLE link drops. */
    fun onBleStateChanged(state: GeoBleState) {
        if (_state.value.bleConnected != state.connected) {
            _state.update { it.copy(bleConnected = state.connected) }
        }
        if (!state.connected && spp != null) {
            closeSpp()
            _state.update {
                it.copy(
                    phase = BtLinkPhase.Idle,
                    sppConnected = false,
                    busy = false,
                    message = "BLE 连接断开，蓝牙图像传输已暂停",
                )
            }
        }
    }

    private suspend fun connectInternal() {
        _state.update { it.copy(phase = BtLinkPhase.Connecting, message = "正在连接相机 BLE…") }
        if (!ble.ensureBleSession()) {
            throw IOException("BLE 连接失败：${ble.state.value.message.ifBlank { "请先在连接页配对相机" }}")
        }
        _state.update { it.copy(bleConnected = true, message = "BLE 已连接，正在读取相机蓝牙配置…") }

        // POWER_CONTROL read (0x03 = VALID_WAKE)
        val power = ble.readBle(NikonBleUuids.POWER_CONTROL)
        Diagnostics.log("BLE 电源状态 raw=${power?.hex()}")
        val feature = NikonLssFeature.parse(ble.readBle(NikonBleUuids.FEATURE)) ?: ble.state.value.feature
        Diagnostics.log(
            "BLE LSS_FEATURE raw=${feature?.raw} btcCooperation=${feature?.hasBtcCooperation} cameraControl=${feature?.hasCameraControl}",
        )
        val config = ble.readBle(NikonBleUuids.CONFIG)
        val cfg = parseConnectionConfig(config)
        Diagnostics.log(
            "BLE CONFIG raw=${config?.joinToString(" ") { "%02x".format(it) }} wifi=${cfg.hasWifi} bt=${cfg.hasBt} spp=${cfg.sppMaxDataLength}",
        )
        if (config == null) throw IOException("相机没有返回蓝牙连接配置（0x2004）")
        if (!cfg.hasBt) throw IOException("相机未开启蓝牙（BTC）连接方式（0x2004 wifi=${cfg.hasWifi}）")

        // SnapBridge clears a pending connection request on 0x2008 before enabling BTC.
        val cp = ble.readBle(NikonBleUuids.NOT1, timeoutMs = 2_000)
        if (cp != null && cp.size >= 2) {
            val value = (cp[0].toInt() and 0xFF) or ((cp[1].toInt() and 0xFF) shl 8)
            Diagnostics.log("BLE LSS 控制点 0x2008 raw=${cp.hex()} connReq=${(value ushr 8) and 0xF}")
            if (((value ushr 8) and 0xF) != 0) {
                val cleared = value and 0xF0FF
                val st = ble.writeBle(
                    NikonBleUuids.NOT1,
                    byteArrayOf((cleared and 0xFF).toByte(), ((cleared ushr 8) and 0xFF).toByte()),
                    timeoutMs = 2_000,
                )
                Diagnostics.log("BLE 清除连接请求位 status=$st")
            }
        }

        val classic = ble.pairedClassicAddress() ?: throw IOException("缺少相机经典蓝牙地址，请重新配对")
        val deviceId = ble.pairedDeviceId8() ?: throw IOException("缺少配对设备标识，请重新配对")
        // Cameras whose LSS_FEATURE reports BTC cooperation make SnapBridge listen as
        // an RFCOMM server and dial back to the phone. Z6II sets this bit.
        val preferServer = feature?.hasBtcCooperation == true
        Diagnostics.log("SPP 角色：${if (preferServer) "手机 RFCOMM 服务器等待相机回连" else "手机主动连接相机通道 1"}")
        closeSpp()
        _state.update { it.copy(phase = BtLinkPhase.SppConnecting, message = "正在打开经典蓝牙 PTP 通道…") }
        var lastError: Exception? = null
        // Each plan is (CONNECTION_ESTABLISHMENT flag, optional 0x2008 prelude value,
        // use RFCOMM server role). The first plan mirrors SnapBridge; the extras probe
        // whether the camera needs its connection-request bit left ON or is actually
        // listening for a phone-initiated channel-1 connection.
        val plans: List<Triple<Int, Int?, Boolean>> = if (preferServer) {
            listOf(
                Triple(0x02, null, true),
                Triple(0x02, null, false),
            )
        } else {
            listOf(Triple(0x02, null, false), Triple(0x01, null, false))
        }
        for ((attempt, plan) in plans.withIndex()) {
            val (flag, connReq, useServer) = plan
            val client = PtpSppClient(
                context = app,
                classicAddress = classic,
                deviceId8 = deviceId,
                onEvent = { event -> handleSppEvent(event) },
                onDataProgress = { received, expected -> onSppDataProgress(received, expected) },
                preferServer = useServer,
            )
            client.sppMaxDataLength = cfg.sppMaxDataLength
            spp = client
            try {
                client.connect(timeoutMs = if (useServer) 7_000L else 8_000L) {
                    if (connReq != null) {
                        val st = ble.writeBle(
                            NikonBleUuids.NOT1,
                            byteArrayOf((connReq and 0xFF).toByte(), ((connReq ushr 8) and 0xFF).toByte()),
                            timeoutMs = 2_000,
                        )
                        Diagnostics.log("BLE 预写 0x2008=0x%04x status=%s".format(connReq, st))
                    }
                    val status = ble.writeBle(NikonBleUuids.ESTABLISH, byteArrayOf(flag.toByte()), timeoutMs = 3_000)
                    Diagnostics.log("BLE 写 CONNECTION_ESTABLISHMENT(0x2005)=0x%02x status=%s".format(flag, status))
                }
                lastError = null
                break
            } catch (e: Exception) {
                Diagnostics.log(
                    "SPP 连接尝试 ${attempt + 1}（0x2005=0x%02x connReq=%s role=%s）失败：%s".format(
                        flag,
                        connReq?.let { "0x%04x".format(it) } ?: "off/cleared",
                        if (useServer) "server" else "client",
                        e.message,
                    ),
                )
                closeSpp()
                lastError = e
                if (attempt == plans.lastIndex) throw e
                delay(400)
            }
        }
        val client = spp ?: throw lastError ?: IOException("无法打开经典蓝牙 SPP")
        _state.update { it.copy(sppConnected = true, sppMaxDataLength = cfg.sppMaxDataLength, message = "正在初始化 PTP 会话…") }
        val info = client.getDeviceInfo()
        Diagnostics.log("SPP PTP 设备：${info.manufacturer} ${info.model} fw=${info.deviceVersion} serial=${info.serialNumber} ops=${info.operations.size}")
        Diagnostics.log(
            "SPP PTP 支持：0x9522=${info.supports(PtpSppClient.OP_GET_LSS_IMAGE)} " +
                "0x9520=${info.supports(PtpSppClient.OP_START_AUTO_TRANSFER)} " +
                "0x9521=${info.supports(PtpSppClient.OP_GET_AUTO_TRANSFER_LIST)} " +
                "0x9531=${info.supports(PtpSppClient.OP_CHANGE_BTC_COOPERATION)}",
        )
        try {
            client.openSession()
        } catch (e: Exception) {
            Diagnostics.log("SPP OpenSession 失败：${e.message}")
        }
        _state.update {
            it.copy(
                busy = false,
                phase = BtLinkPhase.SppReady,
                model = info.model,
                firmware = info.deviceVersion,
                message = "蓝牙连接就绪：可遥控拍照并下载压缩 JPG（无需 Wi-Fi）",
            )
        }
    }

    // ------------------------------------------------------------- BLE remote

    /** Queries 0x2021 feature + configuration opcodes and reports whether BLE remote works. */
    fun probeBleRemote() {
        if (_state.value.querying || _state.value.busy) return
        _state.update { it.copy(querying = true) }
        scope.launch {
            try {
                if (!ble.ensureBleSession()) throw IOException("BLE 未连接")
                val feature = ble.controlRequest(NikonBleKey.featureQuery())
                val config = ble.controlRequest(NikonBleKey.configurationQuery())
                val support = parseRemoteSupport(feature, config)
                Diagnostics.log(
                    "BLE 遥控能力：remote=${support.remoteControl} half=${support.shutterHalf} release=${support.shutterRelease} " +
                        "shootingEvent=${support.shootingEvent} playback=${support.playback} rawFeature=${feature?.hex()} rawConfig=${config?.hex()}",
                )
                _state.update {
                    it.copy(
                        querying = false,
                        bleConnected = true,
                        remoteSupported = support.remoteControl || support.shutterRelease || support.shutterHalf,
                        message = when {
                            support.remoteControl && support.shutterRelease -> "BLE 遥控可用（支持快门）"
                            support.remoteControl -> "BLE 遥控可进入，但相机未开放快门键"
                            feature == null || config == null -> "相机未响应 BLE 遥控能力查询"
                            else -> "相机不支持 BLE 遥控按键（可尝试经典蓝牙 PTP）"
                        },
                    )
                }
            } catch (e: Exception) {
                Diagnostics.log("BLE 遥控探测失败：${e.message}")
                _state.update { it.copy(querying = false, message = "BLE 遥控探测失败：${e.message}") }
            }
        }
    }

    fun enableBleRemote() {
        if (_state.value.querying) return
        _state.update { it.copy(querying = true) }
        scope.launch {
            try {
                val resp = ble.controlRequest(NikonBleKey.remoteControlMode(true))
                val ok = resp.controlCode() == 1
                _state.update {
                    it.copy(
                        querying = false,
                        remoteActive = ok,
                        message = if (ok) "已进入 BLE 遥控模式" else "进入 BLE 遥控模式失败（${resp.controlCode()}）",
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(querying = false, message = "进入 BLE 遥控失败：${e.message}") }
            }
        }
    }

    /** Half press or full release through the BLE control point (0x2021 key event). */
    fun sendBleKey(keyCode: Int, operation: Int) {
        if (_state.value.querying) return
        _state.update { it.copy(querying = true) }
        scope.launch {
            try {
                if (!_state.value.remoteActive) {
                    val enable = ble.controlRequest(NikonBleKey.remoteControlMode(true))
                    val enabled = enable.controlCode() == 1
                    _state.update { it.copy(remoteActive = enabled) }
                    delay(120)
                }
                val resp = ble.controlRequest(NikonBleKey.keyEvent(keyCode, operation))
                val code = resp.controlCode()
                val name = when (keyCode) {
                    NikonBleKey.SHUTTER_HALF -> "半按对焦"
                    NikonBleKey.SHUTTER_RELEASE -> "释放快门"
                    else -> "按键 $keyCode"
                }
                _state.update {
                    it.copy(
                        querying = false,
                        message = if (code == 1) "$name 已发送" else "$name 失败（响应码 $code）",
                    )
                }
            } catch (e: Exception) {
                Diagnostics.log("BLE 按键失败：${e.message}")
                _state.update { it.copy(querying = false, message = "BLE 按键失败：${e.message}") }
            }
        }
    }

    /** Convenience: half-press focus, full release, then let go. */
    fun takePhotoBle() {
        if (_state.value.querying) return
        _state.update { it.copy(querying = true) }
        scope.launch {
            try {
                if (!_state.value.remoteActive) {
                    val enable = ble.controlRequest(NikonBleKey.remoteControlMode(true))
                    val enabled = enable.controlCode() == 1
                    _state.update { it.copy(remoteActive = enabled) }
                    if (!enabled) {
                        _state.update { it.copy(querying = false, message = "进入 BLE 遥控模式失败（相机可能不支持 BLE 快门）") }
                        return@launch
                    }
                    delay(150)
                }
                suspend fun key(k: Int, op: Int): Int {
                    val r = ble.controlRequest(NikonBleKey.keyEvent(k, op))
                    return r.controlCode()
                }
                val half = key(NikonBleKey.SHUTTER_HALF, NikonBleKey.KEY_ON)
                delay(220)
                val release = key(NikonBleKey.SHUTTER_RELEASE, NikonBleKey.KEY_ON)
                delay(120)
                key(NikonBleKey.SHUTTER_RELEASE, NikonBleKey.KEY_OFF)
                key(NikonBleKey.SHUTTER_HALF, NikonBleKey.KEY_OFF)
                _state.update {
                    it.copy(
                        querying = false,
                        message = "BLE 拍照指令已发送（half=$half release=$release）",
                    )
                }
            } catch (e: Exception) {
                Diagnostics.log("BLE 拍照失败：${e.message}")
                _state.update { it.copy(querying = false, message = "BLE 拍照失败：${e.message}") }
            }
        }
    }

    // ------------------------------------------------------------- SPP PTP ops

    fun setBtcCooperation(enable: Boolean) {
        runSpp("切换 BTC 协作模式") { client ->
            val res = client.changeBtcCooperationMode(enable)
            val text = "0x9531 模式=${if (enable) 1 else 0} → 响应 0x%04x".format(res.code)
            Diagnostics.log(text)
            text
        }
    }

    fun toggleAutoTransfer() {
        val target = !_state.value.autoTransfer
        runSpp("切换自动传输") { client ->
            val res = client.setAutoTransfer(target)
            val ok = res.code == Ptp.RESP_OK
            if (ok) _state.update { it.copy(autoTransfer = target) }
            "0x9520 ${if (target) "开始" else "停止"}自动传输 → 响应 0x%04x".format(res.code)
        }
    }

    fun setAutoDownload(enabled: Boolean) {
        _state.update { it.copy(autoDownload = enabled) }
        if (enabled && !_state.value.autoTransfer && _state.value.ready) {
            scope.launch {
                runCatching {
                    val res = spp?.setAutoTransfer(true)
                    if (res?.code == Ptp.RESP_OK) _state.update { it.copy(autoTransfer = true) }
                }
            }
        }
    }

    // ------------------------------------------------- auto receive (upload over Bluetooth)

    /**
     * Turns on SnapBridge-style background receive over Bluetooth:
     *  - keeps an RFCOMM SPP server listening so the camera can dial in on its own
     *    (e.g. with "Send while off" / marked photos);
     *  - watches the camera's BLE advertisements for the auto-transfer flag (0x02)
     *    and, when set, authenticates BLE + writes CONNECTION_ESTABLISHMENT 0x02 so
     *    the camera hands over its pending list, fetched with 0x9520/0x9521/0x9522.
     */
    fun setAutoReceive(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_RECEIVE, enabled).apply()
        _state.update {
            it.copy(
                autoReceive = enabled,
                message = if (enabled) "蓝牙自动接收已开启：等待相机发送待传照片…" else "蓝牙自动接收已关闭",
            )
        }
        if (enabled) {
            BluetoothLinkService.start(app)
            startAutoReceive()
        } else {
            BluetoothLinkService.stop(app)
            stopAutoReceive()
        }
    }

    /** Called when the user unpairs the camera: stop every Bluetooth transfer loop. */
    internal fun onUnpaired() {
        stopAutoReceive()
        autoDownloadJob?.cancel()
        closeSpp()
        BluetoothLinkService.stop(app)
        _state.update {
            it.copy(
                phase = BtLinkPhase.Idle,
                sppConnected = false,
                bleConnected = false,
                autoReceive = false,
                autoTransfer = false,
                remoteActive = false,
                busy = false,
                message = "已解除配对，请重新配对相机",
            )
        }
    }

    /** Starts the background receiver only when the user has not paused it. */
    fun ensureAutoReceiveStarted() {
        if (prefs.getBoolean(KEY_AUTO_RECEIVE, true) && autoJob?.isActive != true) {
            _state.update { it.copy(autoReceive = true) }
            BluetoothLinkService.start(app)
            startAutoReceive()
        }
    }

    private fun startAutoReceive() {
        // Make sure the foreground service (notification + partial wake lock for screen-off
        // receiving) is running whenever auto receive is armed.
        BluetoothLinkService.start(app)
        if (autoJob?.isActive == true) return
        autoJob = scope.launch {
            launch { autoServerLoop() }
            launch { autoAdvertLoop() }
        }
    }

    private fun stopAutoReceive() {
        preferBleReconnect = false
        autoJob?.cancel()
        autoJob = null
        runCatching { idleServer?.close() }
        idleServer = null
        val cb = autoScanCallback
        autoScanCallback = null
        if (cb != null) runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
    }

    private val adapter: BluetoothAdapter?
        get() = runCatching { app.getSystemService(BluetoothManager::class.java)?.adapter }.getOrNull()

    private fun isOurCamera(device: BluetoothDevice): Boolean {
        val classic = ble.pairedClassicAddress()
        val name = runCatching { device.name }.getOrNull()
        return (!classic.isNullOrBlank() && device.address.equals(classic, true)) ||
            bleNamesMatch(name, ble.state.value.savedName)
    }

    private suspend fun autoServerLoop() {
        val ad = adapter ?: return
        while (currentCoroutineContext().isActive && _state.value.autoReceive) {
            if (!ad.isEnabled || ble.pairedClassicAddress() == null) {
                delay(2000)
                continue
            }
            if (sessionMutex.isLocked || _state.value.busy) {
                delay(800)
                continue
            }
            val server = runCatching { ad.listenUsingRfcommWithServiceRecord("SnapBridge", SPP_UUID) }.getOrNull()
            if (server == null) {
                delay(3000)
                continue
            }
            idleServer = server
            try {
                val socket = acceptOurCamera(server, 30_000L)
                if (socket != null) {
                    Diagnostics.log("蓝牙自动接收：相机经典蓝牙连入 ${socket.remoteDevice.address}")
                    runCatching { server.close() }
                    if (idleServer === server) idleServer = null
                    handleAcceptedSocket(socket)
                }
            } catch (e: Exception) {
                if (_state.value.autoReceive) Diagnostics.log("蓝牙待命服务器异常：${e.message}")
            } finally {
                runCatching { server.close() }
                if (idleServer === server) idleServer = null
            }
            if (_state.value.autoReceive) delay(400)
        }
    }

    private suspend fun acceptOurCamera(server: BluetoothServerSocket, timeoutMs: Long): BluetoothSocket? = coroutineScope {
        val deadline = System.currentTimeMillis() + timeoutMs
        val closer = launch {
            while (isActive && System.currentTimeMillis() < deadline) delay(400)
            runCatching { server.close() }
        }
        try {
            while (true) {
                val s = runInterruptible(Dispatchers.IO) { server.accept() }
                if (isOurCamera(s.remoteDevice)) {
                    closer.cancel()
                    return@coroutineScope s
                }
                Diagnostics.log("忽略非相机经典蓝牙连入：${runCatching { s.remoteDevice.address }.getOrNull()}")
                runCatching { s.close() }
            }
            @Suppress("UNREACHABLE_CODE")
            null
        } catch (e: Exception) {
            null
        } finally {
            closer.cancel()
        }
    }

    private suspend fun handleAcceptedSocket(socket: BluetoothSocket) {
        val classic = ble.pairedClassicAddress()
        val deviceId = ble.pairedDeviceId8()
        if (classic == null || deviceId == null) {
            runCatching { socket.close() }
            return
        }
        sessionMutex.withLock {
            if (!_state.value.autoReceive) {
                runCatching { socket.close() }
                return@withLock
            }
            val client = PtpSppClient(app, classic, deviceId, onEvent = { ev -> handleSppEvent(ev) }, onDataProgress = { received, expected -> onSppDataProgress(received, expected) }, preferServer = true)
            spp = client
            _state.update {
                it.copy(
                    phase = BtLinkPhase.SppConnecting,
                    busy = true,
                    sppConnected = true,
                    message = "相机已通过经典蓝牙连入，正在接收待传照片…",
                )
            }
            try {
                client.attach(socket)
                _state.update { it.copy(phase = BtLinkPhase.SppReady) }
                runAutoTransferSession(client)
            } catch (e: Exception) {
                Diagnostics.log("相机连入会话失败：${e.message}")
                _state.update { it.copy(message = "蓝牙接收失败：${e.message ?: "未知错误"}") }
            } finally {
                runCatching { client.close() }
                if (spp === client) spp = null
                _state.update { it.copy(phase = BtLinkPhase.Idle, sppConnected = false, busy = false) }
            }
        }
    }

    /**
     * Low-power standby for Bluetooth auto-receive.
     *
     * Preferred state: one persistent, authenticated BLE connection (far cheaper than
     * continuous scanning, and it keeps GPS geotagging alive). While connected we poll the
     * LSS control point 0x2008 every few seconds: low nibble = time-sync request, high
     * nibble = the camera asks to establish a transfer connection (photos were marked).
     * On a connection request we run the usual handover (write 0x2005=0x02, drop BLE, wait
     * for the camera's Classic Bluetooth dial-in, pull the 2MP JPGs) and then reconnect BLE.
     *
     * Only when no BLE link can be kept (camera off / asleep / out of range) do we fall
     * back to short, duty-cycled advertisement scans to catch "off with pictures" adverts.
     */
    private suspend fun autoAdvertLoop() {
        val ad = adapter ?: return
        while (currentCoroutineContext().isActive && _state.value.autoReceive) {
            if (wifiHold) {
                delay(800)
                continue
            }
            if (!runCatching { ad.isEnabled }.getOrDefault(false)) {
                delay(2000)
                continue
            }
            val id8 = ble.pairedDeviceId8()
            if (id8 == null) {
                delay(2000)
                continue
            }
            // Pairing/scanning owns the radio: stay completely out of its way, otherwise
            // background connects write to the PAIR characteristic and break the handshake.
            if (ble.pairingInProgress ||
                ble.state.value.phase == BlePhase.Pairing ||
                ble.state.value.phase == BlePhase.Bonding ||
                ble.state.value.phase == BlePhase.Scanning
            ) {
                delay(700)
                continue
            }
            if (sessionMutex.isLocked || _state.value.busy) {
                delay(1200)
                continue
            }

            // 1) Persistent BLE standby: no scanning, just poll the control point.
            if (ble.isSessionOpen) {
                var failures = 0
                var transferRequested = false
                while (currentCoroutineContext().isActive && _state.value.autoReceive &&
                    !wifiHold && !_state.value.busy && !sessionMutex.isLocked
                ) {
                    val cp = runCatching { ble.readBle(NikonBleUuids.NOT1, timeoutMs = 2_500L) }.getOrNull()
                    if (cp == null) {
                        failures++
                        if (failures >= 2) break
                        delay(800)
                        continue
                    }
                    failures = 0
                    if (cp.size >= 2) {
                        var v = (cp[0].toInt() and 0xFF) or ((cp[1].toInt() and 0xFF) shl 8)
                        if (v and 0xF != 0) {
                            // Camera asked for a time sync (low nibble).
                            runCatching { ble.writeBle(NikonBleUuids.TIME, nikonCurrentTimePayload(), 2000) }
                            v = v and 0xF.inv()
                            runCatching {
                                ble.writeBle(
                                    NikonBleUuids.NOT1,
                                    byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte()),
                                    2000,
                                )
                            }
                            Diagnostics.log("持久连接：已按相机请求同步时间")
                        }
                        if (((v ushr 8) and 0xF) != 0) {
                            Diagnostics.log("持久连接：相机请求建立传输连接（0x2008=0x%04x）".format(v))
                            transferRequested = true
                            break
                        }
                    }
                    delay(POLL_INTERVAL_MS)
                }
                if (transferRequested) {
                    if (!sessionMutex.isLocked && !_state.value.busy && _state.value.autoReceive) {
                        sessionMutex.withLock { viaBleAuto(null, 0x02) }
                        preferBleReconnect = true
                    }
                    delay(400)
                    continue
                }
                // Link dropped, paused or Wi-Fi took over: drop the stale session and retry.
                runCatching { ble.closeStaleSession() }
                delay(600)
                continue
            }

            // 2) Not connected: if a SPP handover just finished, the camera brings
            // BLE back up within a couple of seconds. Reconnect directly instead of
            // spending a 5 s low-power scan window first (cuts the gap to next photo).
            if (preferBleReconnect) {
                preferBleReconnect = false
                val ok = runCatching { ble.ensureBleSession(8_000L) }.getOrDefault(false)
                if (ok) continue
            }

            // 3) One short low-power scan window.
            val hit = scanAdvertWindow(ad, id8)
            if (hit != null) {
                val flags = hit.second
                if (flags and 0x02 != 0) {
                    // Camera advertises pending photos (awake or deep sleep with Send while off).
                    sessionMutex.withLock { viaBleAuto(hit.first, flags) }
                    preferBleReconnect = true
                    delay(400)
                } else {
                    // Camera is awake with nothing pending: open a persistent BLE standby link.
                    val ok = runCatching { ble.ensureBleSession(15_000L, hit.first) }.getOrDefault(false)
                    if (!ok) delay(SCAN_REST_MS)
                }
            } else {
                // Nothing heard: try a direct reconnect, then rest before the next window.
                val ok = runCatching { ble.ensureBleSession(12_000L) }.getOrDefault(false)
                if (!ok) delay(SCAN_REST_MS)
            }
        }
    }

    /** One low-power scan window; returns the first advert of our camera (device + flags) or null. */
    private suspend fun scanAdvertWindow(ad: BluetoothAdapter, id8: ByteArray): Pair<BluetoothDevice, Int>? {
        val scanner = ad.bluetoothLeScanner ?: return null
        val hit = CompletableDeferred<Pair<BluetoothDevice, Int>>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val r = result ?: return
                val man = r.scanRecord?.manufacturerSpecificData?.get(NikonBleUuids.NIKON_COMPANY_ID) ?: return
                if (man.size < 5) return
                if (!man.copyOfRange(0, 4).contentEquals(id8.copyOf(4))) return
                val flags = man[4].toInt() and 0xFF
                Diagnostics.log("自动接收扫描：相机广播 flags=0x%02x rssi=${r.rssi}".format(flags))
                if (!hit.isCompleted) hit.complete(r.device to flags)
            }

            override fun onScanFailed(errorCode: Int) {
                if (!hit.isCompleted) hit.completeExceptionally(IOException("BLE 扫描失败 $errorCode"))
            }
        }
        autoScanCallback = cb
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(NikonBleUuids.SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        val started = runCatching {
            scanner.startScan(filters, settings, cb)
            true
        }.getOrDefault(false)
        if (!started) {
            autoScanCallback = null
            return null
        }
        return try {
            var res: Pair<BluetoothDevice, Int>? = null
            val deadline = System.currentTimeMillis() + SCAN_WINDOW_MS
            while (res == null && !wifiHold && currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                res = withTimeoutOrNull(500L) { hit.await() }
            }
            res
        } catch (e: Exception) {
            Diagnostics.log("自动接收 BLE 扫描异常：${e.message}")
            null
        } finally {
            autoScanCallback = null
            runCatching { scanner.stopScan(cb) }
        }
    }
    private suspend fun wakeCamera(device: BluetoothDevice) {
        val touched = CompletableDeferred<Unit>()
        val g = runCatching {
            device.connectGatt(app, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    touched.complete(Unit)
                }
            }, BluetoothDevice.TRANSPORT_LE)
        }.getOrNull()
        withTimeoutOrNull(12_000L) { touched.await() }
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
    }

    private suspend fun waitForAwakeFlags(timeoutMs: Long): Int? {
        val scanner = adapter?.bluetoothLeScanner ?: return null
        val id8 = ble.pairedDeviceId8() ?: return null
        val d = CompletableDeferred<Int>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val r = result ?: return
                val man = r.scanRecord?.manufacturerSpecificData?.get(NikonBleUuids.NIKON_COMPANY_ID) ?: return
                if (man.size < 5) return
                if (!man.copyOfRange(0, 4).contentEquals(id8.copyOf(4))) return
                val flags = man[4].toInt() and 0xFF
                if (flags and 0x01 == 0 && !d.isCompleted) d.complete(flags)
            }

            override fun onScanFailed(errorCode: Int) {
                if (!d.isCompleted) d.completeExceptionally(IOException("BLE 扫描失败 $errorCode"))
            }
        }
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(NikonBleUuids.SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner.startScan(filters, settings, cb) }
        return try {
            withTimeoutOrNull(timeoutMs) { d.await() }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { scanner.stopScan(cb) }
        }
    }

    private suspend fun viaBleAuto(device: BluetoothDevice?, initialFlags: Int) {
        try {
            var flags = initialFlags
            if (flags and 0x01 != 0) {
                val target = device ?: throw IOException("相机处于休眠，缺少蓝牙设备信息")
                _state.update { it.copy(busy = true, message = "相机正在休眠，先唤醒相机…") }
                Diagnostics.log("相机广播 0x%02x 处于休眠，尝试唤醒".format(flags))
                wakeCamera(target)
                val awake = waitForAwakeFlags(100_000L) ?: throw IOException("相机没有从睡眠中醒来")
                Diagnostics.log("相机已醒，广播 0x%02x".format(awake))
                flags = awake
                if (flags and 0x02 == 0) {
                    Diagnostics.log("唤醒后相机已无待传照片（flags=0x%02x）".format(flags))
                    return
                }
            }
            _state.update {
                it.copy(busy = true, phase = BtLinkPhase.Connecting, message = "相机有待传照片，正在建立蓝牙传输…")
            }
            runCatching { idleServer?.close() }
            idleServer = null
            var lastError: Exception? = null
            for (attempt in 1..2) {
                try {
                    if (!ble.isSessionOpen && !ble.ensureBleSession(15_000L)) {
                        throw IOException("BLE 连接失败：${ble.state.value.message}")
                    }
                    // Read-modify-write the LSS control point: answer pending time request and
                    // clear the connection-request bit, as SnapBridge's BLE session does.
                    val cp = ble.readBle(NikonBleUuids.NOT1, 2_000)
                    if (cp != null && cp.size >= 2) {
                        var v = (cp[0].toInt() and 0xFF) or ((cp[1].toInt() and 0xFF) shl 8)
                        Diagnostics.log("0x2008 控制点 raw=0x%04x".format(v))
                        if (v and 0xF != 0) {
                            val st = ble.writeBle(NikonBleUuids.TIME, nikonCurrentTimePayload(), 2000)
                            Diagnostics.log("按相机请求同步时间 status=$st")
                            v = v and 0xF.inv()
                            ble.writeBle(
                                NikonBleUuids.NOT1,
                                byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte()),
                                2000,
                            )
                        }
                        if (((v ushr 8) and 0xF) != 0) {
                            v = v and (0xF shl 8).inv()
                            val st = ble.writeBle(
                                NikonBleUuids.NOT1,
                                byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte()),
                                2000,
                            )
                            Diagnostics.log("清除连接请求位 status=$st")
                        }
                    }
                    val power = ble.readBle(NikonBleUuids.POWER_CONTROL, 2000)
                    val feature = NikonLssFeature.parse(ble.readBle(NikonBleUuids.FEATURE, 2500)) ?: ble.state.value.feature
                    val cfg = parseConnectionConfig(ble.readBle(NikonBleUuids.CONFIG, 2500))
                    val coop = feature?.hasBtcCooperation == true
                    Diagnostics.log(
                        "待传会话参数：power=${power?.hex()} spp=${cfg.sppMaxDataLength} coop=$coop wifi=${cfg.hasWifi} bt=${cfg.hasBt}",
                    )
                    if (!cfg.hasBt) throw IOException("相机未开启蓝牙（BTC）连接配置")
                    val classic = ble.pairedClassicAddress() ?: throw IOException("缺少相机经典蓝牙地址")
                    val deviceId = ble.pairedDeviceId8() ?: throw IOException("缺少配对设备标识")
                    val client = PtpSppClient(
                        context = app,
                        classicAddress = classic,
                        deviceId8 = deviceId,
                        onEvent = { ev -> handleSppEvent(ev) },
                        onDataProgress = { received, expected -> onSppDataProgress(received, expected) },
                        preferServer = coop,
                    )
                    client.sppMaxDataLength = cfg.sppMaxDataLength
                    spp = client
                    _state.update { it.copy(phase = BtLinkPhase.SppConnecting) }
                    try {
                        client.connect(timeoutMs = 15_000L) {
                            val st = ble.writeBle(NikonBleUuids.ESTABLISH, byteArrayOf(0x02), timeoutMs = 3_000)
                            Diagnostics.log("BLE 写 0x2005=0x02 status=$st，随后断开 BLE 等待相机回连经典蓝牙")
                            delay(150)
                            ble.closeSessionForHandover()
                        }
                        _state.update { it.copy(phase = BtLinkPhase.SppReady, sppConnected = true, busy = false) }
                        Diagnostics.log("蓝牙传输开始${wifiCoexistenceNote()}")
                        runAutoTransferSession(client)
                        lastError = null
                    } finally {
                        runCatching { client.close() }
                        if (spp === client) spp = null
                        _state.update { it.copy(phase = BtLinkPhase.Idle, sppConnected = false, busy = false) }
                    }
                    break
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    Diagnostics.log("蓝牙自动接收第 $attempt 次失败：${e.message}")
                    runCatching { closeSpp() }
                    if (attempt == 1) {
                        _state.update {
                            it.copy(
                                phase = BtLinkPhase.Connecting,
                                sppConnected = false,
                                message = "相机没有回连经典蓝牙，正在重试…",
                            )
                        }
                        delay(1_200)
                    }
                }
            }
            lastError?.let { throw it }
        } catch (e: Exception) {
            Diagnostics.log("蓝牙自动接收失败：${e.message}")
            _state.update {
                it.copy(
                    phase = BtLinkPhase.Idle,
                    sppConnected = false,
                    busy = false,
                    message = "蓝牙自动接收失败：${e.message ?: "未知错误"}",
                )
            }
        }
    }

    /** Runs the PTP auto-transfer session: 0x9520 start -> 0x9521 list -> 0x9522 2MP JPG. */
    private suspend fun runAutoTransferSession(client: PtpSppClient) {
        val info = runCatching { client.getDeviceInfo() }.getOrNull()
        if (info != null) {
            Diagnostics.log("蓝牙 PTP 设备：${info.manufacturer} ${info.model} fw=${info.deviceVersion}")
            Diagnostics.log(
                "蓝牙 PTP 支持：0x9522=${info.supports(PtpSppClient.OP_GET_LSS_IMAGE)} " +
                    "0x9521=${info.supports(PtpSppClient.OP_GET_AUTO_TRANSFER_LIST)} " +
                    "0x9520=${info.supports(PtpSppClient.OP_START_AUTO_TRANSFER)}",
            )
            _state.update { it.copy(model = info.model, firmware = info.deviceVersion) }
        }
        client.openSession()
        val start = client.setAutoTransfer(true)
        Diagnostics.log("StartAutoTransfer 0x9520/0x11 → 0x%04x".format(start.code))
        val tried = HashSet<Int>()
        var got = 0
        // 3 = camera 2MP JPEG (~800KB on Z6II), 1 = VGA small preview (~100KB).
        val sizeClass = com.achooluv.nikonlink.data.SettingsStore(app).btImageSize.value.coerceIn(0, 4)
        while (true) {
            val res = client.getAutoTransferList()
            if (res.code != Ptp.RESP_OK) {
                Diagnostics.log("GetAutoTransferList 0x9521 → 0x%04x".format(res.code))
                break
            }
            val items = parseAutoTransferList(res.payload)
            Diagnostics.log("待传列表：${items.joinToString { "h=${it.first},type=${it.second}" }}")
            val next = items.firstOrNull { it.first !in tried } ?: break
            val handle = next.first
            tried += handle
            if (next.second == 8) {
                Diagnostics.log("跳过视频 handle=$handle")
                continue
            }
            _state.update { it.copy(message = "正在经蓝牙接收压缩 JPG（列表剩余 ${items.size}）…") }
            try {
                val oi = runCatching { client.objectInfo(handle) }.getOrNull()
                val fn = oi?.filename
                if (fn != null && (fn.uppercase(Locale.ROOT).endsWith(".MOV") || fn.uppercase(Locale.ROOT).endsWith(".MP4"))) {
                    Diagnostics.log("跳过视频 $fn")
                    continue
                }
                // sizeClass configured in Settings → 传输 (3 = 2MP, 1 = VGA).
                clearRxProgress()
                val imageStart = System.currentTimeMillis()
                var img = client.getLssImage(handle, sizeClass, timeoutMs = 45_000L)
                if (img.code == 0x2007 || img.code == Ptp.RESP_DEVICE_BUSY) {
                    // Camera briefly reports IncompleteTransfer/DeviceBusy right after the
                    // handover; one short retry avoids an extra BLE reconnect round trip.
                    Diagnostics.log("GetLssImage handle=$handle 返回 0x%04x，500ms 后重试".format(img.code))
                    delay(500)
                    img = client.getLssImage(handle, sizeClass, timeoutMs = 45_000L)
                }
                if (img.code != Ptp.RESP_OK) throw IOException("0x9522 返回 0x%04x".format(img.code))
                if (img.payload.isEmpty()) throw IOException("0x9522 返回空数据")
                Diagnostics.log(
                    "GetLssImage handle=$handle bytes=${img.payload.size} head=${img.payload.take(12).joinToString(" ") { "%02x".format(it) }}",
                )
                val jpeg = extractJpeg(img.payload)
                val base = fn?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "IMG_$handle"
                val name = "${base}_2MP.jpg"
                val uri = saveJpeg(jpeg, name)
                val imageMs = (System.currentTimeMillis() - imageStart).coerceAtLeast(1)
                Diagnostics.log(
                    "蓝牙接收完成 %s：%d KB 用时 %d ms → %.0f KB/s".format(
                        name, jpeg.size / 1024, imageMs, jpeg.size / 1024.0 * 1000.0 / imageMs,
                    ),
                )
                got++
                addSavedImage(
                    BtSavedImage(handle, name, uri, jpeg.size.toLong(), System.currentTimeMillis()),
                    message = "已通过蓝牙接收 ${jpeg.size / 1024} KB 压缩 JPG：$name",
                )
            } catch (e: Exception) {
                Diagnostics.log("接收 handle=$handle 失败：${e.message}")
                _state.update { it.copy(message = "接收 handle=$handle 失败：${e.message}") }
            }
        }
        clearRxProgress()
        runCatching { client.setAutoTransfer(false) }
        runCatching { client.closeSession() }
        _state.update {
            it.copy(message = if (got > 0) "蓝牙接收完成：本次收到 $got 张压缩 JPG，已存入相册" else "相机待传列表为空")
        }
    }

    /** Lists JPEGs on the camera storage over SPP PTP (handles + info). */
    fun refreshPhotos() {
        runSpp("读取相机照片列表") { client ->
            val photos = listPhotos(client)
            _state.update { it.copy(photos = photos) }
            "相机上找到 ${photos.size} 个可下载对象"
        }
    }

    /**
     * Downloads one compressed JPEG via 0x9522 into Pictures/NikonLink.
     * [sizeClass]: 0 = camera decides (2MP), 1 = VGA, 3 = 8MP class-2, 4 = 8MP.
     */
    fun downloadCompressed(handle: Int, sizeClass: Int = 3) {
        runSpp("下载压缩 JPG") { client ->
            val res = client.getLssImage(handle, sizeClass)
            if (res.code != Ptp.RESP_OK) throw IOException("相机返回错误 0x%04x".format(res.code))
            val bytes = res.payload
            if (bytes.isEmpty()) throw IOException("相机返回空图片数据")
            Diagnostics.log("GetLssImage handle=$handle class=$sizeClass bytes=${bytes.size} head=${bytes.take(16).joinToString(" ") { "%02x".format(it) }}")
            val jpeg = extractJpeg(bytes)
            val name = buildString {
                append("NikonLink_")
                append(SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()))
                append("_").append(handle)
                append(".jpg")
            }
            val uri = saveJpeg(jpeg, name)
            addSavedImage(BtSavedImage(handle, name, uri, jpeg.size.toLong(), System.currentTimeMillis()))
            "已保存压缩 JPG（${jpeg.size / 1024} KB）到相册 Pictures/NikonLink"
        }
    }

    /** Pulls the camera's current auto-transfer list and downloads every entry. */
    fun downloadAutoTransferList() {
        runSpp("下载自动传输列表") { client ->
            val res = client.getAutoTransferList()
            if (res.code != Ptp.RESP_OK) throw IOException("0x9521 返回 0x%04x".format(res.code))
            val items = parseAutoTransferList(res.payload)
            Diagnostics.log("自动传输列表：${items.joinToString { "handle=${it.first} type=${it.second}" }}")
            if (items.isEmpty()) return@runSpp "自动传输列表为空（先用相机拍一张，或等待相机通知）"
            var saved = 0
            var lastError: String? = null
            for ((handle, _) in items) {
                try {
                    val img = client.getLssImage(handle, 0)
                    if (img.code == Ptp.RESP_OK && img.payload.isNotEmpty()) {
                        val jpeg = extractJpeg(img.payload)
                        val name = "NikonLink_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "_$handle.jpg"
                        val uri = saveJpeg(jpeg, name)
                        addSavedImage(BtSavedImage(handle, name, uri, jpeg.size.toLong(), System.currentTimeMillis()))
                        saved++
                    }
                } catch (e: Exception) {
                    lastError = e.message
                }
            }
            if (saved == 0) throw IOException(lastError ?: "列表里的图片下载失败")
            "已下载 $saved 张压缩 JPG"
        }
    }

    // ------------------------------------------------------------- internals

    private fun runSpp(label: String, block: suspend (PtpSppClient) -> String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = "$label…") }
        scope.launch {
            try {
                val client = spp
                if (client == null || !client.connected) {
                    throw IOException("经典蓝牙 PTP 未连接，请先点「连接蓝牙」")
                }
                val message = block(client)
                _state.update { it.copy(busy = false, message = message) }
            } catch (e: Exception) {
                Diagnostics.log("$label 失败：${e.message}")
                _state.update {
                    it.copy(
                        busy = false,
                        message = "$label 失败：${e.message ?: "未知错误"}",
                    )
                }
            }
        }
    }

    private suspend fun listPhotos(client: PtpSppClient): List<BtPhoto> {
        val result = ArrayList<BtPhoto>()
        val storages = client.storageIds()
        for (sid in storages) {
            val handles = runCatching { client.objectHandles(sid, Ptp.FORMAT_JPEG, Ptp.ALL_HANDLES) }.getOrElse {
                runCatching { client.objectHandles(sid) }.getOrDefault(IntArray(0))
            }
            // Newest captures usually have the highest handles; inspect a bounded tail.
            val candidates = handles.takeLast(40)
            for (h in candidates.reversed()) {
                val info = runCatching { client.objectInfo(h) }.getOrNull() ?: continue
                if (info.isFolder) continue
                val ext = info.filename.substringAfterLast('.', "").uppercase(Locale.ROOT)
                val isJpeg = info.format == Ptp.FORMAT_JPEG || ext == "JPG" || ext == "JPEG"
                if (!isJpeg) continue
                if (info.imageWidth <= 0 || info.imageHeight <= 0) continue
                result.add(BtPhoto(h, info.filename, info.compressedSize, info.captureTime, true))
            }
        }
        return result
    }

    private fun handleSppEvent(event: SppPacket.Event) {
        Diagnostics.log("蓝牙模式收到 PTP 事件 0x%04x params=%s".format(event.code, event.params.joinToString { "0x%x".format(it) }))
        if (event.code == PtpSppClient.EVENT_AUTO_TRANSFER_LSS && event.params.size >= 2 && event.params[0] == 1) {
            val instr = event.params[1]
            val text = when (instr) {
                0x11 -> "相机通知：新的自动传输文件就绪"
                0x22 -> "相机通知：自动传输结束"
                else -> "相机通知：自动传输指令 0x%02x".format(instr)
            }
            _state.update { it.copy(lastEvent = text) }
            if (instr == 0x11 && _state.value.autoDownload && !_state.value.busy) {
                autoDownloadJob?.cancel()
                autoDownloadJob = scope.launch {
                    delay(300)
                    if (!_state.value.busy) downloadAutoTransferList()
                }
            }
        }
    }

    /** Warns when the phone is also on Wi-Fi: 2.4GHz Wi-Fi shares the radio with Bluetooth. */
    @Suppress("DEPRECATION")
    private fun wifiCoexistenceNote(): String = runCatching {
        val wm = app.getSystemService(android.net.wifi.WifiManager::class.java) ?: return ""
        val info = wm.connectionInfo
        val ssid = info.ssid?.trim('"')
        if (info.networkId != -1 && !ssid.isNullOrBlank() && ssid != "<unknown ssid>") {
            "（注意：手机同时连着 Wi-Fi「$ssid」，2.4GHz 会与蓝牙抢射频）"
        } else ""
    }.getOrDefault("")
    private fun closeSpp() {
        val client = spp
        spp = null
        if (client != null) {
            runCatching { client.close() }
        }
        clearRxProgress()
    }

    private fun extractJpeg(bytes: ByteArray): ByteArray {
        // Nikon normally returns bare JPEG bytes; tolerate a leading APP marker scan.
        var start = 0
        while (start + 1 < bytes.size && !(bytes[start] == 0xFF.toByte() && bytes[start + 1] == 0xD8.toByte())) {
            start++
        }
        if (start in 1..64 && start + 2 < bytes.size) return bytes.copyOfRange(start, bytes.size)
        return bytes
    }

    private fun saveJpeg(bytes: ByteArray, filename: String): String {
        val resolver = app.contentResolver
        val stamp = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.DATE_ADDED, stamp / 1000)
            put(MediaStore.Images.Media.DATE_TAKEN, stamp)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/NikonLink")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri: Uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法在相册创建图片文件")
        try {
            resolver.openOutputStream(uri)?.use { out -> out.write(bytes) }
                ?: throw IOException("无法打开相册输出流")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri.toString()
    }

    // ------------------------------------------------------------- parsers

    private data class ConnectionConfig(val hasWifi: Boolean, val hasBt: Boolean, val sppMaxDataLength: Int)

    private fun parseConnectionConfig(raw: ByteArray?): ConnectionConfig {
        if (raw == null || raw.isEmpty()) return ConnectionConfig(false, false, -1)
        val flags = raw[0].toInt() and 0xFF
        val hasWifi = flags and 1 != 0
        val hasBt = flags and 2 != 0
        // Layout: u8 flags, [encrypted Wi-Fi block when bit0 is set], i32 sppMaxDataLength.
        // Only Bluetooth -> offset 1; both set (observed on Z6II: 0x03) -> trailing int32.
        val len = if (!hasBt) {
            -1
        } else if (!hasWifi && raw.size >= 5) {
            ByteBuffer.wrap(raw, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
        } else if (raw.size >= 5) {
            ByteBuffer.wrap(raw, raw.size - 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        } else {
            -1
        }
        return ConnectionConfig(hasWifi, hasBt, len)
    }

    private data class RemoteSupport(
        val lssStatusForControl: Boolean = false,
        val lssDataForControl: Boolean = false,
        val remoteControl: Boolean = false,
        val shootingInfo: Boolean = false,
        val shootingEvent: Boolean = false,
        val playback: Boolean = false,
        val powerControl: Boolean = false,
        val shutterHalf: Boolean = false,
        val shutterRelease: Boolean = false,
        val movieRec: Boolean = false,
        val menuDisplay: Boolean = false,
    )

    private fun parseRemoteSupport(feature: ByteArray?, config: ByteArray?): RemoteSupport {
        var out = RemoteSupport()
        if (feature != null && feature.size >= 10 && (feature[3].toInt() and 0xFF) == 1) {
            val charFlags = feature[4].toInt() and 0xFF
            val camFlags = feature[5].toInt() and 0xFF
            val rcFlags = (feature[6].toInt() and 0xFF) or ((feature[7].toInt() and 0xFF) shl 8)
            out = out.copy(
                lssStatusForControl = charFlags and 1 != 0,
                lssDataForControl = charFlags and 2 != 0,
                remoteControl = camFlags and 1 != 0,
                shootingInfo = rcFlags and 1 != 0,
                shootingEvent = rcFlags and 2 != 0,
                playback = rcFlags and 4 != 0,
            )
        }
        if (config != null && config.size >= 8 && (config[3].toInt() and 0xFF) == 1) {
            val flags = ByteBuffer.wrap(config, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            out = out.copy(
                powerControl = flags and 1 != 0,
                shutterHalf = flags and 2 != 0,
                shutterRelease = flags and 4 != 0,
                movieRec = flags and 8 != 0,
                menuDisplay = flags and 16 != 0,
            )
        }
        return out
    }

    /** Parses 0x9521 auto-transfer list: returns (objectHandle, fileType). */
    private fun parseAutoTransferList(payload: ByteArray): List<Pair<Int, Int>> {
        if (payload.size < 48) return emptyList()
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(8) // header
        buf.int // format version / flags
        buf.get() // transfer position
        buf.position(buf.position() + 3)
        buf.int // request date
        buf.int // request time
        buf.position(buf.position() + 16) // model name
        val count = buf.int
        buf.int // reserved
        val out = ArrayList<Pair<Int, Int>>()
        for (i in 0 until count.coerceIn(0, 64)) {
            if (buf.remaining() < 8) break
            val handle = buf.int
            buf.short // approximate size
            buf.get() // pad
            val fileType = buf.get().toInt() and 0xFF
            out.add(handle to fileType)
        }
        return out
    }

    private fun ByteArray?.controlCode(): Int = if (this != null && size >= 4) this[3].toInt() and 0xFF else -1
    private fun ByteArray?.hex(): String = this?.joinToString(" ") { "%02x".format(it) } ?: "null"

    /** Adds a received photo to the in-memory strip and persists it so it survives restarts. */
    private fun addSavedImage(image: BtSavedImage, message: String? = null) {
        _state.update { st ->
            val list = (listOf(image) + st.savedImages.filter { it.uri != image.uri }).take(12)
            if (message != null) st.copy(savedImages = list, message = message) else st.copy(savedImages = list)
        }
        runCatching {
            val arr = org.json.JSONArray()
            _state.value.savedImages.forEach { img ->
                arr.put(
                    org.json.JSONObject()
                        .put("handle", img.handle)
                        .put("name", img.filename)
                        .put("uri", img.uri)
                        .put("size", img.sizeBytes)
                        .put("at", img.savedAt),
                )
            }
            prefs.edit().putString(KEY_SAVED_IMAGES, arr.toString()).apply()
        }
    }

    private fun loadSavedImages(): List<BtSavedImage> = runCatching {
        val raw = prefs.getString(KEY_SAVED_IMAGES, null) ?: return emptyList()
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            BtSavedImage(
                handle = o.optInt("handle"),
                filename = o.optString("name"),
                uri = o.optString("uri"),
                sizeBytes = o.optLong("size"),
                savedAt = o.optLong("at"),
            )
        }
    }.getOrDefault(emptyList())

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val KEY_AUTO_RECEIVE = "auto_receive"
        private const val KEY_SAVED_IMAGES = "saved_images"

        @Volatile private var instance: BluetoothCameraManager? = null

        fun get(context: Context): BluetoothCameraManager =
            instance ?: synchronized(this) {
                instance ?: BluetoothCameraManager(context.applicationContext).also { instance = it }
            }
    }
}
