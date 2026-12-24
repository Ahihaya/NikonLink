package com.achooluv.nikonlink.ptp

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Framing used by Nikon's Bluetooth Classic (SPP) PTP link, reverse engineered
 * from SnapBridge 2.14:
 *
 *  - Every packet starts with an 8 byte header:
 *      magic u16 (0xA1A1 auth request, 0xA2A2 auth response, 0xA5A5 PTP),
 *      b2 u8, b3 u8, payload length u32.
 *  - Authentication payloads are 16 bytes (nonce8 + deviceId8).
 *  - PTP payloads wrap a PTP/IP-like packet: length u32, type u16
 *    (1 command, 2 data, 3 response, 4 event), code u16, transaction u32,
 *    followed by parameters/data.
 *  - Outgoing commands put byte 1 in both b2 and b3. Incoming packets use b2=2;
 *    b3=1 marks a regular wrapped PTP packet, other b3 values switch into a
 *    raw streaming mode for bulk data (images).
 */
object SppCodec {
    const val MAGIC_AUTH_REQ = 0xA1A1
    const val MAGIC_AUTH_RESP = 0xA2A2
    const val MAGIC_PTP = 0xA5A5
    const val PTP_CMD = 1
    const val PTP_DATA = 2
    const val PTP_RESP = 3
    const val PTP_EVENT = 4
    const val HEADER_SIZE = 8

    fun u16(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)

    fun u32(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)

    fun authRequest(stage: Int, nonce8: ByteArray, deviceId8: ByteArray): ByteArray {
        require(nonce8.size == 8 && deviceId8.size == 8) { "auth fields must be 8 bytes" }
        return ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(MAGIC_AUTH_REQ.toShort())
            .putShort(stage.toShort())
            .putInt(16)
            .put(nonce8)
            .put(deviceId8)
            .array()
    }

    private fun frame(b2: Int, b3: Int, inner: ByteArray): ByteArray =
        ByteBuffer.allocate(HEADER_SIZE + inner.size).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(MAGIC_PTP.toShort())
            .put(b2.toByte())
            .put(b3.toByte())
            .putInt(inner.size)
            .put(inner)
            .array()

    /** PTP command packet: [len][type=1][op][transId][params...]. */
    fun command(op: Int, transId: Int, params: IntArray): ByteArray {
        val len = 12 + params.size * 4
        val inner = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(len)
            .putShort(PTP_CMD.toShort())
            .putShort(op.toShort())
            .putInt(transId)
        for (p in params) inner.putInt(p)
        return frame(1, 1, inner.array())
    }

    /** PTP data-out packet: [len][type=2][op/code][transId][data...]. */
    fun dataOut(op: Int, transId: Int, data: ByteArray): ByteArray {
        val len = 12 + data.size
        val inner = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(len)
            .putShort(PTP_DATA.toShort())
            .putShort(op.toShort())
            .putInt(transId)
            .put(data)
            .array()
        return frame(1, 1, inner)
    }
}

/** LSS (Blowfish) authentication helpers for the Classic Bluetooth SPP link. */
internal object SppAuth {
    /** Same Blowfish challenge as BLE, with raw 8-byte nonce/device fields. */
    fun stage3(
        engine: com.achooluv.nikonlink.geo.NikonPairingEngine,
        ourNonce8: ByteArray,
        ourDeviceId8: ByteArray,
        camNonce8: ByteArray,
        camDeviceId8: ByteArray,
    ): ByteArray? {
        val s1 = com.achooluv.nikonlink.geo.PairingFrame(
            stage = 1,
            timestamp = leLong(ourNonce8),
            device = leUInt(ourDeviceId8, 0),
            nonce = leUInt(ourDeviceId8, 4),
        )
        val s2 = com.achooluv.nikonlink.geo.PairingFrame(
            stage = 2,
            timestamp = leLong(camNonce8),
            device = leUInt(camDeviceId8, 0),
            nonce = leUInt(camDeviceId8, 4),
        )
        val s3 = engine.buildStage3(s1, s2) ?: return null
        return s3.encode().copyOfRange(9, 17)
    }

