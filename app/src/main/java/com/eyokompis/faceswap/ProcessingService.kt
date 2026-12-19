package com.eyokompis.faceswap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * Keeps the process alive (foreground service + CPU wake lock) while a video is processed,
 * so work continues with the screen off or the app in the background.
 */
class ProcessingService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        val n = build(this, "Preparing…", 0, true)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, n)
        }
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "doppel:video").apply {
                acquire(6 * 60 * 60 * 1000L)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "doppel_video"
        private const val ID = 1
        private const val ID_DONE = 2

        private fun ensureChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Video processing", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }

        private fun build(ctx: Context, text: String, percent: Int, ongoing: Boolean): Notification {
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val b = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(if (ongoing) "Doppel is processing your video" else "Doppel")
                .setContentText(text)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
            if (ongoing) b.setProgress(100, percent, false)
            return b.build()
        }

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ProcessingService::class.java))
        }

        fun update(ctx: Context, text: String, percent: Int) {
            try {
                ctx.getSystemService(NotificationManager::class.java).notify(ID, build(ctx, text, percent, true))
            } catch (_: Throwable) {}
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ProcessingService::class.java))
        }

        fun done(ctx: Context, text: String) {
            try {
                ensureChannel(ctx)
                ctx.getSystemService(NotificationManager::class.java).notify(ID_DONE, build(ctx, text, 100, false))
            } catch (_: Throwable) {}
        }
    }
}
