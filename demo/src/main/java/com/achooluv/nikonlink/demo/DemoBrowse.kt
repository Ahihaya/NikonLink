package com.achooluv.nikonlink.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val cameraItems = listOf(
    "_AHI1231.NEF" to "RAW",
    "_AHI1232.NEF" to "RAW",
    "_AHI1233.JPG" to "JPG",
    "_AHI1230.NEF" to "RAW",
    "_AHI1229.JPG" to "JPG",
    "_AHI1228.NEF" to "RAW",
    "_AHI1227.JPG" to "JPG",
    "_AHI1226.NEF" to "RAW",
    "_AHI1225.JPG" to "JPG",
)

private val localItems = listOf(
    "_AHI1228_2MP.jpg",
    "_AHI1229_2MP.jpg",
    "_AHI1230_2MP.jpg",
    "_AHI1231_2MP.jpg",
    "_AHI1232_2MP.jpg",
)

@Composable
fun BrowsePage(local: Boolean, onLocal: (Boolean) -> Unit, onOpen: (ViewerState) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            ScreenTitle(
                "浏览",
                if (local) "本机相册 · 蓝牙接收与已导入照片" else "${cameraItems.size} 个文件 · 点击查看大图，长按多选",
            )
            Spacer(Modifier.height(10.dp))
            Segment(listOf("相机卡", "本机"), if (local) 1 else 0, onSelect = { onLocal(it == 1) })
            Spacer(Modifier.height(12.dp))
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (!local) {
                itemsIndexed(cameraItems) { index, (name, badge) ->
                    GridTile(name, badge) {
                        onOpen(ViewerState("browse-0${index + 1}.jpg", name, "${index + 1} / ${cameraItems.size} · 相机卡"))
                    }
                }
            } else {
                itemsIndexed(localItems) { index, name ->
                    GridTile(name, null) {
                        onOpen(ViewerState("recent-0${index + 1}.jpg", name, "5 / 50 · 529 KB · 已接收"))
                    }
                }
            }
        }
    }
}

@Composable
private fun GridTile(name: String, badge: String?, onClick: () -> Unit) {
    val asset = when {
        name.contains("_2MP") -> "recent-0${localItems.indexOf(name) + 1}.jpg"
        else -> "browse-0${cameraItems.indexOfFirst { it.first == name } + 1}.jpg"
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(InkCard)
                .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(10.dp)),
        ) {
            DemoImage(asset, Modifier.fillMaxSize())
            if (badge != null) {
                Box(Modifier.align(Alignment.TopStart).padding(5.dp)) { FormatBadge(badge) }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            name,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/** Local-gallery photo viewer: top chrome + fit image + bottom rotate / 云创 bar. */
@Composable
fun ViewerPage(state: ViewerState, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        DemoImage(state.asset, Modifier.fillMaxSize(), ContentScale.Fit)

        Row(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xE6000000), Color(0x00000000))))
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White)
            }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    state.name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(state.detail, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 1)
            }
            IconButton(onClick = {}) {
                Icon(Icons.Rounded.Share, contentDescription = "分享", tint = Color.White)
            }
            IconButton(onClick = {}) {
                Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = Ember)
            }
        }

        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0x00000000), Color(0xCC000000), Color(0xF2000000))))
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
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.RotateRight, contentDescription = "旋转", tint = Color.White, modifier = Modifier.size(21.dp))
            }
            Row(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0x38FFFFFF))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp)),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Palette, contentDescription = null, tint = Yellow, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("云创", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
