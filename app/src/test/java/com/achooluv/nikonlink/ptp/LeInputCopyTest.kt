package com.achooluv.nikonlink.ptp

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Bulk copies must report cumulative progress per buffered slice (large PTP chunks). */
class LeInputCopyTest {

    @Test
    fun `copyTo reports cumulative block progress`() {
        val source = ByteArray(10) { it.toByte() }
        val out = ByteArrayOutputStream()
        val blocks = ArrayList<Long>()
        val copied = LeInput(ByteArrayInputStream(source)).copyTo(out, source.size, ByteArray(4)) { blocks += it }
        assertEquals(10L, copied)
        assertArrayEquals(source, out.toByteArray())
        assertEquals(listOf(4L, 8L, 10L), blocks)
    }

    @Test
    fun `copyTo without callback still copies`() {
        val source = ByteArray(7) { (it * 3).toByte() }
        val out = ByteArrayOutputStream()
        val copied = LeInput(ByteArrayInputStream(source)).copyTo(out, source.size, ByteArray(2))
        assertEquals(7L, copied)
        assertArrayEquals(source, out.toByteArray())
    }
}
