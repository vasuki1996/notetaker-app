package app.notetaker

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlin.concurrent.thread

/** Foreground service so model downloads survive the screen turning off. */
class DownloadService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        running = true
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("dl", "Model download", NotificationManager.IMPORTANCE_LOW))
        fun note(text: String, pct: Int) = NotificationCompat.Builder(this, "dl")
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Notetaker models")
            .setContentText(text).setOnlyAlertOnce(true).setOngoing(true)
            .setProgress(100, pct.coerceAtLeast(0), pct < 0).build()
        val first = note("Starting...", -1)
        if (android.os.Build.VERSION.SDK_INT >= 29)
            startForeground(1, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(1, first)
        val wl = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notetaker:dl").apply { acquire(6 * 60 * 60 * 1000L) }
        thread(name = "download") {
            try {
                ModelStore(this).download { name, p ->
                    status = name; pct = p
                    nm.notify(1, note(name, p))
                }
                status = "done"; pct = 100; error = null
            } catch (e: Throwable) { error = e.message ?: e.toString(); status = "failed" }
            finally { running = false; wl.release(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }
        return START_NOT_STICKY
    }

    companion object {
        @Volatile var running = false
        @Volatile var status = ""
        @Volatile var pct = -1
        @Volatile var error: String? = null
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, DownloadService::class.java))
    }
}
