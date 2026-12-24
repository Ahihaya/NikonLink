package com.achooluv.nikonlink.ptp

import com.achooluv.nikonlink.geo.NikonBlowfish
import com.achooluv.nikonlink.geo.NikonPairingEngine
import com.achooluv.nikonlink.geo.PairingFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Framing / reassembly for Nikon's Classic Bluetooth (SPP) PTP link. */
class SppCodecTest {

    private fun header(magic: Int, b2: Int, b3: Int, len: Int): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(magic.toShort()).put(b2.toByte()).put(b3.toByte()).putInt(len).array()

    private fun wrapped(type: Int, code: Int, trans: Int, rest: ByteArray = ByteArray(0)): ByteArray {
        val len = 12 + rest.size
        return ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(len).putShort(type.toShort()).putShort(code.toShort()).putInt(trans).put(rest).array()
    }

    @Test
    fun `auth request matches the 24 byte A1A1 layout`() {
        val nonce = ByteArray(8) { (0x10 + it).toByte() }
        val device = ByteArray(8) { (0x20 + it).toByte() }
        val pkt = SppCodec.authRequest(1, nonce, device)
        assertEquals(24, pkt.size)
        assertEquals(0xA1, pkt[0].toInt() and 0xFF)
        assertEquals(0xA1, pkt[1].toInt() and 0xFF)
        assertEquals(1, pkt[2].toInt() and 0xFF)
        assertEquals(0, pkt[3].toInt())
        assertEquals(16, SppCodec.u32(pkt, 4))
        assertArrayEquals(nonce, pkt.copyOfRange(8, 16))
        assertArrayEquals(device, pkt.copyOfRange(16, 24))
    }

    @Test
    fun `command packet uses A5A5 wrapper and doubles the length field`() {
        val pkt = SppCodec.command(0x9522, 7, intArrayOf(1, 0, 0))
        assertEquals(8 + 12 + 12, pkt.size)
        assertEquals(0xA5A5, SppCodec.u16(pkt, 0))
        assertEquals(1, pkt[2].toInt())
        assertEquals(1, pkt[3].toInt())
        assertEquals(24, SppCodec.u32(pkt, 4))
        assertEquals(24, SppCodec.u32(pkt, 8))
        assertEquals(1, SppCodec.u16(pkt, 12))
        assertEquals(0x9522, SppCodec.u16(pkt, 14))
        assertEquals(7, SppCodec.u32(pkt, 16))
        assertEquals(1, SppCodec.u32(pkt, 20))
        assertEquals(0, SppCodec.u32(pkt, 24))
        assertEquals(0, SppCodec.u32(pkt, 28))
    }

    @Test
    fun `data packet followed by response assembles payload`() {
        val parser = SppStreamParser()
        val data = "hello-jpeg".toByteArray()
        val p1 = parser.feed(header(0xA5A5, 2, 1, 12 + data.size), wrapped(2, 0x9522, 5, data))
        assertTrue(p1 is SppPacket.DataProgress)
        assertEquals(data.size, (p1 as SppPacket.DataProgress).received)
        val p2 = parser.feed(header(0xA5A5, 2, 1, 12), wrapped(3, 0x2001, 5))
        assertTrue(p2 is SppPacket.Result)
        val res = p2 as SppPacket.Result
        assertEquals(0x2001, res.code)
        assertEquals(5, res.transId)
        assertArrayEquals(data, res.payload)
        assertEquals(0, res.params.size)
    }

    @Test
    fun `response params are decoded as little endian ints`() {
        val parser = SppStreamParser()
        val params = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(0x11).putInt(0x22).array()
        val res = parser.feed(header(0xA5A5, 2, 1, 12 + 8), wrapped(3, 0x2001, 9, params)) as SppPacket.Result
        assertArrayEquals(intArrayOf(0x11, 0x22), res.params)
    }

    @Test
    fun `bulk data with raw continuation chunks is reassembled`() {
        val parser = SppStreamParser()
        val total = 7
        // First wrapped data packet declares the total data length (7 + 12) but
        // only carries the first 3 bytes; the rest streams as raw chunks.
        val first = ByteBuffer.allocate(12 + 3).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(12 + total).putShort(2.toShort()).putShort(0x9522.toShort()).putInt(3).put("abc".toByteArray()).array()
        val p1 = parser.feed(header(0xA5A5, 2, 2, first.size), first)
        assertTrue(p1 is SppPacket.DataProgress)
        val p2 = parser.feed(header(0xA5A5, 2, 2, 4), "defg".toByteArray())
        assertTrue(p2 is SppPacket.DataProgress)
        assertEquals(7, (p2 as SppPacket.DataProgress).received)
        val p3 = parser.feed(header(0xA5A5, 2, 1, 12), wrapped(3, 0x2001, 3))
        assertTrue(p3 is SppPacket.Result)
        assertArrayEquals("abcdefg".toByteArray(), (p3 as SppPacket.Result).payload)
    }

    @Test
    fun `event packet 0xC700 exposes lss instruction params`() {
        val parser = SppStreamParser()
        val params = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(0x11).array()
        val pkt = parser.feed(header(0xA5A5, 2, 1, 12 + 8), wrapped(4, 0xC700, 0, params))
        assertTrue(pkt is SppPacket.Event)
        val ev = pkt as SppPacket.Event
        assertEquals(0xC700, ev.code)
        assertArrayEquals(intArrayOf(1, 0x11), ev.params)
    }

    @Test
    fun `auth response header exposes stage and 16 byte body`() {
        val parser = SppStreamParser()
        val body = ByteArray(16) { it.toByte() }
        val h = header(0xA2A2, 2, 0, 16).also {
            it[2] = 2
            it[3] = 0
        }
        val pkt = parser.feed(h, body) as SppPacket.Auth
        assertEquals(2, pkt.stage)
        assertArrayEquals(body.copyOfRange(0, 8), pkt.nonce)
        assertArrayEquals(body.copyOfRange(8, 16), pkt.deviceId)
    }

    @Test
    fun `spp auth stage3 equals the ble handshake response for the same challenge`() {
        val hasher = NikonBlowfish(NikonBlowfish.KEY)
        var n = 0
        val random = object : kotlin.random.Random() {
            override fun nextBits(bitCount: Int): Int {
                n++
                return when (n) {
                    1 -> 0x11223344
                    2 -> 0x55667788
                    else -> 0
                }
            }
        }
        val engine = NikonPairingEngine(random = random, hasher = hasher)
        val stage1 = engine.createStage1()
        val camTs = 0x0102030405060708L
        fun halvesBe(t: Long): Pair<Int, Int> =
            Integer.reverseBytes((t and 0xFFFFFFFFL).toInt()) to
                Integer.reverseBytes(((t ushr 32) and 0xFFFFFFFFL).toInt())
        val (camLo, camHi) = halvesBe(camTs)
        val (ourLo, ourHi) = halvesBe(stage1.timestamp)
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
        val b1 = stage1.encode()
        val b2 = stage2.encode()
        val expected = stage3!!.encode().copyOfRange(9, 17)
        val actual = SppAuth.stage3(
            engine,
            ourNonce8 = b1.copyOfRange(1, 9),
            ourDeviceId8 = b1.copyOfRange(9, 17),
            camNonce8 = b2.copyOfRange(1, 9),
            camDeviceId8 = b2.copyOfRange(9, 17),
        )
        assertArrayEquals(expected, actual)
    }
}
