package com.achooluv.nikonlink.geo

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Blowfish, pairing handshake and Nikon GEO payload encoding. */
class NikonBleProtocolTest {

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02X".format(it) }

    @Test
    fun `blowfish matches the standard all-zero test vector`() {
        val cipher = NikonBlowfish(ByteArray(8))
        assertEquals("4EF997456198DD78", hex(cipher.encryptEcbBlock(ByteArray(8))))
    }

    @Test
    fun `pairing engine accepts a matching camera challenge and computes the response`() {
        val hasher = NikonBlowfish(NikonBlowfish.KEY)
        val fixedRandom = object : kotlin.random.Random() {
            private var i = 0
            override fun nextBits(bitCount: Int): Int {
                i++
                return when (i) {
                    1 -> 0x11223344
                    2 -> 0x55667788
                    3 -> 0x01020304
                    else -> 0
                }
            }
        }
        val engine = NikonPairingEngine(random = fixedRandom, hasher = hasher)
        val stage1 = engine.createStage1()
        assertEquals(1, stage1.stage)
        assertEquals(1L, stage1.device and 0xFFL)

        // Camera picks salt 3 and its own timestamp, hashing (salt, camTs, ourTs).
        val camTs = 0x0102030405060708L
        fun tsHalvesBe(t: Long): Pair<Int, Int> =
            Integer.reverseBytes((t and 0xFFFFFFFFL).toInt()) to
                Integer.reverseBytes(((t ushr 32) and 0xFFFFFFFFL).toInt())
        val (camLo, camHi) = tsHalvesBe(camTs)
        val (ourLo, ourHi) = tsHalvesBe(stage1.timestamp)
        // Salt index 3 from the protocol table.
        val salt = intArrayOf(0x05960c31, 0x2b8c7f41)
        val h = hasher.hash(intArrayOf(salt[0], salt[1], camLo, camHi, ourLo, ourHi))
        val stage2 = PairingFrame(
            stage = 2,
            timestamp = camTs,
            device = Integer.reverseBytes(h[0]).toLong() and 0xFFFFFFFFL,
            nonce = Integer.reverseBytes(h[1]).toLong() and 0xFFFFFFFFL,
        )
        val stage3 = engine.buildStage3(stage1, stage2)
        assertNotNull(stage3)
        assertEquals(3, stage3!!.stage)
        assertEquals(stage1.timestamp, stage3.timestamp)
        // Expected response hashes in the opposite timestamp order.
        val expected = hasher.hash(intArrayOf(salt[0], salt[1], ourLo, ourHi, camLo, camHi))
        assertEquals(Integer.reverseBytes(expected[0]).toLong() and 0xFFFFFFFFL, stage3.device)
        assertEquals(Integer.reverseBytes(expected[1]).toLong() and 0xFFFFFFFFL, stage3.nonce)

        // A random wrong challenge finds no salt.
        val bad = PairingFrame(2, camTs, stage2.device xor 1, stage2.nonce)
        assertNull(engine.buildStage3(stage1, bad))
    }

    @Test
    fun `pairing frame round trips little endian fields`() {
        val frame = PairingFrame(3, 0x1122334455667788L, 0x99AABB01L, 0xCCDDEEFFL)
        val encoded = frame.encode()
        assertEquals(17, encoded.size)
        assertEquals(3, encoded[0].toInt() and 0xFF)
        assertEquals(0x01, encoded[9].toInt() and 0xFF)
        assertEquals(frame, PairingFrame.decode(encoded))
    }

    @Test
    fun `geo payload encodes 41 bytes with degrees minutes and wgs84`() {
        val time = Instant.parse("2026-12-24T10:20:30Z")
        val payload = NikonGeoPayload.encode(
            PhoneFix(
                latitude = 39.9042,
                longitude = -116.4074,
                altitudeMeters = 43.6,
                accuracyMeters = 5f,
                timeMillis = time.toEpochMilli(),
                satellites = 9,
            ),
            zone = ZoneId.of("UTC"),
        )
        assertEquals(41, payload.size)
        assertEquals(0x7F, payload[0].toInt() and 0xFF)
        assertEquals(0x00, payload[1].toInt() and 0xFF)
        assertEquals('N'.code, payload[2].toInt())
        assertEquals(39, payload[3].toInt())
        assertEquals(54, payload[4].toInt())
        assertEquals('W'.code, payload[7].toInt())
        assertEquals(116, payload[8].toInt())
        assertEquals(9, payload[12].toInt())
        assertEquals('P'.code, payload[13].toInt())
        // altitude 43.6 rounds to 44, little endian
        assertEquals(44, (payload[14].toInt() and 0xFF) or ((payload[15].toInt() and 0xFF) shl 8))
        // embedded year 2026 LE
        assertEquals(2026, (payload[16].toInt() and 0xFF) or ((payload[17].toInt() and 0xFF) shl 8))
        assertEquals(12, payload[18].toInt())
        assertEquals(24, payload[19].toInt())
        assertEquals(10, payload[20].toInt())
        assertEquals(20, payload[21].toInt())
        assertEquals(30, payload[22].toInt())
        assertEquals(1, payload[24].toInt())
        assertEquals("WGS-84", String(payload, 25, 6, Charsets.US_ASCII))
    }

    @Test
    fun `geo payload uses south west and negative altitude correctly`() {
        val payload = NikonGeoPayload.encode(
            PhoneFix(-33.8688, -151.2093, -12.0, 10f, 0L, 4),
            zone = ZoneId.of("UTC"),
        )
        assertEquals('S'.code, payload[2].toInt())
        assertEquals('W'.code, payload[7].toInt())
        assertEquals('M'.code, payload[13].toInt())
        assertEquals(12, (payload[14].toInt() and 0xFF) or ((payload[15].toInt() and 0xFF) shl 8))
    }

    @Test
    fun `controller name stays short ascii and name matching tolerates truncation`() {
        val name = nikonControllerName("Pixel 9 Pro")
        assertTrue(name.length <= 32)
        assertTrue(name.all { it.code in 0x20..0x7E })
        assertTrue(bleNamesMatch("NIKON Z 6_2", "nikon z 6_2"))
        assertTrue(bleNamesMatch("NikonLink_Pixel", "NikonLink_Pixel_1234"))
        assertTrue(!bleNamesMatch("NIKON Z 6_2", "NIKON Z 7_2"))
    }

    @Test
    fun `advertised names drop NUL padding from the fixed 248-bit name field`() {
        val padded = "DDDD_8046919" + "\u0000".repeat(16)
        assertEquals("DDDD_8046919", cleanBleName(padded))
        assertEquals("DDDD_8046919", cleanBleName("  DDDD_8046919  "))
        assertEquals(null, cleanBleName("\u0000\u0000"))
        assertEquals(null, cleanBleName("   "))
    }
}
