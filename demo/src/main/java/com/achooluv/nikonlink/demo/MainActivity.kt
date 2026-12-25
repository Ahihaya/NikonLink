package com.achooluv.nikonlink.demo

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext

/** What the local viewer should show (asset name + header text). */
data class ViewerState(val asset: String, val name: String, val detail: String)

enum class DemoTab(val label: String, val icon: ImageVector) {
    CONNECT("连接", Icons.Rounded.Link),
    BROWSE("浏览", Icons.Rounded.PhotoLibrary),
    REMOTE("遥控", Icons.Rounded.PhotoCamera),
    CLOUD("云创", Icons.Rounded.Palette),
    SETTINGS("设置", Icons.Rounded.Settings),
}

/**
 * Screenshot demo. `adb shell am start -n com.achooluv.nikonlink.demo/.MainActivity --es scene <name>`
 * opens a given screen directly: connect-bt, connect-ap, connect-sta, browse, browse-local,
 * viewer, remote, cloud, settings.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val scene = intent.getStringExtra("scene") ?: "connect-bt"
        if (scene == "remote") {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        setContent { DemoApp(scene) }
    }
}

@Composable
private fun DemoApp(scene: String) {
    val activity = LocalContext.current as? ComponentActivity
    var tab by remember {
        mutableStateOf(
            when {
                scene == "remote" -> DemoTab.REMOTE
                scene == "cloud" -> DemoTab.CLOUD
                scene == "settings" -> DemoTab.SETTINGS
                scene.startsWith("browse") || scene == "viewer" -> DemoTab.BROWSE
                else -> DemoTab.CONNECT
            },
        )
    }
    var connMode by remember {
        mutableIntStateOf(
            when (scene) {
                "connect-ap" -> 1
                "connect-sta" -> 2
                else -> 0
            },
        )
    }
    var browseLocal by remember { mutableStateOf(scene == "browse-local" || scene == "viewer") }
    var viewer by remember {
        mutableStateOf(
            if (scene == "viewer") {
                ViewerState("recent-01.jpg", "_AHI1228_2MP.jpg", "5 / 50 · 529 KB · 已接收")
            } else {
                null
            },
        )
    }

    if (tab == DemoTab.REMOTE) {
        RemotePage(
            onExit = {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                tab = DemoTab.CONNECT
            },
        )
        return
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
        Scaffold(
            containerColor = Ink,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                DemoTabBar(
                    tabs = DemoTab.entries.map { it.label to it.icon },
                    current = tab.ordinal,
                    onSelect = { index ->
                        tab = DemoTab.entries[index]
                        if (tab == DemoTab.REMOTE) {
                            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    },
                )
            },
        ) { inner ->
            Box(Modifier.fillMaxSize().padding(inner).statusBarsPadding()) {
                when (tab) {
                    DemoTab.CONNECT -> ConnectPage(
                        mode = connMode,
                        onMode = { connMode = it },
                        onOpenRecent = { viewer = it },
                        onOpenLocal = {
                            browseLocal = true
                            tab = DemoTab.BROWSE
                        },
                        onRemote = {
                            tab = DemoTab.REMOTE
                            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        },
                    )
                    DemoTab.BROWSE -> BrowsePage(
                        local = browseLocal,
                        onLocal = { browseLocal = it },
                        onOpen = { viewer = it },
                    )
                    DemoTab.CLOUD -> CloudPage()
                    DemoTab.SETTINGS -> SettingsPage()
                    DemoTab.REMOTE -> Unit
                }
            }
        }
        val current = viewer
        if (current != null) {
            ViewerPage(current, onClose = { viewer = null })
        }
    }
}
