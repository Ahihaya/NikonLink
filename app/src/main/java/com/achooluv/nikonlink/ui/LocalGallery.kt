package com.achooluv.nikonlink.ui

import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.widget.Toast
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LocalPhoto(
    val uri: Uri,
    val name: String,
    val size: Long,
    val dateAdded: Long,
)

private fun queryNikonLinkPhotos(context: android.content.Context): List<LocalPhoto> {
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

/**
 * In-app album for pictures already on the phone: Bluetooth-received 2MP JPEGs and
 * Wi-Fi imports saved under Pictures/NikonLink. Works without a camera connection.
 */
@Composable
fun LocalGallery(modifier: Modifier = Modifier, refreshKey: Int = 0) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var photos by remember { mutableStateOf<List<LocalPhoto>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<LocalPhoto?>(null) }

    LaunchedEffect(refreshKey, reload) {
        photos = withContext(Dispatchers.IO) { queryNikonLinkPhotos(context) }
        loaded = true
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Eyebrow("// RECEIVED · ${photos.size} FILES")
                Text(
                    "蓝牙接收与已导入的照片",
                    color = PaperDim,
                    fontSize = 11.sp,
                )
            }
            IconButton(onClick = { reload++ }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新本机照片", tint = PaperDim)
            }
        }
        if (loaded && photos.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("还没有收到照片", color = Paper, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "在相机上标记要发送的照片（自动/手动选择发送，或关机时上传），相机通过蓝牙推来的 2MP JPG 会出现在这里。",
                    color = PaperDim,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 130.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(photos, key = { it.uri.toString() }) { photo ->
                    LocalCell(photo = photo, onClick = { preview = photo })
                }
            }
        }
    }

    preview?.let { photo ->
        LocalPreviewDialog(
            photo = photo,
            onClose = { preview = null },
            onShare = {
                runCatching {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, photo.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "分享 ${photo.name}"))
                }.onFailure { Toast.makeText(context, "分享失败：${it.message}", Toast.LENGTH_SHORT).show() }
            },
            onDelete = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { context.contentResolver.delete(photo.uri, null, null) > 0 }.getOrDefault(false)
                    }
                    if (ok) {
                        preview = null
                        reload++
                    } else {
                        Toast.makeText(context, "删除失败（可能已被系统相册移除）", Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }
}

@Composable
private fun LocalCell(photo: LocalPhoto, onClick: () -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, photo.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(photo.uri, Size(360, 360), null)
            }.getOrNull()
        }
    }
    Box(
        Modifier
            .aspectRatio(1f)
            .background(InkRaised)
            .border(1.dp, InkLine)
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
        Text(
            photo.name,
            color = Paper,
            fontSize = 8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Color(0xB3000000))
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun LocalPreviewDialog(
    photo: LocalPhoto,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, photo.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(photo.uri, Size(1600, 1600), null)
            }.getOrNull()
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(photo.name, color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${photo.size / 1024} KB · ${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(photo.dateAdded))}",
                        color = PaperDim,
                        fontFamily = SairaFont,
                        fontSize = 10.sp,
                    )
                }
                IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, contentDescription = "分享", tint = NikonYellow) }
                IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, contentDescription = "删除", tint = Ember) }
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Paper) }
            }
            Box(
                Modifier.weight(1f).fillMaxWidth().background(Color.Black).padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = photo.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text("正在读取照片…", color = PaperDim, fontSize = 12.sp)
                }
            }
        }
    }
}
