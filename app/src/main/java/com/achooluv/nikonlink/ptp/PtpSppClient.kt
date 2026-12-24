package com.achooluv.nikonlink.ptp

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.achooluv.nikonlink.Diagnostics
import com.achooluv.nikonlink.geo.NikonPairingEngine
import com.achooluv.nikonlink.geo.PairingFrame
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * PTP over Nikon's Classic Bluetooth SPP link ("BTC" in SnapBridge).
 *
 * Connection sequence:
 *  1. open an insecure RFCOMM socket to channel 1 (fallback: SPP service UUID)
 *  2. run the LSS Blowfish authentication with the device id stored at pair time
 *  3. exchange PTP packets using [SppCodec] framing
 *
 * The camera must be in a state where the BLE connection was prepared via
 * POWER_CONTROL / CONNECTION_CONFIGURATION(bluetooth) / CONNECTION_ESTABLISHMENT.
 */
@SuppressLint("MissingPermission")
class PtpSppClient(
    context: Context,
    private val classicAddress: String,
    private val deviceId8: ByteArray,
    private val onEvent: ((SppPacket.Event) -> Unit)? = null,
    /** Byte progress while a bulk response (e.g. 0x9522 image) is arriving. */
    private val onDataProgress: ((Int, Int) -> Unit)? = null,
    /** Cameras advertising BTC cooperation expect the phone to be the RFCOMM server. */
    private val preferServer: Boolean = false,
) : Closeable {

    private val appContext = context.applicationContext
    private val engine = NikonPairingEngine()
    private val parser = SppStreamParser()
    private var tid = 0
    @Volatile private var sessionOpen = false
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<SppPacket.Result>>()

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var reader: Thread? = null
    @Volatile private var closed = false
    @Volatile var connected: Boolean = false
        private set

    /** Negotiated maximum SPP payload, filled by the BLE connection-config step. */
    @Volatile var sppMaxDataLength: Int = -1

    private val writeLock = Any()
    private val transactionMutex = kotlinx.coroutines.sync.Mutex()

    suspend fun connect(
        timeoutMs: Long = 20_000L,
        onTransportReady: (suspend () -> Unit)? = null,
    ): Boolean {
        close()
        closed = false
        tid = 0
        sessionOpen = false
        val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("设备不支持蓝牙")
        if (!adapter.isEnabled) throw IOException("请先打开手机蓝牙")
        runCatching { adapter.cancelDiscovery() }
        val sock: BluetoothSocket = if (preferServer) {
            // Register the RFCOMM/SDP record first, then let the caller write the BLE
            // CONNECTION_ESTABLISHMENT flag; the camera dials in right after that.
            acceptCameraConnection(adapter, timeoutMs, onTransportReady)
        } else {
            onTransportReady?.invoke()
            delay(300)
            val device = runCatching { adapter.getRemoteDevice(classicAddress) }.getOrNull()
                ?: throw IOException("经典蓝牙地址无效：$classicAddress")
            val candidates = buildList {
                rfcommChannel1(device)?.let { add(it) }
                runCatching { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) }.getOrNull()?.let { add(it) }
            }
            if (candidates.isEmpty()) throw IOException("无法创建经典蓝牙 SPP 套接字")
            var lastError: Exception? = null
            var connected: BluetoothSocket? = null
            for (s in candidates) {
                try {
                    val ok = withTimeoutOrNull(timeoutMs / candidates.size.coerceAtLeast(1)) {
                        runInterruptible(Dispatchers.IO) { s.connect() }
                        true
                    } ?: false
                    if (ok) {
                        connected = s
                        break
                    }
                    lastError = IOException("连接相机经典蓝牙超时")
                    runCatching { s.close() }
                } catch (e: Exception) {
                    lastError = e
                    runCatching { s.close() }
                }
            }
            connected ?: throw IOException(
                "连接相机经典蓝牙失败：${lastError?.message ?: "超时"}（请确认相机蓝牙已开启且已配对）",
                lastError,
            )
        }
        Diagnostics.log("SPP RFCOMM 已连接（${if (preferServer) "相机回连" else "手机发起"}）")
        return attach(sock)
    }

    /** Runs LSS authentication and starts the reader on an already connected RFCOMM socket. */
    suspend fun attach(sock: BluetoothSocket): Boolean {
        close()
        closed = false
        tid = 0
        sessionOpen = false
        socket = sock
        val ins = sock.inputStream
        val outs = sock.outputStream
        input = java.io.BufferedInputStream(ins, 256 * 1024)
        output = outs
        Diagnostics.log("SPP 开始 LSS 认证（${sock.remoteDevice.address}）")
        try {
            authenticate(ins, outs)
        } catch (e: Exception) {
            close()
            throw e
        }
        connected = true
        reader = Thread({
            // Keep the RFCOMM reader scheduled ahead of UI redraws / progress updates
            // so the 256 KB socket window is drained as fast as the camera sends.
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) }
            readLoop()
        }, "NikonSppReader").apply {
            isDaemon = true
            start()
        }
        Diagnostics.log("SPP LSS 认证完成")
        return true
    }

    /**
     * BTC-cooperation cameras (including the Z6II) dial back to the phone: SnapBridge
     * registers an RFCOMM SPP service named "SnapBridge" and accepts the camera's
     * incoming socket after CONNECTION_ESTABLISHMENT(bluetooth) is written over BLE.
     */
    private suspend fun acceptCameraConnection(
        adapter: BluetoothAdapter,
        timeoutMs: Long,
        onTransportReady: (suspend () -> Unit)?,
    ): BluetoothSocket {
        val server = try {
            adapter.listenUsingRfcommWithServiceRecord("SnapBridge", SPP_UUID)
        } catch (e: Exception) {
            throw IOException("无法注册经典蓝牙 SPP 服务：${e.message}", e)
        }
        Diagnostics.log("SPP 已注册 RFCOMM 服务，等待相机回连（${timeoutMs / 1000}s）…")
        try {
            // Let the caller enable the transport over BLE only after the SDP record
            // exists, so the camera can dial in immediately.
            onTransportReady?.invoke()
            val accepted: BluetoothSocket? = kotlinx.coroutines.coroutineScope {
                val closer = launch(Dispatchers.IO) {
                    delay(timeoutMs)
                    runCatching { server.close() }
                }
                try {
                    runInterruptible(Dispatchers.IO) { server.accept() }
                } catch (e: Exception) {
                    null
                } finally {
                    closer.cancel()
                }
            }
            if (accepted == null) throw IOException("等待相机经典蓝牙回连超时")
            Diagnostics.log("SPP 相机已回连：${accepted.remoteDevice.address} [${accepted.remoteDevice.name}]")
            return accepted
        } finally {
            runCatching { server.close() }
        }
    }

    private fun rfcommChannel1(device: android.bluetooth.BluetoothDevice): BluetoothSocket? {
        // SnapBridge prefers the hidden channel-1 API via reflection; fall back to the
        // standard SPP UUID record if the hidden method is unavailable.
        return runCatching {
            val m = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
            m.invoke(device, 1) as BluetoothSocket
        }.getOrNull()
    }

    // ------------------------------------------------------------ SPP auth

    private suspend fun authenticate(ins: InputStream, outs: OutputStream) {
        val ourNonce = ByteArray(8).also { Random.nextBytes(it) }
        val stage1 = SppCodec.authRequest(1, ourNonce, deviceId8)
        synchronized(writeLock) {
            outs.write(stage1)
            outs.flush()
        }
        val (h2, p2) = withTimeoutOrNull(8_000L) {
            runInterruptible(Dispatchers.IO) { readPacket(ins) }
        } ?: throw IOException("SPP 认证等待相机响应超时")
        val magic2 = SppCodec.u16(h2, 0)
        if (magic2 != SppCodec.MAGIC_AUTH_RESP || p2.size < 16) {
            throw IOException("SPP 认证响应异常（magic=0x%04x len=%d）".format(magic2, p2.size))
        }
        val stage = SppCodec.u16(h2, 2)
        if (stage != 2) throw IOException("SPP 认证阶段异常（stage=$stage）")
        val camNonce = p2.copyOfRange(0, 8)
        val camDevice = p2.copyOfRange(8, 16)
        val response = SppAuth.stage3(engine, ourNonce, deviceId8, camNonce, camDevice)
            ?: throw IOException("SPP 认证挑战校验失败（相机保存的设备标识可能已失效，请重新配对）")
        // Unlike BLE, the SPP stage-3 frame carries zeros in the nonce field + the 8-byte MAC.
        val stage3 = SppCodec.authRequest(3, ByteArray(8), response)
        synchronized(writeLock) {
            outs.write(stage3)
            outs.flush()
        }
        val (h4, p4) = withTimeoutOrNull(8_000L) {
            runInterruptible(Dispatchers.IO) { readPacket(ins) }
        } ?: throw IOException("SPP 认证等待相机确认超时")
        val magic4 = SppCodec.u16(h4, 0)
        val stage4 = SppCodec.u16(h4, 2)
        if (magic4 != SppCodec.MAGIC_AUTH_RESP || stage4 != 4) {
            throw IOException("SPP 认证未通过（magic=0x%04x stage=%d）".format(magic4, stage4))
        }
        Diagnostics.log("SPP 认证 stage4 完成，响应 ${p4.size} 字节")
    }

    // ------------------------------------------------------------ PTP framing

    private fun readPacket(ins: InputStream): Pair<ByteArray, ByteArray> {
        val header = ByteArray(SppCodec.HEADER_SIZE)
        readFully(ins, header)
        val len = SppCodec.u32(header, 4)
        if (len < 0 || len > 16 * 1024 * 1024) {
            throw IOException("SPP 包长度异常：$len")
        }
        val payload = ByteArray(len)
        readFully(ins, payload)
        return header to payload
    }

    private fun readFully(ins: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = ins.read(buf, off, buf.size - off)
            if (n < 0) throw EOFException("SPP 连接已断开")
            off += n
        }
    }

    private fun readLoop() {
        try {
            val ins = input ?: return
            while (!closed) {
                val (header, payload) = readPacket(ins)
                val magic = SppCodec.u16(header, 0)
                val parsed = try {
                    parser.feed(header, payload)
                } catch (e: Exception) {
                    Diagnostics.log("SPP 解析包异常：${e.message} magic=0x%04x".format(magic))
                    null
                }
                when (parsed) {
                    is SppPacket.Result -> {
                        Diagnostics.log(
                            "SPP 响应 trans=${parsed.transId} code=0x%04x params=%d data=%d"
                                .format(parsed.code, parsed.params.size, parsed.payload.size),
                        )
                        pending.remove(parsed.transId)?.complete(parsed)
                    }
                    is SppPacket.Event -> {
                        Diagnostics.log(
                            "SPP 事件 code=0x%04x params=%s".format(
                                parsed.code,
                                parsed.params.joinToString(",") { "0x%x".format(it) },
                            ),
                        )
                        runCatching { onEvent?.invoke(parsed) }
                    }
                    is SppPacket.DataProgress -> {
                        runCatching { onDataProgress?.invoke(parsed.received, parsed.expected) }
                        if (parsed.received == 0 || parsed.received == parsed.expected) {
                            Diagnostics.log("SPP 数据进度 ${parsed.received}/${parsed.expected}")
                        }
                    }
                    is SppPacket.Marker ->
                        Diagnostics.log("SPP 流标记 ${parsed.kind} trans=${parsed.transId}")
                    is SppPacket.Auth ->
                        Diagnostics.log("SPP 认证包 stage=${parsed.stage}")
                    is SppPacket.Unknown ->
                        Diagnostics.log(
                            "SPP 未识别包 magic=0x%04x b2=%d b3=%d len=%d payload=%d"
                                .format(parsed.magic, parsed.b2, parsed.b3, parsed.len, parsed.payload.size),
                        )
                    null -> Unit
                }
            }
        } catch (e: Exception) {
            if (!closed) {
                Diagnostics.log("SPP 读取循环结束：${e.message}")
                failAll(IOException("SPP 连接已断开：${e.message}"))
            }
        }
    }

    private fun failAll(cause: IOException) {
        connected = false
        pending.values.forEach { it.completeExceptionally(cause) }
        pending.clear()
    }

    /** Sends one PTP command and waits for its completed response. */
    suspend fun execute(
        op: Int,
        params: IntArray = IntArray(0),
        timeoutMs: Long = 10_000L,
        dataOut: ByteArray? = null,
    ): SppPacket.Result = transactionMutex.withLock {
        if (!connected) throw IOException("SPP 未连接")
        val outs = output ?: throw IOException("SPP 输出流不可用")
        // Like SnapBridge: transaction id stays 0 until OpenSession succeeds, then counts 1,2,...
        val trans = if (!sessionOpen) {
            0
        } else {
            tid++
            if (tid == 0 || tid == -1) tid = 1
            tid
        }
        val deferred = CompletableDeferred<SppPacket.Result>()
        pending[trans] = deferred
        try {
            synchronized(writeLock) {
                outs.write(SppCodec.command(op, trans, params))
                if (dataOut != null) {
                    outs.write(SppCodec.dataOut(op, trans, dataOut))
                }
                outs.flush()
            }
            val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: throw IOException("等待相机响应超时（op=0x%04x）".format(op))
            if (result.transId != trans) {
                Diagnostics.log("SPP 响应事务号不一致：期望 $trans 实际 ${result.transId}")
            }
            result
        } finally {
            pending.remove(trans)
        }
    }

    // ------------------------------------------------------------ PTP helpers

    suspend fun getDeviceInfo(): DeviceInfo {
        val res = execute(Ptp.OP_GET_DEVICE_INFO)
        checkOk(res, "GetDeviceInfo")
        return Datasets.deviceInfo(res.payload)
    }

    suspend fun openSession(sessionId: Int = 1) {
        val res = execute(Ptp.OP_OPEN_SESSION, intArrayOf(sessionId))
        // 0x201E session already open is fine on reconnect.
        if (res.code != Ptp.RESP_OK && res.code != Ptp.RESP_SESSION_ALREADY_OPEN) {
            throw IOException("OpenSession 失败：0x%04x".format(res.code))
        }
        sessionOpen = true
    }

    suspend fun closeSession(sessionId: Int = 1) {
        runCatching { execute(Ptp.OP_CLOSE_SESSION, intArrayOf(sessionId), timeoutMs = 4_000) }
    }

    suspend fun storageIds(): IntArray {
        val res = execute(Ptp.OP_GET_STORAGE_IDS)
        checkOk(res, "GetStorageIDs")
        return Datasets.uint32Array(res.payload)
    }

    suspend fun objectHandles(storageId: Int, format: Int = 0, parent: Int = 0): IntArray {
        val res = execute(Ptp.OP_GET_OBJECT_HANDLES, intArrayOf(storageId, format, parent))
        checkOk(res, "GetObjectHandles")
        return Datasets.uint32Array(res.payload)
    }

    suspend fun objectInfo(handle: Int): ObjectInfo {
        val res = execute(Ptp.OP_GET_OBJECT_INFO, intArrayOf(handle))
        checkOk(res, "GetObjectInfo")
        return Datasets.objectInfo(res.payload)
    }

    suspend fun thumbnail(handle: Int): ByteArray {
        val res = execute(Ptp.OP_GET_THUMB, intArrayOf(handle))
        checkOk(res, "GetThumb")
        return res.payload
    }

    /** 0x9531: toggle camera "Bluetooth collaboration" mode (1 enable / 0 disable). */
    suspend fun changeBtcCooperationMode(enable: Boolean): SppPacket.Result =
        execute(OP_CHANGE_BTC_COOPERATION, intArrayOf(if (enable) 1 else 0))

    /** 0x9520: 0x11 start auto transfer notifications, 0x22 stop. */
    suspend fun setAutoTransfer(enabled: Boolean): SppPacket.Result =
        execute(OP_START_AUTO_TRANSFER, intArrayOf(if (enabled) 0x11 else 0x22))

    /** 0x9521: fetch the list of images the camera offers for auto transfer. */
    suspend fun getAutoTransferList(): SppPacket.Result =
        execute(OP_GET_AUTO_TRANSFER_LIST, intArrayOf(0))

    /**
     * 0x9522: fetch a compressed JPEG for [handle].
     * [sizeClass]: 0 = camera decides, 1 = VGA/MPF class 1, 3 = 8MP/MPF class 2, 4 = 8MP.
     */
    suspend fun getLssImage(handle: Int, sizeClass: Int = 0, timeoutMs: Long = 25_000L): SppPacket.Result =
        execute(OP_GET_LSS_IMAGE, intArrayOf(handle, sizeClass, 0), timeoutMs = timeoutMs)

    private fun checkOk(res: SppPacket.Result, what: String) {
        if (res.code != Ptp.RESP_OK) throw IOException("$what 失败：0x%04x".format(res.code))
    }

    override fun close() {
        closed = true
        connected = false
        failAll(IOException("SPP 已关闭"))
        val s = socket
        socket = null
        input = null
        output = null
        reader = null
        if (s != null) runCatching { s.close() }
    }

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        const val OP_START_AUTO_TRANSFER = 0x9520
        const val OP_GET_AUTO_TRANSFER_LIST = 0x9521
        const val OP_GET_LSS_IMAGE = 0x9522
        const val OP_CHANGE_BTC_COOPERATION = 0x9531
        const val EVENT_AUTO_TRANSFER_LSS = 0xC700
    }
}
