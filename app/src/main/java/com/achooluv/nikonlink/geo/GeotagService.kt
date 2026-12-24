package com.achooluv.nikonlink.geo

import android.app.AppOpsManager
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
 * Keeps the BLE camera link and phone-location feed alive while the app is in
 * the background. Actual protocol work lives in [NikonBleManager].
 */
class GeotagService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val manager by lazy { NikonBleManager.get(applicationContext) }
    private var observeJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(manager.state.value), type)
        } catch (e: Exception) {
            // Starting a location foreground service from the background can be
            // refused by Android 12+; fail soft instead of crashing.
            android.util.Log.w("NikonLink", "无法启动定位前台服务：${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        manager.onServiceStarted()
        if (observeJob?.isActive != true) {
            observeJob = scope.launch {
                manager.state.collect { state ->
                    runCatching {
                        getSystemService(NotificationManager::class.java)
                            ?.notify(NOTIFICATION_ID, buildNotification(state))
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        observeJob?.cancel()
        observeJob = null
        manager.onServiceStopped()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "蓝牙定位",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "通过蓝牙给尼康相机发送手机 GPS 位置"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(state: GeoBleState): Notification {
        val text = when (state.phase) {
            BlePhase.Ready -> {
                val fix = state.lastFix
                if (fix != null) {
                    "已连接相机 · 定位 %.6f, %.6f".format(fix.latitude, fix.longitude)
                } else {
                    "已连接相机 · 等待手机定位"
                }
            }
            BlePhase.Scanning, BlePhase.Pairing, BlePhase.Bonding, BlePhase.Connecting ->
                state.message.ifBlank { "正在连接相机…" }
            BlePhase.Error -> state.message.ifBlank { "蓝牙定位已暂停，等待重试" }
            BlePhase.Idle -> if (state.saved) "等待连接相机" else "请先在 App 中配对相机"
        }
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = launch?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nikon)
            .setContentTitle("NikonLink 蓝牙定位")
            .setContentText(text)
            .setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "nikonlink_geotag"
        private const val NOTIFICATION_ID = 4202
        private const val ACTION_START = "com.achooluv.nikonlink.geo.START"
        private const val ACTION_STOP = "com.achooluv.nikonlink.geo.STOP"

        fun start(context: Context) {
            val intent = Intent(context, GeotagService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, GeotagService::class.java).setAction(ACTION_STOP)
            context.stopService(intent)
        }
    }
}
