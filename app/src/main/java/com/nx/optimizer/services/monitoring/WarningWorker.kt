package com.nx.optimizer.services.monitoring

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nx.optimizer.MainActivity
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceMetrics
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Background thermal / battery-temperature warning check (non-root, real values only).
 *
 * Reads the CURRENT battery temperature via [DeviceMetrics.battery] (sticky
 * ACTION_BATTERY_CHANGED intent) and the CURRENT thermal status via
 * [DeviceMetrics.thermalStatus] (PowerManager, API 29+; -1 = unsupported below that).
 * Nothing is estimated or fabricated: if a reading is unavailable it simply
 * cannot trigger its warning.
 *
 * A local notification is posted only when a real threshold is crossed:
 *  - battery temperature >= [BATTERY_TEMP_WARNING_C] (43.0 °C), or
 *  - thermal status >= [PowerManager.THERMAL_STATUS_SEVERE] (3).
 *
 * POST_NOTIFICATIONS: on API 33+ the permission is runtime-granted. If it has
 * not been granted this worker skips posting SILENTLY and still returns success —
 * a missing notification permission is a user choice, not a failure to retry.
 */
class WarningWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext

        val battery = DeviceMetrics.battery(context)
        val thermalStatus = DeviceMetrics.thermalStatus(context)

        // DeviceMetrics.battery() reports -0.1 °C when the extra is absent, which
        // is safely below the threshold; thermalStatus() returns -1 when the
        // thermal API is unsupported, also safely below SEVERE.
        val tempWarning = battery.tempC >= BATTERY_TEMP_WARNING_C
        val thermalWarning = thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        if (!tempWarning && !thermalWarning) return Result.success()

        if (!notificationsAllowed(context)) return Result.success() // skip silently

        postWarning(context, battery.tempC, thermalStatus, tempWarning, thermalWarning)
        return Result.success()
    }

    /** True when posting is permitted: pre-API 33 needs no runtime grant; API 33+ must hold POST_NOTIFICATIONS. */
    private fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.areNotificationsEnabled()
    }

    private fun postWarning(
        context: Context,
        tempC: Double,
        thermalStatus: Int,
        tempWarning: Boolean,
        thermalWarning: Boolean
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Device warnings", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Warnings when the battery gets hot or the device reports severe thermal throttling"
                }
            )
        }

        val reasons = mutableListOf<String>()
        if (tempWarning) reasons += String.format(Locale.US, "Battery temperature %.1f °C (warning at %.0f °C)", tempC, BATTERY_TEMP_WARNING_C)
        if (thermalWarning) reasons += "Thermal status: ${Compat.thermalLabel(thermalStatus)}"
        val text = reasons.joinToString(" · ")

        val openApp = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Device is getting hot")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText("$text. Let the device cool down; avoid benchmarking or long gaming sessions until it does."))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()

        // Fixed id: a later check that still warns updates the same notification
        // instead of stacking a new one every period.
        nm.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val CHANNEL_ID = "nx_warnings"
        const val WORK_NAME = "nx_warning_worker"
        const val NOTIFICATION_ID = 2001
        const val BATTERY_TEMP_WARNING_C = 43.0

        /** Minimum period WorkManager allows for periodic work. */
        const val PERIOD_MINUTES = 15L

        /**
         * Enqueues the periodic warning check. KEEP means calling this on every
         * app start is safe: an already-scheduled worker is left untouched
         * (its period and next run are not reset).
         */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<WarningWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                .addTag(WORK_NAME)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Removes the periodic warning check (e.g. when the user turns warnings off in Settings). */
        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
        }
    }
}
