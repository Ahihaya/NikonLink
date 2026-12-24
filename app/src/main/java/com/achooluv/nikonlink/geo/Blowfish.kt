package com.achooluv.nikonlink.geo

/**
 * Standard Blowfish block cipher, initialised with the fixed Nikon smart-device
 * key and operated in the custom CBC-MAC-like hash used by the pairing handshake.
 * Pure Kotlin so it can be unit-tested on the JVM and does not depend on the
 * platform JCE provider offering Blowfish.
 */
class NikonBlowfish(key: ByteArray = KEY) {

    private val p = BlowfishConstants.P.copyOf()
    private val s = BlowfishConstants.S.copyOf()

    init {
        require(key.isNotEmpty())
        var k = 0
        for (i in p.indices) {
            var word = 0
            for (b in 0 until 4) {
                word = (word shl 8) or (key[k].toInt() and 0xFF)
                k = (k + 1) % key.size
            }
            p[i] = p[i] xor word
        }
        var l = 0
        var r = 0
        var i = 0
        while (i < p.size) {
            val out = encipherBlock(l, r)
            l = out[0]
            r = out[1]
            p[i] = l
            p[i + 1] = r
            i += 2
        }
        var j = 0
        while (j < s.size) {
            val out = encipherBlock(l, r)
            l = out[0]
            r = out[1]
            s[j] = l
            s[j + 1] = r
            j += 2
        }
    }

    private fun f(x: Int): Int {
        val a = s[x ushr 24]
        val b = s[256 + ((x ushr 16) and 0xFF)]
        val c = s[512 + ((x ushr 8) and 0xFF)]
        val d = s[768 + (x and 0xFF)]
        return ((a + b) xor c) + d
    }

    /** Encrypts one 8-byte block represented as two big-endian 32-bit halves. */
    fun encipherBlock(xl: Int, xr: Int): IntArray {
        var l = xl
        var r = xr
        for (round in 0 until 16) {
            l = l xor p[round]
            r = r xor f(l)
            val t = l
            l = r
            r = t
        }
        val t = l
        l = r
        r = t
        r = r xor p[16]
        l = l xor p[17]
        return intArrayOf(l, r)
    }

    /**
     * Custom block-chaining hash over big-endian 32-bit words (an even number of
     * words). Returns the final (left, right) state.
     */
    fun hash(words: IntArray): IntArray {
        require(words.size % 2 == 0)
        var left = 0x01020304
        var right = 0x05060708
        var i = 0
        while (i < words.size) {
            val out = encipherBlock(words[i] xor left, words[i + 1] xor right)
            left = out[0]
            right = out[1]
            i += 2
        }
        return intArrayOf(left, right)
    }

    companion object {
        /** Fixed 8-byte key used by the Nikon smart-device pairing challenge. */
        val KEY = byteArrayOf(
            0xFF.toByte(), 0xFF.toByte(), 0xAA.toByte(), 0x55,
            0x11, 0x22, 0x33, 0x00,
        )
    }
}

/** Standard ECB encryption helper used by the Blowfish self-test. */
internal fun NikonBlowfish.encryptEcbBlock(block: ByteArray): ByteArray {
    require(block.size == 8)
    val l = ((block[0].toInt() and 0xFF) shl 24) or ((block[1].toInt() and 0xFF) shl 16) or
        ((block[2].toInt() and 0xFF) shl 8) or (block[3].toInt() and 0xFF)
    val r = ((block[4].toInt() and 0xFF) shl 24) or ((block[5].toInt() and 0xFF) shl 16) or
        ((block[6].toInt() and 0xFF) shl 8) or (block[7].toInt() and 0xFF)
    val out = encipherBlock(l, r)
    return ByteArray(8).apply {
        this[0] = (out[0] ushr 24).toByte()
        this[1] = (out[0] ushr 16).toByte()
        this[2] = (out[0] ushr 8).toByte()
        this[3] = out[0].toByte()
        this[4] = (out[1] ushr 24).toByte()
        this[5] = (out[1] ushr 16).toByte()
        this[6] = (out[1] ushr 8).toByte()
        this[7] = out[1].toByte()
    }
}
