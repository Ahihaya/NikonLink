package com.achooluv.nikonlink.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.achooluv.nikonlink.cloud.CloudCache
import com.achooluv.nikonlink.cloud.CloudCatalog
import com.achooluv.nikonlink.cloud.CloudRecipe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class CloudSort(val label: String) { DATE("最新"), AUTHOR("作者"), NAME("名称"), FAVORITE("收藏") }

/** Survives tab switches so covers, scroll and favourites do not flash. */
internal object CloudUiCache {
    val covers = mutableStateMapOf<String, Bitmap>()
    val favorites = mutableStateOf<List<String>>(emptyList())

    fun toggleFavorite(context: android.content.Context, id: String) {
        val current = favorites.value
        val updated = if (id in current) current - id else listOf(id) + current
        favorites.value = updated
        CloudCatalog.saveFavoriteOrder(context, updated)
    }
}

@Composable
fun CloudScreen(onTry: (CloudRecipe) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var recipes by remember { mutableStateOf(CloudCache.recipes ?: emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(CloudSort.DATE) }
    val covers = CloudUiCache.covers
    val favorites by CloudUiCache.favorites
    LaunchedEffect(Unit) {
        CloudUiCache.favorites.value = CloudCatalog.loadFavoriteOrder(context)
    }
    fun toggleFavorite(id: String) {
        CloudUiCache.toggleFavorite(context, id)
    }

    LaunchedEffect(Unit) {
        if (recipes.isEmpty()) {
            CloudCatalog.loadCached(context)?.let { recipes = it }
        }
    }

    fun refresh() {
        if (loading) return
        loading = true
        error = null
        scope.launch {
            try {
                recipes = CloudCatalog.refresh(context)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                error = e.message ?: "更新失败"
            } finally {
                loading = false
            }
        }
    }

    val visible = remember(recipes, query, sort, favorites) {
        val filtered = if (query.isBlank()) recipes else recipes.filter {
            // Keep matching the original full name so searching by author or by
            // the old "name by author" string still works.
            it.name.contains(query, true) ||
                it.displayName.contains(query, true) ||
                it.author.contains(query, true)
        }
        when (sort) {
            CloudSort.DATE -> filtered.sortedByDescending { it.date }
            CloudSort.AUTHOR -> filtered.sortedBy { it.author.lowercase() }
            CloudSort.NAME -> filtered.sortedBy { it.displayName.lowercase() }
            CloudSort.FAVORITE -> filtered
                .filter { it.id in favorites }
                .sortedBy { favorites.indexOf(it.id) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "云创",
                    color = Paper,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    if (loading) "正在获取滤镜目录…" else "${recipes.size} 个官方滤镜 · 实时预览",
                    color = NikonLinkTheme.colors.dim,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = "刷新",
                onClick = { refresh() },
                enabled = !loading,
                loading = loading,
                tint = Paper,
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CloudSort.entries.forEach { s ->
                    val active = sort == s
                    val bg by androidx.compose.animation.animateColorAsState(
                        targetValue = if (active) NikonYellow else Color(0x24FFFFFF),
                        animationSpec = androidx.compose.animation.core.tween(180),
                        label = "sortBg",
                    )
                    Box(
                        Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(bg)
                            .border(
                                1.dp,
                                if (active) Color.Transparent else Color.White.copy(alpha = 0.10f),
                                RoundedCornerShape(16.dp),
                            )
                            .clickable { sort = s }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            s.label,
                            color = if (active) Color.Black else Color.White.copy(alpha = 0.82f),
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.size(8.dp))
            Row(
                Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(Color(0x1FFFFFFF))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(17.dp))
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = PaperDim, modifier = Modifier.size(15.dp))
                Spacer(Modifier.size(6.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("搜索", color = PaperDim, fontSize = 12.sp)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Paper, fontSize = 12.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        error?.let { Text(it, color = Ember, fontSize = 13.sp, modifier = Modifier.padding(20.dp)) }

        if (visible.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        loading -> ""
                        recipes.isEmpty() -> "点右上角刷新，获取滤镜目录"
                        sort == CloudSort.FAVORITE && favorites.isEmpty() -> "还没有收藏，点封面右上角 ♡ 添加"
                        sort == CloudSort.FAVORITE -> "没有匹配的收藏"
                        else -> "没有匹配的滤镜"
                    },
                    color = PaperDim, fontSize = 14.sp,
                )
            }
        } else {
            val state = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            LaunchedEffect(sort, query) {
                if (visible.isNotEmpty()) state.scrollToItem(0)
            }
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
                state = state,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 140.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                items(
                    count = visible.size,
                    key = { index -> visible[index].id },
                ) { index ->
                    val recipe = visible[index]
                    val cover by remember(recipe.id) { derivedStateOf { covers[recipe.id] } }
                    CloudCard(
                        recipe = recipe,
                        cover = cover,
                        favorite = recipe.id in favorites,
                        onClick = { onTry(recipe) },
                        onFavorite = { toggleFavorite(recipe.id) },
                    )
                    LaunchedEffect(recipe.id, cover == null) {
                        if (cover != null) return@LaunchedEffect
                        repeat(3) {
                            val loaded = CloudCatalog.loadCover(context, recipe)
                            if (loaded != null) {
                                covers[recipe.id] = loaded
                                if (covers.size > 36) {
                                    val visibleIds = visible.mapTo(HashSet()) { r -> r.id }
                                    covers.keys.firstOrNull { key -> key !in visibleIds }?.let { key -> covers.remove(key) }
                                }
                                return@LaunchedEffect
                            }
                            delay(1200)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudCard(
    recipe: CloudRecipe,
    cover: Bitmap?,
    favorite: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1C1C1E)),
        ) {
            if (cover != null) {
                Image(
                    bitmap = cover.asImageBitmap(),
                    contentDescription = recipe.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    Icons.Rounded.Palette,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.18f),
                    modifier = Modifier.size(40.dp).align(Alignment.Center),
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .size(30.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color(0x99202020))
                    .clickable(onClick = onFavorite),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "收藏",
                    tint = if (favorite) NikonYellow else Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            recipe.displayName,
            color = Paper,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            recipe.author,
            color = PaperDim,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}