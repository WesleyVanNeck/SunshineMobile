package dev.sunshinemobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/* Starts the host after boot: by itself with root, otherwise with a notification to tap. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val c = context.applicationContext
        KeepAlive.hostStopped(c, byUser = true) // files from before the reboot
        if (!KeepAlive.autostart(c)) return
        val pending = goAsync()
        Thread {
            try {
                // The root manager may still be starting up.
                repeat(5) { if (KeepAlive.startHost(c)) return@Thread else Thread.sleep(5000) }
                notifyToStart(c)
            } finally {
                pending.finish()
            }
        }.start()
    }

    private fun notifyToStart(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("boot", "Start after boot", NotificationManager.IMPORTANCE_HIGH))
        val tap = PendingIntent.getActivity(c, 0, Intent(c, StartActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(2, Notification.Builder(c, "boot")
            .setContentTitle("Sunshine Mobile")
            .setContentText("Tap to start the host")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(tap).setAutoCancel(true).build())
    }
}
