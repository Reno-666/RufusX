package com.rufusx.app.usb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * Foreground Service kèm Partial WakeLock giữ tiến trình ghi ISO qua USB OTG ổn định
 * ngay cả khi màn hình điện thoại tắt trong quá trình ghi tệp dung lượng lớn.
 */
class FlashService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "RufusX đang ghi USB OTG"
                val progress = intent.getIntExtra(EXTRA_PROGRESS, 0)
                acquireWakeLock()
                val notif = buildNotification(title, "Đang chuẩn bị...", progress)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(NOTIF_ID, notif)
                }
            }
            ACTION_UPDATE -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "RufusX đang ghi USB OTG"
                val detail = intent.getStringExtra(EXTRA_DETAIL) ?: ""
                val progress = intent.getIntExtra(EXTRA_PROGRESS, -1)
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIF_ID, buildNotification(title, detail, progress))
            }
            ACTION_STOP -> {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RufusX::UsbFlashWakeLock").apply {
            acquire(60 * 60 * 1000L) // Tối đa 60 phút
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Tiến trình ghi USB RufusX",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Hiển thị tốc độ và tiến độ ghi tệp ISO qua USB OTG"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, detail: String, progress: Int): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (progress in 0..100) {
            builder.setProgress(100, progress, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "rufusx_flash_channel"
        private const val NOTIF_ID = 4160

        const val ACTION_START = "com.rufusx.app.FLASH_START"
        const val ACTION_UPDATE = "com.rufusx.app.FLASH_UPDATE"
        const val ACTION_STOP = "com.rufusx.app.FLASH_STOP"

        const val EXTRA_TITLE = "title"
        const val EXTRA_DETAIL = "detail"
        const val EXTRA_PROGRESS = "progress"

        fun start(context: Context, title: String) {
            val i = Intent(context, FlashService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun update(context: Context, title: String, detail: String, progress: Int) {
            val i = Intent(context, FlashService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_DETAIL, detail)
                putExtra(EXTRA_PROGRESS, progress)
            }
            context.startService(i)
        }

        fun stop(context: Context) {
            val i = Intent(context, FlashService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(i)
        }
    }
}
