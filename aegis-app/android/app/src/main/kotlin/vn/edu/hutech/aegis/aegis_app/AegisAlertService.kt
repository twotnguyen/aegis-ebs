package vn.edu.hutech.aegis.aegis_app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * Keeps the EBSP/2.0 TLS socket alive while AEGIS-EBS runs in background on Android 12–15+,
 * holding PARTIAL_WAKE_LOCK + WifiLock, and fires high-priority Full-Screen Intent alarm
 * notifications capable of waking the lock screen for CRITICAL / EMERGENCY alerts.
 */
class AegisAlertService : Service() {
    companion object {
        const val CHANNEL_STATUS = "aegis_status"
        const val CHANNEL_CRITICAL = "aegis_critical"
        const val STATUS_NOTIF_ID = 9440
        const val CRITICAL_NOTIF_ID = 9443

        const val ACTION_START_OR_UPDATE = "vn.edu.hutech.aegis.ACTION_START_OR_UPDATE"
        const val ACTION_STOP = "vn.edu.hutech.aegis.ACTION_STOP"

        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_BODY = "extra_body"
        const val EXTRA_ALERT_ID = "aegis_urgent_alert_id"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var activeUrgentAlertId: String? = null
            private set

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val statusCh = NotificationChannel(
                CHANNEL_STATUS,
                "AEGIS-EBS Trạng thái kết nối",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Duy trì kết nối TLS :9443 nhận cảnh báo khẩn cấp chạy nền"
                setShowBadge(false)
            }
            nm.createNotificationChannel(statusCh)

            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val critCh = NotificationChannel(
                CHANNEL_CRITICAL,
                "AEGIS-EBS Cảnh báo KHẨN CẤP",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Báo động toàn màn hình khi có cháy, khí gas hoặc lệnh sơ tán"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 700)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(alarmUri, audioAttrs)
            }
            nm.createNotificationChannel(critCh)
        }

        fun showUrgentFullScreenNotification(
            context: Context,
            alertId: String,
            priority: String,
            title: String,
            body: String
        ) {
            ensureChannels(context)
            activeUrgentAlertId = alertId
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_ALERT_ID, alertId)
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val fullScreenPi = PendingIntent.getActivity(context, CRITICAL_NOTIF_ID, launchIntent, pendingFlags)

            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            val notif = NotificationCompat.Builder(context, CHANNEL_CRITICAL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("[$priority] $title")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setSound(alarmUri)
                .setVibrate(longArrayOf(0, 500, 200, 500, 200, 700))
                .setContentIntent(fullScreenPi)
                .setFullScreenIntent(fullScreenPi, true)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(CRITICAL_NOTIF_ID, notif)

            // Briefly wake screen if sleeping so full-screen alarm is immediately visible.
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isInteractive) {
                    @Suppress("DEPRECATION")
                    val screenLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "aegis:emergency_screen_wake"
                    )
                    screenLock.acquire(4_000L)
                }
            } catch (_: Exception) {
                // Best-effort screen wake; fullScreenIntent already handles lock-screen wakeup.
            }
        }

        fun cancelUrgentNotification(context: Context) {
            activeUrgentAlertId = null
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(CRITICAL_NOTIF_ID)
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isRunning = false
                releaseLocks()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "AEGIS-EBS đang trực cảnh báo"
                val body = intent?.getStringExtra(EXTRA_BODY) ?: "Duy trì kết nối an toàn tới máy chủ cảnh báo"
                val notif = buildStatusNotification(title, body)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        STATUS_NOTIF_ID,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(STATUS_NOTIF_ID, notif)
                }
                isRunning = true
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        releaseLocks()
        super.onDestroy()
    }

    private fun buildStatusNotification(title: String, body: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val contentPi = PendingIntent.getActivity(this, STATUS_NOTIF_ID, openIntent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPi)
            .build()
    }

    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aegis:alert_service_wakelock")
                    .apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire()
            }
        } catch (_: Exception) {}

        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "aegis:alert_service_wifilock")
                    .apply { setReferenceCounted(false) }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        } catch (_: Exception) {}
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {}
        wifiLock = null
    }
}
