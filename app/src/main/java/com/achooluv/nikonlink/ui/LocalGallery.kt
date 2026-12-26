package com.achooluv.nikonlink.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LocalPhoto(
    val uri: Uri,
    val name: String,
    val size: Long,
    val dateAdded: Long,
)

private fun queryNikonLinkPhotos(context: Context): List<LocalPhoto> {
    val out = ArrayList<LocalPhoto>()
    val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.DATE_ADDED,
    )
    val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
    val args = arrayOf("Pictures/NikonLink%")
    runCatching {
        context.contentResolver.query(
            collection,
            projection,
            selection,
            args,
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    LocalPhoto(
                        uri = ContentUris.withAppendedId(collection, id),
                        name = c.getString(1) ?: "IMG_$id.jpg",
                        size = c.getLong(2),
                        dateAdded = c.getLong(3) * 1000L,
                    ),
                )
            }
        }
    }
    return out
}

/** Decode a clear full-resolution bitmap (sampled to ~2560 px for zooming without OOM). */
internal fun decodeFullBitmap(context: Context, uri: Uri, maxDim: Int = 2560): Bitmap? {
    fun decode(source: ImageDecoder.Source): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val longest = maxOf(w, h)
            if (longest > maxDim) {
                val scale = maxDim.toFloat() / longest
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }.getOrNull()

    decode(ImageDecoder.createSource(context.contentResolver, uri))?.let { return it }

    // RAW (NEF / NRW) is not decodable by ImageDecoder: extract its embedded JPEG preview.
    return runCatching {
        val name = context.contentResolver.query(
            uri,
            arrayOf(MediaStore.Images.Media.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return@runCatching null
        val upper = name.uppercase()
        if (!upper.endsWith(".NEF") && !upper.endsWith(".NRW")) return@runCatching null
        val dir = java.io.File(context.cacheDir, "nef_preview").apply { mkdirs() }
        val out = java.io.File(dir, name.substringBeforeLast('.') + "_preview.jpg")
        if (!out.exists() || out.length() < 4096) {
            val tmp = java.io.File(context.cacheDir, "nef_src_" + name)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { o -> input.copyTo(o, 256 * 1024) }
                } ?: return@runCatching null
                if (com.achooluv.nikonlink.util.NefPreview.extract(tmp, out) == null) return@runCatching null
            } finally {
                runCatching { if (tmp.exists()) tmp.delete() }
            }
        }
        decode(ImageDecoder.createSource(out))
    }.getOrNull()
}

@Composable
fun LocalGallery(
    modifier: Modifier = Modifier,
    refreshKey: Int = 0,
    onOpenFilter: (android.net.Uri) -> Unit = {},
    /** When set (and present in the list), opens that photo in the viewer after loading. */
    initialOpenUri: String? = null,
    onInitialOpenConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var photos by remember { mutableStateOf<List<LocalPhoto>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }

    fun openViewer(start: Int) {
        LocalViewerHost.request.value = LocalViewerRequest(
            photos = photos,
            startIndex = start,
            onClose = { LocalViewerHost.request.value = null },
            onShare = { photo ->
                runCatching {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, photo.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "分享 ${photo.name}"))
                }.onFailure { Toast.makeText(context, "分享失败：${it.message}", Toast.LENGTH_SHORT).show() }
            },
            onDelete = { photo ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { context.contentResolver.delete(photo.uri, null, null) > 0 }.getOrDefault(false)
                    }
                    if (ok) {
                        LocalViewerHost.request.value = null
                        reload++
                    } else {
                        Toast.makeText(context, "删除失败（可能已被系统相册移除）", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onOpenFilter = { photo ->
                LocalViewerHost.request.value = null
                onOpenFilter(photo.uri)
            },
        )
    }

    LaunchedEffect(refreshKey, reload) {
        photos = withContext(Dispatchers.IO) { queryNikonLinkPhotos(context) }
        loaded = true
    }

    LaunchedEffect(photos, initialOpenUri, loaded) {
        val target = initialOpenUri ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        val index = photos.indexOfFirst { it.uri.toString() == target }
        if (index >= 0) openViewer(index)
        onInitialOpenConsumed()
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (loaded) "${photos.size} 张照片 · 点击查看大图" else "正在读取…",
                color = PaperDim,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { reload++ }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = PaperDim)
            }
        }
        if (loaded && photos.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = PaperDim, modifier = Modifier.size(34.dp))
                Spacer(Modifier.height(10.dp))
                Text("还没有照片", color = Paper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "在相机上标记要发送的照片，蓝牙收到的 JPG 会出现在这里。",
                    color = PaperDim,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else if (photos.isNotEmpty()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(photos, key = { _, photo -> photo.uri.toString() }) { index, photo ->
                    LocalCell(photo = photo, onClick = { openViewer(index) })
                }
            }
        }
    }

}

