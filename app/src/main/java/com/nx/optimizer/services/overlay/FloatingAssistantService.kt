package com.nx.optimizer.services.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder

/** Foreground service host for the floating game assistant.
 * The overlay window itself is only attached after the user grants SYSTEM_ALERT_WINDOW
 * in Overlay Settings; the service never draws without that permission. */
class FloatingAssistantService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        val channelId = "nx_assistant"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channelId, "Floating Assistant", NotificationManager.IMPORTANCE_LOW))
        }
        val notification: Notification = Notification.Builder(this, channelId)
            .setContentTitle("NX Floating Assistant").setContentText("Gaming assistant is running")
            .setSmallIcon(android.R.drawable.ic_dialog_info).build()
        startForeground(1001, notification)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY
}
