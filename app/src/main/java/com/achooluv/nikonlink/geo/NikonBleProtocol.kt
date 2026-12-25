package com.achooluv.nikonlink.geo

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/** BLE GATT identifiers used by Nikon's smart-device mode. */
object NikonBleUuids {
    val SERVICE: UUID = UUID.fromString("0000de00-3dd4-4255-8d62-6dc7b9bd5561")
    val PAIR: UUID = UUID.fromString("00002000-3dd4-4255-8d62-6dc7b9bd5561")
    val POWER_CONTROL: UUID = UUID.fromString("00002001-3dd4-4255-8d62-6dc7b9bd5561")
    val ID: UUID = UUID.fromString("00002002-3dd4-4255-8d62-6dc7b9bd5561")
    val SERVER_NAME: UUID = UUID.fromString("00002003-3dd4-4255-8d62-6dc7b9bd5561")
    val CONFIG: UUID = UUID.fromString("00002004-3dd4-4255-8d62-6dc7b9bd5561")
    val ESTABLISH: UUID = UUID.fromString("00002005-3dd4-4255-8d62-6dc7b9bd5561")
    val TIME: UUID = UUID.fromString("00002006-3dd4-4255-8d62-6dc7b9bd5561")
    val GEO: UUID = UUID.fromString("00002007-3dd4-4255-8d62-6dc7b9bd5561")
    val NOT1: UUID = UUID.fromString("00002008-3dd4-4255-8d62-6dc7b9bd5561")
    val FEATURE: UUID = UUID.fromString("00002009-3dd4-4255-8d62-6dc7b9bd5561")
    val STATUS_FOR_CONTROL: UUID = UUID.fromString("00002020-3dd4-4255-8d62-6dc7b9bd5561")
    val CONTROL_FOR_CONTROL: UUID = UUID.fromString("00002021-3dd4-4255-8d62-6dc7b9bd5561")
    val STATUS_FOR_CAPTURE: UUID = UUID.fromString("00002081-3dd4-4255-8d62-6dc7b9bd5561")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    const val NIKON_COMPANY_ID = 0x0399
}

/** Capability bits reported by LSS_FEATURE (0x2009), little-endian int32. */
data class NikonLssFeature(val raw: Int) {
    val hasConfigBt: Boolean get() = raw and (1 shl 3) != 0
    val hasConfigWifi: Boolean get() = raw and (1 shl 4) != 0
    val hasImageTransfer: Boolean get() = raw and (1 shl 5) != 0
    val hasTime: Boolean get() = raw and (1 shl 6) != 0
    val hasLocation: Boolean get() = raw and (1 shl 7) != 0
    val hasCameraControl: Boolean get() = raw and (1 shl 11) != 0
    val hasBtcCooperation: Boolean get() = raw and (1 shl 13) != 0

    companion object {
        fun parse(bytes: ByteArray?): NikonLssFeature? {
            if (bytes == null || bytes.size < 4) return null
            val raw = (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8) or
                ((bytes[2].toInt() and 0xFF) shl 16) or ((bytes[3].toInt() and 0xFF) shl 24)
            return NikonLssFeature(raw)
        }
    }
}

/** Encodes the 10-byte CURRENT_TIME payload (year LE, M, D, h, m, s, DST, tzHours, tzMinutes). */
fun nikonCurrentTimePayload(timeMillis: Long = System.currentTimeMillis()): ByteArray {
    val zone = ZoneId.systemDefault()
    val zdt = Instant.ofEpochMilli(timeMillis).atZone(zone)
    val totalOffsetMinutes = zone.rules.getOffset(Instant.ofEpochMilli(timeMillis)).totalSeconds / 60
    val dstMinutes = if (zone.rules.isDaylightSavings(Instant.ofEpochMilli(timeMillis))) 60 else 0
    val standardOffset = totalOffsetMinutes - dstMinutes
    val buf = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(zdt.year.toShort())
    buf.put(zdt.monthValue.toByte())
    buf.put(zdt.dayOfMonth.toByte())
    buf.put(zdt.hour.toByte())
    buf.put(zdt.minute.toByte())
    buf.put(zdt.second.toByte())
    buf.put((dstMinutes / 60).toByte())
    buf.put((standardOffset / 60).toByte())
    buf.put((standardOffset % 60).toByte())
    return buf.array()
}

/** Key codes accepted by the LSS Control Point for Control (0x2021). */
object NikonBleKey {
    const val POWER = 1
    const val SHUTTER_HALF = 2
    const val SHUTTER_RELEASE = 3
    const val MOVIE_REC = 4
    const val MENU = 5
    const val PLAYBACK = 6
    const val SELECTOR_OK = 7
    const val SELECTOR_UP = 8
    const val SELECTOR_DOWN = 9
    const val SELECTOR_RIGHT = 10
    const val SELECTOR_LEFT = 11
    const val PLAYBACK_ZOOM_IN = 12
    const val PLAYBACK_ZOOM_OUT = 13

