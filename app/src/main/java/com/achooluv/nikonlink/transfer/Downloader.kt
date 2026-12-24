package com.achooluv.nikonlink.transfer

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.achooluv.nikonlink.Diagnostics
import com.achooluv.nikonlink.camera.CameraFile
import com.achooluv.nikonlink.camera.FileKind
import com.achooluv.nikonlink.data.SettingsStore
import com.achooluv.nikonlink.data.SHARE_JPEG_MAX_EDGE
import com.achooluv.nikonlink.data.SHARE_JPEG_QUALITY
import com.achooluv.nikonlink.data.TransferQuality
import com.achooluv.nikonlink.data.fitWithin
import com.achooluv.nikonlink.data.shareJpegName
import com.achooluv.nikonlink.ptp.Ptp
import com.achooluv.nikonlink.ptp.PtpException
import com.achooluv.nikonlink.ptp.PtpIpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

/**
 * Streams camera objects to disk in resumable 4 MiB chunks and hands the finished
 * file to MediaStore, so a 500 MB movie never has to fit in memory.
 */
class Downloader(
    private val context: Context,
    private val settings: SettingsStore,
) {

    data class Progress(
        val active: Boolean = false,
        val fileName: String = "",
        val index: Int = 0,
        val count: Int = 0,
        val totalBytes: Long = 0,
        val totalSize: Long = 0,
        val speed: Long = 0,
        val message: String? = null,
        val doneCount: Int = 0,
        val failedCount: Int = 0,
        val lastUri: String? = null,
    ) {
        val totalFraction: Float
            get() = if (totalSize <= 0) 0f else (totalBytes.toFloat() / totalSize).coerceIn(0f, 1f)
    }

    /** Outcome of a batch: how many landed, which ones failed, and where the last one went. */
    data class Result(
        val failed: List<CameraFile>,
        val lastUri: String?,
    )

    private fun incomingDir(): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "incoming").apply { mkdirs() }
    }

    private fun partFile(file: CameraFile): File =
        File(incomingDir(), "${file.handle}_${file.size}.part")

    /** Temporary output of the compressed "share" JPEG for [file]. */
    private fun shareFile(file: CameraFile): File =
        File(incomingDir(), "${file.handle}_${file.size}.share.jpg")

    /** Drops leftovers from cancelled/aborted downloads after a week. */
    private fun cleanupStaleParts() {
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        incomingDir().listFiles()?.forEach { file ->
            val leftover = file.name.endsWith(".part") || file.name.endsWith(".share.jpg")
            if (leftover && file.lastModified() < cutoff) file.delete()
        }
    }

    /**
     * Downloads [files] sequentially. Existing `.part` files resume from their
     * current length (GetPartialObject), so an interrupted RAW or movie continues
     * where it stopped.
     *
     * With [TransferQuality.COMPRESSED] still photos are not published as-is:
     * JPEGs are shrunk/re-encoded to a ~2 MP share JPEG, and RAW-only objects use
     * the camera's large embedded preview (0x90C4) instead of downloading the NEF.
     * Videos are always transferred as the original file.
     */
    suspend fun download(
        client: PtpIpClient,
        files: List<CameraFile>,
        chunkSize: Int,
        supportsPartial: Boolean = true,
        quality: TransferQuality = TransferQuality.ORIGINAL,
        onProgress: (Progress) -> Unit,
    ): Result = withContext(Dispatchers.IO) {
        // Keep the socket reader scheduled promptly while the UI recomposes progress.
        val prevPriority = runCatching { android.os.Process.getThreadPriority(android.os.Process.myTid()) }.getOrDefault(0)
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) }
        try {
        cleanupStaleParts()
        val queue = files.filter { !settings.isImported(it.handle, it.size, quality) }
        if (queue.isEmpty()) {
            onProgress(Progress(active = false, message = "没有需要下载的文件", doneCount = 0))
            return@withContext Result(emptyList(), null)
        }

        var totalBytes = 0L
        var totalSize = 0L
        var speed = 0L
        var lastTick = System.currentTimeMillis()
        var lastBytes = 0L
        var doneCount = 0
        var failedCount = 0
        var lastUri: String? = null
        val failedFiles = ArrayList<CameraFile>()

        val shareStillMode = quality == TransferQuality.COMPRESSED || quality == TransferQuality.CAMERA_2MP
        val camera2MpMode = quality == TransferQuality.CAMERA_2MP
        queue.forEachIndexed { index, file ->
            coroutineContext.ensureActive()
            val shareStill = shareStillMode && file.kind != FileKind.MOVIE
            val rawShare = shareStill && !camera2MpMode && file.kind == FileKind.RAW
            // Any still fetched as a camera-generated JPEG instead of the original object.
            val remoteShare = rawShare || (shareStill && camera2MpMode)
            val plannedSize = if (remoteShare) 0L else file.size
            val part = partFile(file)
            var offset = if (part.exists()) part.length() else 0L
            if (offset > file.size) {
                part.delete()
                offset = 0
            }

            var fileBytes = if (remoteShare) 0L else offset
            var message: String? = null
            speed = 0L
            lastTick = System.currentTimeMillis()
            lastBytes = fileBytes

            fun emit() {
                onProgress(
                    Progress(
                        active = true,
                        fileName = file.name,
                        index = index + 1,
                        count = queue.size,
                        totalBytes = totalBytes + fileBytes,
                        totalSize = totalSize + plannedSize,
                        speed = speed,
                        message = message,
                        doneCount = doneCount,
                        failedCount = failedCount,
                    ),
                )
            }

            emit()

            try {
                if (remoteShare) {
                    // Camera-generated share copy instead of the original object:
                    // - "相机 2MP": Nikon GetLssImage 0x9522 (sizeClass 3, ~800KB on Z6II),
                    //   falling back to the 0x90C4 large preview if the body rejects 0x9522.
                    // - "小图 JPG" for RAW-only shots: camera large preview (0x90C4) only.
                    Diagnostics.log("生成分享 JPG ${file.name}（${if (camera2MpMode) "相机 2MP" else "相机大预览"}）")
                    message = if (camera2MpMode) "正在读取相机 2MP 图片…" else "正在读取相机预览…"
                    emit()
                    val shareBytes = if (camera2MpMode) {
                        fetchCamera2Mp(client, file)
                    } else {
                        normalizeShareJpeg(client.largeThumbnail(file.handle))
                    }
                    val shareTemp = shareFile(file)
                    try {
                        shareTemp.writeBytes(shareBytes)
                        lastUri = publish(
                            file,
                            shareTemp,
                            nameOverride = shareJpegName(file.name, isRaw = file.kind == FileKind.RAW),
                        ).toString()
                    } finally {
                        runCatching { shareTemp.delete() }
                    }
                    fileBytes = shareBytes.size.toLong()
                    totalBytes += fileBytes
                    message = null
                    settings.markImported(file.handle, file.size, quality)
                    doneCount++
                    Diagnostics.log("完成 ${file.name} → 分享 JPG（${shareBytes.size} B）")
                    emit()
                    return@forEachIndexed
                }

                Diagnostics.log("开始下载 ${file.name} (${file.size} B) 从 ${fileBytes} 起")
                if (!supportsPartial && fileBytes > 0L) {
                    part.delete()
                    fileBytes = 0L
                }

                fun tick() {
                    val now = System.currentTimeMillis()
                    val elapsed = now - lastTick
                    if (elapsed >= 400) {
                        val rate = ((fileBytes - lastBytes) * 1000.0 / elapsed).toLong()
                        speed = if (speed == 0L) rate else (speed * 2 + rate) / 3
                        lastTick = now
                        lastBytes = fileBytes
                    }
                }

                RandomAccessFile(part, "rw").use { raf ->
                    var writeError: IOException? = null
                    val rafOut = object : java.io.OutputStream() {
                        override fun write(b: Int) {
                            if (writeError == null) {
                                try {
                                    raf.write(b)
                                } catch (e: IOException) {
                                    writeError = e
                                }
                            }
                        }

                        override fun write(b: ByteArray, off: Int, len: Int) {
                            if (writeError == null) {
                                try {
                                    raf.write(b, off, len)
                                } catch (e: IOException) {
                                    writeError = e
                                }
                            }
                        }
                    }
                    // Reused across chunks: a fresh buffer per chunk would churn the
                    // heap during long transfers. 1 MiB keeps write() calls large.
                    val copyBuffer = ByteArray(1024 * 1024)
                    if (supportsPartial) {
                        raf.seek(fileBytes)
                        var chunk = chunkSize
                        var lastPartialAt = 0L
                        while (fileBytes < file.size) {
                            coroutineContext.ensureActive()
                            val want = minOf(chunk.toLong(), file.size - fileBytes).toInt()
                            var chunkRead = 0L
                            val chunkStart = System.currentTimeMillis()
                            try {
                                val written = client.downloadRange(file.handle, fileBytes, want) { input, count ->
                                    input.copyTo(rafOut, count, copyBuffer) { inPacket ->
                                        // A 16/32 MiB chunk arrives as one or more PTP DATA
                                        // packets; report mid-packet so the UI never sits at
                                        // 0% while bytes are actually landing.
                                        val now = System.currentTimeMillis()
                                        if (now - lastPartialAt >= 350) {
                                            lastPartialAt = now
                                            onProgress(
                                                Progress(
                                                    active = true,
                                                    fileName = file.name,
                                                    index = index + 1,
                                                    count = queue.size,
                                                    totalBytes = totalBytes + fileBytes + chunkRead + inPacket,
                                                    totalSize = totalSize + plannedSize,
                                                    speed = speed,
                                                    message = message,
                                                    doneCount = doneCount,
                                                    failedCount = failedCount,
                                                ),
                                            )
                                        }
                                    }
                                    chunkRead += count
                                }
                                writeError?.let { throw it }
                                if (written <= 0L) throw IOException("相机在偏移 $fileBytes 处返回了空数据块")
                                fileBytes += written
                                totalBytes += written
                                tick()
                                emit()
                                val chunkMs = (System.currentTimeMillis() - chunkStart).coerceAtLeast(1)
                                if (want >= 2 * 1024 * 1024 || chunkMs >= 1500) {
                                    val mbps = written * 1000.0 / chunkMs / (1024 * 1024)
                                    Diagnostics.log(
                                        "下载块 ${want / 1024} KiB 用时 ${chunkMs} ms → %.2f MiB/s"
                                            .format(mbps),
                                    )
                                }
                            } catch (e: PtpException) {
                                // A rejected chunk can leave partial bytes behind: roll the
                                // file back to the last committed offset before retrying.
                                raf.setLength(fileBytes)
                                raf.seek(fileBytes)
                                val smaller = nextChunkSize(chunk, e.code)
                                if (smaller == chunk) throw e
                                Diagnostics.log("分块降级 ${chunk / 1024}K → ${smaller / 1024}K：${e.message}")
                                chunk = smaller
                                message = "相机拒绝 ${chunk / 1024} KiB 分块，已自动降级重试"
                            }
                        }
                    } else {
                        // Firmware without GetPartialObject: one streaming pass, no resume.
                        raf.setLength(0)
                        client.downloadObject(file.handle) { input, count ->
                            input.copyTo(rafOut, count, copyBuffer)
                            fileBytes += count
                            totalBytes += count
                            tick()
                            emit()
                        }
                        writeError?.let { throw it }
                    }
                }

                if (part.length() != file.size) {
                    throw IOException("大小校验失败：${part.length()} ≠ ${file.size}")
                }

                if (shareStill) {
                    // Compressed JPG: decode at the target size and re-encode, then
                    // publish that instead of the full-resolution original.
                    message = "正在压缩为分享 JPG…"
                    emit()
                    val shareTemp = shareFile(file)
                    try {
                        compressToShareJpeg(part, shareTemp)
                        Diagnostics.log("已压缩分享 JPG ${file.name}（源 ${file.size} B → ${shareTemp.length()} B）")
                        lastUri = publish(
                            file,
                            shareTemp,
                            nameOverride = shareJpegName(file.name, isRaw = false),
                        ).toString()
                    } finally {
                        runCatching { shareTemp.delete() }
                    }
                } else {
                    // Publish to the system gallery (Pictures/Movies → NikonLink).
                    lastUri = publish(file, part).toString()
                }
                part.delete()
                message = null
                settings.markImported(file.handle, file.size, quality)
                doneCount++
                Diagnostics.log("完成 ${file.name} → 相册")
                emit()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                failedCount++
                failedFiles += file
                message = describe(e)
                Diagnostics.log("失败 ${file.name}：$message")
                emit()
            }
        }

        // Import records are buffered while files are written; persist once here.
        settings.flushImports()

        onProgress(
            Progress(
                active = false,
                doneCount = doneCount,
                failedCount = failedCount,
                totalBytes = totalBytes,
                totalSize = totalSize,
                lastUri = lastUri,
                message = when {
                    failedCount > 0 -> "传输队列已完成，$failedCount 个失败"
                    else -> "传输队列已完成"
                },
            ),
        )
        Result(failedFiles, lastUri)
        } finally {
            runCatching { android.os.Process.setThreadPriority(prevPriority) }
        }
    }

    private fun describe(e: Exception): String = when (e) {
        is PtpException -> "相机返回错误：${e.message}"
        is IOException -> e.message ?: "网络中断，已保留断点"
        else -> e.message ?: e.javaClass.simpleName
    }

    /**
     * Decodes [source] straight to the share size with ImageDecoder (which also
     * honours the JPEG's EXIF rotation) and writes it as a JPEG at [dest].
     */
    private fun compressToShareJpeg(source: File, dest: File) {
        val bitmap = decodeShareBitmap(ImageDecoder.createSource(source))
        try {
            FileOutputStream(dest).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, SHARE_JPEG_QUALITY, out)) {
                    throw IOException("分享 JPG 编码失败")
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeShareBitmap(source: ImageDecoder.Source): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (w, h) = fitWithin(info.size.width, info.size.height, SHARE_JPEG_MAX_EDGE)
            decoder.setTargetSize(w, h)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }

    /**
     * RAW share copy: the camera's 0x90C4 large preview is already a camera-made
     * JPEG. Keep the bytes untouched when they fit the share size; otherwise
     * downsize/re-encode them like a JPEG original.
     */
    /**
     * "相机 2MP" share copy: ask the camera for its own ~2MP JPEG (0x9522, sizeClass 3).
     * Falls back to the camera's large embedded preview (0x90C4) when 0x9522 is unavailable.
     */
    private fun fetchCamera2Mp(client: PtpIpClient, file: CameraFile): ByteArray {
        val lss = runCatching { client.lssImage(file.handle, 3) }.getOrNull()
        if (lss != null && lss.size > 1024) {
            var start = 0
            while (start + 1 < lss.size && !(lss[start] == 0xFF.toByte() && lss[start + 1] == 0xD8.toByte())) start++
            val jpeg = if (start in 1..64) lss.copyOfRange(start, lss.size) else lss
            if (jpeg.size > 2 && jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()) {
                Diagnostics.log("0x9522 相机 2MP：${file.name} → ${jpeg.size} B")
                return normalizeShareJpeg(jpeg)
            }
        }
        Diagnostics.log("0x9522 未返回有效 JPEG（${file.name}），回退 0x90C4 相机大预览")
        return normalizeShareJpeg(client.largeThumbnail(file.handle))
    }
    private fun normalizeShareJpeg(bytes: ByteArray): ByteArray {
        if (bytes.isEmpty()) throw IOException("相机没有返回 RAW 预览图")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("相机返回的 RAW 预览不是有效图片")
        }
        if (maxOf(bounds.outWidth, bounds.outHeight) <= SHARE_JPEG_MAX_EDGE) return bytes
        val bitmap = decodeShareBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
        try {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, SHARE_JPEG_QUALITY, out)) {
                throw IOException("分享 JPG 编码失败")
            }
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Copies the finished part file into MediaStore under Pictures|Movies/NikonLink.
     * [nameOverride] publishes a compressed share JPEG (image/jpeg) instead of the
     * camera's original object (used for RAW → .JPG and JPEG re-encodes).
     */
    private fun publish(file: CameraFile, part: File, nameOverride: String? = null): Uri {
        val resolver = context.contentResolver
        val isVideo = file.kind == FileKind.MOVIE
        val collection = if (isVideo) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relativePath = (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) +
            File.separator + "NikonLink"
        val displayName = nameOverride ?: file.name

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, uniqueDisplayName(displayName) { candidate ->
                mediaNameExists(collection, relativePath, candidate)
            })
            put(MediaStore.MediaColumns.MIME_TYPE, if (nameOverride != null) "image/jpeg" else mimeFor(file))
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            file.captureTime?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
        }

        val uri = resolver.insert(collection, values)
            ?: throw IOException("无法在相册中创建文件")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                part.inputStream().buffered(1024 * 1024).use { input -> input.copyTo(out, 1024 * 1024) }
            } ?: throw IOException("无法写入相册")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    /** True when [name] already exists in the target MediaStore folder. */
    private fun mediaNameExists(collection: Uri, relativePath: String, name: String): Boolean {
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        val args = arrayOf("$relativePath/", name)
        return runCatching {
            context.contentResolver.query(collection, projection, selection, args, null)?.use { it.count > 0 } == true
        }.getOrDefault(false)
    }

    private fun mimeFor(file: CameraFile): String = when (file.extension) {
        "JPG", "JPEG" -> "image/jpeg"
        "NEF" -> "image/x-nikon-nef"
        "MOV" -> "video/quicktime"
        "MP4" -> "video/mp4"
        else -> "application/octet-stream"
    }
}

/** Smallest chunk NikonLink falls back to before giving up on a body. */
const val MIN_CHUNK_SIZE = 512 * 1024

/**
 * Chunk size to retry with after a PTP failure, or [current] when the error does
 * not look like "this body rejects chunks that large".
 */
internal fun nextChunkSize(current: Int, code: Int): Int {
    val shrinkable = code == Ptp.RESP_INVALID_PARAMETER ||
        code == Ptp.RESP_INCOMPLETE_TRANSFER ||
        code == Ptp.RESP_GENERAL_ERROR
    if (!shrinkable || current <= MIN_CHUNK_SIZE) return current
    return maxOf(MIN_CHUNK_SIZE, current / 2)
}
