package com.achooluv.nikonlink.geo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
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
import org.json.JSONObject

/**
 * Keeps the process (and CPU) alive while "Bluetooth auto receive" is armed, so the
 * camera's Classic Bluetooth dial-in / BLE auto-transfer requests are handled with the
 * screen off. Also mirrors the live receive progress into the ongoing notification and,
 * on Xiaomi HyperOS, into a focus notification ("超级岛") while a photo is arriving.
 */
class BluetoothLinkService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val manager by lazy { BluetoothCameraManager.get(applicationContext) }
    private var observeJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifyAt = 0L
    private var lastIslandAt = 0L
    private var islandShown = false
    private var lastIslandKey = ""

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
        clearIsland()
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
        // Separate high-importance channel used only for HyperOS focus notifications (超级岛).
        val island = NotificationChannel(CHANNEL_ISLAND_ID, "蓝牙接收状态岛", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "息屏/锁屏下在超级岛显示蓝牙照片接收进度"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(island)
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
        val receiving = st.rxExpected > 0 || st.sppConnected
        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null && (now - lastNotifyAt >= 350L || !receiving || st.rxExpected == 0)) {
            lastNotifyAt = now
            runCatching { nm.notify(NOTIFICATION_ID, buildNotification(st)) }
        }
        if (isHyperOs() && nm != null) {
            if (st.rxExpected > 0) {
                val pct = (st.rxReceived.toFloat() / st.rxExpected * 100).toInt().coerceIn(0, 100)
                val key = "$pct|${st.rxReceived / 1024}"
                if (key != lastIslandKey && now - lastIslandAt >= 400L) {
                    lastIslandKey = key
                    lastIslandAt = now
                    runCatching { postIsland(nm, st, pct) }
                }
            } else if (islandShown) {
                clearIsland()
            }
        }
    }

    private fun isHyperOs(): Boolean {
        if (!Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) &&
            !Build.BRAND.equals("Redmi", ignoreCase = true) &&
            !Build.BRAND.equals("Xiaomi", ignoreCase = true)
        ) return false
        return runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val get = clazz.getMethod("get", String::class.java)
            val ver = (get.invoke(null, "ro.mi.os.version.name") as? String).orEmpty()
            ver.isNotEmpty() || (get.invoke(null, "ro.miui.ui.version.name") as? String).orEmpty().isNotEmpty()
        }.getOrDefault(false)
    }

    /**
     * Best-effort HyperOS focus notification ("超级岛"/焦点通知). Uses the documented
     * client-side extras (`miui.focus.param` JSON + `miui.focus.pics` icon bundle).
     * HyperOS only shows it on the island when the app has focus-notification permission;
     * otherwise it degrades to a normal notification or is ignored — the ongoing
     * notification above always shows the same progress.
     */
    private fun postIsland(nm: NotificationManager, st: BtCameraState, pct: Int) {
        val receivedKb = st.rxReceived / 1024
        val expectedKb = st.rxExpected / 1024
        val speed = st.rxSpeedKbps
        val content = if (speed > 0) "$receivedKb KB / $expectedKb KB · $speed KB/s" else "$receivedKb KB / $expectedKb KB"
        val ticker = "正在接收照片 $pct%"
        val root = JSONObject()
        val p = JSONObject()
        p.put("protocol", 1)
        p.put("business", "transfer")
        p.put("enableFloat", false)
        p.put("updatable", true)
        p.put("ticker", ticker)
        p.put("tickerPic", "miui.focus.pic_ticker")
        p.put("aodTitle", "NikonLink · $ticker")
        p.put("aodPic", "miui.focus.pic_aod")
        val textInfo = JSONObject()
            .put("frontTitle", "NikonLink")
            .put("title", ticker)
            .put("content", content)
            .put("useHighLight", false)
        val pic = JSONObject().put("type", 1).put("pic", "miui.focus.pic_imageText")
        val left = JSONObject()
            .put("type", 1)
            .put("picInfo", pic)
            .put("textInfo", textInfo)
            .put("miui.focus.paramtextInfo", textInfo)
        val island = JSONObject()
            .put("islandProperty", 1)
            .put("bigIslandArea", JSONObject().put("imageTextInfoLeft", left).put("picInfo", pic))
            .put("smallIslandArea", JSONObject().put("picInfo", pic))
            .put("shareData", JSONObject().put("title", "NikonLink 蓝牙接收"))
        p.put("param_island", island)
        p.put(
            "baseInfo",
            JSONObject()
                .put("title", "正在接收照片")
                .put("content", content)
                .put("colorTitle", "#FFD60A")
                .put("type", 2),
        )
        p.put("hintInfo", JSONObject().put("type", 1).put("title", "$pct%"))
        root.put("param_v2", p)

        val builder = NotificationCompat.Builder(this, CHANNEL_ISLAND_ID)
            .setSmallIcon(R.drawable.ic_stat_nikon)
            .setContentTitle("正在接收照片")
            .setContentText(content)
            .setContentIntent(pendingLaunch())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        val picIcon = Icon.createWithResource(this, R.drawable.ic_stat_nikon)
        val pics = Bundle().apply {
            putParcelable("miui.focus.pic_ticker", picIcon)
            putParcelable("miui.focus.pic_aod", picIcon)
            putParcelable("miui.focus.pic_imageText", picIcon)
        }
        builder.addExtras(Bundle().apply { putBundle("miui.focus.pics", pics) })
        val notification = builder.build()
        notification.extras.putString("miui.focus.param", root.toString())
        nm.notify(ISLAND_ID, notification)
        islandShown = true
    }

    private fun clearIsland() {
        if (!islandShown) return
        islandShown = false
        lastIslandKey = ""
        runCatching { getSystemService(NotificationManager::class.java)?.cancel(ISLAND_ID) }
    }

    companion object {
        private const val CHANNEL_ID = "nikonlink_bt_link"
        private const val CHANNEL_ISLAND_ID = "nikonlink_island"
        private const val NOTIFICATION_ID = 4203
        private const val ISLAND_ID = 4210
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