    private fun leLong(bytes: ByteArray): Long =
        ByteBuffer.wrap(bytes, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long

    private fun leUInt(bytes: ByteArray, off: Int): Long =
        (ByteBuffer.wrap(bytes, off, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL)
}

sealed interface SppPacket {
    /** Completed PTP transaction. [code] is the 16-bit response code (0x2001 = OK). */
    data class Result(
        val code: Int,
        val transId: Int,
        val params: IntArray,
        val payload: ByteArray,
    ) : SppPacket

    /** Unsolicited PTP event (e.g. 0xC700 auto-transfer instruction). */
    data class Event(val code: Int, val params: IntArray) : SppPacket

    /** Intermediate progress while bulk data is being accumulated. */
    data class DataProgress(val received: Int, val expected: Int) : SppPacket

    /** Authentication response (0xA2A2): stage + 8-byte nonce + 8-byte device id. */
    data class Auth(val stage: Int, val nonce: ByteArray, val deviceId: ByteArray) : SppPacket

    /** Data-out acknowledgement / stream marker carrying the active transaction. */
    data class Marker(val transId: Int, val kind: String = "marker") : SppPacket

    /** Something we do not understand (kept for logging). */
    data class Unknown(val magic: Int, val b2: Int, val b3: Int, val len: Int, val payload: ByteArray) : SppPacket
}

/**
 * Stateful reassembler mirroring SnapBridge's `ptpclient.r` parser. Not thread
 * safe by itself: feed it from a single reader thread.
 */
class SppStreamParser {

    private val buffer = ByteArrayOutputStream(64 * 1024)
    private var expectedDataLen = 0L
    private var transId = 0
    private var bulk = false

    fun reset() {
        buffer.reset()
        expectedDataLen = 0L
        transId = 0
        bulk = false
    }

    fun feed(header: ByteArray, payload: ByteArray): SppPacket? {
        require(header.size >= SppCodec.HEADER_SIZE) { "short header" }
        val magic = SppCodec.u16(header, 0)
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        val declared = SppCodec.u32(header, 4)
        return when (magic) {
            SppCodec.MAGIC_AUTH_RESP -> {
                reset()
                if (payload.size < 16) {
                    SppPacket.Unknown(magic, b2, b3, declared, payload)
                } else {
                    SppPacket.Auth(
                        stage = SppCodec.u16(header, 2),
                        nonce = payload.copyOfRange(0, 8),
                        deviceId = payload.copyOfRange(8, 16),
                    )
                }
            }
            SppCodec.MAGIC_PTP -> {
                if (b2 == 2) {
                    val marker = startMarker(payload)
                    if (marker != null) return marker
                }
                if (b2 == 2 && b3 == 1) {
                    parseWrapped(header, payload, b3)
                } else if (!bulk) {
                    parseWrapped(header, payload, b3)
                } else {
                    parseChunk(b3, payload)
                }
            }
            else -> SppPacket.Unknown(magic, b2, b3, declared, payload)
        }
    }

    /** SnapBridge's `f(t)`: type=4 && code=0x4001 data stream marker. */
    private fun startMarker(payload: ByteArray): SppPacket? {
        if (payload.size < 12) return null
        val type = SppCodec.u16(payload, 4)
        val code = SppCodec.u16(payload, 6)
        if (type != SppCodec.PTP_EVENT || code != 0x4001) return null
        val marker = SppPacket.Marker(transId, "start-4001")
        reset()
        return marker
    }

    private fun parseWrapped(header: ByteArray, payload: ByteArray, outerB3: Int): SppPacket? {
        if (payload.size < 12) {
            return SppPacket.Unknown(SppCodec.MAGIC_PTP, header[2].toInt() and 0xFF, outerB3, payload.size, payload)
        }
        val innerLen = SppCodec.u32(payload, 0)
        val type = SppCodec.u16(payload, 4)
        val code = SppCodec.u16(payload, 6)
        val trans = SppCodec.u32(payload, 8)
        return when (type) {
            SppCodec.PTP_DATA -> {
                // The first wrapped data packet tells us the total data size and
                // whether following packets stream raw bytes (b3 not 1 or 3).
                if (outerB3 != 1 && outerB3 != 3) bulk = true
                expectedDataLen = (innerLen - 12).toLong() and 0xFFFFFFFFL
                transId = trans
                // Write straight out of the payload array (no per-chunk copy).
                val dataStart = 12
                if (payload.size > dataStart) buffer.write(payload, dataStart, payload.size - dataStart)
                SppPacket.DataProgress(buffer.size(), expectedDataLen.toInt())
            }
            SppCodec.PTP_RESP -> {
                val rest = if (payload.size > 12) payload.copyOfRange(12, payload.size) else ByteArray(0)
                val count = (((innerLen - 12) / 4).coerceIn(0, 5))
                val params = IntArray(count) { i -> SppCodec.u32(rest, i * 4) }
                if (transId != trans) reset0()
                if (expectedDataLen == buffer.size().toLong()) {
                    val data = if (buffer.size() > 0) buffer.toByteArray() else ByteArray(0)
                    val result = SppPacket.Result(code, trans, params, data)
                    reset()
                    result
                } else {
                    SppPacket.Unknown(
                        SppCodec.MAGIC_PTP,
                        header[2].toInt() and 0xFF,
                        outerB3,
                        innerLen,
                        rest,
                    ).also { reset() }
                }
            }
            SppCodec.PTP_EVENT -> {
                val rest = if (payload.size > 12) payload.copyOfRange(12, payload.size) else ByteArray(0)
                val count = (((innerLen - 12) / 4).coerceIn(0, 3))
                val params = IntArray(count) { i -> SppCodec.u32(rest, i * 4) }
                SppPacket.Event(code, params)
            }
            else -> SppPacket.Unknown(
                SppCodec.MAGIC_PTP,
                header[2].toInt() and 0xFF,
                outerB3,
                innerLen,
                if (payload.size > 12) payload.copyOfRange(12, payload.size) else ByteArray(0),
            )
        }
    }
    private fun parseChunk(b3: Int, payload: ByteArray): SppPacket? {
        if (b3 == 3) {
            val marker = SppPacket.Marker(transId, "end-3")
            reset()
            return marker
        }
        if (b3 == 1) bulk = false
        buffer.write(payload)
        return SppPacket.DataProgress(buffer.size(), expectedDataLen.toInt())
    }

    private fun reset0() {
        buffer.reset()
        expectedDataLen = 0L
        transId = 0
        bulk = false
    }
}
