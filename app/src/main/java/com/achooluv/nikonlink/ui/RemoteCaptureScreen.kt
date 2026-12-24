package com.achooluv.nikonlink.ui
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.BurstMode
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Timelapse
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.achooluv.nikonlink.NikonLinkRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-screen landscape viewfinder: top bar shows the current exposure values,
 * adjustable parameters sit directly above the shutter bar, and the shutter row
 * carries AF / shutter / tools. No title, model or page chrome.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun RemoteCaptureScreen(repo: NikonLinkRepository, onExit: (() -> Unit)? = null) {
    val capture by repo.captureState.collectAsStateWithLifecycle()
    val note by repo.captureNote.collectAsStateWithLifecycle()
    val info by repo.remoteInfo.collectAsStateWithLifecycle()
    val liveState by repo.liveView.collectAsStateWithLifecycle()
    val selfTimer by repo.settings.selfTimerSeconds.collectAsStateWithLifecycle()
    val gridLines by repo.settings.gridLines.collectAsStateWithLifecycle()
    val peaking by repo.settings.focusPeaking.collectAsStateWithLifecycle()
    val intervalState by repo.interval.collectAsStateWithLifecycle()
    val controls by repo.controls.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var editing by remember { mutableStateOf<NikonLinkRepository.CameraControl?>(null) }
    var editingDelay by remember { mutableStateOf(false) }
    var editingInterval by remember { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(false) }
    var focusMark by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var afPressed by remember { mutableStateOf(false) }
    val afScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (afPressed) 0.9f else 1f,
        label = "afScale",
    )
    val busy = capture == NikonLinkRepository.CaptureState.Busy
    // Always resolve the selected parameter from the live controls list so the wheel
    // picks up fresh values after each optimistic write / read-back.
    val activeControl = editing?.let { picked -> controls.firstOrNull { it.key == picked.key } ?: picked }

    // Rhythm-game style exit: first tap explains, second tap within 1.8 s exits.
    var exitHintVisible by remember { mutableStateOf(false) }
    var exitHintNonce by remember { mutableIntStateOf(0) }
    var lastExitTapMs by remember { mutableLongStateOf(0L) }
    val handleExitTap: () -> Unit = {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastExitTapMs in 0..1800L) {
            lastExitTapMs = 0L
            exitHintVisible = false
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onExit?.invoke()
        } else {
            lastExitTapMs = now
            exitHintVisible = true
            exitHintNonce += 1
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    LaunchedEffect(exitHintNonce) {
        if (exitHintVisible) {
            delay(1800)
            exitHintVisible = false
            lastExitTapMs = 0L
        }
    }

    val cutoutInsets = WindowInsets.displayCutout
    val cutoutLeft = with(androidx.compose.ui.platform.LocalDensity.current) {
        cutoutInsets.getLeft(this, androidx.compose.ui.platform.LocalLayoutDirection.current).toDp()
    }
    val cutoutRight = with(androidx.compose.ui.platform.LocalDensity.current) {
        cutoutInsets.getRight(this, androidx.compose.ui.platform.LocalLayoutDirection.current).toDp()
    }
    BackHandler(enabled = onExit != null) { handleExitTap() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> repo.beginRemote()
                Lifecycle.Event.ON_STOP -> repo.endRemote()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            repo.beginRemote()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            repo.endRemote()
            repo.resetCaptureState()
        }
    }

    // Lock this screen to landscape and hide the system bars while the camera
    // viewfinder is visible; restore both as soon as the user leaves.
    DisposableEffect(Unit) {
        val activity = context as? android.app.Activity
        val window = activity?.window
        val controller = window?.let {
            androidx.core.view.WindowCompat.getInsetsController(it, it.decorView)
        }
        val previousOrientation = activity?.requestedOrientation
        val previousBehavior = controller?.systemBarsBehavior
        activity?.requestedOrientation =
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (controller != null) {
            controller.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (controller != null) {
                controller.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                if (previousBehavior != null) controller.systemBarsBehavior = previousBehavior
            }
            if (previousOrientation != null) activity?.requestedOrientation = previousOrientation
        }
    }

    LaunchedEffect(focusMark) {
        if (focusMark != null) {
            kotlinx.coroutines.delay(1500)
            focusMark = null
        }
    }

    val statusText = when {
        intervalState.running -> {
            if (intervalState.total > 0) "间隔拍摄 ${intervalState.shot}/${intervalState.total}"
            else "间隔拍摄 第 ${intervalState.shot} 张"
        }
        else -> note
    }

    Row(Modifier.fillMaxSize().background(Color.Black)) {
        // ---------------- Left rail: back (top) + vertical parameter chips ----------------
        Column(
            Modifier
                .fillMaxHeight()
                .background(Color(0xFF0C0C0E))
                .padding(start = cutoutLeft)
                .width(104.dp)
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (onExit != null) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (exitHintVisible) Color(0xE6FFFFFF) else Color(0x22FFFFFF))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { handleExitTap() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回，连点两次退出",
                        tint = if (exitHintVisible) Color.Black else Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            val keys = listOf("mode", "aperture", "iso", "shutter", "ev", "wb", "drive", "focus")
            val items = keys.mapNotNull { key -> controls.find { it.key == key } }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items.forEach { control ->
                    val active = activeControl?.key == control.key
                    val writable = control.writable && control.options.isNotEmpty()
                    val chipBg by animateColorAsState(
                        targetValue = if (active) NikonYellow else Color(0xFF1F1F22),
                        animationSpec = tween(180),
                        label = "chipBg",
                    )
                    val chipFg by animateColorAsState(
                        targetValue = if (active) Color.Black else Color.White,
                        animationSpec = tween(180),
                        label = "chipFg",
                    )
                    val labelFg by animateColorAsState(
                        targetValue = if (active) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.56f),
                        animationSpec = tween(180),
                        label = "chipLabel",
                    )
                    Column(
                        Modifier
                            .width(92.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(chipBg)
                            .border(
                                1.dp,
                                if (active) Color.Transparent else Color.White.copy(alpha = 0.08f),
                                RoundedCornerShape(14.dp),
                            )
                            .clickable {
                                if (!writable) {
                                    android.widget.Toast.makeText(
                                        context,
                                        "「${control.label}」当前只读，相机不允许调节",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    editing = if (activeControl?.key == control.key) null else control
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            control.label,
                            color = labelFg,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            repo.controlLabel(control),
                            color = if (!writable && !active) Color.White.copy(alpha = 0.42f) else chipFg,
                            fontSize = 14.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        // ---------------- Centre: viewfinder only (never covered by the rails) ----------------
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            LiveViewport(
                repo = repo,
                liveState = liveState,
                gridLines = gridLines,
                peaking = peaking,
                focusMark = focusMark,
                onFocus = { offset, width, height ->
                    focusMark = offset
                    repo.focusAt(offset.x / width, offset.y / height)
                },
            )

            // Status pill: top-centre of the viewport area.
            androidx.compose.animation.AnimatedVisibility(
                visible = !statusText.isNullOrBlank(),
                enter = fadeIn(tween(160)) + slideInVertically(tween(200)) { -it },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(150)) { -it },
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 8.dp, end = 8.dp),
            ) {
                Text(
                    statusText.orEmpty(),
                    color = when (capture) {
                        NikonLinkRepository.CaptureState.Failed -> Ember
                        NikonLinkRepository.CaptureState.Done -> NikonYellow
                        else -> Color.White
                    },
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xB31C1C1E))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            // Rhythm-game style exit hint: first tap explains, second tap within 1.8 s exits.
            androidx.compose.animation.AnimatedVisibility(
                visible = exitHintVisible,
                enter = fadeIn(tween(140)) + scaleIn(tween(200), initialScale = 0.85f),
                exit = fadeOut(tween(180)) + scaleOut(tween(160), targetScale = 0.92f),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(
                    "再点一次退出",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xF21C1C1E))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }

            // Detented ruler: floats at the bottom-centre of the viewport area.
            androidx.compose.animation.AnimatedVisibility(
                visible = activeControl != null,
                enter = fadeIn(tween(160)) + slideInVertically(tween(240)) { it / 2 },
                exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 8.dp, end = 8.dp, bottom = 10.dp),
            ) {
                val selectedControl = activeControl
                if (selectedControl != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(88.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xF21C1C1E))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        InlineRulerPicker(
                            control = selectedControl,
                            repo = repo,
                            haptics = haptics,
                            onClose = { editing = null },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        // ---------------- Right rail: timer (top), shutter (centre), AF + tools (bottom) ----------------
        Column(
            Modifier
                .fillMaxHeight()
                .background(Color(0xFF0C0C0E))
                .padding(end = cutoutRight)
                .width(116.dp)
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Self-timer
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(if (selfTimer > 0) Color(0x40FFFFFF) else Color(0x22FFFFFF))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        editingDelay = true
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (selfTimer > 0) {
                    Text(
                        "${selfTimer}s",
                        color = NikonYellow,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                } else {
                    Icon(
                        Icons.Rounded.Timer,
                        contentDescription = "延迟拍摄",
                        tint = Color.White,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }

            // Shutter (iOS camera style: white ring + solid core)
            Box(
                Modifier
                    .size(82.dp)
                    .clip(CircleShape)
                    .border(4.5.dp, if (busy) Color.White.copy(alpha = 0.4f) else Color.White, CircleShape)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown().also { it.consume() }
                            var burst = false
                            val starter = scope.launch {
                                delay(280)
                                if (!repo.driveIsContinuousNow()) return@launch
                                burst = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                repo.startBurst()
                            }
                            try {
                                waitForUpOrCancellation()
                            } finally {
                                starter.cancel()
                                if (burst) repo.stopBurst()
                            }
                            if (!burst) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                repo.capture()
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(if (busy) Color.White.copy(alpha = 0.35f) else Color.White),
                )
            }

            // AF + tools
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(58.dp)
                        .graphicsLayer {
                            scaleX = afScale
                            scaleY = afScale
                        }
                        .clip(CircleShape)
                        .background(if (afPressed) Color.White else Color(0x33FFFFFF))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                        .pointerInput(busy) {
                            awaitEachGesture {
                                if (busy) return@awaitEachGesture
                                awaitFirstDown().also { it.consume() }
                                afPressed = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                repo.afOn()
                                try {
                                    waitForUpOrCancellation()
                                } finally {
                                    afPressed = false
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "AF",
                        color = if (afPressed) Color.Black else Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(Color(0x22FFFFFF))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                        .clickable { showTools = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Tune,
                        contentDescription = "工具",
                        tint = Color.White,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
        }
    }
    if (showTools) {
        ModalBottomSheet(
            onDismissRequest = { showTools = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = InkRaised,
        ) {
            RemoteToolsSheet(
                repo = repo,
                onPickInterval = {
                    showTools = false
                    editingInterval = true
                },
                onPickDelay = {
                    showTools = false
                    editingDelay = true
                },
            )
        }
    }
    if (editingInterval) {
        ModalBottomSheet(
            onDismissRequest = { editingInterval = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = InkRaised,
        ) {
            IntervalSheet(
                onStart = { seconds, count ->
                    repo.startInterval(seconds, count)
                    editingInterval = false
                },
            )
        }
    }
    if (editingDelay) {
        ModalBottomSheet(
            onDismissRequest = { editingDelay = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = InkRaised,
        ) {
            RulerPicker(
                label = "延迟拍摄",
                options = listOf(
                    NikonLinkRepository.ParamOption(0, "关闭"),
                    NikonLinkRepository.ParamOption(3, "3 秒"),
                    NikonLinkRepository.ParamOption(5, "5 秒"),
                    NikonLinkRepository.ParamOption(10, "10 秒"),
                ),
                currentRaw = selfTimer,
                haptics = haptics,
                onCommit = { raw ->
                    repo.settings.setSelfTimerSeconds(raw)
                    editingDelay = false
                },
            )
        }
    }
}

/** One row of the left parameter rail; tapping a writable row opens its ruler. */
@Composable
private fun ParameterRailItem(
    label: String,
    value: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(endfieldCut(7.dp))
            .background(if (selected) Color(0xCC2A2606) else Color(0x73000000))
            .border(1.dp, if (selected) NikonYellow else Color(0x26FFFFFF), endfieldCut(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = if (selected) NikonYellow else Color(0xB3FFFFFF),
                fontSize = 9.sp,
                maxLines = 1,
            )
            Text(
                value,
                color = when {
                    !enabled -> Color(0x80FFFFFF)
                    selected -> NikonYellow
                    else -> Color.White
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        if (!enabled) {
            Text("只读", color = Color(0x66FFFFFF), fontSize = 8.sp)
        }
    }
}

/**
 * Compact horizontal ruler embedded inside the shutter bar (left of AF/shutter).
 * Drag the ticks and release to write the centered value to the camera.
 */
@Composable
private fun InlineRulerPicker(
    control: NikonLinkRepository.CameraControl,
    repo: NikonLinkRepository,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = control.options
    if (options.isEmpty()) return
    val initial = options.indexOfFirst { it.raw == control.current }.let { if (it < 0) 0 else it }
    val scope = rememberCoroutineScope()
    // Detented wheel: every step snaps onto an exact value (the camera is not stepless).
    val wheel = remember(control.key, options.size) { Animatable(initial.toFloat()) }
    var dragTarget by remember(control.key, options.size) { mutableFloatStateOf(initial.toFloat()) }
    var dragging by remember(control.key) { mutableStateOf(false) }
    val centered = wheel.value.roundToInt().coerceIn(0, options.lastIndex)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val stepDp = when {
        options.size <= 12 -> 54.dp
        options.size <= 45 -> 30.dp
        else -> 20.dp
    }
    val stepPx = with(density) { stepDp.toPx() }
    val labelEvery = if (options.size <= 12) 1 else 5

    // Follow the camera-confirmed value whenever the wheel is not being dragged.
    LaunchedEffect(control.current, control.key, options.size) {
        if (!dragging) {
            val idx = options.indexOfFirst { it.raw == control.current }
            if (idx >= 0 && idx != wheel.value.roundToInt()) {
                dragTarget = idx.toFloat()
                wheel.animateTo(idx.toFloat(), spring(dampingRatio = 0.82f, stiffness = 520f))
            }
        }
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(104.dp)) {
            Text(control.label, color = Color(0xB3FFFFFF), fontSize = 10.sp, maxLines = 1)
            Text(
                options[centered].label,
                color = NikonYellow,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text("逐格吸附 · 松手生效", color = Color(0x80FFFFFF), fontSize = 8.sp, maxLines = 1)
        }
        Box(
            Modifier
                .weight(1f)
                .height(84.dp)
                .pointerInput(control.key, options.size) {
                    detectDragGestures(
                        onDragStart = {
                            dragging = true
                            dragTarget = wheel.value
                        },
                        onDragEnd = {
                            dragging = false
                            val target = dragTarget.roundToInt().coerceIn(0, options.lastIndex)
                            scope.launch {
                                wheel.animateTo(target.toFloat(), spring(dampingRatio = 0.72f, stiffness = 820f))
                            }
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            repo.setControl(control, options[target].raw)
                        },
                        onDragCancel = {
                            dragging = false
                            val target = dragTarget.roundToInt().coerceIn(0, options.lastIndex)
                            scope.launch {
                                wheel.animateTo(target.toFloat(), spring(dampingRatio = 0.72f, stiffness = 820f))
                            }
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        val oldSnap = dragTarget.roundToInt().coerceIn(0, options.lastIndex)
                        dragTarget = (dragTarget - dragAmount.x / stepPx).coerceIn(0f, options.lastIndex.toFloat())
                        val newSnap = dragTarget.roundToInt().coerceIn(0, options.lastIndex)
                        if (newSnap != oldSnap) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            // Snap straight onto the exact notch; dragging past the half-step moves on.
                            scope.launch {
                                wheel.animateTo(newSnap.toFloat(), spring(dampingRatio = 0.7f, stiffness = 920f))
                            }
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val centerX = size.width / 2f
                val visible = (size.width / stepPx / 2f).toInt() + 2
                val pos = wheel.value
                val base = pos.roundToInt()
                val frac = pos - base
                val textPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.WHITE
                    textSize = 9.dp.toPx()
                    isAntiAlias = true
                    textAlign = android.graphics.Paint.Align.CENTER
                    alpha = 150
                }
                for (offset in -visible..visible) {
                    val i = base + offset
                    if (i !in options.indices) continue
                    val x = centerX + (offset - frac) * stepPx
                    val major = i % labelEvery == 0
                    drawLine(
                        color = if (i == centered) NikonYellow else Color(0x66FFFFFF),
                        start = androidx.compose.ui.geometry.Offset(x, if (major) 12f else 28f),
                        end = androidx.compose.ui.geometry.Offset(x, size.height - 20f),
                        strokeWidth = if (major) 2f else 1.5f,
                    )
                    if (major) {
                        drawContext.canvas.nativeCanvas.drawText(
                            options[i].label, x, size.height - 4f, textPaint,
                        )
                    }
                }
                // Centre pointer + notch line: reads like a gear tooth landing on the scale.
                val pointer = androidx.compose.ui.graphics.Path().apply {
                    moveTo(centerX - 6.dp.toPx(), 0f)
                    lineTo(centerX + 6.dp.toPx(), 0f)
                    lineTo(centerX, 8.dp.toPx())
                    close()
                }
                drawPath(pointer, NikonYellow)
                drawLine(
                    color = NikonYellow.copy(alpha = 0.85f),
                    start = androidx.compose.ui.geometry.Offset(centerX, 8.dp.toPx()),
                    end = androidx.compose.ui.geometry.Offset(centerX, size.height - 20f),
                    strokeWidth = 2f,
                )
            }
        }
        IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "收起调节",
                tint = Color(0xB3FFFFFF),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
@Composable
private fun ToolIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(34.dp)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (active) NikonYellow else Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}


@Composable
private fun IntervalSheet(onStart: (Int, Int) -> Unit) {
    var seconds by remember { mutableStateOf(5) }
    var count by remember { mutableStateOf(20) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("间隔拍摄", color = Paper, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        Text("间隔", color = NikonLinkTheme.colors.dim, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 2, 5, 10, 30, 60).forEach { value ->
                PickChip("${value}s", value == seconds) { seconds = value }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("张数", color = NikonLinkTheme.colors.dim, fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5, 10, 20, 50).forEach { value ->
                PickChip("$value", value == count) { count = value }
            }
            PickChip("不限", count <= 0) { count = -1 }
        }
        Spacer(Modifier.height(18.dp))
        Text(
            "开始",
            color = Color(0xFF161200),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .fillMaxWidth()
                .clip(endfieldCut(7.dp))
                .background(NikonYellow)
                .clickable { onStart(seconds, count) }
                .padding(vertical = 12.dp),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PickChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) Color(0xFF161200) else Paper,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier
            .clip(endfieldCut(7.dp))
            .background(if (selected) NikonYellow else Ink)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}


@Composable
private fun RemoteToolsSheet(
    repo: NikonLinkRepository,
    onPickInterval: () -> Unit,
    onPickDelay: () -> Unit,
) {
    val s = repo.settings
    val grid by s.gridLines.collectAsStateWithLifecycle()
    val peak by s.focusPeaking.collectAsStateWithLifecycle()
    val selfTimer by s.selfTimerSeconds.collectAsStateWithLifecycle()
    val intervalState by repo.interval.collectAsStateWithLifecycle()
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
    ) {
        Text("工具", color = Paper, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        QualityRow(s, repo)
        ToolRow(Icons.Rounded.GridOn, "网格线", grid) { s.setGridLines(it) }
        ToolRow(Icons.Rounded.CenterFocusStrong, "峰值对焦", peak) { s.setFocusPeaking(it) }
        ToolAction(
            icon = Icons.Rounded.Timelapse,
            label = if (intervalState.running) {
                "停止间隔拍摄（已拍 ${intervalState.shot} 张）"
            } else {
                "间隔拍摄设置"
            },
            onClick = {
                if (intervalState.running) repo.stopInterval() else onPickInterval()
            },
        )
        ToolAction(
            icon = Icons.Rounded.Timer,
            label = "延迟拍摄：" + if (selfTimer == 0) "关闭" else "${selfTimer}s",
            onClick = onPickDelay,
        )
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun ToolAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(endfieldCut(7.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = PaperDim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = Paper, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text("›", color = PaperDim, fontSize = 18.sp)
    }
}


@Composable
private fun QualityRow(s: com.achooluv.nikonlink.data.SettingsStore, repo: NikonLinkRepository) {
    val auto by s.liveViewAuto.collectAsStateWithLifecycle()
    val manual by s.liveViewQuality.collectAsStateWithLifecycle()
    val effective by repo.previewLevel.collectAsStateWithLifecycle()
    val labels = listOf("流畅", "标准", "高画质")
    val current = (if (auto) effective else manual).coerceIn(0, labels.lastIndex)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.HighQuality,
                contentDescription = null,
                tint = PaperDim,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("自动取景画质", color = Paper, fontSize = 14.sp)
                Text(
                    if (auto) {
                        "按网速与帧耗时自动升降档（当前：${labels[current]}）"
                    } else {
                        "已固定为手动档位"
                    },
                    color = NikonLinkTheme.colors.dim,
                    fontSize = 11.sp,
                )
            }
            androidx.compose.material3.Switch(
                checked = auto,
                onCheckedChange = { repo.setLiveViewAuto(it) },
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF161200),
                    checkedTrackColor = NikonYellow,
                ),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("画质", color = PaperDim, fontSize = 11.sp, modifier = Modifier.width(38.dp))
            labels.forEachIndexed { index, label ->
                val selected = current == index
                Text(
                    label,
                    color = if (selected) Color(0xFF161200) else PaperDim,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .clip(endfieldCut(7.dp))
                        .background(if (selected) NikonYellow else Ink)
                        .clickable {
                            // Picking a preset while auto is on fixes that preset and
                            // turns auto off, so the body does not fight the user.
                            s.setLiveViewQuality(index)
                            if (auto) repo.setLiveViewAuto(false) else repo.applyLiveViewQuality()
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        if (auto) {
            Spacer(Modifier.height(4.dp))
            Text("点任意档位会切回手动并固定该档", color = NikonLinkTheme.colors.dim, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ToolRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = PaperDim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = Paper, fontSize = 14.sp, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF161200),
                checkedTrackColor = NikonYellow,
            ),
        )
    }
}

/** Self-timer entry: timer icon when off, the chosen seconds otherwise. */
@Composable
private fun SelfTimerPill(
    seconds: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    Box(
        modifier
            .clip(endfieldCut(7.dp))
            .clickable { onClick() }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (seconds == 0) {
            Icon(
                Icons.Rounded.Timer,
                contentDescription = "延迟拍摄",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        } else {
            Text(
                "${seconds}s",
                color = if (active) NikonYellow else Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun OsdCell(
    label: String,
    value: String,
    enabled: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val alpha = if (enabled) 1f else 0.35f
    Column(
        modifier = modifier
            .clip(endfieldCut(7.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = Color(0x99FFFFFF).copy(alpha = alpha), fontSize = 9.sp)
        Text(
            value,
            color = Color.White.copy(alpha = alpha),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}





/** Sobel edge highlight at low resolution, drawn over the preview for focus peaking. */
@Composable
private fun LiveViewport(
    repo: NikonLinkRepository,
    liveState: NikonLinkRepository.LiveViewState,
    gridLines: Boolean,
    peaking: Boolean,
    focusMark: androidx.compose.ui.geometry.Offset?,
    onFocus: (androidx.compose.ui.geometry.Offset, Int, Int) -> Unit,
) {
    val previewBytes by repo.preview.collectAsStateWithLifecycle()
    val shot by repo.lastShot.collectAsStateWithLifecycle()
    val useStill = previewBytes == null
    val frame by produceState<ImageBitmap?>(initialValue = null, shot, useStill) {
        value = if (!useStill) null else shot?.let { bytes ->
            withContext(Dispatchers.Default) { com.achooluv.nikonlink.util.BitmapDecoding.sampledBytes(bytes, 2800)?.asImageBitmap() }
        }
    }
    val liveFrame by produceState<ImageBitmap?>(initialValue = null, previewBytes) {
        value = previewBytes?.let { bytes ->
            withContext(Dispatchers.Default) { com.achooluv.nikonlink.util.BitmapDecoding.sampledBytes(bytes, 2400)?.asImageBitmap() }
        }
    }
    val peakingFrame by produceState<ImageBitmap?>(initialValue = null, liveFrame, peaking) {
        if (!peaking) {
            value = null
        } else {
            val now = System.currentTimeMillis()
            val src = liveFrame
            if (src != null && now - lastPeakingAt >= 120) {
                lastPeakingAt = now
                value = withContext(Dispatchers.Default) {
                    runCatching { renderPeaking(src.asAndroidBitmap())?.asImageBitmap() }.getOrNull()
                }
            }
        }
    }
    val live = liveFrame
    val still = frame
    val shown = live ?: still
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (shown == null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Rounded.PhotoCamera,
                    contentDescription = null,
                    tint = PaperDim,
                    modifier = Modifier.size(40.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    when (liveState) {
                        NikonLinkRepository.LiveViewState.Starting -> "正在获取取景画面"
                        NikonLinkRepository.LiveViewState.Failed -> "未收到取景画面"
                        else -> "等待取景"
                    },
                    color = Paper,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    if (liveState == NikonLinkRepository.LiveViewState.Failed) {
                        "请确认相机 Wi-Fi 仍已连接"
                    } else {
                        "相机数据会自动显示"
                    },
                    color = NikonLinkTheme.colors.dim,
                    fontSize = 11.sp,
                )
            }
        } else {
            // Fit the entire frame inside the centre area (between the rails), letterboxed
            // on pure black — never cropped and never covered by controls.
            val aspect = shown.width.toFloat() / shown.height.coerceAtLeast(1).toFloat()
            Box(
                Modifier
                    .aspectRatio(aspect)
                    .pointerInput(aspect, live != null) {
                        detectTapGestures { offset ->
                            if (live != null) onFocus(offset, size.width, size.height)
                        }
                    },
            ) {
                Image(
                    bitmap = live ?: still!!,
                    contentDescription = "实时取景",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                if (live != null) {
                    val peakOverlay = peakingFrame
                    if (peakOverlay != null) {
                        Image(
                            bitmap = peakOverlay,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            alpha = 0.8f,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (gridLines) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        val stroke = 1.dp.toPx()
                        val color = Color(0x66FFFFFF)
                        for (i in 1..2) {
                            val x = size.width * i / 3f
                            val y = size.height * i / 3f
                            drawLine(color, androidx.compose.ui.geometry.Offset(x, 0f),
                                androidx.compose.ui.geometry.Offset(x, size.height), stroke)
                            drawLine(color, androidx.compose.ui.geometry.Offset(0f, y),
                                androidx.compose.ui.geometry.Offset(size.width, y), stroke)
                        }
                    }
                }
                val mark = focusMark
                if (mark != null) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        val half = 10.dp.toPx()
                        val stroke = 1.5.dp.toPx()
                        drawRect(
                            color = NikonYellow,
                            topLeft = androidx.compose.ui.geometry.Offset(mark.x - half, mark.y - half),
                            size = androidx.compose.ui.geometry.Size(half * 2, half * 2),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                        )
                    }
                }
            }
        }
    }
}
private fun renderPeaking(source: android.graphics.Bitmap): android.graphics.Bitmap? {
    if (source.width <= 0 || source.height <= 0) return null
    val scale = 400f / source.width
    val w = (source.width * scale).toInt().coerceAtLeast(1)
    val h = (source.height * scale).toInt().coerceAtLeast(1)
    val small = if (w < source.width) android.graphics.Bitmap.createScaledBitmap(source, w, h, true) else source
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    if (small !== source) small.recycle()
    val luma = IntArray(w * h)
    for (i in pixels.indices) {
        val c = pixels[i]
        luma[i] = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
    }
    val out = IntArray(w * h)
    for (y in 1 until h - 1) {
        for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = -luma[i - w - 1] - 2 * luma[i - 1] - luma[i + w - 1] +
                luma[i - w + 1] + 2 * luma[i + 1] + luma[i + w + 1]
            val gy = -luma[i - w - 1] - 2 * luma[i - w] - luma[i - w + 1] +
                luma[i + w - 1] + 2 * luma[i + w] + luma[i + w + 1]
            if (kotlin.math.abs(gx) + kotlin.math.abs(gy) > 85) out[i] = -0xC4D0
        }
    }
    val overlay = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    overlay.setPixels(out, 0, w, 0, 0, w, h)
    return overlay
}

private var lastPeakingAt = 0L

/** Decodes a JPEG down to roughly [maxDim] px, so a 24 MP shot is never fully inflated. */


/** Ruler-style picker: drag the tick strip, release to write. */
@Composable
private fun RulerPicker(
    label: String,
    options: List<NikonLinkRepository.ParamOption>,
    currentRaw: Int,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
    onCommit: (Int) -> Unit,
) {
    if (options.isEmpty()) return
    val initial = options.indexOfFirst { it.raw == currentRaw }.let { if (it < 0) 0 else it }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val wheel = remember(label, options) { Animatable(initial.toFloat()) }
    var dragTarget by remember(label, options) { mutableFloatStateOf(initial.toFloat()) }
    val labelEvery = if (options.size <= 12) 1 else 5

    val centered = wheel.value.roundToInt().coerceIn(0, options.lastIndex)
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Few options need wider spacing so every label stays readable.
    val stepDp = if (options.size <= 8) 56.dp else 22.dp
    val stepPx = with(density) { stepDp.toPx() }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = NikonLinkTheme.colors.dim, fontSize = 12.sp)
            Text(
                "完成",
                color = NikonYellow,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(endfieldCut(7.dp))
                    .clickable { onCommit(options[centered].raw) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        Text(
            options[centered].label,
            color = Paper,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(84.dp)
                .pointerInput(label, options) {
                    detectDragGestures(
                        onDragStart = { dragTarget = wheel.value },
                        onDragEnd = {
                            val target = dragTarget.roundToInt().coerceIn(0, options.lastIndex)
                            scope.launch {
                                wheel.animateTo(target.toFloat(), spring(dampingRatio = 0.72f, stiffness = 820f))
                            }
                        },
                        onDragCancel = {
                            val target = dragTarget.roundToInt().coerceIn(0, options.lastIndex)
                            scope.launch {
                                wheel.animateTo(target.toFloat(), spring(dampingRatio = 0.72f, stiffness = 820f))
                            }
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        val oldSnap = dragTarget.roundToInt().coerceIn(0, options.lastIndex)
                        dragTarget = (dragTarget - dragAmount.x / stepPx).coerceIn(0f, options.lastIndex.toFloat())
                        val newSnap = dragTarget.roundToInt().coerceIn(0, options.lastIndex)
                        if (newSnap != oldSnap) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch {
                                wheel.animateTo(newSnap.toFloat(), spring(dampingRatio = 0.7f, stiffness = 920f))
                            }
                        }
                    }
                },
        ) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val centerX = size.width / 2f
                val visible = (size.width / stepPx / 2f).toInt() + 2
                val pos = wheel.value
                val base = pos.roundToInt()
                val frac = pos - base
                val textPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.WHITE
                    textSize = 9.dp.toPx()
                    isAntiAlias = true
                    textAlign = android.graphics.Paint.Align.CENTER
                    alpha = 160
                }
                for (offset in -visible..visible) {
                    val i = base + offset
                    if (i !in options.indices) continue
                    val x = centerX + (offset - frac) * stepPx
                    val major = i % labelEvery == 0
                    drawLine(
                        color = if (i == centered) NikonYellow else Color(0x66FFFFFF),
                        start = androidx.compose.ui.geometry.Offset(x, if (major) 12f else 28f),
                        end = androidx.compose.ui.geometry.Offset(x, size.height - 22f),
                        strokeWidth = if (major) 2f else 1.5f,
                    )
                    if (major) {
                        drawContext.canvas.nativeCanvas.drawText(
                            options[i].label, x, size.height - 4f, textPaint,
                        )
                    }
                }
                val pointer = androidx.compose.ui.graphics.Path().apply {
                    moveTo(centerX - 6.dp.toPx(), 0f)
                    lineTo(centerX + 6.dp.toPx(), 0f)
                    lineTo(centerX, 8.dp.toPx())
                    close()
                }
                drawPath(pointer, NikonYellow)
                drawLine(
                    color = NikonYellow.copy(alpha = 0.85f),
                    start = androidx.compose.ui.geometry.Offset(centerX, 8.dp.toPx()),
                    end = androidx.compose.ui.geometry.Offset(centerX, size.height - 22f),
                    strokeWidth = 2f,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "逐格吸附 · 点右上角「完成」生效",
            color = NikonLinkTheme.colors.dim,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(20.dp))
    }
}
private val LIVE_VIEW_SUPPORTED = listOf(
    "Z9", "Z8", "Z7II", "Z7", "Z6III", "Z6II", "Z6",
    "Z5II", "Z5IIC", "Z50II", "Z30", "Zf", "ZR", "D6", "D780",
)

private val LIVE_VIEW_UNSUPPORTED = listOf("Z5", "Z50", "Zfc")

@Composable
private fun LiveViewModelsDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = InkRaised,
        titleContentColor = Paper,
        textContentColor = PaperDim,
        title = { Text("实时取景支持机型", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("支持（尼康 NX Tether 官方列表）", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(LIVE_VIEW_SUPPORTED.joinToString(" · "), color = PaperDim, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(12.dp))
                Text("不支持", color = Ember, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(LIVE_VIEW_UNSUPPORTED.joinToString(" · "), color = PaperDim, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                Text(
                    "未列出的机型多半可以连接与拍摄，但取景画面可能无法获取。",
                    color = NikonLinkTheme.colors.dim,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        },
        confirmButton = {
            Text("知道了", color = NikonYellow, modifier = Modifier.padding(8.dp).clickable { onDismiss() })
        },
    )
}

@Composable
private fun ParameterStrip(
    controls: List<NikonLinkRepository.CameraControl>,
    repo: NikonLinkRepository,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
    selectedKey: String?,
    onPick: (NikonLinkRepository.CameraControl) -> Unit,
) {
    val keys = listOf("mode", "aperture", "iso", "shutter", "ev", "wb", "drive", "focus")
    val items = keys.mapNotNull { key -> controls.find { it.key == key } }
    if (items.isEmpty()) return
    Row(
        Modifier
            .fillMaxWidth()
            .background(Ink)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { control ->
            val active = selectedKey == control.key
            val writable = control.writable && control.options.isNotEmpty()
            Column(
                Modifier
                    .clip(if (active) endfieldCut(7.dp) else androidx.compose.ui.graphics.RectangleShape)
                    .background(if (active) NikonYellow else InkRaised)
                    .border(1.dp, if (active) NikonYellow else InkLine)
                    .clickable { onPick(control) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    control.label,
                    color = if (active) Ink.copy(alpha = 0.7f) else PaperDim,
                    fontSize = 9.sp,
                    maxLines = 1,
                )
                Text(
                    repo.controlLabel(control),
                    color = when {
                        active -> Ink
                        !writable -> PaperDim.copy(alpha = 0.55f)
                        else -> Paper
                    },
                    fontFamily = SairaFont,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}
