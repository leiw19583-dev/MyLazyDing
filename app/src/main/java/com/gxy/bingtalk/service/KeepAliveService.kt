package com.gxy.bingtalk.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cn.jpush.android.api.JPushInterface
import com.gxy.bingtalk.R
import com.gxy.bingtalk.ui.MainActivity

/**
 * 前台保活服务：
 * 1. 常驻前台通知，降低系统在息屏/静置时杀死进程及推送长连接的概率
 * 2. 持有 WifiLock + PARTIAL_WAKE_LOCK，防止息屏后 Wi-Fi/CPU 休眠导致网络链路断开
 * 3. 监听网络变化，断网重连后自动恢复 JPush 推送连接
 * 4. 每 5 分钟通过 AlarmManager 触发一次心跳巡检，确保推送链路在线
 */
class KeepAliveService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        acquireLocks()
        registerNetworkMonitor()
        scheduleNextHeartbeat()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        if (intent?.action == ACTION_HEARTBEAT) {
            Log.d(TAG, "心跳巡检：检查 JPush 推送状态")
            ensurePushAlive()
            scheduleNextHeartbeat()
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "远程打卡保活服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持后台推送与定时打卡连接"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LazyDing 运行中")
            .setContentText("正在保持远程打卡与定时任务连接")
            .setSmallIcon(R.mipmap.logo_round)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    private fun acquireLocks() {
        try {
            val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock == null || wakeLock?.isHeld == false) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LazyDing:KeepAliveWakeLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (wifiLock == null || wifiLock?.isHeld == false) {
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "LazyDing:KeepAliveWifiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "获取 WakeLock/WifiLock 失败", e)
        }
    }

    private fun registerNetworkMonitor() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.d(TAG, "网络已恢复，确保 JPush 推送重连")
                    ensurePushAlive()
                }
            }
            networkCallback = callback
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, callback)
            }
        } catch (e: Exception) {
            Log.e(TAG, "注册网络监听失败", e)
        }
    }

    private fun ensurePushAlive() {
        try {
            if (JPushInterface.isPushStopped(applicationContext)) {
                Log.d(TAG, "检测到 JPush 已停止，正在恢复推送")
                JPushInterface.resumePush(applicationContext)
            }
        } catch (e: Exception) {
            Log.e(TAG, "恢复 JPush 失败", e)
        }
    }

    private fun scheduleNextHeartbeat() {
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, KeepAliveService::class.java).apply {
            action = ACTION_HEARTBEAT
        }
        val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                HEARTBEAT_REQ_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                HEARTBEAT_REQ_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val triggerAt = System.currentTimeMillis() + HEARTBEAT_INTERVAL_MS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } else {
            alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    override fun onDestroy() {
        try {
            networkCallback?.let {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(it)
            }
        } catch (_: Exception) {
        }
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "KeepAliveService"
        private const val CHANNEL_ID = "lazyding_keep_alive"
        private const val NOTIFICATION_ID = 10086
        private const val HEARTBEAT_REQ_CODE = 10087
        private const val HEARTBEAT_INTERVAL_MS = 5 * 60 * 1000L
        const val ACTION_HEARTBEAT = "com.gxy.bingtalk.ACTION_KEEP_ALIVE_HEARTBEAT"

        fun start(context: Context) {
            try {
                val intent = Intent(context, KeepAliveService::class.java)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                Log.e(TAG, "启动保活服务失败", e)
            }
        }
    }
}
