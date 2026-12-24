package com.achooluv.nikonlink.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.achooluv.nikonlink.BuildConfig
import com.achooluv.nikonlink.Diagnostics
import com.achooluv.nikonlink.NikonLinkRepository
import com.achooluv.nikonlink.camera.formatBytes
import com.achooluv.nikonlink.data.ConnectMode
import com.achooluv.nikonlink.data.SettingsStore
import com.achooluv.nikonlink.data.TransferQuality
import com.achooluv.nikonlink.update.UpdateChecker
import com.achooluv.nikonlink.update.UpdateInfo
import com.achooluv.nikonlink.update.UpdateManager

internal const val SETTINGS_PAGE_USAGE = "USAGE"

/** Detail pages settings drills into. */
private enum class SettingsPage(val title: String) {
    USAGE("连接方式查看"),
    TRANSPORT("传输"),
    CONNECTION("连接"),
    GEO("蓝牙定位"),
    CLOUD("云创"),
    STORAGE("存储"),
    DIAGNOSTICS("诊断"),
}

@Composable
fun SettingsScreen(
    repo: NikonLinkRepository,
    initialPageKey: String? = null,
    onInitialPageConsumed: (() -> Unit)? = null,
) {
    val settings = repo.settings
    val autoPull by settings.autoPull.collectAsStateWithLifecycle()
    val keepAlive by settings.keepAlive.collectAsStateWithLifecycle()
    val keepAliveSeconds by settings.keepAliveSeconds.collectAsStateWithLifecycle()
    val rawThumbs by settings.showRawThumbnails.collectAsStateWithLifecycle()
    val pairJpeg by settings.pairJpeg.collectAsStateWithLifecycle()
    val favoritesOnly by settings.favoritesOnly.collectAsStateWithLifecycle()
    val pairing by repo.pairing.collectAsStateWithLifecycle()
    val pairingNote by repo.pairingNote.collectAsStateWithLifecycle()
    val chunk by settings.chunkSize.collectAsStateWithLifecycle()
    val transferQuality by settings.transferQuality.collectAsStateWithLifecycle()
    val cloudEnabled by settings.cloudEnabled.collectAsStateWithLifecycle()
    val connectionMode by settings.mode.collectAsStateWithLifecycle()
    val eventsSupported by repo.eventsSupported.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var confirmClear by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }

    // Drill-down navigation: the list never changes height, each section is a page.
    var pageName by rememberSaveable { mutableStateOf<String?>(null) }
    val page = pageName?.let { name -> SettingsPage.entries.firstOrNull { it.name == name } }
    LaunchedEffect(initialPageKey) {
        if (initialPageKey != null) {
            pageName = initialPageKey
            onInitialPageConsumed?.invoke()
        }
    }

    val versionName = BuildConfig.VERSION_NAME
    val updates = remember { UpdateManager.get(context) }
    val updateState by updates.state.collectAsStateWithLifecycle()
    var showUpdate by remember { mutableStateOf(false) }

    // Quiet check once per session; tapping the version row forces a new request.
    LaunchedEffect(Unit) { updates.check(versionName) }

    // The moment the APK lands, hand it to the system installer (user still confirms).
    // Keyed on the file, not the whole state, so download progress does not restart it.
    val readyFile = (updateState as? UpdateManager.State.Ready)?.file
    LaunchedEffect(readyFile) {
        if (readyFile != null) updates.installPending(context)
    }

    // Coming back from "install unknown apps" settings: continue the download.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                updates.state.value is UpdateManager.State.NeedsPermission
            ) {
                updates.download(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = page != null) { pageName = null }

    AnimatedContent(
        targetState = page,
        transitionSpec = {
            val entering = targetState != null
            val slide = tween<androidx.compose.ui.unit.IntOffset>(240)
            if (entering) {
                (slideInHorizontally(slide) { it / 6 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(slide) { -it / 10 } + fadeOut(tween(150)))
            } else {
                (slideInHorizontally(slide) { -it / 10 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(slide) { it / 6 } + fadeOut(tween(150)))
            }
        },
        label = "settingsPage",
    ) { target ->
        if (target == null) {
            SettingsHome(
                autoPull = autoPull,
                chunk = chunk,
                transferQuality = transferQuality,
                cloudEnabled = cloudEnabled,
                keepAlive = keepAlive,
                keepAliveSeconds = keepAliveSeconds,
                versionName = versionName,
                updateState = updateState,
                onOpen = { pageName = it.name },
                onVersionClick = {
                    if (updateState is UpdateManager.State.Idle) {
                        updates.check(versionName, force = true)
                    } else {
                        showUpdate = true
                    }
                },
                onOpenRepo = { openUrl(context, "https://github.com/Ahihaya/NikonLink") },
                onOpenIssues = { openUrl(context, "https://github.com/Ahihaya/NikonLink/issues") },
                onOpenUpstream = { openUrl(context, "https://github.com/AchooLuv/NikonLink") },
            )
        } else {
            SettingsDetail(
                repo = repo,
                page = target,
                onBack = { pageName = null },
                autoPull = autoPull,
                eventsSupported = eventsSupported,
                chunk = chunk,
                transferQuality = transferQuality,
                cloudEnabled = cloudEnabled,
                connectionMode = connectionMode,
                keepAlive = keepAlive,
                keepAliveSeconds = keepAliveSeconds,
                rawThumbs = rawThumbs,
                pairJpeg = pairJpeg,
                favoritesOnly = favoritesOnly,
                onAutoPull = { repo.setAutoPull(it) },
                onChunk = { settings.setChunkSize(it) },
                onTransferQuality = { settings.setTransferQuality(it) },
                onCloudEnabled = { settings.setCloudEnabled(it) },
                onConnectionModeChange = { settings.setMode(it) },
                onKeepAlive = {
                    settings.setKeepAlive(it)
                    repo.restartKeepAlive()
                },
                onKeepAliveSeconds = {
                    settings.setKeepAliveSeconds(it)
                    repo.restartKeepAlive()
                },
                onRawThumbs = { settings.setShowRawThumbnails(it) },
                onPairJpeg = { settings.setPairJpeg(it) },
                onFavoritesOnly = { settings.setFavoritesOnly(it) },
                pairing = pairing,
                pairingNote = pairingNote,
                onPairCamera = { repo.pairCamera() },
                onClearPairingNote = { repo.clearPairingNote() },
                onClearRecords = { confirmClear = true },
                onResetAll = { confirmReset = true },
                deleteLocalCopies = settings.deleteLocalCopies.collectAsStateWithLifecycle().value,
                onDeleteLocalCopies = { settings.setDeleteLocalCopies(it) },
                onCopyDiagnostics = {
                    clipboard.setText(AnnotatedString(Diagnostics.dump(context)))
                    toast(context, "诊断信息已复制")
                },
                onClearLogs = {
                    Diagnostics.clear()
                    toast(context, "日志已清空")
                },
            )
        }
    }

    if (showUpdate && updateState !is UpdateManager.State.Idle) {
        UpdateDialog(
            currentVersion = versionName,
            state = updateState,
            onDismiss = { showUpdate = false },
            onStartDownload = { updates.download(context) },
            onCancelDownload = { updates.cancelDownload() },
            onInstallReady = {
                val ready = updateState as? UpdateManager.State.Ready
                if (ready != null) updates.install(context, ready.file)
            },
            onGrantPermission = { updates.openInstallPermission(context) },
            onOpenReleases = { updates.openReleasesPage(context) },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = InkRaised,
            title = { Text("重置连接与记录？", color = Paper, fontSize = 16.sp) },
            text = {
                Text(
                    "会断开当前连接，并清空保存的 SSID/密码、偏好设置和「已下载」记录，同时删除未完成的断点文件。" +
                        "不会删除相册里已经下载好的照片。",
                    color = PaperDim,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    repo.resetAll()
                }) { Text("重置", color = NikonYellow) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text("取消", color = PaperDim) }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = InkRaised,
            title = { Text("清除下载记录？", color = Paper, fontSize = 16.sp) },
            text = {
                Text(
                    "只会忘记「哪些照片已经下载过」，不会删除手机里已保存的文件。",
                    color = PaperDim,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    repo.clearImportRecords()
                    confirmClear = false
                    toast(context, "下载记录已清除")
                }) { Text("清除", color = NikonYellow) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消", color = PaperDim) }
            },
        )
    }
}

@Composable
private fun SettingsHome(
    autoPull: Boolean,
    chunk: Int,
    transferQuality: TransferQuality,
    cloudEnabled: Boolean,
    keepAlive: Boolean,
    keepAliveSeconds: Int,
    versionName: String,
    updateState: UpdateManager.State,
    onOpen: (SettingsPage) -> Unit,
    onVersionClick: () -> Unit,
    onOpenRepo: () -> Unit,
    onOpenIssues: () -> Unit,
    onOpenUpstream: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("设置", "改动立即生效，无需保存")

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            SettingsRow(
                icon = Icons.Rounded.Link,
                title = "连接方式",
                value = "热点 · 同网 · 蓝牙",
                onClick = { onOpen(SettingsPage.USAGE) },
            )
            LibraryDivider()
            SettingsRow(
                icon = Icons.Rounded.SwapVert,
                title = "传输",
                value = "自动拉取${if (autoPull) "开" else "关"} · " +
                    when (transferQuality) {
                        TransferQuality.COMPRESSED -> "小图 JPG"
                        TransferQuality.CAMERA_2MP -> "相机 2MP"
                        else -> SettingsStore.chunkLabel(chunk)
                    },
                onClick = { onOpen(SettingsPage.TRANSPORT) },
            )
            LibraryDivider()
            SettingsRow(
                icon = Icons.Rounded.FavoriteBorder,
                title = "连接",
                value = if (keepAlive) "心跳 ${keepAliveSeconds}s" else "心跳关闭",
                onClick = { onOpen(SettingsPage.CONNECTION) },
            )
            LibraryDivider()
            SettingsRow(
                icon = Icons.Rounded.LocationOn,
                title = "定位",
                value = "蓝牙 GPS",
                onClick = { onOpen(SettingsPage.GEO) },
            )
            LibraryDivider()
            SettingsRow(
                icon = Icons.Rounded.Palette,
                title = "云创",
                value = if (cloudEnabled) "已开启" else "已关闭",
                onClick = { onOpen(SettingsPage.CLOUD) },
            )
            LibraryDivider()
            SettingsRow(
                icon = Icons.Rounded.SdCard,
                title = "存储",
                value = "Pictures / Movies",
                onClick = { onOpen(SettingsPage.STORAGE) },
            )
            LibraryDivider()
            SettingsRow(
                icon = Icons.Rounded.BugReport,
                title = "诊断",
                value = "复制诊断信息",
                onClick = { onOpen(SettingsPage.DIAGNOSTICS) },
            )
            Spacer(Modifier.height(24.dp))
            SectionTitle("关于")
            Spacer(Modifier.height(10.dp))
            AboutCard(
                versionName = versionName,
                updateState = updateState,
                onVersionClick = onVersionClick,
                onOpenRepo = onOpenRepo,
                onOpenIssues = onOpenIssues,
                onOpenUpstream = onOpenUpstream,
            )
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun SettingsDetail(
    repo: NikonLinkRepository,
    page: SettingsPage,
    onBack: () -> Unit,
    autoPull: Boolean,
    eventsSupported: Boolean,
    chunk: Int,
    transferQuality: TransferQuality,
    cloudEnabled: Boolean,
    connectionMode: ConnectMode,
    keepAlive: Boolean,
    keepAliveSeconds: Int,
    rawThumbs: Boolean,
    pairJpeg: Boolean,
    favoritesOnly: Boolean,
    onAutoPull: (Boolean) -> Unit,
    onChunk: (Int) -> Unit,
    onTransferQuality: (TransferQuality) -> Unit,
    onCloudEnabled: (Boolean) -> Unit,
    onConnectionModeChange: (ConnectMode) -> Unit,
    onKeepAlive: (Boolean) -> Unit,
    onKeepAliveSeconds: (Int) -> Unit,
    onRawThumbs: (Boolean) -> Unit,
    onPairJpeg: (Boolean) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
    pairing: NikonLinkRepository.PairingState,
    pairingNote: String?,
    onPairCamera: () -> Unit,
    onClearPairingNote: () -> Unit,
    onClearRecords: () -> Unit,
    onResetAll: () -> Unit,
    deleteLocalCopies: Boolean,
    onDeleteLocalCopies: (Boolean) -> Unit,
    onCopyDiagnostics: () -> Unit,
    onClearLogs: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Paper)
            }
            Text(page.title, color = Paper, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            when (page) {
                SettingsPage.USAGE -> UsagePanel(
                    connectionMode = connectionMode,
                    onConnectionModeChange = onConnectionModeChange,
                )
                SettingsPage.TRANSPORT -> TransportPanel(
                    repo = repo,
                    autoPull = autoPull,
                    eventsSupported = eventsSupported,
                    chunk = chunk,
                    transferQuality = transferQuality,
                    onAutoPull = onAutoPull,
                    onChunk = onChunk,
                    onTransferQuality = onTransferQuality,
                )
                SettingsPage.CONNECTION -> ConnectionPanel(
                    keepAlive = keepAlive,
                    keepAliveSeconds = keepAliveSeconds,
                    rawThumbs = rawThumbs,
                    pairJpeg = pairJpeg,
                    favoritesOnly = favoritesOnly,
                    cloudEnabled = cloudEnabled,
                    onKeepAlive = onKeepAlive,
                    onKeepAliveSeconds = onKeepAliveSeconds,
                    onRawThumbs = onRawThumbs,
                    onPairJpeg = onPairJpeg,
                    onFavoritesOnly = onFavoritesOnly,
                    pairing = pairing,
                    pairingNote = pairingNote,
                    onPairCamera = onPairCamera,
                    onClearPairingNote = onClearPairingNote,
                )
                SettingsPage.GEO -> GeoTagPanel()
                SettingsPage.CLOUD -> CloudPanel(
                    enabled = cloudEnabled,
                    onEnabledChange = onCloudEnabled,
                )
                SettingsPage.STORAGE -> StoragePanel(
                    deleteLocalCopies = deleteLocalCopies,
                    onDeleteLocalCopies = onDeleteLocalCopies,
                    onClearRecords = onClearRecords,
                    onResetAll = onResetAll,
                )
                SettingsPage.DIAGNOSTICS -> DiagnosticsPanel(
                    onCopy = onCopyDiagnostics,
                    onClear = onClearLogs,
                )
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

private val usageGuideKeys = listOf("ap", "sta", "bt")
private val usageGuideLabels = listOf("热点", "同网", "蓝牙")

@Composable
private fun UsagePanel(
    connectionMode: ConnectMode,
    onConnectionModeChange: (ConnectMode) -> Unit,
) {
    var guide by rememberSaveable {
        mutableStateOf(if (connectionMode == ConnectMode.STA) "sta" else "ap")
    }
    var expandedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val steps = when (guide) {
        "bt" -> threeStepBt
        "sta" -> threeStepSta
        else -> threeStepAp
    }
    val details = when (guide) {
        "bt" -> tutorialSectionsBt
        "sta" -> tutorialSectionsSta
        else -> tutorialSectionsAp
    }.filter { it.title != "第一次连接" }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(4.dp))
        Caption("连接方式")
        Spacer(Modifier.height(8.dp))
        IosSegmentedControl(
            options = usageGuideLabels,
            selectedIndex = usageGuideKeys.indexOf(guide).coerceAtLeast(0),
            onSelect = { index ->
                val key = usageGuideKeys.getOrElse(index) { "ap" }
                guide = key
                expandedKey = null
                when (key) {
                    "sta" -> if (connectionMode != ConnectMode.STA) onConnectionModeChange(ConnectMode.STA)
                    "ap" -> if (connectionMode != ConnectMode.AP) onConnectionModeChange(ConnectMode.AP)
                }
            },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            when (guide) {
                "bt" -> "蓝牙：被动自动接收相机标记的 2MP JPG，不需要操作；实时取景与遥控仍使用 Wi-Fi。"
                "sta" -> "同一 Wi-Fi：相机和手机都连路由器，连上后手机还能正常上网。切换后连接页立即生效。"
                else -> "相机热点：手机直接连相机。切换后连接页立即按当前方式连接。"
            },
            color = NikonLinkTheme.colors.dim,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(16.dp))

        AnimatedContent(
            targetState = guide,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(130)) },
            label = "usageGuide",
        ) { currentGuide ->
            val currentSteps = when (currentGuide) {
                "bt" -> threeStepBt
                "sta" -> threeStepSta
                else -> threeStepAp
            }
            NikonCard(contentPadding = 18) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(NikonYellow),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (currentGuide == "bt") "三步开启蓝牙接收" else "三步连上相机",
                        color = Paper,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(14.dp))
                currentSteps.forEachIndexed { index, step ->
                    TutorialStepRow(step, compact = false)
                    if (index != currentSteps.lastIndex) Spacer(Modifier.height(16.dp))
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        SectionTitle("详细说明")
        Spacer(Modifier.height(10.dp))
        details.forEach { section ->
            val key = "$guide:${section.title}"
            val open = expandedKey == key
            Surface(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                shape = RoundedCornerShape(16.dp),
                color = InkCard,
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { expandedKey = if (open) null else key }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            section.title,
                            color = Paper,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (open) "收起" else "展开",
                            tint = PaperDim,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    AnimatedVisibility(
                        visible = open,
                        enter = expandVertically(tween(240)) + fadeIn(tween(180)),
                        exit = shrinkVertically(tween(200)) + fadeOut(tween(120)),
                    ) {
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                            section.steps.forEachIndexed { index, step ->
                                TutorialStepRow(step, compact = true)
                                if (index != section.steps.lastIndex) Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun TutorialStepRow(step: TutorialStep, compact: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .size(if (compact) 22.dp else 26.dp)
                .clip(CircleShape)
                .background(if (compact) NikonYellow.copy(alpha = 0.18f) else NikonYellow),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                step.index.toString(),
                color = if (compact) NikonYellow else Color(0xFF161200),
                fontSize = if (compact) 11.sp else 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                step.title,
                color = Paper,
                fontSize = if (compact) 13.sp else 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                step.body,
                color = if (compact) NikonLinkTheme.colors.dim else Paper.copy(alpha = 0.82f),
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            if (!compact && step.code != null) {
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(Ink, endfieldCut(7.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Mono(step.code, color = Mint, size = 11)
                }
            }
        }
    }
}

@Composable
private fun CloudPanel(enabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    NikonCard {
        SettingSwitch(
            title = "启用尼康云创",
            subtitle = "关闭后隐藏底部「云创」栏，同时隐藏浏览页的调色板/滤镜入口和连接页的「仅收藏滤镜」；" +
                "已经下载到手机的照片不受影响，随时可以再打开。",
            checked = enabled,
            onCheckedChange = onEnabledChange,
        )
    }
}

@Composable
private fun TransportPanel(
    repo: NikonLinkRepository,
    autoPull: Boolean,
    eventsSupported: Boolean,
    chunk: Int,
    transferQuality: TransferQuality,
    onAutoPull: (Boolean) -> Unit,
    onChunk: (Int) -> Unit,
    onTransferQuality: (TransferQuality) -> Unit,
) {
    NikonCard {
        Caption("下载画质")
        Spacer(Modifier.height(10.dp))
        IosSegmentedControl(
            options = listOf("原图", "相机 2MP", "小图 JPG"),
            selectedIndex = transferQuality.ordinal.coerceIn(0, 2),
            onSelect = { idx ->
                onTransferQuality(TransferQuality.entries.getOrElse(idx) { TransferQuality.ORIGINAL })
            },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "相机 2MP：由相机直接生成约 2MP JPEG（Z6II 实测约 800KB，与蓝牙自动接收的画质一致），通过 0x9522 获取，不支持时回退到相机大预览。\n" +
                "小图 JPG：手机把照片缩到长边 1920px 再按质量 85 重编码，文件最小（常见 100–400KB）。\n" +
                "RAW+JPG 同拍只取 JPG；只有 RAW 时由相机预览生成。视频始终保持原文件。",
            color = PaperDim,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        HorizontalDivider(
            color = NikonLinkTheme.colors.line,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        SettingSwitch(
            title = "拍摄后自动拉取",
            subtitle = if (eventsSupported) {
                "相机拍到新照片时自动下载到手机。默认关闭；开启时只拉之后拍的照片，不会把卡里旧照片一起下载。"
            } else {
                "这台相机没有开放 PTP/IP 事件通道，自动拉取不可用；仍可在「浏览」里手动下载。"
            },
            checked = autoPull,
            onCheckedChange = onAutoPull,
        )
        HorizontalDivider(
            color = NikonLinkTheme.colors.line,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        Caption("分块大小")
        Spacer(Modifier.height(10.dp))
        // Five equal segments: never wraps, even on narrow screens or large fonts.
        IosSegmentedControl(
            options = SettingsStore.CHUNK_CHOICES.map { SettingsStore.chunkLabel(it) },
            selectedIndex = SettingsStore.CHUNK_CHOICES.indexOf(chunk).coerceAtLeast(0),
            onSelect = { idx -> SettingsStore.CHUNK_CHOICES.getOrNull(idx)?.let(onChunk) },
            height = 38.dp,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "块越大往返次数越少、速度越快；网络不稳时用 1–2 MiB 更平滑。断点续传始终按块边界恢复。",
            color = PaperDim,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        HorizontalDivider(
            color = NikonLinkTheme.colors.line,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        Caption("蓝牙接收图片尺寸")
        Spacer(Modifier.height(10.dp))
        val btImageSize by repo.settings.btImageSize.collectAsStateWithLifecycle()
        IosSegmentedControl(
            options = listOf("2MP · 约 800KB", "VGA 小图"),
            selectedIndex = if (btImageSize == 1) 1 else 0,
            onSelect = { idx -> repo.settings.setBtImageSize(if (idx == 0) 3 else 1) },
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "蓝牙自动接收时向相机请求的压缩 JPG 尺寸：2MP 与 SnapBridge 一致（Z6II 实测约 800–940KB）；VGA 为更小的预览图，接收更快。",
            color = PaperDim,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
    Spacer(Modifier.height(14.dp))
    SpeedTestCard(repo)
}

@Composable
private fun SpeedTestCard(repo: NikonLinkRepository) {
    val st by repo.speedTest.collectAsStateWithLifecycle()
    var showHelp by remember { mutableStateOf(false) }
    NikonCard {
        Caption("传输测速")
        Spacer(Modifier.height(6.dp))
        Text(
            "依次用 2 / 4 / 8 / 16 / 32 MiB 分块各读取卡上一张大文件的前 32 MiB（只测速、不保存），找出当前相机与 Wi-Fi 下最快的分块大小。",
            color = PaperDim,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(if (st.running) EndfieldChip else NikonYellow)
                .clickable(enabled = !st.running) { showHelp = true }
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (st.running) "测速中…（${st.currentLabel}）" else "开始测速",
                color = if (st.running) PaperDim else Color.Black,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            containerColor = InkRaised,
            shape = RoundedCornerShape(22.dp),
            title = { Text("测速前请按提示操作", color = Paper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. 相机开机并保持唤醒（建议把自动关机设为 10 分钟以上）。", color = Paper, fontSize = 13.sp, lineHeight = 19.sp)
                    Text("2. 手机连上相机 Wi-Fi 热点，或相机和手机连在同一路由器。", color = Paper, fontSize = 13.sp, lineHeight = 19.sp)
                    Text("3. 回到「连接」页点「连接相机」，确认已显示相机型号。", color = Paper, fontSize = 13.sp, lineHeight = 19.sp)
                    Text("4. 回到这里点「开始测速」：会用 5 种分块各读约 32 MiB，约 1–3 分钟，期间请勿熄屏或切换 Wi-Fi。", color = Paper, fontSize = 13.sp, lineHeight = 19.sp)
                    Text("测速期间会自动暂停蓝牙接收、实时取景（如果开着）。", color = PaperDim, fontSize = 12.sp, lineHeight = 18.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showHelp = false
                    repo.runSpeedTest()
                }) { Text("开始测速", color = NikonYellow, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showHelp = false }) { Text("取消", color = PaperDim) }
            },
        )
    }

    val showResult = st.running || st.done || st.message != null
    if (showResult) {
        AlertDialog(
            onDismissRequest = { if (!st.running) repo.dismissSpeedTest() },
            containerColor = InkRaised,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    if (st.running) "正在测速（${st.step}/${st.totalSteps}）" else "测速结果",
                    color = Paper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (st.results.isEmpty() && st.message != null) {
                        Text(st.message.orEmpty(), color = Paper, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                    st.results.forEach { r ->
                        val best = st.best?.chunkBytes == r.chunkBytes && r.error == null
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${r.chunkBytes / (1024 * 1024)} MiB",
                                color = if (best) NikonYellow else Paper,
                                fontSize = 14.sp,
                                fontWeight = if (best) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.width(64.dp),
                            )
                            Text(
                                if (r.error != null) "失败：${r.error}" else "%.2f MiB/s".format(r.mibps),
                                color = if (r.error != null) Ember else if (best) NikonYellow else Paper,
                                fontSize = 14.sp,
                                fontWeight = if (best) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                    if (st.running) {
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = NikonYellow)
                            Spacer(Modifier.width(8.dp))
                            Text("正在测试 ${st.currentLabel} 分块…", color = PaperDim, fontSize = 13.sp)
                        }
                    }
                    if (!st.running && st.message != null && st.results.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(st.message.orEmpty(), color = PaperDim, fontSize = 13.sp, lineHeight = 19.sp)
                        Text("诊断日志会记录每一档的详细结果（设置 → 诊断 → 复制诊断信息）。", color = PaperDim, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                }
            },
            confirmButton = {
                val best = st.best
                if (!st.running && best != null) {
                    TextButton(onClick = {
                        repo.settings.setChunkSize(best.chunkBytes)
                        repo.dismissSpeedTest()
                    }) { Text("使用 ${best.chunkBytes / (1024 * 1024)} MiB 分块", color = NikonYellow, fontWeight = FontWeight.SemiBold) }
                }
            },
            dismissButton = {
                if (!st.running) {
                    TextButton(onClick = { repo.dismissSpeedTest() }) { Text("关闭", color = PaperDim) }
                }
            },
        )
    }
}

@Composable
private fun ConnectionPanel(
    keepAlive: Boolean,
    keepAliveSeconds: Int,
    rawThumbs: Boolean,
    pairJpeg: Boolean,
    favoritesOnly: Boolean,
    cloudEnabled: Boolean,
    onKeepAlive: (Boolean) -> Unit,
    onKeepAliveSeconds: (Int) -> Unit,
    onRawThumbs: (Boolean) -> Unit,
    onPairJpeg: (Boolean) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
    pairing: NikonLinkRepository.PairingState,
    pairingNote: String?,
    onPairCamera: () -> Unit,
    onClearPairingNote: () -> Unit,
) {
    NikonCard {
        SettingSwitch(
            title = "保持连接活跃",
            subtitle = "定期发一次轻量心跳，掉线后自动重连（指数退避，最长 30 秒一次）。信号弱时把间隔调大更省电。",
            checked = keepAlive,
            onCheckedChange = onKeepAlive,
        )
        if (keepAlive) {
            Spacer(Modifier.height(12.dp))
            Caption("心跳间隔")
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 15, 30, 60).forEach { seconds ->
                    FilterChip(
                        selected = keepAliveSeconds == seconds,
                        onClick = { onKeepAliveSeconds(seconds) },
                        label = { Text("${seconds}s", fontSize = 12.sp) },
                        shape = endfieldCut(7.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Ink,
                            labelColor = PaperDim,
                            selectedContainerColor = NikonYellow,
                            selectedLabelColor = Color(0xFF161200),
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = keepAliveSeconds == seconds,
                            borderColor = NikonLinkTheme.colors.line,
                            selectedBorderColor = NikonYellow,
                        ),
                    )
                }
            }
        }
        HorizontalDivider(
            color = NikonLinkTheme.colors.line,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        SettingSwitch(
            title = "RAW 使用相机缩略图",
            subtitle = "RAW 只下载完整文件不解码；预览统一用相机内嵌 JPEG 缩略图。",
            checked = rawThumbs,
            onCheckedChange = onRawThumbs,
        )
        HorizontalDivider(
            color = NikonLinkTheme.colors.line,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        SettingSwitch(
            title = "RAW 顺带下载配对 JPEG",
            subtitle = "原图画质下，选中 DSC_0001.NEF 时如果卡里有同名的 DSC_0001.JPG 就一起下载，方便直接预览与分享；压缩 JPG 画质下只用这个 JPG 生成分享图。",
            checked = pairJpeg,
            onCheckedChange = onPairJpeg,
        )
        if (cloudEnabled) {
            HorizontalDivider(
                color = NikonLinkTheme.colors.line,
                modifier = Modifier.padding(vertical = 16.dp),
            )
            SettingSwitch(
                title = "仅收藏滤镜",
                subtitle = "开启后，从浏览页点调色板只显示已收藏的云创滤镜。",
                checked = favoritesOnly,
                onCheckedChange = onFavoritesOnly,
            )
        }
        HorizontalDivider(
            color = NikonLinkTheme.colors.line,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        PairingSection(pairing = pairing, note = pairingNote, onPair = onPairCamera, onClear = onClearPairingNote)
    }
}

/**
 * One-time smart-device registration: the camera then keeps the Wi-Fi profile,
 * stops showing its connection wizard and reconnects with a single tap.
 */
@Composable
private fun PairingSection(
    pairing: NikonLinkRepository.PairingState,
    note: String?,
    onPair: () -> Unit,
    onClear: () -> Unit,
) {
    val running = pairing == NikonLinkRepository.PairingState.Running
    Text("配对相机", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(4.dp))
    Text(
        "相机停在「连接向导」或每次都要重走连接流程时，先连上相机再点这里。" +
            "配对后相机会记住本机并保存网络，之后直接连接即可。\n" +
            "仅适用于支持 PTP 配对的 EXPEED 7 机型（Z50II / Z8 / Z9 / Z6III / Z5II / Zf 等）；" +
            "Z6II、Z7II、Z30、Zfc 等 EXPEED 6 机型没有配对指令，直接连上相机 Wi-Fi 即可。",
        color = PaperDim,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    )
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (running) "正在配对…" else "开始配对",
            color = if (running) PaperDim else NikonYellow,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(endfieldCut(7.dp))
                .clickable(enabled = !running, onClick = onPair)
                .padding(vertical = 6.dp, horizontal = 2.dp),
        )
        if (pairing == NikonLinkRepository.PairingState.Done) {
            Spacer(Modifier.width(12.dp))
            Text(
                "完成",
                color = Mint,
                fontSize = 12.sp,
                modifier = Modifier.clickable(onClick = onClear),
            )
        }
    }
    if (!note.isNullOrBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(
            note,
            color = when (pairing) {
                NikonLinkRepository.PairingState.Failed -> Ember
                NikonLinkRepository.PairingState.Done -> Mint
                else -> PaperDim
            },
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun StoragePanel(
    deleteLocalCopies: Boolean,
    onDeleteLocalCopies: (Boolean) -> Unit,
    onClearRecords: () -> Unit,
    onResetAll: () -> Unit,
) {
    NikonCard {
        Text("保存位置", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Text("Pictures/NikonLink · Movies/NikonLink", color = PaperDim, fontSize = 11.sp)
        HorizontalDivider(color = NikonLinkTheme.colors.line, modifier = Modifier.padding(vertical = 16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("同步删除已下载文件", color = Paper, fontSize = 13.sp)
                Text("删除相机文件时一并清理手机上的副本", color = PaperDim, fontSize = 11.sp)
            }
            Switch(
                checked = deleteLocalCopies,
                onCheckedChange = onDeleteLocalCopies,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF161200),
                    checkedTrackColor = NikonYellow,
                ),
            )
        }
        HorizontalDivider(color = NikonLinkTheme.colors.line, modifier = Modifier.padding(vertical = 16.dp))
        ActionRow("清除下载记录", "只忘记哪些文件已下载，不删除相册里的文件", onClearRecords)
        Spacer(Modifier.height(14.dp))
        ActionRow("重置连接与全部记录", "清空 SSID/密码、偏好与断点文件", onResetAll)
    }
}

@Composable
private fun DiagnosticsPanel(onCopy: () -> Unit, onClear: () -> Unit) {
    NikonCard {
        Text("复制诊断信息", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Text(
            "包含相机型号、固件、连接步骤与最近 150 条协议日志。出问题时贴到 GitHub Issue 即可定位。",
            color = PaperDim,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "复制到剪贴板",
            color = NikonYellow,
            fontSize = 13.sp,
            modifier = Modifier.clickable(onClick = onCopy).padding(vertical = 4.dp),
        )
        HorizontalDivider(color = NikonLinkTheme.colors.line, modifier = Modifier.padding(vertical = 12.dp))
        Text(
            "清空日志",
            color = PaperDim,
            fontSize = 13.sp,
            modifier = Modifier.clickable(onClick = onClear).padding(vertical = 4.dp),
        )
    }
}

@Composable
private fun AboutCard(
    versionName: String,
    updateState: UpdateManager.State,
    onVersionClick: () -> Unit,
    onOpenRepo: () -> Unit,
    onOpenIssues: () -> Unit,
    onOpenUpstream: () -> Unit,
) {
    NikonCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NikonLink", color = Paper, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "社区改版",
                        color = NikonYellow,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(NikonYellow.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Mono("v$versionName", color = PaperDim, size = 12)
            }
            UpdateBadge(state = updateState, onClick = onVersionClick)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "基于 AchooLuv/NikonLink 的社区改版：Apple 风格界面，支持 Wi-Fi 热点 / 同网遥控与蓝牙 2MP JPG 自动接收。",
            color = PaperDim,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )

        Spacer(Modifier.height(16.dp))
        AboutLink(label = "项目主页", value = "github.com/Ahihaya/NikonLink", onClick = onOpenRepo)
        AboutLink(label = "问题反馈", value = "github.com/Ahihaya/NikonLink/issues", onClick = onOpenIssues)
        AboutLink(label = "原作者", value = "github.com/AchooLuv/NikonLink", onClick = onOpenUpstream)
    }
}

/**
 * Label + value + "opens externally" icon. The chevron is deliberately avoided: in
 * this app it means "drills into a sub-page", while these open a browser.
 */
@Composable
private fun AboutLink(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(endfieldCut(7.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = PaperDim,
            fontSize = 12.sp,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(72.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            value,
            color = NikonYellow,
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = "在浏览器打开",
            tint = PaperDim,
            modifier = Modifier.size(15.dp),
        )
    }
}

/** One drilled-in row: title on the left, current value and a chevron on the right. */
@Composable
private fun SettingsRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Paper, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
        }
        Text(
            title,
            modifier = Modifier.weight(1f),
            color = Paper,
            fontSize = 17.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            color = PaperDim,
            fontSize = 13.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = PaperDim.copy(alpha = 0.55f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun LibraryDivider() {
    HorizontalDivider(
        color = Color.White.copy(alpha = 0.12f),
        thickness = 0.6.dp,
        modifier = Modifier.padding(start = 36.dp),
    )
}
@Composable
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(endfieldCut(7.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Text(title, color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(3.dp))
        Text(subtitle, color = PaperDim, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        color = NikonLinkTheme.colors.line,
        modifier = Modifier.padding(horizontal = 14.dp),
    )
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = PaperDim, fontSize = 11.sp, lineHeight = 16.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF161200),
                checkedTrackColor = NikonYellow,
                uncheckedThumbColor = PaperDim,
                uncheckedTrackColor = InkLine,
            ),
        )
    }
}

/** Version pill: solid when a new release is waiting, tinted while downloading. */
@Composable
private fun UpdateBadge(state: UpdateManager.State, onClick: () -> Unit) {
    val (label, bg, fg) = when (state) {
        is UpdateManager.State.Available ->
            Triple("有新版本 v${state.info.versionName}", NikonYellow, Color(0xFF161200))
        is UpdateManager.State.Downloading ->
            Triple("下载中 ${"%.0f".format(downloadFraction(state) * 100)}%", NikonYellow.copy(alpha = 0.16f), NikonYellow)
        is UpdateManager.State.Ready -> Triple("待安装", Mint.copy(alpha = 0.16f), Mint)
        is UpdateManager.State.NeedsPermission -> Triple("需授权", Ember.copy(alpha = 0.16f), Ember)
        is UpdateManager.State.Failed -> Triple("下载失败", Ember.copy(alpha = 0.16f), Ember)
        else -> return
    }
    Spacer(Modifier.width(8.dp))
    Text(
        label,
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(endfieldCut(7.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun UpdateDialog(
    currentVersion: String,
    state: UpdateManager.State,
    onDismiss: () -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReady: () -> Unit,
    onGrantPermission: () -> Unit,
    onOpenReleases: () -> Unit,
) {
    val info: UpdateInfo = when (state) {
        is UpdateManager.State.Available -> state.info
        is UpdateManager.State.Downloading -> state.info
        is UpdateManager.State.Ready -> state.info
        is UpdateManager.State.Failed -> state.info ?: return
        is UpdateManager.State.NeedsPermission -> state.info
        else -> return
    }
    // Parsing the release body is pure but not free; do it once per version, not on
    // every progress tick.
    val notes = remember(info.versionName) { UpdateChecker.readableNotes(info.notes) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 400.dp)
                .clip(endfieldCut(7.dp))
                .background(InkRaised)
                .padding(20.dp),
        ) {
            Text("版本更新", color = Paper, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Mono("v$currentVersion", color = PaperDim, size = 13)
                Text("  →  ", color = PaperDim, fontSize = 13.sp)
                Mono("v${info.versionName}", color = NikonYellow, size = 13)
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = NikonLinkTheme.colors.line)
            Spacer(Modifier.height(12.dp))
            Text("更新内容", color = PaperDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            LazyColumn(Modifier.heightIn(max = 200.dp)) {
                item {
                    Text(
                        notes.ifBlank { "该版本没有填写更新说明。" },
                        color = Paper,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = NikonLinkTheme.colors.line)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (info.sizeBytes > 0) "安装包 ${formatBytes(info.sizeBytes)}" else "安装包",
                    color = PaperDim,
                    fontSize = 11.sp,
                )
                Text(progressLabel(state), color = PaperDim, fontSize = 11.sp)
            }
            Spacer(Modifier.height(8.dp))
            // Hand-drawn bar: M3's indicator paints a stop dot even at 0%, which
            // reads as a stray dot on the "waiting to download" state.
            val fraction = if (state is UpdateManager.State.Ready) 1f else downloadFraction(state)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(androidx.compose.ui.graphics.RectangleShape)
                    .background(InkLine),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction.coerceIn(0f, 1f))
                        .height(4.dp)
                        .background(if (state is UpdateManager.State.Failed) Ember else NikonYellow),
                )
            }

            val note = when (state) {
                is UpdateManager.State.Failed -> state.message
                is UpdateManager.State.NeedsPermission -> "需要在系统设置里允许「NikonLink」安装应用，返回后会自动继续"
                else -> null
            }
            if (note != null) {
                Spacer(Modifier.height(8.dp))
                Text(note, color = Ember, fontSize = 11.sp, lineHeight = 16.sp)
            }

            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val secondary = when (state) {
                    is UpdateManager.State.Downloading -> "取消下载" to onCancelDownload
                    is UpdateManager.State.Failed -> "打开发布页" to onOpenReleases
                    else -> "取消" to onDismiss
                }
                TextButton(onClick = secondary.second) {
                    Text(secondary.first, color = PaperDim, fontSize = 13.sp)
                }
                Spacer(Modifier.width(4.dp))
                val primary = when (state) {
                    is UpdateManager.State.Available -> "更新并安装" to onStartDownload
                    is UpdateManager.State.Downloading -> "后台下载" to onDismiss
                    is UpdateManager.State.Ready -> "安装" to onInstallReady
                    is UpdateManager.State.Failed -> "重试" to onStartDownload
                    is UpdateManager.State.NeedsPermission -> "去设置" to onGrantPermission
                    else -> "关闭" to onDismiss
                }
                Button(
                    onClick = primary.second,
                    shape = endfieldCut(7.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NikonYellow,
                        contentColor = Color(0xFF161200),
                    ),
                ) {
                    Text(primary.first, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun downloadFraction(state: UpdateManager.State): Float {
    val downloading = state as? UpdateManager.State.Downloading ?: return 0f
    val total = downloading.info.sizeBytes
    if (total <= 0) return 0f
    return (downloading.bytes.toFloat() / total).coerceIn(0f, 1f)
}

private fun progressLabel(state: UpdateManager.State): String = when (state) {
    is UpdateManager.State.Available -> "等待下载"
    is UpdateManager.State.Downloading -> "已下载 ${formatBytes(state.bytes)}"
    is UpdateManager.State.Ready -> "下载完成"
    is UpdateManager.State.Failed -> "下载失败"
    is UpdateManager.State.NeedsPermission -> "等待授权"
    else -> ""
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: android.content.ActivityNotFoundException) {
        toast(context, "没有可打开这个链接的应用")
    }
}

private fun toast(context: Context, text: String) {
    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
}
