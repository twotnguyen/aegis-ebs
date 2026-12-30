package vn.edu.hutech.aegis.aegis_app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File

class MainActivity : FlutterActivity() {
    companion object {
        private const val UPDATER_CHANNEL = "vn.edu.hutech.aegis/updater"
        private const val ALERTS_CHANNEL = "vn.edu.hutech.aegis/alerts"
        private const val REQ_POST_NOTIFICATIONS = 9441
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AegisAlertService.ensureChannels(this)
        handleEmergencyLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleEmergencyLaunchIntent(intent)
    }

    private fun setLockScreenFlags(enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(enabled)
            setTurnScreenOn(enabled)
        } else {
            @Suppress("DEPRECATION")
            val flags = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (enabled) {
                window.addFlags(flags)
            } else {
                window.clearFlags(flags)
            }
        }
    }

    private fun handleEmergencyLaunchIntent(intent: Intent?) {
        val intentAlertId = intent?.getStringExtra(AegisAlertService.EXTRA_ALERT_ID)
        val activeId = AegisAlertService.activeUrgentAlertId
        // Only show over the lock screen when an in-process urgent alert is genuinely active (mitigates APP-06).
        // Never dismiss keyguard so full phone/admin UI remains locked behind device authentication.
        val isVerifiedActiveEmergency = !intentAlertId.isNullOrBlank() && intentAlertId == activeId
        setLockScreenFlags(isVerifiedActiveEmergency)
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, UPDATER_CHANNEL)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "installApk" -> {
                        val path = call.argument<String>("path")
                        if (path.isNullOrBlank()) {
                            result.error("INVALID_PATH", "APK path is empty", null)
                            return@setMethodCallHandler
                        }
                        try {
                            val allowedDir = File(cacheDir, "aegis_updates").canonicalFile
                            val file = File(path).canonicalFile
                            if (!file.path.startsWith(allowedDir.path + File.separator) ||
                                !file.name.endsWith(".apk", ignoreCase = true)
                            ) {
                                result.error("INVALID_PATH", "APK path outside verified updates cache", null)
                                return@setMethodCallHandler
                            }
                            if (!file.exists()) {
                                result.error("FILE_NOT_FOUND", "APK file not found: $path", null)
                                return@setMethodCallHandler
                            }
                            val authority = "${applicationContext.packageName}.fileprovider"
                            val apkUri = FileProvider.getUriForFile(this, authority, file)
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(apkUri, "application/vnd.android.package-archive")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(intent)
                            result.success(true)
                        } catch (e: Exception) {
                            result.error("INSTALL_FAILED", e.message, null)
                        }
                    }

                    "openUrl" -> {
                        val url = call.argument<String>("url")
                        if (url.isNullOrBlank()) {
                            result.error("INVALID_URL", "URL is empty", null)
                            return@setMethodCallHandler
                        }
                        try {
                            val parsed = Uri.parse(url)
                            val scheme = parsed.scheme
                            val validScheme = scheme.equals("http", ignoreCase = true) ||
                                scheme.equals("https", ignoreCase = true)
                            if (!validScheme || parsed.host.isNullOrBlank()) {
                                result.error("INVALID_URL", "Only http/https URLs are permitted", null)
                                return@setMethodCallHandler
                            }
                            val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(intent)
                            result.success(true)
                        } catch (e: Exception) {
                            result.error("OPEN_URL_FAILED", e.message, null)
                        }
                    }

                    else -> result.notImplemented()
                }
            }

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, ALERTS_CHANNEL)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "requestNotificationPermission" -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val granted = ContextCompat.checkSelfPermission(
                                this,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                ActivityCompat.requestPermissions(
                                    this,
                                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                                    REQ_POST_NOTIFICATIONS
                                )
                            }
                        }
                        result.success(true)
                    }

                    "startForegroundService", "updateServiceStatus" -> {
                        val title = call.argument<String>("title") ?: "AEGIS-EBS đang trực cảnh báo"
                        val body = call.argument<String>("body") ?: "Đang duy trì kết nối TLS :9443"
                        if (call.method == "updateServiceStatus" && !AegisAlertService.isRunning) {
                            result.success(false)
                            return@setMethodCallHandler
                        }
                        try {
                            val svcIntent = Intent(this, AegisAlertService::class.java).apply {
                                action = AegisAlertService.ACTION_START_OR_UPDATE
                                putExtra(AegisAlertService.EXTRA_TITLE, title)
                                putExtra(AegisAlertService.EXTRA_BODY, body)
                            }
                            ContextCompat.startForegroundService(this, svcIntent)
                            result.success(true)
                        } catch (e: Exception) {
                            result.error("FG_SERVICE_ERROR", e.message, null)
                        }
                    }

                    "stopForegroundService" -> {
                        try {
                            val svcIntent = Intent(this, AegisAlertService::class.java).apply {
                                action = AegisAlertService.ACTION_STOP
                            }
                            startService(svcIntent)
                            result.success(true)
                        } catch (_: Exception) {
                            result.success(false)
                        }
                    }

                    "triggerUrgentNotification" -> {
                        val alertId = call.argument<String>("alertId") ?: "urgent"
                        val priority = call.argument<String>("priority") ?: "CRITICAL"
                        val title = call.argument<String>("title") ?: "CẢNH BÁO KHẨN CẤP"
                        val body = call.argument<String>("body") ?: "Kiểm tra hướng dẫn sơ tán ngay lập tức."
                        try {
                            AegisAlertService.showUrgentFullScreenNotification(
                                this,
                                alertId,
                                priority,
                                title,
                                body
                            )
                            runOnUiThread { setLockScreenFlags(true) }
                            result.success(true)
                        } catch (e: Exception) {
                            result.error("URGENT_NOTIF_ERROR", e.message, null)
                        }
                    }

                    "cancelUrgentNotification" -> {
                        AegisAlertService.cancelUrgentNotification(this)
                        runOnUiThread { setLockScreenFlags(false) }
                        result.success(true)
                    }

                    else -> result.notImplemented()
                }
            }
    }
}
