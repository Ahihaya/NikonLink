package com.achooluv.nikonlink.ui

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.achooluv.nikonlink.ConnState
import com.achooluv.nikonlink.NikonLinkRepository
import com.achooluv.nikonlink.geo.BluetoothCameraManager
import com.achooluv.nikonlink.geo.NikonBleManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Top-level destinations. Cloud is only present while Nikon Imaging Cloud is enabled. */
private enum class RootTab(val key: String, val label: String, val english: String, val icon: ImageVector) {
    CONNECT("connect", "连接", "LINK", Icons.Rounded.Link),
    BROWSE("browse", "浏览", "LIBRARY", Icons.Rounded.PhotoLibrary),
    REMOTE("remote", "遥控", "REMOTE", Icons.Rounded.PhotoCamera),
    CLOUD("cloud", "云创", "CLOUD", Icons.Rounded.Palette),
    SETTINGS("settings", "设置", "CONFIG", Icons.Rounded.Settings),
}

@Composable
fun AppRoot(repo: NikonLinkRepository) {
    var tabKey by rememberSaveable { mutableStateOf(RootTab.CONNECT.key) }
    var settingsPageRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var browseLocalJump by remember { mutableStateOf<BrowseLocalJump?>(null) }
    var browseLocalSeq by remember { mutableStateOf(0) }
    val appContext = LocalContext.current.applicationContext
    val bleManager = remember { NikonBleManager.get(appContext) }
    val bleState by bleManager.state.collectAsStateWithLifecycle()
    val btCameraManager = remember { BluetoothCameraManager.get(appContext) }
    LaunchedEffect(bleState) { btCameraManager.onBleStateChanged(bleState) }
    val cloudEnabled by repo.settings.cloudEnabled.collectAsStateWithLifecycle()
    val tabs = remember(cloudEnabled) {
        RootTab.entries.filter { it != RootTab.CLOUD || cloudEnabled }
    }
    val activeTab = tabs.firstOrNull { it.key == tabKey } ?: RootTab.CONNECT

    var tryOnRecipe by remember { mutableStateOf<com.achooluv.nikonlink.cloud.CloudRecipe?>(null) }
    var filterImage by remember { mutableStateOf<android.net.Uri?>(null) }
    var lastFilterImage by remember { mutableStateOf<android.net.Uri?>(null) }
    var lastTryOn by remember { mutableStateOf<com.achooluv.nikonlink.cloud.CloudRecipe?>(null) }
    LaunchedEffect(filterImage) { if (filterImage != null) lastFilterImage = filterImage }
    LaunchedEffect(tryOnRecipe) { if (tryOnRecipe != null) lastTryOn = tryOnRecipe }
    val favoritesOnly by repo.settings.favoritesOnly.collectAsStateWithLifecycle()
    val cameraViewer by CameraViewerHost.request
    var lastCameraViewer by remember { mutableStateOf<CameraViewerRequest?>(null) }
    val localViewer by LocalViewerHost.request
    var lastLocalViewer by remember { mutableStateOf<LocalViewerRequest?>(null) }
    LaunchedEffect(localViewer) { if (localViewer != null) lastLocalViewer = localViewer }
    LaunchedEffect(cameraViewer) { if (cameraViewer != null) lastCameraViewer = cameraViewer }

    // Turning Nikon Imaging Cloud off hides its tab and every filter entry point
    // immediately, including an open filter/try-on overlay from before.
    LaunchedEffect(cloudEnabled, tabs) {
        if (!cloudEnabled) {
            filterImage = null
            tryOnRecipe = null
            if (tabKey == RootTab.CLOUD.key) tabKey = RootTab.CONNECT.key
        }
        if (tabs.none { it.key == tabKey }) tabKey = RootTab.CONNECT.key
    }

    // System Back from any secondary tab returns to the Connect tab first.
    BackHandler(enabled = activeTab != RootTab.CONNECT) { tabKey = RootTab.CONNECT.key }
    BackHandler(enabled = tryOnRecipe != null) { tryOnRecipe = null }
    BackHandler(enabled = filterImage != null) { filterImage = null }
    BackHandler(enabled = cameraViewer != null) { CameraViewerHost.request.value = null }
    BackHandler(enabled = localViewer != null) { LocalViewerHost.request.value = null }

    // Heartbeat interval is relaxed while the app is in the background.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> repo.setAppInForeground(true)
                Lifecycle.Event.ON_STOP -> repo.setAppInForeground(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        repo.setAppInForeground(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Keep the screen awake only while bytes are moving or the live viewfinder is
    // visible on its tab; both release the flag as soon as they end.
    val transferring by repo.progress.map { it.active }.distinctUntilChanged()
        .collectAsStateWithLifecycle(initialValue = false)
    val connected by repo.state.map { it is ConnState.Connected }.distinctUntilChanged()
        .collectAsStateWithLifecycle(initialValue = false)
    // While Wi-Fi is connected or bytes are moving, keep the BLE radio completely quiet
    // (auto-receive polling, scanning and geotag reconnects all pause).
    LaunchedEffect(connected, transferring) {
        val quiet = connected || transferring
        btCameraManager.setWifiHold(quiet)
        bleManager.setWifiQuiet(quiet)
    }

    val activity = LocalContext.current as? Activity
    val keepAwake = transferring || (activeTab == RootTab.REMOTE && connected)
    val remoteFullScreen = activeTab == RootTab.REMOTE && connected
    LaunchedEffect(keepAwake) {
        val window = activity?.window ?: return@LaunchedEffect
        if (keepAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val tabStates = rememberSaveableStateHolder()
    Box(
        Modifier
            .fillMaxSize()
            .background(Ink)
            // Two-finger horizontal swipe anywhere switches to the previous / next tab.
            .pointerInput(tabs) {
                val threshold = 90.dp.toPx()
                awaitPointerEventScope {
                    var tracking = false
                    var fired = false
                    var startX = 0f
                    while (true) {
                        val event = awaitPointerEvent(
                            androidx.compose.ui.input.pointer.PointerEventPass.Initial,
                        )
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            tracking = false
                            fired = false
                            continue
                        }
                        if (!tracking && pressed.size >= 2) {
                            tracking = true
                            fired = false
                            startX = pressed.fold(0f) { acc, ch -> acc + ch.position.x } / pressed.size
                        } else if (tracking && pressed.size >= 2 && !fired) {
                            val x = pressed.fold(0f) { acc, ch -> acc + ch.position.x } / pressed.size
                            val dx = x - startX
                            if (kotlin.math.abs(dx) >= threshold) {
                                fired = true
                                val idx = tabs.indexOfFirst { it.key == tabKey }
                                val next = if (dx < 0) tabs.getOrNull(idx + 1) else tabs.getOrNull(idx - 1)
                                if (next != null) tabKey = next.key
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            },
    ) {
        Scaffold(
            containerColor = Ink,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!remoteFullScreen) {
                    // iOS 26 style floating glass tab bar.
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(32.dp),
                            color = Color(0xE61C1C1E),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                            shadowElevation = 18.dp,
                            modifier = Modifier.fillMaxWidth().height(64.dp),
                        ) {
                            Row(
                                Modifier.fillMaxSize().padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                tabs.forEach { tab ->
                                    val selected = tab == activeTab
                                    val tint by animateColorAsState(
                                        targetValue = if (selected) NikonYellow else Color(0xFF9A9AA0),
                                        animationSpec = tween(200),
                                        label = "tabTint",
                                    )
                                    val iconScale by animateFloatAsState(
                                        targetValue = if (selected) 1.12f else 1f,
                                        animationSpec = spring(dampingRatio = 0.5f, stiffness = 520f),
                                        label = "tabScale",
                                    )
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(22.dp))
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                            ) { tabKey = tab.key },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            tab.icon,
                                            contentDescription = tab.label,
                                            tint = tint,
                                            modifier = Modifier
                                                .size(23.dp)
                                                .graphicsLayer {
                                                    scaleX = iconScale
                                                    scaleY = iconScale
                                                },
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            tab.label,
                                            color = tint,
                                            fontSize = 10.sp,
                                            lineHeight = 12.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },        ) { inner ->
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val dir = if (forward) 1 else -1
                    (fadeIn(tween(230)) + slideInHorizontally(tween(260)) { it * dir / 16 }) togetherWith
                        fadeOut(tween(140))
                },
                label = "tabContent",
                modifier = if (remoteFullScreen) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.fillMaxSize().padding(inner).statusBarsPadding()
                },
            ) { tab ->
                tabStates.SaveableStateProvider(tab.key) {
                    when (tab) {
                        RootTab.CONNECT -> ConnectScreen(
                            repo = repo,
                            onRemote = { tabKey = RootTab.REMOTE.key },
                            onOpenConnectionMethod = {
                                settingsPageRequest = SETTINGS_PAGE_USAGE
                                tabKey = RootTab.SETTINGS.key
                            },
                            onOpenLocal = { uri ->
                                browseLocalSeq++
                                browseLocalJump = BrowseLocalJump(uri, browseLocalSeq)
                                tabKey = RootTab.BROWSE.key
                            },
                        )
                        RootTab.BROWSE -> BrowseScreen(
                            repo,
                            onFilterImage = { filterImage = it },
                            localJump = browseLocalJump,
                            onLocalJumpConsumed = { browseLocalJump = null },
                        )
                        RootTab.REMOTE -> if (connected) {
                            RemoteCaptureScreen(repo = repo, onExit = { tabKey = RootTab.CONNECT.key })
                        } else {
                            RemoteEmptyState(onConnect = { tabKey = RootTab.CONNECT.key })
                        }
                        RootTab.CLOUD -> CloudScreen(onTry = { tryOnRecipe = it })
                        RootTab.SETTINGS -> SettingsScreen(
                            repo = repo,
                            initialPageKey = settingsPageRequest,
                            onInitialPageConsumed = { settingsPageRequest = null },
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = filterImage != null,
            enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { height -> height / 14 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { height -> height / 14 },
        ) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
                lastFilterImage?.let { uri ->
                    FilterPreviewScreen(uri, favoritesOnly, onClose = { filterImage = null })
                }
            }
        }

        AnimatedVisibility(
            visible = tryOnRecipe != null,
            enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { height -> height / 14 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { height -> height / 14 },
        ) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
                lastTryOn?.let { recipe -> TryOnScreen(recipe = recipe, onClose = { tryOnRecipe = null }) }
            }
        }

        // Camera-card photo viewer lives at the root so its bottom action bar respects system insets.
        AnimatedVisibility(
            visible = cameraViewer != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(140)),
        ) {
            lastCameraViewer?.let { req ->
                CameraPhotoViewerContent(repo = repo, request = req, modifier = Modifier.fillMaxSize())
            }
        }

        // Local-gallery photo viewer (same root-level hosting, bottom: rotate + 云创).
        AnimatedVisibility(
            visible = localViewer != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(140)),
        ) {
            lastLocalViewer?.let { req ->
                LocalViewerContent(request = req, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/** Remote tab placeholder shown while no camera session is active. */
@Composable
private fun RemoteEmptyState(onConnect: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(InkRaised)
                .border(BorderStroke(1.dp, InkLine), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.PhotoCamera,
                contentDescription = null,
                tint = NikonYellow,
                modifier = Modifier.size(34.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text("连接相机后遥控拍摄", color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "连上相机后，这里会出现实时取景、点屏对焦、快门、间隔拍摄与拍摄参数。",
            color = PaperDim,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onConnect,
            shape = endfieldCut(7.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = NikonYellow,
                contentColor = Color(0xFF161200),
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("去连接相机", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}
