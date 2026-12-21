package com.andmx.computeruse

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * Foreground service that owns the [android.media.projection.MediaProjection]
 * session. Android 14+ requires an active foreground service of type
 * `mediaProjection` while capturing; older versions also benefit from keeping
 * the session alive out-of-activity.
 *
 * The service does no capture itself — it just holds the foreground state so
 * [ScreenCaptor]'s VirtualDisplay/ImageReader keep receiving frames. Start it
 * after [MediaProjectionManagerHolder] has a grant.
 */
class ScreenCaptureService : Service() {
    companion object {
        private const val TAG = "ScreenCaptureService"
        private const val CHANNEL_ID = "andmx_screen_capture"
        private const val PAUSE = "com.andmx.PAUSE_CAPTURE"
        private const val RESUME = "com.andmx.RESUME_CAPTURE"
        private const val END = "com.andmx.STOP_CAPTURE"
        private const val NOTIF_ID = 0xA1

        fun start(context: Context) {
            if (!MediaProjectionManagerHolder.isAuthorized) return
            try {
                context.startForegroundService(Intent(context, ScreenCaptureService::class.java))
            } catch (failure: IllegalStateException) {
                Log.w(TAG, "Foreground capture could not start", failure)
                MediaProjectionManagerHolder.reset()
            } catch (failure: SecurityException) {
                Log.w(TAG, "Foreground capture was denied", failure)
                MediaProjectionManagerHolder.reset()
            }
        }

        fun stop(context: Context) {
            ScreenControl.pause(true)
            ScreenCaptor.get(context).release()
            if (MediaProjectionManagerHolder.isAuthorized) MediaProjectionManagerHolder.reset()
            context.stopService(Intent(context, ScreenCaptureService::class.java))
        }
    }

    private val updates = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching = false
    private val stopCapture = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) stop(this@ScreenCaptureService)
        }
    }

    override fun onCreate() {
        super.onCreate()
        androidx.core.content.ContextCompat.registerReceiver(this, stopCapture,
            android.content.IntentFilter(Intent.ACTION_SCREEN_OFF), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == END) {
            stop(this)
            return START_NOT_STICKY
        }
        Log.i(TAG, "Screen capture foreground service started")
        val grant = MediaProjectionManagerHolder.grant
        if (grant == null) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        try {
            if (!watching) ScreenControl.reset()
            when (intent?.action) {
                PAUSE -> ScreenControl.pause(true)
                RESUME -> if (screenUnlocked()) ScreenControl.pause(false)
            }
            startAsForeground()
            if (!ScreenCaptor.get(this).ensureStarted()) stopSelfResult(startId)
            else if (!watching) {
                watching = true
                updates.launch {
                    ScreenControl.changes.collect {
                        if (MediaProjectionManagerHolder.isAuthorized) runCatching { startAsForeground() }
                    }
                }
            }
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Screen capture service unavailable", failure)
            if (MediaProjectionManagerHolder.grant === grant) MediaProjectionManagerHolder.reset()
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        updates.cancel()
        ScreenControl.pause(true)
        unregisterReceiver(stopCapture)
        ScreenCaptor.get(this).release()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Android Use", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "AndMX 使用 Android Use 时的持续通知"
                },
            )
        }
        val status = ScreenControl.current
        fun action(name: String) = android.app.PendingIntent.getService(
            this, 0, Intent(this, ScreenCaptureService::class.java).setAction(name),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (status.paused) "Android Use 已暂停" else "Android Use")
            .setContentText(if (status.paused) "已接管，恢复后需重新截图" else status.target.ifBlank { "等待屏幕操作" })
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOnlyAlertOnce(true)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(android.R.drawable.ic_media_pause, if (status.paused) "恢复" else "暂停并接管",
                action(if (status.paused) RESUME else PAUSE))
            .addAction(android.R.drawable.ic_delete, "结束", action(END))
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }
}
