package com.nx.optimizer.services.monitoring

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.datastore.preferences.core.intPreferencesKey
import com.nx.optimizer.MainActivity
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.dataStore
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.platform.DeviceMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Background monitoring service (Phase: services depth).
 *
 * While enabled from Settings, records the same real metric snapshots the
 * dashboard records (DeviceMetrics + native health score) into Room on the
 * user's configured monitoring interval, so history/charts keep filling even
 * when the app UI is closed. Runs as a foreground service with a persistent,
 * honest notification showing the latest measured values — Android requires
 * the notification for background work, and the user can stop the service at
 * any time from Settings or the notification's tap target (opens the app).
 *
 * Honest limits: Android may still defer/stop the service under Doze or when
 * the user force-stops the app; the service never claims otherwise and does
 * not attempt restart hacks beyond START_STICKY semantics.
 */
class MonitoringService : Service() {
    private val scope = CoroutineScope(Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIF_ID, buildNotification("Monitoring started — collecting real device metrics."))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loop == null) {
            loop = scope.launch { runLoop() }
        }
        return START_STICKY
    }

    private suspend fun runLoop() {
        val app = applicationContext as NXOptimizerApp
        while (true) {
            val intervalSec = readIntervalSec()
            recordOnce(app)
            delay(intervalSec * 1000L)
        }
    }

    private suspend fun readIntervalSec(): Int {
        // Same DataStore key as the dashboard/Settings ("monitor_interval_sec", 1–10s
        // for the foreground UI). Background recording deliberately floors at 30s —
        // sampling every few seconds forever would waste battery; the Settings
        // toggle copy states this plainly.
        val ctx = applicationContext
        return try {
            val prefs = ctx.dataStore.data.first()
            maxOf(prefs[intPreferencesKey("monitor_interval_sec")] ?: DEFAULT_INTERVAL_SEC, BACKGROUND_FLOOR_SEC)
        } catch (e: Exception) {
            DEFAULT_INTERVAL_SEC
        }
    }

    private suspend fun recordOnce(app: NXOptimizerApp) {
        try {
            val s = DeviceMetrics.snapshot(applicationContext)
            val charging = if (s.battery.charging) 1 else 0
            app.repository.metrics.record(
                DeviceMetricEntity(
                    timestamp = System.currentTimeMillis(),
                    cpuPct = s.cpuPct, ramUsedPct = s.ram.usedPct, storageUsedPct = s.storage.usedPct,
                    batteryPct = s.battery.pct, batteryTempC = s.battery.tempC,
                    thermalStatus = maxOf(0, s.thermalStatus), healthScore = s.health, charging = charging
                )
            )
            val text = "Health ${s.health}/100 · CPU ${formatPct(s.cpuPct)} · RAM ${formatPct(s.ram.usedPct)} · Battery ${s.battery.pct}%"
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(text))
        } catch (e: Exception) {
            // A single failed sample must not kill the loop; the next tick retries.
        }
    }

    private fun formatPct(v: Double): String = if (v >= 0) String.format("%.0f%%", v) else "N/A"

    private fun buildNotification(text: String): Notification {
        val tap = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder
            .setContentTitle("NX background monitoring")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(tap)
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Background monitoring", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Persistent notification while NX records device metrics in the background"
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        loop?.cancel()
        loop = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "nx_monitoring"
        private const val NOTIF_ID = 3001
        private const val DEFAULT_INTERVAL_SEC = 60
        private const val BACKGROUND_FLOOR_SEC = 30

        fun start(context: Context) {
            val intent = Intent(context, MonitoringService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitoringService::class.java))
        }
    }
}