    const val OP_FEATURE = 1
    const val OP_CONFIGURATION = 0x10
    const val OP_REMOTE_CONTROL_MODE = 0x11
    const val OP_KEY_EVENT = 0x12
    const val OP_SHOOTING_INFO = 0x13
    const val OP_SHOOTING_EVENT = 0x14
    const val OP_PLAYBACK_EVENT = 0x15

    const val KEY_OFF = 0
    const val KEY_ON = 1

    /** [len u16][op][0][keyCode][operation]. */
    fun keyEvent(keyCode: Int, operation: Int): ByteArray = byteArrayOf(
        6, 0, OP_KEY_EVENT.toByte(), 0, keyCode.toByte(), operation.toByte(),
    )

    /** [len u16][op][0][mode]; mode 1 enables remote control. */
    fun remoteControlMode(enabled: Boolean): ByteArray = byteArrayOf(
        5, 0, OP_REMOTE_CONTROL_MODE.toByte(), 0, if (enabled) 1 else 0,
    )

    fun featureQuery(): ByteArray = byteArrayOf(4, 0, OP_FEATURE.toByte(), 0)

    fun configurationQuery(): ByteArray = byteArrayOf(4, 0, OP_CONFIGURATION.toByte(), 0)
}

/** 17-byte smart-device pairing frame (little-endian on the wire). */
data class PairingFrame(
    val stage: Int,
    val timestamp: Long,
    val device: Long,
    val nonce: Long,
) {
    fun encode(): ByteArray = ByteBuffer.allocate(17).order(ByteOrder.LITTLE_ENDIAN).apply {
        put(stage.toByte())
        putLong(timestamp)
        putInt((device and 0xFFFFFFFFL).toInt())
        putInt((nonce and 0xFFFFFFFFL).toInt())
    }.array()

    companion object {
        fun decode(data: ByteArray): PairingFrame {
            require(data.size >= 17) { "pairing frame too short: ${data.size}" }
            val buf = ByteBuffer.wrap(data, 0, 17).order(ByteOrder.LITTLE_ENDIAN)
            return PairingFrame(
                stage = buf.get().toInt() and 0xFF,
                timestamp = buf.getLong(),
                device = buf.getInt().toLong() and 0xFFFFFFFFL,
                nonce = buf.getInt().toLong() and 0xFFFFFFFFL,
            )
        }
    }
}

/**
 * Drives the four-stage Blowfish pairing handshake. New pairings generate a fresh
 * device id whose first wire byte is 0x01; reconnects reuse the saved device/nonce
 * with a fresh timestamp.
 */
class NikonPairingEngine(
    private val random: Random = Random.Default,
    private val hasher: NikonBlowfish = NikonBlowfish(),
) {
    fun createStage1(savedDevice: Long? = null, savedNonce: Long? = null): PairingFrame {
        val device = savedDevice ?: (
            (random.nextInt().toLong() and 0xFFFFFF00L) or 0x01L
            )
        val nonce = savedNonce ?: (random.nextInt().toLong() and 0xFFFFFFFFL)
        return PairingFrame(
            stage = 1,
            timestamp = random.nextLong(),
            device = device,
            nonce = nonce,
        )
    }

    /** Validates the camera's stage-2 frame and builds our stage-3 response. */
    fun buildStage3(stage1: PairingFrame, stage2: PairingFrame): PairingFrame? {
        val salt = findSalt(stage1, stage2) ?: return null
        val (ourLo, ourHi) = timestampHalvesBe(stage1.timestamp)
        val (camLo, camHi) = timestampHalvesBe(stage2.timestamp)
        val (r0, r1) = hasher.hash(
            intArrayOf(SALTS[salt][0], SALTS[salt][1], ourLo, ourHi, camLo, camHi),
        )
        return PairingFrame(
            stage = 3,
            timestamp = stage1.timestamp,
            device = Integer.reverseBytes(r0).toLong() and 0xFFFFFFFFL,
            nonce = Integer.reverseBytes(r1).toLong() and 0xFFFFFFFFL,
        )
    }

    fun serialFromStage4(stage4: PairingFrame): String =
        stage4.encode().copyOfRange(9, 17).toString(Charsets.US_ASCII)

    private fun findSalt(stage1: PairingFrame, stage2: PairingFrame): Int? {
        val (camLo, camHi) = timestampHalvesBe(stage2.timestamp)
        val (ourLo, ourHi) = timestampHalvesBe(stage1.timestamp)
        val camDeviceBe = Integer.reverseBytes((stage2.device and 0xFFFFFFFFL).toInt())
        val camNonceBe = Integer.reverseBytes((stage2.nonce and 0xFFFFFFFFL).toInt())
        for (i in SALTS.indices) {
            val (h0, h1) = hasher.hash(
                intArrayOf(SALTS[i][0], SALTS[i][1], camLo, camHi, ourLo, ourHi),
            )
            if (h0 == camDeviceBe && h1 == camNonceBe) return i
        }
        return null
    }

    private fun timestampHalvesBe(timestamp: Long): Pair<Int, Int> {
        val lo = (timestamp and 0xFFFFFFFFL).toInt()
        val hi = ((timestamp ushr 32) and 0xFFFFFFFFL).toInt()
        return Integer.reverseBytes(lo) to Integer.reverseBytes(hi)
    }

    companion object {
        private val SALTS = arrayOf(
            intArrayOf(0x704066e4, 0x0433d552),
            intArrayOf(0xed4b8fac.toInt(), 0x15f7e47b),
            intArrayOf(0x24471f11, 0x8b5ea1fc.toInt()),
            intArrayOf(0x05960c31, 0x2b8c7f41),
            intArrayOf(0xfda588c1.toInt(), 0xeba8b1f3.toInt()),
            intArrayOf(0x99166056.toInt(), 0x1bd3d550),
            intArrayOf(0xcd32687f.toInt(), 0xa9e28a30.toInt()),
            intArrayOf(0x2a8fe834, 0xdec7ebf4.toInt()),
        )
    }
}