@Composable
private fun LocalCell(photo: LocalPhoto, onClick: () -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, photo.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(photo.uri, Size(420, 420), null)
            }.getOrNull()
        }
    }
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(EndfieldChip)
            .clickable(onClick = onClick),
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = photo.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** One request to show the local photo viewer (hosted at AppRoot so bottom chrome is never clipped). */
internal data class LocalViewerRequest(
    val photos: List<LocalPhoto>,
    val startIndex: Int,
    val onClose: () -> Unit,
    val onShare: (LocalPhoto) -> Unit,
    val onDelete: (LocalPhoto) -> Unit,
    val onOpenFilter: (LocalPhoto) -> Unit,
)

internal object LocalViewerHost {
    val request = mutableStateOf<LocalViewerRequest?>(null)
}

/** Full-screen local photo viewer: swipe, pinch/double-tap zoom, rotate, share, delete, 云创. */
@Composable
internal fun LocalViewerContent(
    request: LocalViewerRequest,
    modifier: Modifier = Modifier,
) {
    val photos = request.photos
    val context = LocalContext.current
    val pagerState = rememberPagerState(
        initialPage = request.startIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0)),
        pageCount = { photos.size },
    )
    var chrome by remember { mutableStateOf(true) }
    var rotations by remember { mutableStateOf(mapOf<String, Int>()) }
    val current = photos.getOrNull(pagerState.currentPage)

    Box(modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
            pageSpacing = 0.dp,
        ) { page ->
            val photo = photos.getOrNull(page) ?: return@HorizontalPager
            val base by produceState<Bitmap?>(initialValue = null, photo.uri) {
                value = withContext(Dispatchers.IO) { decodeFullBitmap(context, photo.uri) }
            }
            val rotation = rotations[photo.uri.toString()] ?: 0
            val bitmap by produceState<Bitmap?>(initialValue = null, base, rotation) {
                val src = base
                value = when {
                    src == null -> null
                    rotation % 4 == 0 -> src
                    else -> withContext(Dispatchers.IO) { rotateBitmap(src, rotation) }
                }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { chrome = !chrome })
                    },
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    ZoomableImage(bitmap = bmp, modifier = Modifier.fillMaxSize())
                } else {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                }
            }
        }

        // Top chrome: close + name / position / size + share / delete.
        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xE6000000), Color(0x00000000))))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = request.onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White)
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        current?.name ?: "",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    val counter = if (photos.isEmpty()) "0 / 0" else "${pagerState.currentPage + 1} / ${photos.size}"
                    val detail = current?.let {
                        "$counter · ${it.size / 1024} KB · " +
                            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(it.dateAdded))
                    } ?: counter
                    Text(detail, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 1)
                }
                current?.let { photo ->
                    IconButton(onClick = { request.onShare(photo) }) {
                        Icon(Icons.Rounded.Share, contentDescription = "分享", tint = Color.White)
                    }
                    IconButton(onClick = { request.onDelete(photo) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = Ember)
                    }
                }
            }
        }

        // Bottom action bar: rotate + jump into Nikon Imaging Cloud filters.
        AnimatedVisibility(
            visible = chrome && current != null,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val photo = current
            if (photo != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(listOf(Color(0x00000000), Color(0xCC000000), Color(0xF2000000))),
                        )
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 30.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0x38FFFFFF))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
                            .clickable {
                                val key = photo.uri.toString()
                                rotations = rotations + (key to (((rotations[key] ?: 0) + 1) % 4))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.RotateRight,
                            contentDescription = "旋转",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Row(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0x38FFFFFF))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
                            .clickable { request.onOpenFilter(photo) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = NikonYellow,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("云创", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}
@Composable
internal fun ZoomableImage(bitmap: Bitmap, modifier: Modifier = Modifier) {
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val shownScale by animateFloatAsState(
        targetValue = scale,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
        label = "zoomScale",
    )
    val shownOffset by animateOffsetAsState(
        targetValue = offset,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
        label = "zoomOffset",
    )
    val image = remember(bitmap) { bitmap.asImageBitmap() }

    /** Largest pan for scale [s]: the fitted picture scaled by [s] inside the box. */
    fun panBounds(s: Float): Offset {
        val bw = boxSize.width.toFloat()
        val bh = boxSize.height.toFloat()
        if (bw <= 0f || bh <= 0f) return Offset.Zero
        val fit = min(bw / bitmap.width, bh / bitmap.height)
        return Offset(
            max(0f, (bitmap.width * fit * s - bw) / 2f),
            max(0f, (bitmap.height * fit * s - bh) / 2f),
        )
    }

    Box(
        modifier
            .clipToBounds()
            .onSizeChanged { boxSize = it }
            .pointerInput(bitmap) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.6f
                            offset = Offset.Zero
                        }
                    },
                )
            }
            .pointerInput(bitmap) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        if (pressed > 1 || scale > 1.01f) {
                            if (abs(zoomChange - 1f) > 0.005f) {
                                scale = (scale * zoomChange).coerceIn(1f, 5f)
                            }
                            if (scale > 1.01f && panChange != Offset.Zero) {
                                val bounds = panBounds(scale)
                                offset = Offset(
                                    (offset.x + panChange.x).coerceIn(-bounds.x, bounds.x),
                                    (offset.y + panChange.y).coerceIn(-bounds.y, bounds.y),
                                )
                            }
                            // While zoomed the picture owns the drag, so the pager does not
                            // swipe to the next photo under the same finger.
                            event.changes.forEach { if (it.position != it.previousPosition) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (scale < 1.05f) {
                        scale = 1f
                        offset = Offset.Zero
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Draw the bitmap directly under a canvas matrix instead of scaling a full-screen
        // graphicsLayer: the scaled layer came out as misaligned horizontal tiles on some
        // GPUs while panning a zoomed photo.
        Canvas(Modifier.fillMaxSize()) {
            val fit = min(size.width / image.width, size.height / image.height)
            val dw = image.width * fit
            val dh = image.height * fit
            val left = (size.width - dw) / 2f
            val top = (size.height - dh) / 2f
            val cx = size.width / 2f
            val cy = size.height / 2f
            withTransform({
                translate(cx + shownOffset.x, cy + shownOffset.y)
                scale(shownScale, shownScale, pivot = Offset.Zero)
                translate(-cx, -cy)
            }) {
                drawImage(
                    image = image,
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                    dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
}

/** In-app zoomable preview for files still on the camera card (uses camera thumbnails). */
data class CameraPreviewEntry(
    val key: String,
    val handle: Int,
    val name: String,
    val size: Long,
    val files: List<com.achooluv.nikonlink.camera.CameraFile> = emptyList(),
    val imported: Boolean = false,
    val downloading: Boolean = false,
)

internal class CameraViewerRequest(
    val entriesState: androidx.compose.runtime.State<List<CameraPreviewEntry>>,
    val startIndex: Int,
    val onClose: () -> Unit,
    val onDownload: (CameraPreviewEntry) -> Unit,
    val onOpenFilter: (CameraPreviewEntry) -> Unit,
)

/** Full-screen camera-card photo viewer hosted by AppRoot (so system insets behave correctly). */
internal object CameraViewerHost {
    val request = mutableStateOf<CameraViewerRequest?>(null)
}

@Composable
internal fun CameraPhotoViewerContent(
    repo: com.achooluv.nikonlink.NikonLinkRepository,
    request: CameraViewerRequest,
    modifier: Modifier = Modifier,
) {
    val entries by request.entriesState
    val pagerState = rememberPagerState(
        initialPage = request.startIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0)),
        pageCount = { entries.size },
    )
    var chrome by remember { mutableStateOf(true) }
    var rotations by remember { mutableStateOf(mapOf<Int, Int>()) }
    val current = entries.getOrNull(pagerState.currentPage)

    Box(modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
        ) { page ->
            val entry = entries.getOrNull(page) ?: return@HorizontalPager
            val handle = entry.handle
            val name = entry.name
            val base by produceState<Bitmap?>(initialValue = null, handle) {
                value = withContext(Dispatchers.IO) {
                    val bytes = repo.thumbnail(handle)
                    if (bytes != null) android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
                }
            }
            val rotation = rotations[handle] ?: 0
            val bitmap by produceState<Bitmap?>(initialValue = null, base, rotation) {
                val src = base
                value = when {
                    src == null -> null
                    rotation % 4 == 0 -> src
                    else -> withContext(Dispatchers.IO) { rotateBitmap(src, rotation) }
                }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures(onTap = { chrome = !chrome }) },
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    ZoomableImage(bitmap = bmp, modifier = Modifier.fillMaxSize())
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(name, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                    }
                }
            }
        }

        // Top chrome: close + file name / position / size.
        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xE6000000), Color(0x00000000))))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = request.onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White)
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        current?.name ?: "",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        current?.let {
                            "${pagerState.currentPage + 1} / ${entries.size} · ${com.achooluv.nikonlink.camera.formatBytes(it.size)} · 相机缩略图"
                        } ?: "${pagerState.currentPage + 1} / ${entries.size}",
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
        }

        // Bottom action bar: rotate / download to phone / open Nikon Imaging Cloud filters.
        AnimatedVisibility(
            visible = chrome && current != null,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val entry = current
            if (entry != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(listOf(Color(0x00000000), Color(0xCC000000), Color(0xF2000000))),
                        )
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 30.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Rotate 90 degrees clockwise
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0x38FFFFFF))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
                            .clickable {
                                rotations = rotations + (entry.handle to (((rotations[entry.handle] ?: 0) + 1) % 4))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.RotateRight,
                            contentDescription = "旋转",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    val canDownload = !entry.imported && !entry.downloading
                    Row(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(if (canDownload) Color(0x38FFFFFF) else Color(0x14FFFFFF))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
                            .clickable(enabled = canDownload) { request.onDownload(entry) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when {
                            entry.downloading -> CircularProgressIndicator(
                                modifier = Modifier.size(17.dp),
                                strokeWidth = 2.dp,
                                color = NikonYellow,
                            )
                            entry.imported -> Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Mint,
                                modifier = Modifier.size(18.dp),
                            )
                            else -> Icon(
                                Icons.Rounded.Download,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                entry.imported -> "已下载"
                                entry.downloading -> "下载中…"
                                else -> "下载"
                            },
                            color = when {
                                entry.imported -> Mint
                                entry.downloading -> NikonYellow
                                else -> Color.White
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    Row(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(if (entry.imported) NikonYellow else Color(0x14FFFFFF))
                            .border(
                                1.dp,
                                if (entry.imported) Color.Transparent else Color.White.copy(alpha = 0.12f),
                                RoundedCornerShape(24.dp),
                            )
                            .clickable { request.onOpenFilter(entry) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = if (entry.imported) Color.Black else Color.White.copy(alpha = 0.5f),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "云创",
                            color = if (entry.imported) Color.Black else Color.White.copy(alpha = 0.55f),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** Rotates [source] clockwise by [quarterTurns] × 90° (returns the same bitmap for a full turn). */
internal fun rotateBitmap(source: Bitmap, quarterTurns: Int): Bitmap {
    val q = ((quarterTurns % 4) + 4) % 4
    if (q == 0) return source
    val matrix = android.graphics.Matrix().apply { postRotate(90f * q) }
    return runCatching { Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true) }
        .getOrNull() ?: source
}