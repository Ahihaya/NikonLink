package com.achooluv.nikonlink.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.achooluv.nikonlink.ConnState
import com.achooluv.nikonlink.NikonLinkRepository
import com.achooluv.nikonlink.camera.CameraFile
import com.achooluv.nikonlink.camera.FileKind
import com.achooluv.nikonlink.camera.formatBytes
import com.achooluv.nikonlink.camera.formatEta
import com.achooluv.nikonlink.camera.formatSpeed
import com.achooluv.nikonlink.data.TransferQuality

private enum class LibraryFilter(val label: String) {
    ALL("全部"),
    NEW("未下载"),
    PHOTO("照片"),
    VIDEO("视频"),
    RAW("RAW"),
    MARKED("相机标记"),
}

/** Time window applied on top of the category filter, using the file's capture time. */
private enum class BrowseView(val label: String) {
    CAMERA("相机卡"),
    LOCAL("本机"),
}

private enum class LibraryTimeFilter(val label: String) {
    ALL("全部时间"),
    TODAY("今天"),
    WEEK("近 7 天"),
    MONTH("近 30 天"),
}

private fun LibraryTimeFilter.lowerBound(now: Long = System.currentTimeMillis()): Long? {
    if (this == LibraryTimeFilter.ALL) return null
    val zone = java.time.ZoneId.systemDefault()
    val todayStart = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        .atStartOfDay(zone).toInstant().toEpochMilli()
    val day = 24L * 60 * 60 * 1000
    return when (this) {
        LibraryTimeFilter.ALL -> null
        LibraryTimeFilter.TODAY -> todayStart
        LibraryTimeFilter.WEEK -> todayStart - 6 * day
        LibraryTimeFilter.MONTH -> todayStart - 29 * day
    }
}

/**
 * Bounded bitmap cache for the grid. Evicted cells fall back to the repository's
 * byte cache and are decoded again on demand, so scrolling a 5000-shot card
 * cannot balloon into hundreds of megabytes of bitmaps.
 */
private object BrowseThumbCache {
    val store = ThumbStore()
}

private class ThumbStore(private val maxBytes: Long = 32L * 1024 * 1024) {
    /**
     * One snapshot state per handle: a freshly decoded bitmap only invalidates the
     * cell that owns it, instead of every visible cell (a single SnapshotStateMap
     * would invalidate all readers on each put).
     */
    private val states = HashMap<Int, MutableState<Bitmap?>>()
    private val order = LinkedHashMap<Int, Long>(32, 0.75f, true)
    private var used = 0L

    fun state(handle: Int): MutableState<Bitmap?> =
        states.getOrPut(handle) { mutableStateOf(null) }

    fun put(handle: Int, bitmap: Bitmap) {
        val size = bitmap.byteCount.toLong()
        used += size - (order[handle] ?: 0L)
        order[handle] = size
        state(handle).value = bitmap
        trim()
    }

    fun markEmpty(handle: Int) {
        states.remove(handle)?.value = null
        order.remove(handle)?.let { used -= it }
    }

    private fun trim() {
        val iterator = order.entries.iterator()
        while (used > maxBytes && order.size > 1 && iterator.hasNext()) {
            val oldest = iterator.next()
            used -= oldest.value
            states.remove(oldest.key)?.value = null
            iterator.remove()
        }
    }
}

@Immutable
private data class LibraryItem(
    val key: String,
    val files: List<CameraFile>,
    val primary: CameraFile,
    val badge: String,
) {
    val name: String get() = primary.name
    val size: Long get() = files.sumOf { it.size }
}

private fun buildItems(source: List<CameraFile>): List<LibraryItem> =
    source.groupBy { it.name.substringBeforeLast('.', it.name) }
        .map { (key, group) ->
            val jpg = group.firstOrNull { it.kind == FileKind.JPEG }
            val raw = group.firstOrNull { it.kind == FileKind.RAW }
            val movie = group.firstOrNull { it.kind == FileKind.MOVIE }
            when {
                movie != null -> LibraryItem(key, group, movie, "MOV")
                jpg != null && raw != null -> LibraryItem(key, group, jpg, "RAW+JPG")
                raw != null -> LibraryItem(key, group, raw, "RAW")
                else -> LibraryItem(key, group, group.first(), "JPG")
            }
        }
        .sortedByDescending { it.primary.handle }

