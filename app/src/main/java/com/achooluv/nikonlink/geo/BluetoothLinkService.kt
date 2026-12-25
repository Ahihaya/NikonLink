package com.achooluv.nikonlink.geo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.achooluv.nikonlink.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the process (and CPU) alive while "Bluetooth auto receive" is armed, so the
 * camera's Classic Bluetooth dial-in / BLE auto-transfer requests are handled with the
 * screen off. Mirrors the live receive progress into the single ongoing notification.
 *
 * Deliberately posts ONE notification per receive. HyperOS focus notifications
 * ("超级岛" / `miui.focus.param`) only show for apps Xiaomi has authorized through its
 * XMS service (scope 20032); for a self-signed build the system accepts the focus
 * notification and then removes it again on the auth failure. Posting it alongside the
 * ongoing progress card made the two swap places in the shade over and over, so the
 * focus notification is not sent at all.
 */
class BluetoothLinkService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val manager by lazy { BluetoothCameraManager.get(applicationContext) }
    private var observeJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifyAt = 0L
    private var lastNotifyText = ""

    override fun onCreate() {
        super.onCreate()
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(manager.state.value), type)
        } catch (e: Exception) {
            android.util.Log.w("NikonLink", "无法启动蓝牙接收前台服务：${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        // Standby is a single low-power BLE link; keep the CPU awake only while a
        // receive/handover is actually in flight instead of holding a wake lock 24/7.
        updateWakeLock(manager.state.value)
        if (observeJob?.isActive != true) {
            observeJob = scope.launch {
                manager.state.collect { st -> onState(st) }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        observeJob?.cancel()
        observeJob = null
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------------------------------------------------------- wake lock

    private fun updateWakeLock(st: BtCameraState) {
        val active = st.rxExpected > 0 || st.sppConnected || st.busy
        if (active) acquireWakeLock() else releaseWakeLock()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NikonLink:btReceive").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
    }

    // ---------------------------------------------------------------- channels

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL_ID, "蓝牙自动接收照片", NotificationManager.IMPORTANCE_LOW).apply {
            description = "相机通过经典蓝牙发送待传压缩 JPG 时保持后台接收"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
        // Channel used by older builds for the HyperOS focus notification ("超级岛");
        // it is no longer posted, so drop the leftover channel once upgraded.
        runCatching { nm.deleteNotificationChannel(LEGACY_ISLAND_CHANNEL_ID) }
    }

    private fun pendingLaunch(): PendingIntent? {
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        } ?: return null
        return PendingIntent.getActivity(
            this, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun progressText(st: BtCameraState): String {
        val received = st.rxReceived / 1024
        val expected = st.rxExpected / 1024
        val speed = st.rxSpeedKbps
        return buildString {
            append("已接收 $received KB / $expected KB")
            if (speed > 0) append(" · $speed KB/s")
        }
    }

    private fun buildNotification(st: BtCameraState): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nikon)
            .setContentIntent(pendingLaunch())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        when {
            st.rxExpected > 0 -> {
                val pct = (st.rxReceived.toFloat() / st.rxExpected * 100).toInt().coerceIn(0, 100)
                b.setContentTitle("正在经蓝牙接收照片")
                    .setContentText(progressText(st))
                    .setSubText("$pct%")
                    .setProgress(100, pct, false)
            }
            st.sppConnected -> {
                b.setContentTitle("已连接相机，正在准备接收照片…")
                    .setContentText("蓝牙照片接收中")
                    .setProgress(0, 0, true)
            }
            else -> {
                b.setContentTitle("NikonLink 蓝牙自动接收")
                    .setContentText("正在等待相机发送待传照片（息屏也可接收）…")
            }
        }
        return b.build()
    }

    // ---------------------------------------------------------------- state fan-out

    private fun onState(st: BtCameraState) {
        updateWakeLock(st)
        val now = SystemClock.elapsedRealtime()
        val photoProgress = st.rxExpected >= PHOTO_MIN_EXPECTED
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val textKey = when {
            photoProgress -> "${st.rxReceived / 1024}/${st.rxExpected / 1024}/${st.rxSpeedKbps}"
            st.sppConnected -> "connecting"
            else -> "idle"
        }
        // HyperOS sheds notifications above ~5 updates/s: keep the single progress
        // notification to at most ~1 update/s while a photo is landing.
        val shouldNotify = when {
            textKey == lastNotifyText -> false
            !photoProgress -> true
            else -> now - lastNotifyAt >= 900L
        }
        if (shouldNotify) {
            lastNotifyAt = now
            lastNotifyText = textKey
            runCatching { nm.notify(NOTIFICATION_ID, buildNotification(st)) }
        }
    }

    companion object {
        private const val CHANNEL_ID = "nikonlink_bt_link"
        private const val LEGACY_ISLAND_CHANNEL_ID = "nikonlink_island"
        private const val NOTIFICATION_ID = 4203
        /** Metadata responses (auto-transfer list, object info) are < 1 KB; real photos are much larger. */
        private const val PHOTO_MIN_EXPECTED = 8 * 1024
        private const val ACTION_STOP = "com.achooluv.nikonlink.geo.STOP_BT_LINK"

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, BluetoothLinkService::class.java)
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, BluetoothLinkService::class.java).setAction(ACTION_STOP)
                context.stopService(intent)
            }
        }
    }
}
