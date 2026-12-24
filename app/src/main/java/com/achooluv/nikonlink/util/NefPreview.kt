package com.achooluv.nikonlink.util

import java.io.File
import java.io.RandomAccessFile

/**
 * Pulls the largest embedded JPEG preview out of a Nikon NEF (TIFF container).
 *
 * NEF files store one or more contiguous JPEG previews (thumbnail + a large
 * camera-processed preview). They are plain SOI (FF D8) … EOI (FF D9) runs, so
 * scanning for the longest valid pair yields the best image available for
 * filtering without needing a full RAW decoder.
 */
internal object NefPreview {

    private const val MIN_JPEG_BYTES = 4096L

    /** Returns [outFile] when a usable embedded JPEG was written, otherwise null. */
    fun extract(nef: File, outFile: File): File? {
        val span = findLargestJpeg(nef) ?: return null
        outFile.parentFile?.mkdirs()
        val tmp = File(outFile.parentFile, outFile.name + ".tmp")
        try {
            RandomAccessFile(nef, "r").use { raf ->
                raf.seek(span.first)
                var left = span.second
                val buf = ByteArray(256 * 1024)
                tmp.outputStream().use { out ->
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        left -= n
                    }
                }
            }
            if (leftoverSafe(span, tmp)) {
                if (outFile.exists()) outFile.delete()
                if (tmp.renameTo(outFile)) return outFile
            }
        } catch (_: Exception) {
            // fall through to cleanup
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
        return null
    }

    private fun leftoverSafe(span: Pair<Long, Long>, tmp: File): Boolean =
        tmp.exists() && tmp.length() == span.second && tmp.length() >= MIN_JPEG_BYTES

    /** Offset/length of the largest SOI…EOI run in [nef]. */
    private fun findLargestJpeg(nef: File): Pair<Long, Long>? {
        if (!nef.exists() || nef.length() < MIN_JPEG_BYTES) return null
        var bestStart = -1L
        var bestLen = 0L
        RandomAccessFile(nef, "r").use { raf ->
            val len = raf.length()
            val buf = ByteArray(1 shl 20)
            var pos = 0L
            var inJpeg = false
            var start = 0L
            var prev = -1
            while (pos < len) {
                val n = raf.read(buf)
                if (n <= 0) break
                for (i in 0 until n) {
                    val b = buf[i].toInt() and 0xFF
                    val filePos = pos + i
                    if (!inJpeg) {
                        if (prev == 0xFF && b == 0xD8) {
                            inJpeg = true
                            start = filePos - 1
                        }
                    } else if (prev == 0xFF && b == 0xD9) {
                        val segLen = filePos - start + 1
                        if (segLen > bestLen) {
                            bestLen = segLen
                            bestStart = start
                        }
                        inJpeg = false
                    }
                    prev = b
                }
                pos += n
            }
        }
        return if (bestStart >= 0 && bestLen >= MIN_JPEG_BYTES) bestStart to bestLen else null
    }
}
