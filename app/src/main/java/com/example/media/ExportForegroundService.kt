package com.example.media

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import com.example.MainActivity
import com.example.R
import com.example.model.ExportUiState
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service keeping media exports alive when the app moves to the background
 * or the screen locks, paired with a partial wake lock and live progress notification.
 */
@UnstableApi
class ExportForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var notificationManager: NotificationManager? = null

    private var lastNotifyMs = 0L
    private var lastNotifyPct = -1
    private var lastNotifyStage = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        createNotificationChannels()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_EXPORT) {
            ExportSessionManager.cancelExport(this)
            stopServiceCleanly()
            return START_NOT_STICKY
        }

        val initial = (ExportSessionManager.exportState.value as? ExportUiState.Processing)
            ?: ExportUiState.Processing(0, "Procesare media în fundal...", "")
        startForegroundCompat(buildProgressNotification(initial))
        acquireWakeLock()

        if (observerJob == null) {
            observerJob = serviceScope.launch {
                ExportSessionManager.exportState.collectLatest { state ->
                    when (state) {
                        is ExportUiState.Processing -> {
                            val now = SystemClock.elapsedRealtime()
                            val pctDiff = abs(state.progressPercent - lastNotifyPct)
                            val stageChanged = state.stageLabel != lastNotifyStage
                            if (lastNotifyPct < 0 || pctDiff >= 2 || stageChanged || (now - lastNotifyMs) >= 450L) {
                                lastNotifyMs = now
                                lastNotifyPct = state.progressPercent
                                lastNotifyStage = state.stageLabel
                                notifyIfAllowed(NOTIFICATION_ID_PROGRESS, buildProgressNotification(state))
                            }
                        }
                        is ExportUiState.Success -> {
                            notifyIfAllowed(NOTIFICATION_ID_RESULT, buildResultNotification(
                                title = "Export finalizat · Video HDR+",
                                text = "${state.fileName} (${state.summary})",
                                isError = false
                            ))
                            stopServiceCleanly()
                        }
                        is ExportUiState.Error -> {
                            notifyIfAllowed(NOTIFICATION_ID_RESULT, buildResultNotification(
                                title = "Export oprit",
                                text = state.message,
                                isError = true
                            ))
                            stopServiceCleanly()
                        }
                        ExportUiState.Idle -> {
                            stopServiceCleanly()
                        }
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        ExportSessionManager.cancelExport(this)
        stopServiceCleanly()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        observerJob = null
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            startForeground(
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID_PROGRESS, notification)
        }
    }

    private fun stopServiceCleanly() {
        releaseWakeLock()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun acquireWakeLock() {
        runCatching {
            val wl = wakeLock ?: return
            if (!wl.isHeld) {
                wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            val wl = wakeLock ?: return
            if (wl.isHeld) {
                wl.release()
            }
        }
    }

    private fun canPostNotifications(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun notifyIfAllowed(id: Int, notification: Notification) {
        if (!canPostNotifications()) return
        runCatching { notificationManager?.notify(id, notification) }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = notificationManager ?: return

        val progressChannel = NotificationChannel(
            CHANNEL_ID_PROGRESS,
            "Export Media în Fundal",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Afișează progresul exportului video, foto și audio când aplicația este în fundal."
            setShowBadge(false)
        }
        val resultChannel = NotificationChannel(
            CHANNEL_ID_RESULT,
            "Finalizare Export",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifică atunci când un fișier exportat este salvat în Galerie."
        }
        nm.createNotificationChannel(progressChannel)
        nm.createNotificationChannel(resultChannel)
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            101,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelPendingIntent(): PendingIntent {
        val intent = Intent(this, ExportForegroundService::class.java).apply {
            action = ACTION_CANCEL_EXPORT
        }
        return PendingIntent.getService(
            this,
            102,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildProgressNotification(state: ExportUiState.Processing): Notification {
        val etaPart = if (state.etaLabel.isNotBlank()) " · ${state.etaLabel}" else ""
        val subText = "${state.progressPercent}%$etaPart"
        return NotificationCompat.Builder(this, CHANNEL_ID_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_hdr_export)
            .setContentTitle("Video HDR+ · Export în curs")
            .setContentText(state.stageLabel)
            .setSubText(subText)
            .setProgress(100, state.progressPercent.coerceIn(0, 100), state.progressPercent <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppPendingIntent())
            .addAction(0, "Anulează", cancelPendingIntent())
            .build()
    }

    private fun buildResultNotification(title: String, text: String, isError: Boolean): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID_RESULT)
            .setSmallIcon(R.drawable.ic_stat_hdr_export)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(if (isError) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openAppPendingIntent())
            .build()
    }

    companion object {
        private const val CHANNEL_ID_PROGRESS = "video_hdr_export_progress"
        private const val CHANNEL_ID_RESULT = "video_hdr_export_result"
        private const val NOTIFICATION_ID_PROGRESS = 4001
        private const val NOTIFICATION_ID_RESULT = 4002
        private const val ACTION_START_EXPORT = "com.example.action.START_EXPORT"
        private const val ACTION_CANCEL_EXPORT = "com.example.action.CANCEL_EXPORT"
        private const val WAKE_LOCK_TAG = "VideoHDRPlus:ExportWakeLock"
        private const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L

        fun start(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, ExportForegroundService::class.java).apply {
                action = ACTION_START_EXPORT
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, ExportForegroundService::class.java))
            }
        }
    }
}
