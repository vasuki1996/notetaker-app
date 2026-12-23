package app.notetaker

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.util.concurrent.atomic.AtomicInteger

/** Foreground service that keeps the process alive while notes or chat replies are being written. */
class JobService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { Core.cancelCurrent(); return START_NOT_STICKY }
        val n = build(intent?.getStringExtra("title") ?: "Working", -1)
        if (android.os.Build.VERSION.SDK_INT >= 29)
            startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(3, n)
        return START_NOT_STICKY
    }

    private fun build(text: String, pct: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("job", "Working", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "job").setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("Notetaker")
            .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent(this))
            .setProgress(100, pct.coerceAtLeast(0), pct < 0).build()
    }

    companion object {
        fun stopIntent(c: Context): PendingIntent = PendingIntent.getService(c, 1, Intent(c, JobService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        private val count = AtomicInteger(0)
        private lateinit var appCtx: Context
        fun begin(ctx: Context, title: String) {
            appCtx = ctx.applicationContext
            if (count.getAndIncrement() == 0) appCtx.startForegroundService(Intent(appCtx, JobService::class.java).putExtra("title", title))
        }
        fun end() { if (count.decrementAndGet() <= 0) { count.set(0); appCtx.stopService(Intent(appCtx, JobService::class.java)) } }
        fun update(text: String, pct: Int) {
            val nm = appCtx.getSystemService(NotificationManager::class.java)
            val open = PendingIntent.getActivity(appCtx, 0, Intent(appCtx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            nm.notify(3, NotificationCompat.Builder(appCtx, "job").setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("Notetaker")
                .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent(appCtx)).setProgress(100, pct, false).build())
        }
    }
}
