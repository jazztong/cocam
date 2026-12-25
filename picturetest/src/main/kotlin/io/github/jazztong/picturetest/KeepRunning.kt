package io.github.jazztong.picturetest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager

/** Tells the phone that the test is at work, so that it does not stop the app or doze off meanwhile. */
class KeepRunning : Service() {
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Test at work", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val note = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle("The picture test is running")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, note)
        if (awake == null) {
            awake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "picturetest:work").also { it.acquire(LONGEST) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        awake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "work"
        private const val LONGEST = 60 * 60_000L

        fun start(context: Context) {
            context.startForegroundService(Intent(context, KeepRunning::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeepRunning::class.java))
        }
    }
}