/** Jump request from another tab into 浏览 → 本机 (optionally opening one photo). */
data class BrowseLocalJump(val uri: String?, val id: Int)

@Composable
fun BrowseScreen(
    repo: NikonLinkRepository,
    onFilterImage: (android.net.Uri) -> Unit,
    localJump: BrowseLocalJump? = null,
    onLocalJumpConsumed: () -> Unit = {},
) {
    val state by repo.state.collectAsStateWithLifecycle()
    val files by repo.files.collectAsStateWithLifecycle()
    val busy by repo.libraryBusy.collectAsStateWithLifecycle()
    val hasMore by repo.hasMore.collectAsStateWithLifecycle()
    val importsRev by repo.importsVersion.collectAsStateWithLifecycle()
    val queue by repo.transferQueue.collectAsStateWithLifecycle()
    val queueBusy by repo.queueBusy.collectAsStateWithLifecycle()
    val queueSupported by repo.queueSupported.collectAsStateWithLifecycle()
    val deleting by repo.deleteState.map { it.active }.distinctUntilChanged()
        .collectAsStateWithLifecycle(initialValue = false)
    val transferHandles by repo.transferHandles.collectAsStateWithLifecycle()
    val transferQuality by repo.settings.transferQuality.collectAsStateWithLifecycle()
    val cloudEnabled by repo.settings.cloudEnabled.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var viewMode by remember { mutableStateOf(BrowseView.CAMERA) }
    var localOpenUri by remember { mutableStateOf<String?>(null) }
    var localRefresh by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(localJump?.id) {
        val jump = localJump ?: return@LaunchedEffect
        viewMode = BrowseView.LOCAL
        localOpenUri = jump.uri
        localRefresh++
        onLocalJumpConsumed()
    }
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var timeFilter by remember { mutableStateOf(LibraryTimeFilter.ALL) }
    var filterMenu by remember { mutableStateOf(false) }
    var timeMenu by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(setOf<String>()) }
    val viewerEntries = remember { mutableStateOf<List<CameraPreviewEntry>>(emptyList()) }
    var pendingDelete by remember { mutableStateOf<List<CameraFile>?>(null) }
    val thumbs = BrowseThumbCache.store

    val connected = state is ConnState.Connected
    // Grouping is independent of download state; rebuilding it on every finished
    // file would re-group the whole page once per transfer.
    val items = remember(files) { buildItems(files) }
    val queueItems = remember(queue) { buildItems(queue) }
    val importedKeys = remember(items, importsRev, transferQuality) {
        items
            .filter { item -> item.files.any { repo.isImported(it) } }
            .map { it.key }
            .toSet()
    }
    val visible = remember(items, queueItems, filter, timeFilter, importedKeys, transferQuality) {
        val source = if (filter == LibraryFilter.MARKED) queueItems else items
        val lowerBound = timeFilter.lowerBound()
        source.filter { item ->
            val categoryOk = when (filter) {
                LibraryFilter.ALL, LibraryFilter.MARKED -> true
                LibraryFilter.NEW -> item.files.any { !repo.isImported(it) }
                LibraryFilter.PHOTO -> item.files.any { it.kind == FileKind.JPEG }
                LibraryFilter.VIDEO -> item.files.any { it.kind == FileKind.MOVIE }
                LibraryFilter.RAW -> item.files.any { it.kind == FileKind.RAW }
            }
            val timeOk = lowerBound == null || (item.primary.captureTime?.let { it >= lowerBound } == true)
            categoryOk && timeOk
        }
    }
    val selectedItems = remember(visible, selection) {
        visible.filter { it.key in selection }
    }
    val makeViewerEntries: () -> List<CameraPreviewEntry> = {
        visible.map { item ->
            CameraPreviewEntry(
                key = item.key,
                handle = item.primary.handle,
                name = item.primary.name,
                size = item.size,
                files = item.files,
                imported = item.key in importedKeys,
                downloading = item.files.any { it.handle in transferHandles },
            )
        }
    }
    LaunchedEffect(visible, importedKeys, transferHandles) {
        viewerEntries.value = makeViewerEntries()
    }

    LaunchedEffect(filter, timeFilter, connected) {
        selection = emptySet()
        if (connected && filter == LibraryFilter.MARKED) repo.refreshTransferQueue()
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "浏览",
                    color = Paper,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                )
                Spacer(Modifier.height(3.dp))
                AnimatedContent(
                    targetState = when {
                        viewMode == BrowseView.LOCAL -> "本机相册 · 蓝牙接收与已导入照片"
                        !connected -> "相机未连接"
                        busy && files.isEmpty() -> "正在读取存储卡…"
                        filter == LibraryFilter.MARKED ->
                            if (queueSupported) "相机上标记了 ${queue.size} 个 · 按相机 i 键可标记" else "这台相机不支持标记队列"
                        filter == LibraryFilter.NEW -> "${visible.size} 个未下载 · 可全选后一键下载"
                        else -> "${visible.size} 个文件 · 点击查看大图，长按多选"
                    },
                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                    label = "browseSubtitle",
                ) { line ->
                    Text(line, color = NikonLinkTheme.colors.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (viewMode == BrowseView.CAMERA && connected && visible.isNotEmpty()) {
                TextButton(onClick = { selection = visible.map { it.key }.toSet() }) {
                    Text("全选", color = PaperDim, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.width(4.dp))
            GlassIconButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = "刷新",
                onClick = {
                    if (filter == LibraryFilter.MARKED) repo.refreshTransferQueue() else repo.refreshLibrary()
                },
                enabled = viewMode == BrowseView.CAMERA && connected && !busy && !queueBusy,
                loading = busy,
                tint = if (connected) Paper else PaperDim,
            )
        }

        // Camera card / local album switch
        Box(Modifier.padding(horizontal = 20.dp).padding(top = 10.dp)) {
            IosSegmentedControl(
                options = BrowseView.entries.map { it.label },
                selectedIndex = BrowseView.entries.indexOf(viewMode),
                onSelect = {
                    viewMode = BrowseView.entries[it]
                    selection = emptySet()
                },
            )
        }

        if (viewMode == BrowseView.CAMERA) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                FilterMenuChip(
                    text = "分类：${filter.label}",
                    active = filter != LibraryFilter.ALL,
                    onClick = { filterMenu = true },
                )
                DropdownMenu(
                    expanded = filterMenu,
                    onDismissRequest = { filterMenu = false },
                    containerColor = InkRaised,
                ) {
                    LibraryFilter.entries.forEach { f ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    f.label,
                                    color = if (filter == f) NikonYellow else Paper,
                                    fontSize = 13.sp,
                                    fontWeight = if (filter == f) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            trailingIcon = if (filter == f) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, tint = NikonYellow) }
                            } else null,
                            onClick = {
                                filter = f
                                filterMenu = false
                            },
                        )
                    }
                }
            }
            Box {
                FilterMenuChip(
                    text = "时间：${timeFilter.label}",
                    active = timeFilter != LibraryTimeFilter.ALL,
                    onClick = { timeMenu = true },
                )
                DropdownMenu(
                    expanded = timeMenu,
                    onDismissRequest = { timeMenu = false },
                    containerColor = InkRaised,
                ) {
                    LibraryTimeFilter.entries.forEach { t ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    t.label,
                                    color = if (timeFilter == t) NikonYellow else Paper,
                                    fontSize = 13.sp,
                                    fontWeight = if (timeFilter == t) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            trailingIcon = if (timeFilter == t) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, tint = NikonYellow) }
                            } else null,
                            onClick = {
                                timeFilter = t
                                timeMenu = false
                            },
                        )
                    }
                }
            }
            if (filter != LibraryFilter.ALL || timeFilter != LibraryTimeFilter.ALL) {
                TextButton(
                    onClick = {
                        filter = LibraryFilter.ALL
                        timeFilter = LibraryTimeFilter.ALL
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) { Text("重置", color = PaperDim, fontSize = 11.sp) }
            }
        }
        }

        Box(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = viewMode,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(130)) },
                label = "browseView",
            ) { mode ->
            if (mode == BrowseView.LOCAL) {
                LocalGallery(
                    Modifier.fillMaxSize(),
                    refreshKey = localRefresh,
                    onOpenFilter = onFilterImage,
                    initialOpenUri = localOpenUri,
                    onInitialOpenConsumed = { localOpenUri = null },
                )
            } else if (!connected) {
                EmptyState("先连接相机", "连接成功后，这里会显示存储卡里的照片、视频与 RAW。")
            } else if (visible.isEmpty() && busy) {
                SkeletonGrid()
            } else if (visible.isEmpty() && !busy) {
                if (filter == LibraryFilter.MARKED) {
                    EmptyState(
                        if (queueSupported) "相机上没有标记" else "这台相机不支持标记队列",
                        if (queueSupported) {
                            "在相机上按 i 键（或回放菜单）选择「发送到智能设备」，再回来点右上角刷新。"
                        } else {
                            "改用「全部」手动挑选，或在设置里打开自动拉取。"
                        },
                    )
                } else {
                    EmptyState("没有可下载的文件", "换个筛选条件，或在相机上拍一张再刷新。")
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 130.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(visible, key = { it.key }) { item ->
                        ThumbCell(
                            item = item,
                            store = thumbs,
                            selected = item.key in selection,
                            imported = item.key in importedKeys,
                            downloading = item.files.any { it.handle in transferHandles },
                            load = {
                                repo.thumbnail(item.primary.handle)
                                    ?: if (item.primary.kind == FileKind.MOVIE && repo.isImported(item.primary)) {
                                        repo.videoPoster(item.primary.name)
                                    } else null
                            },
                            enabled = !busy && !deleting,
                            onClick = {
                                if (selection.isNotEmpty()) {
                                    selection = if (item.key in selection) selection - item.key else selection + item.key
                                } else {
                                    val idx = visible.indexOf(item)
                                    if (idx >= 0) {
                                        viewerEntries.value = makeViewerEntries()
                                        CameraViewerHost.request.value = CameraViewerRequest(
                                            entriesState = viewerEntries,
                                            startIndex = idx,
                                            onClose = { CameraViewerHost.request.value = null },
                                            onDownload = { entry ->
                                                repo.download(entry.files)
                                                android.widget.Toast.makeText(context, "已加入下载队列", android.widget.Toast.LENGTH_SHORT).show()
                                            },
                                            onOpenFilter = { entry ->
                                                scope.launch {
                                                    val target = entry.files.firstOrNull { it.kind == FileKind.JPEG } ?: entry.files.first()
                                                    var uri = repo.imageUriFor(target)
                                                    if (uri == null) {
                                                        // RAW-only / NEF without JPG sibling: use the embedded preview.
                                                        uri = entry.files.firstOrNull { it.kind == FileKind.RAW }?.let { repo.filterImageUriFor(it) }
                                                    }
                                                    if (uri == null) {
                                                        android.widget.Toast.makeText(context, "请先下载照片到本机", android.widget.Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        CameraViewerHost.request.value = null
                                                        onFilterImage(uri)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                            },
                            onLongClick = {
                                if (!busy && !deleting) {
                                    selection = if (item.key in selection) selection - item.key else selection + item.key
                                }
                            },
                            // With Nikon Imaging Cloud disabled only videos keep their
                            // corner button; the photo palette entry is hidden too.
                            onPlay = if (item.key in importedKeys && !busy &&
                                (cloudEnabled || item.primary.kind == FileKind.MOVIE)
                            ) {
                                {
                                    if (item.primary.kind == FileKind.MOVIE) {
                                        scope.launch {
                                            if (!repo.openMedia(item.primary)) {
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "找不到本地文件，请先下载",
                                                    android.widget.Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                    } else {
                                        // A RAW-only shot downloaded as a compressed JPG has no
                                        // JPEG sibling on the card, so fall back to its own
                                        // local share copy (DSC_0001.NEF → DSC_0001.JPG).
                                        scope.launch {
                                            val target = item.files.firstOrNull { it.kind == FileKind.JPEG }
                                                ?: item.primary
                                            var uri = repo.imageUriFor(target)
                                            if (uri == null) {
                                                // RAW-only (or NEF downloaded without a JPG sibling):
                                                // extract the camera-embedded JPEG preview from the NEF.
                                                uri = item.files.firstOrNull { it.kind == FileKind.RAW }
                                                    ?.let { repo.filterImageUriFor(it) }
                                            }
                                            if (uri == null) {
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "请先下载照片到本机",
                                                    android.widget.Toast.LENGTH_SHORT,
                                                ).show()
                                            } else onFilterImage(uri)
                                        }
                                    }
                                }
                            } else null,
                        )
                    }

                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (hasMore) {
                                TextButton(onClick = { repo.loadMore() }, enabled = !busy) {
                                    Text(if (busy) "加载中…" else "加载更多", color = NikonYellow, fontSize = 13.sp)
                                }
                            } else if (visible.isNotEmpty()) {
                                Text("已经是全部文件", color = PaperDim, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .zIndex(2f)
                    .padding(bottom = if (selection.isNotEmpty()) 106.dp else 8.dp),
            ) {
                TransferStatusArea(repo)
                DeleteStatusHost(repo)
            }

            if (selection.isNotEmpty()) {
                SelectionBar(
                    modifier = Modifier.align(Alignment.BottomCenter),
                    count = selection.size,
                    bytes = selectedItems.sumOf { it.size },
                    quality = transferQuality,
                    onQuality = { repo.settings.setTransferQuality(it) },
                    onClear = { selection = emptySet() },
                    enabled = !busy && !deleting,
                    onDownload = {
                        repo.download(selectedItems.flatMap { it.files })
                        selection = emptySet()
                    },
                    onDelete = {
                        pendingDelete = selectedItems.flatMap { it.files }
                    },
                )
            }


            pendingDelete?.let { files ->
                AlertDialog(
                    onDismissRequest = { pendingDelete = null },
                    containerColor = InkRaised,
                    title = {
                        Text(
                            "从相机删除 ${files.size} 个文件？",
                            color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            files.take(8).chunked(2).forEach { pair ->
                                Row(Modifier.fillMaxWidth()) {
                                    pair.forEach { file ->
                                        Text(
                                            file.name,
                                            color = PaperDim, fontSize = 12.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                            if (files.size > 8) {
                                Text("等 ${files.size} 个文件", color = PaperDim, fontSize = 11.sp)
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            repo.deleteFromCamera(files, repo.settings.deleteLocalCopies.value)
                            selection = emptySet()
                            pendingDelete = null
                        }) {
                            Text("删除", color = Ember, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDelete = null }) {
                            Text("取消", color = PaperDim)
                        }
                    },
                )
            }
        }

    }
}

@Composable
private fun SkeletonGrid() {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 130.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        userScrollEnabled = false,
    ) {
        items(9) {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(endfieldCut(7.dp))
                        .background(InkCard),
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth(0.6f)
                        .height(8.dp)
                        .clip(androidx.compose.ui.graphics.RectangleShape)
                        .background(InkCard),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThumbCell(
    item: LibraryItem,
    store: ThumbStore,
    selected: Boolean,
    imported: Boolean,
    downloading: Boolean = false,
    load: suspend () -> ByteArray?,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onPlay: (() -> Unit)? = null,
) {
    val bitmap = store.state(item.primary.handle).value

    // Re-runs when the entry was never attempted (null + no record) or when it was
    // evicted from the bounded cache; failures are recorded so they do not loop.
    LaunchedEffect(item.primary.handle, bitmap == null) {
        if (bitmap == null) {
            val bytes = load()
            val decoded = bytes?.let {
                // JPEG decoding is CPU-bound; keep it off the UI dispatcher so
                // scrolling/refreshing a large grid does not freeze the page.
                withContext(Dispatchers.Default) {
                    com.achooluv.nikonlink.util.BitmapDecoding.sampledBytes(
                        it, 360, android.graphics.Bitmap.Config.RGB_565,
                    )
                }
            }
            if (decoded != null) store.put(item.primary.handle, decoded) else store.markEmpty(item.primary.handle)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(endfieldCut(7.dp))
                .background(InkCard)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) NikonYellow else Color.White.copy(alpha = 0.06f),
                    shape = endfieldCut(7.dp),
                )
                .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        item.primary.extension.ifBlank { "IMG" },
                        color = PaperDim,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Only a tiny format tag (RAW / JPG / MOV) sits on the thumbnail;
            // size lives inside the viewer and the filename sits below the image.
            Box(Modifier.align(Alignment.TopStart).padding(5.dp)) {
                Badge(item.badge, filled = selected)
            }
            if (imported) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(15.dp)
                        .background(Color(0xCC0B0B0C), CircleShape)
                        .border(1.dp, Mint.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = "已下载",
                        tint = Mint,
                        modifier = Modifier.size(9.dp),
                    )
                }
            } else if (downloading) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(15.dp)
                        .background(Color(0xCC0B0B0C), CircleShape)
                        .border(1.dp, NikonYellow.copy(alpha = 0.7f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(9.dp),
                        strokeWidth = 1.2.dp,
                        color = NikonYellow,
                    )
                }
            }

            if (onPlay != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                        .clickable { onPlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (item.primary.kind == FileKind.MOVIE) Icons.Rounded.PlayArrow else Icons.Rounded.Palette,
                        contentDescription = if (item.primary.kind == FileKind.MOVIE) "播放视频" else "套用滤镜",
                        tint = NikonYellow,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            item.name,
            color = if (selected) NikonYellow else Paper.copy(alpha = 0.86f),
            fontSize = 11.sp,
            lineHeight = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        )
    }
}
@Composable
private fun SelectionBar(
    modifier: Modifier = Modifier,
    count: Int,
    bytes: Long,
    quality: TransferQuality,
    onQuality: (TransferQuality) -> Unit,
    onClear: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    enabled: Boolean = true,
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        shape = RoundedCornerShape(26.dp),
        color = Color(0xF21C1C1E),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        shadowElevation = 12.dp,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("$count 项", color = Paper, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(
                    "共 ${formatBytes(bytes)}",
                    color = PaperDim,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Quality picker: 原图 / 相机 2MP (~800KB) / 小图 JPG (recompressed, small)
            var qualityMenu by remember { mutableStateOf(false) }
            Box {
                Row(
                    Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(Color(0x24FFFFFF))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(15.dp))
                        .clickable(enabled = enabled) { qualityMenu = true }
                        .padding(start = 9.dp, end = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        quality.label,
                        color = Paper,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        Icons.Rounded.ExpandMore,
                        contentDescription = "选择画质",
                        tint = PaperDim,
                        modifier = Modifier.size(13.dp),
                    )
                }
                DropdownMenu(
                    expanded = qualityMenu,
                    onDismissRequest = { qualityMenu = false },
                    containerColor = InkRaised,
                ) {
                    TransferQuality.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    when (option) {
                                        TransferQuality.ORIGINAL -> "原图"
                                        TransferQuality.CAMERA_2MP -> "相机 2MP · 约 800KB"
                                        TransferQuality.COMPRESSED -> "小图 JPG · 100–400KB"
                                    },
                                    color = if (option == quality) NikonYellow else Paper,
                                    fontSize = 12.sp,
                                    fontWeight = if (option == quality) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                qualityMenu = false
                                onQuality(option)
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier
                    .size(28.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .clickable(enabled = enabled, onClick = onClear),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "清空选择", tint = PaperDim, modifier = Modifier.size(15.dp))
            }
            Box(
                Modifier
                    .size(30.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .clickable(enabled = enabled, onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = Ember, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(4.dp))
            Row(
                Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (enabled) NikonYellow else NikonYellow.copy(alpha = 0.4f))
                    .clickable(enabled = enabled, onClick = onDownload)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, tint = Color.Black, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(3.dp))
                Text("下载", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun CompactQuality(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) NikonYellow else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Color.Black else Color.White.copy(alpha = 0.8f),
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}
@Composable
private fun DeleteStatusHost(repo: NikonLinkRepository) {
    val state by repo.deleteState.collectAsStateWithLifecycle()
    DeleteStatusArea(state) { repo.clearDeleteState() }
}

@Composable
private fun DeleteStatusArea(
    state: NikonLinkRepository.DeleteState,
    onClose: () -> Unit,
) {
    if (!state.active && state.message == null) return
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(InkCard, endfieldCut(7.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.active) "正在删除" else "删除完成",
                color = Paper, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (state.total > 0) "${state.done}/${state.total}" else "",
                color = PaperDim, fontSize = 11.sp,
            )
            if (!state.active) {
                TextButton(onClick = onClose) { Text("关闭", color = PaperDim, fontSize = 12.sp) }
            }
        }
        if (state.active && state.currentName.isNotBlank()) {
            Text(state.currentName, color = PaperDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        if (state.active) {
            ThinProgress(if (state.total > 0) state.done.toFloat() / state.total else 0f)
        } else {
            Text(
                state.message.orEmpty(),
                color = if (state.failed > 0) Ember else Mint,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun TransferStatusArea(repo: NikonLinkRepository) {
    val progress by repo.progress.collectAsStateWithLifecycle()
    val failed by repo.failedFiles.collectAsStateWithLifecycle()
    val lastUri by repo.lastUri.collectAsStateWithLifecycle()

    if (progress.active) {
        DownloadBanner(
            name = progress.fileName,
            fraction = progress.totalFraction,
            speed = progress.speed,
            eta = formatEta(progress.totalSize - progress.totalBytes, progress.speed),
            index = progress.index,
            count = progress.count,
            onCancel = { repo.cancelDownloads() },
        )
    } else if (progress.message != null && (progress.doneCount > 0 || failed.isNotEmpty())) {
        TransferResultBar(
            message = progress.message ?: "",
            done = progress.doneCount,
            total = progress.doneCount + progress.failedCount,
            failed = failed.size,
            galleryUri = lastUri,
            onRetry = { repo.retryFailed() },
            onDismiss = { repo.clearTransferResult() },
        )
    }
}

@Composable
private fun DownloadBanner(
    name: String,
    fraction: Float,
    speed: Long,
    eta: String,
    index: Int,
    count: Int,
    onCancel: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(InkCard, endfieldCut(7.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "正在下载",
                color = Paper, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text("$index / $count", color = PaperDim, fontSize = 11.sp)
            TextButton(onClick = onCancel) { Text("取消", color = PaperDim, fontSize = 12.sp) }
        }
        if (name.isNotBlank()) {
            Text(name, color = PaperDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        ThinProgress(fraction)
        Spacer(Modifier.height(4.dp))
        Text(
            buildString {
                append("${(fraction * 100).toInt()}% · ${formatSpeed(speed)}")
                if (eta.isNotBlank()) append(" · 剩余 $eta")
            },
            color = NikonLinkTheme.colors.dim,
            fontSize = 10.5.sp,
        )
    }
}

@Composable
private fun TransferResultBar(
    message: String,
    done: Int,
    total: Int,
    failed: Int,
    galleryUri: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(InkCard, endfieldCut(7.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "下载完成",
                color = Paper, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (total > 0) Text("$done/$total", color = PaperDim, fontSize = 11.sp)
            TextButton(onClick = onDismiss) { Text("关闭", color = PaperDim, fontSize = 12.sp) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                message,
                color = if (failed > 0) Ember else Mint,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (galleryUri != null) {
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(galleryUri),
                                ),
                            )
                        }
                    },
                ) {
                    Text("打开相册", color = NikonYellow, fontSize = 12.sp)
                }
            }
            if (failed > 0) {
                TextButton(onClick = onRetry) {
                    Text("重试失败项", color = Mint, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun EmptyState(title: String, body: String) {
    Column(
        Modifier.fillMaxSize().padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = Paper, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(body, color = PaperDim, fontSize = 12.sp, lineHeight = 18.sp)
    }
}



@Composable
private fun FilterMenuChip(text: String, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .height(32.dp)
            .clip(endfieldCut(7.dp))
            .background(if (active) NikonYellow else Ink)
            .border(1.dp, if (active) NikonYellow else InkLine, endfieldCut(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = if (active) Ink else PaperDim,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
        )
        Spacer(Modifier.size(4.dp))
        Icon(
            Icons.Rounded.ExpandMore,
            contentDescription = null,
            tint = if (active) Ink else PaperDim,
            modifier = Modifier.size(16.dp),
        )
    }
}
