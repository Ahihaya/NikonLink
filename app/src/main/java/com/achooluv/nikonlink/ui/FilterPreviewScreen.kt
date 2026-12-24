package com.achooluv.nikonlink.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.achooluv.nikonlink.Diagnostics
import com.achooluv.nikonlink.cloud.CloudCatalog
import com.achooluv.nikonlink.cloud.CloudRecipe
import com.achooluv.nikonlink.cloud.RecipeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val GROUP_COLUMNS = 4
private const val GROUP_ROWS = 2
private const val GROUP_SIZE = GROUP_COLUMNS * GROUP_ROWS

private val PARAM_LABELS = listOf(
    "baseName" to "基础风格",
    "contrast" to "对比度",
    "highlight" to "高光",
    "shadow" to "阴影",
    "whiteLevel" to "白色阶",
    "blackLevel" to "黑色阶",
    "saturation" to "饱和度",
    "clarity" to "清晰度",
    "sharpening" to "锐化",
    "middleRangeSharp" to "中间锐化",
    "quickSharp" to "快速锐化",
)

/** Full-screen filter preview for one already-downloaded photo. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FilterPreviewScreen(
    imageUri: android.net.Uri,
    favoritesOnly: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var catalog by remember { mutableStateOf<List<CloudRecipe>?>(null) }
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var showOriginal by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var paramsError by remember { mutableStateOf<String?>(null) }
    var currentParams by remember { mutableStateOf<Map<String, String>?>(null) }
    var mainImage by remember { mutableStateOf<Bitmap?>(null) }
    var thumbSource by remember { mutableStateOf<Bitmap?>(null) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var showParams by remember { mutableStateOf(false) }

    val favorites by CloudUiCache.favorites
    val paramsCache = remember { mutableStateMapOf<String, Map<String, String>>() }
    val thumbCache = remember { mutableStateMapOf<String, Bitmap>() }
    // A new filter tap cancels its predecessor, but a CPU-bound render already
    // inside apply() cannot be interrupted; serialise them so rapid taps do not
    // pile up full-resolution bitmaps.
    val mainRenderLock = remember { Mutex() }

    // Favourites come first (in the order they were starred), then the rest by date;
    // the search box filters over name / display name / author.
    val filters = remember(catalog, favorites, favoritesOnly, query) {
        val all = catalog.orEmpty()
        val favs = favorites.mapNotNull { id -> all.firstOrNull { it.id == id } }
        val base = if (favoritesOnly) {
            favs
        } else {
            favs + all.sortedByDescending { it.date }.filter { r -> favorites.none { it == r.id } }
        }
        val q = query.trim()
        if (q.isEmpty()) {
            base
        } else {
            base.filter {
                it.name.contains(q, true) || it.displayName.contains(q, true) || it.author.contains(q, true)
            }
        }
    }
    val index = filters.indexOfFirst { it.id == selectedId }.let { if (it < 0) 0 else it }
    val current = filters.getOrNull(index)
    val pageCount = ((filters.size + GROUP_SIZE - 1) / GROUP_SIZE).coerceAtLeast(1)
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { pageCount })

    LaunchedEffect(Unit) {
        val favoriteOrder = CloudCatalog.loadFavoriteOrder(context)
        CloudUiCache.favorites.value = favoriteOrder
        catalog = CloudCatalog.loadCached(context).orEmpty()
        val image = RecipeFilter.decode(context, imageUri, 1800)
        source = image
        if (image == null) {
            loadError = "图片读取失败，可能已被移动或删除"
        }
    }

    // Keep the selection valid while favourites reorder or the search text changes.
    LaunchedEffect(filters) {
        if (filters.isEmpty()) {
            selectedId = null
        } else if (filters.none { it.id == selectedId }) {
            selectedId = filters.first().id
        }
    }
    // Follow the selected filter's page; when a search shrinks the list, clamp back.
    LaunchedEffect(index, pageCount) {
        val target = (index / GROUP_SIZE).coerceIn(0, pageCount - 1)
        if (pagerState.currentPage != target) pagerState.animateScrollToPage(target)
    }

    LaunchedEffect(source) {
        val src = source
        thumbSource = if (src == null) null else RecipeFilter.decode(context, imageUri, 240)
    }

    suspend fun persistParams(recipe: CloudRecipe, params: Map<String, String>) {
        try {
            CloudCatalog.updateParams(context, recipe, params)
        } catch (e: Exception) {
            Diagnostics.log("滤镜参数缓存写入失败：${e.message}")
        }
    }

    suspend fun paramsFor(recipe: CloudRecipe, persist: Boolean = true): Map<String, String> {
        if (recipe.params.isNotEmpty()) return recipe.params
        paramsCache[recipe.id]?.let { cached ->
            if (persist) persistParams(recipe, cached)
            return cached
        }
        val fetched = CloudCatalog.fetchParams(recipe.id)
        if (fetched.isNotEmpty()) {
            paramsCache[recipe.id] = fetched
            if (persist) persistParams(recipe, fetched)
        }
        return fetched
    }

    LaunchedEffect(current?.id, filters.size) {
        val recipe = current
        currentParams = null
        paramsError = null
        if (recipe == null) return@LaunchedEffect
        try {
            val params = paramsFor(recipe)
            if (params.isEmpty()) {
                paramsError = "这个滤镜没有可用的参数"
            } else {
                currentParams = params
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            paramsError = "滤镜参数加载失败，请检查网络后重试"
        }
    }

    LaunchedEffect(current?.id, currentParams, source) {
        val recipe = current
        val src = source
        val params = currentParams
        if (recipe == null || src == null || params == null) {
            mainImage = null
            return@LaunchedEffect
        }
        mainImage = null
        val rendered = withContext(Dispatchers.Default) {
            mainRenderLock.withLock {
                ensureActive()
                RecipeFilter.apply(src, params)
            }
        }
        ensureActive()
        mainImage = rendered
    }

    LaunchedEffect(pagerState.currentPage, filters, thumbSource) {
        val thumb = thumbSource ?: return@LaunchedEffect
        val page = pagerState.currentPage
        val start = page * GROUP_SIZE
        val end = minOf(filters.size, start + GROUP_SIZE)
        val missing = (start until end).filter { i -> !thumbCache.containsKey(filters[i].id) }
        // Fetch one page's parameters together; doing eight detail requests in
        // sequence made the second row of thumbnails look permanently blank.
        val paramsByIndex = coroutineScope {
            missing.map { i ->
                async {
                    ensureActive()
                    i to try {
                        paramsFor(filters[i], persist = false)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        emptyMap()
                    }
                }
            }.map { it.await() }.toMap()
        }
        for (i in missing) {
            val recipe = filters[i]
            val params = paramsByIndex[i].orEmpty()
            if (params.isEmpty()) continue
            val bitmap = withContext(Dispatchers.Default) { RecipeFilter.apply(thumb, params) }
            thumbCache[recipe.id] = bitmap
        }
        val keepStart = ((page - 1).coerceAtLeast(0)) * GROUP_SIZE
        val keepEnd = minOf(filters.size, ((page + 2) * GROUP_SIZE))
        val keep = filters.subList(keepStart, keepEnd).mapTo(HashSet()) { it.id }
        thumbCache.keys.filter { it !in keep }.forEach { thumbCache.remove(it) }
    }

    fun toggleFavorite() {
        val recipe = current ?: return
        CloudUiCache.toggleFavorite(context, recipe.id)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    current?.displayName ?: if (favoritesOnly) "仅收藏滤镜" else "选择滤镜",
                    color = Paper,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (current != null && filters.isNotEmpty()) {
                        "${index + 1}/${filters.size} · ${current.author}"
                    } else {
                        "左右滑动切换滤镜组"
                    },
                    color = PaperDim,
                    fontSize = 11.sp,
                )
            }
            if (current != null) {
                IconButton(onClick = { toggleFavorite() }) {
                    Icon(
                        if (current.id in favorites) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (current.id in favorites) "取消收藏" else "收藏",
                        tint = if (current.id in favorites) NikonYellow else PaperDim,
                    )
                }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Paper)
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .aspectRatio(3f / 2f)
                .clip(endfieldCut(7.dp))
                .background(InkCard),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loadError != null -> Text(
                    loadError!!,
                    color = PaperDim,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(24.dp),
                    textAlign = TextAlign.Center,
                )
                source == null || catalog == null -> CircularProgressIndicator(color = NikonYellow)
                filters.isEmpty() -> Text(
                    when {
                        favoritesOnly -> "还没有收藏滤镜，去云创页收藏后再来"
                        query.isNotBlank() -> "没有匹配「${query.trim()}」的滤镜"
                        else -> "请先在云创页刷新滤镜"
                    },
                    color = PaperDim,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(24.dp),
                    textAlign = TextAlign.Center,
                )
                paramsError != null -> Text(
                    paramsError!!,
                    color = PaperDim,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(24.dp),
                    textAlign = TextAlign.Center,
                )
                else -> {
                    val shown = if (showOriginal) source else mainImage
                    if (shown != null) {
                        Image(
                            bitmap = remember(shown) { shown.asImageBitmap() },
                            contentDescription = current?.displayName,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        CircularProgressIndicator(color = NikonYellow)
                    }
                }
            }
        }

        if (source != null && loadError == null) {
            // Search: favourites are listed first, then the rest of the catalog.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0x1FFFFFFF))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = PaperDim, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text("搜索滤镜 / 作者", color = PaperDim, fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Paper, fontSize = 13.sp),
                            cursorBrush = SolidColor(NikonYellow),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空搜索", tint = PaperDim, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }

            if (filters.isNotEmpty()) {
                FilterGroupPager(
                    filters = filters,
                    selectedIndex = index,
                    thumbCache = thumbCache,
                    pagerState = pagerState,
                    pageCount = pageCount,
                    onSelect = { selected -> selectedId = filters.getOrNull(selected)?.id },
                )
            }

            Spacer(Modifier.weight(1f))

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // "当前参数" lives behind this icon now, leaving room for the filter tiles.
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(InkCard)
                        .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
                        .clickable { showParams = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Tune,
                        contentDescription = "当前参数",
                        tint = if (paramsError != null) Ember else Paper,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(endfieldCut(7.dp))
                        .background(InkCard)
                        .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                showOriginal = true
                                tryAwaitRelease()
                                showOriginal = false
                            })
                        },
                    contentAlignment = Alignment.Center,
                ) { Text("按住对比原图", color = PaperDim, fontSize = 12.sp) }
                Button(
                    onClick = {
                        val recipe = current ?: return@Button
                        val params = currentParams ?: return@Button
                        val src = source ?: return@Button
                        saving = true
                        scope.launch {
                            try {
                                val full = withContext(Dispatchers.IO) {
                                    RecipeFilter.decode(context, imageUri, 6000)
                                } ?: src
                                val output = withContext(Dispatchers.Default) {
                                    RecipeFilter.apply(full, params)
                                }
                                val name = "NikonLink_" + (recipe.cameraName.ifBlank { recipe.id }) +
                                    "_" + System.currentTimeMillis() + ".jpg"
                                val ok = RecipeFilter.saveToGallery(context, output, name)
                                if (output !== full) output.recycle()
                                if (full !== src) full.recycle()
                                Toast.makeText(
                                    context,
                                    if (ok) "已保存到相册" else "保存失败",
                                    Toast.LENGTH_LONG,
                                ).show()
                            } finally {
                                saving = false
                            }
                        }
                    },
                    enabled = !saving && currentParams != null && paramsError == null,
                    modifier = Modifier.height(44.dp),
                    shape = endfieldCut(7.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NikonYellow,
                        contentColor = Color(0xFF161200),
                    ),
                ) { Text(if (saving) "保存中…" else "保存 JPEG", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            }
            Text(
                "点击切换滤镜 · 收藏的滤镜排在最前",
                color = NikonLinkTheme.colors.dim,
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
    }

    if (showParams) {
        ModalBottomSheet(
            onDismissRequest = { showParams = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = InkRaised,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 30.dp),
            ) {
                Text("当前参数", color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    current?.displayName ?: "",
                    color = PaperDim,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(14.dp))
                when {
                    paramsError != null -> Text(paramsError!!, color = Ember, fontSize = 13.sp)
                    currentParams == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = NikonYellow)
                        Spacer(Modifier.width(8.dp))
                        Text("参数加载中…", color = PaperDim, fontSize = 13.sp)
                    }
                    else -> {
                        val shown = PARAM_LABELS.mapNotNull { (key, label) ->
                            currentParams?.get(key)?.let { raw ->
                                val value = if (raw == "-" || raw.equals("gamma", true)) "默认" else raw
                                label to value
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            shown.forEach { (label, value) ->
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(InkCard)
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("$label ", color = PaperDim, fontSize = 11.sp)
                                    Text(value, color = Paper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterGroupPager(
    filters: List<CloudRecipe>,
    selectedIndex: Int,
    thumbCache: Map<String, Bitmap>,
    pagerState: androidx.compose.foundation.pager.PagerState,
    pageCount: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("滤镜预览", color = NikonYellow, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        Text(
            "左右滑动切换分组 · 第 ${pagerState.currentPage + 1}/$pageCount 组",
            color = PaperDim,
            fontSize = 9.sp,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val tileHeight = ((maxWidth - 18.dp) / 4f) / 1.5f
        HorizontalPager(
            state = pagerState,
            pageSpacing = 0.dp,
            modifier = Modifier.fillMaxWidth().height(tileHeight * 2 + 6.dp),
        ) { page ->
            val start = page * GROUP_SIZE
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (row in 0 until GROUP_ROWS) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (col in 0 until GROUP_COLUMNS) {
                            val i = start + row * GROUP_COLUMNS + col
                            if (i < filters.size) {
                                val recipe = filters[i]
                                FilterTile(
                                    recipe = recipe,
                                    bitmap = thumbCache[recipe.id],
                                    selected = i == selectedIndex,
                                    onClick = { onSelect(i) },
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTile(
    recipe: CloudRecipe,
    bitmap: Bitmap?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = endfieldCut(7.dp)
    Box(
        modifier
            .aspectRatio(1.5f)
            .clip(shape)
            .background(InkCard)
            .then(if (selected) Modifier.border(1.5.dp, NikonYellow, shape) else Modifier)
            .pointerInput(recipe.id) { detectTapGestures { onClick() } },
    ) {
        if (bitmap != null) {
            Image(
                bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                contentDescription = recipe.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(13.dp).align(Alignment.Center),
                strokeWidth = 1.5.dp,
                color = NikonYellow,
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Color(0x66000000))
                .padding(horizontal = 4.dp, vertical = 0.5.dp),
        ) {
            Text(
                recipe.displayName,
                color = if (selected) NikonYellow else Paper,
                fontSize = 7.5.sp,
                lineHeight = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