/** One phone fix ready to be sent to the camera. */
data class PhoneFix(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double,
    val accuracyMeters: Float,
    val timeMillis: Long,
    val satellites: Int = 4,
)

/** Encodes the 41-byte GEO payload written to characteristic 0x2007. */
object NikonGeoPayload {

    fun encode(
        fix: PhoneFix,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ByteArray {
        val time: ZonedDateTime = Instant.ofEpochMilli(fix.timeMillis).atZone(zone)
        val lat = Coordinate.from(fix.latitude, 'N', 'S')
        val lon = Coordinate.from(fix.longitude, 'E', 'W')
        val altitude = abs(fix.altitudeMeters).roundToInt().coerceIn(0, 0xFFFF)
        val altitudeRef = if (fix.altitudeMeters < 0.0 && altitude > 0) 'M' else 'P'
        val buf = ByteBuffer.allocate(41).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x007F)
        buf.put(lat.direction.code.toByte())
        buf.put(lat.degrees.toByte())
        buf.put(lat.minutes.toByte())
        buf.put(lat.subMin1.toByte())
        buf.put(lat.subMin2.toByte())
        buf.put(lon.direction.code.toByte())
        buf.put(lon.degrees.toByte())
        buf.put(lon.minutes.toByte())
        buf.put(lon.subMin1.toByte())
        buf.put(lon.subMin2.toByte())
        buf.put(fix.satellites.coerceIn(0, 255).toByte())
        buf.put(altitudeRef.code.toByte())
        buf.putShort(altitude.toShort())
        buf.putShort(time.year.toShort())
        buf.put(time.monthValue.toByte())
        buf.put(time.dayOfMonth.toByte())
        buf.put(time.hour.toByte())
        buf.put(time.minute.toByte())
        buf.put(time.second.toByte())
        buf.put(((fix.timeMillis % 1000L) / 10L).toInt().coerceIn(0, 99).toByte())
        buf.put(0x01)
        buf.put("WGS-84".toByteArray(Charsets.US_ASCII))
        repeat(10) { buf.put(0) }
        return buf.array()
    }

    private data class Coordinate(
        val direction: Char,
        val degrees: Int,
        val minutes: Int,
        val subMin1: Int,
        val subMin2: Int,
    ) {
        companion object {
            fun from(decimal: Double, positive: Char, negative: Char): Coordinate {
                val direction = if (decimal < 0) negative else positive
                val value = abs(decimal)
                val degrees = value.toInt()
                val minutesFull = (value - degrees) * 60.0
                val minutes = minutesFull.toInt()
                val sub1Full = (minutesFull - minutes) * 100.0
                val sub1 = sub1Full.toInt()
                val sub2 = ((sub1Full - sub1) * 100.0).coerceIn(0.0, 99.0).toInt()
                return Coordinate(direction, degrees, minutes, sub1, sub2)
            }
        }
    }
}

/** Generates a stable short ASCII controller name for the ID characteristic. */
fun nikonControllerName(model: String): String {
    val safe = model.replace(Regex("[^\\x21-\\x7e]"), "_").ifBlank { "Android" }
    val suffix = String.format(Locale.US, "_%04d", Random.nextInt(10000))
    val room = 31 - "NikonLink_".length - suffix.length
    return "NikonLink_" + safe.take(room.coerceAtLeast(1)) + suffix
}

/** Strips NUL padding / control bytes some bodies put in their advertised device name. */
fun cleanBleName(raw: String?): String? =
    raw?.filter { it >= ' ' }?.trim()?.takeIf { it.isNotBlank() }

/** Matches camera / controller names, tolerating truncation on some ROMs. */
fun bleNamesMatch(a: String?, b: String?): Boolean {
    if (a.isNullOrBlank() || b.isNullOrBlank()) return false
    val x = a.trim().lowercase(Locale.ROOT)
    val y = b.trim().lowercase(Locale.ROOT)
    if (x == y) return true
    val (shorter, longer) = if (x.length <= y.length) x to y else y to x
    return shorter.length >= 6 && longer.startsWith(shorter)
}
