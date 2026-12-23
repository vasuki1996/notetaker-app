package app.notetaker

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat

/** Keeps the process alive and the mic open while the screen is off or the app is in the background. */
class RecordingService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "rec").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Notetaker is recording").setContentText("Audio stays on this phone. Tap to open.")
            .setContentIntent(open).setOngoing(true).build()
        if (android.os.Build.VERSION.SDK_INT >= 30)
            startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(2, n)
        return START_NOT_STICKY
    }
    companion object {
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, RecordingService::class.java))
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, RecordingService::class.java)) }
    }
}
