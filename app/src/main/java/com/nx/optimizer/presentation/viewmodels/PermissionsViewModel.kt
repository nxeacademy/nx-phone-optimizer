package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import com.nx.optimizer.platform.UsageStatsHelper

/** One special permission NX can use, with its live state and the feature it unlocks. */
data class PermissionState(
    val id: String,
    val title: String,
    val unlocks: String,
    val granted: Boolean,
    val stateLabel: String,
    val settingsAction: String?,
    val requiredOnThisAndroid: Boolean = true
)

/**
 * State for the Permission Center: every special permission the app can use,
 * each with its REAL current state (checked through the platform's own APIs —
 * AppOps for usage access, Settings.canDrawOverlays for overlay,
 * NotificationManager for DND policy, checkSelfPermission for runtime grants)
 * and a deep link to the exact system settings page that controls it.
 * Nothing here requests a permission directly except POST_NOTIFICATIONS,
 * which is a normal runtime permission.
 */
class PermissionsViewModel(app: Application) : AndroidViewModel(app) {
    private val context: Context get() = getApplication()

    var permissions by mutableStateOf<List<PermissionState>>(emptyList())
        private set

    init { refresh() }

    fun refresh() {
        val ctx = context
        val list = mutableListOf<PermissionState>()

        val notifGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        list += PermissionState(
            id = "notifications", title = "Notifications",
            unlocks = "Battery/thermal warning notifications from the periodic checker.",
            granted = notifGranted,
            stateLabel = if (Build.VERSION.SDK_INT < 33) "Not required before Android 13" else if (notifGranted) "Granted" else "Not granted",
            settingsAction = Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            requiredOnThisAndroid = Build.VERSION.SDK_INT >= 33
        )

        val overlay = Settings.canDrawOverlays(ctx)
        list += PermissionState(
            id = "overlay", title = "Display over other apps",
            unlocks = "The floating gaming sidebar (live metrics, profiles, focus controls over games).",
            granted = overlay, stateLabel = if (overlay) "Granted" else "Not granted",
            settingsAction = Settings.ACTION_MANAGE_OVERLAY_PERMISSION
        )

        val usage = UsageStatsHelper.hasUsageAccess(ctx)
        list += PermissionState(
            id = "usage", title = "Usage access",
            unlocks = "Game detection from real play time, per-app network usage, automatic sidebar profiles.",
            granted = usage, stateLabel = if (usage) "Granted" else "Not granted",
            settingsAction = Settings.ACTION_USAGE_ACCESS_SETTINGS
        )

        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dnd = nm.isNotificationPolicyAccessGranted
        list += PermissionState(
            id = "dnd", title = "Do Not Disturb access",
            unlocks = "The sidebar's focus mode toggle (silence interruptions while gaming).",
            granted = dnd, stateLabel = if (dnd) "Granted" else "Not granted",
            settingsAction = Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
        )

        val writeSettings = Settings.System.canWrite(ctx)
        list += PermissionState(
            id = "write_settings", title = "Modify system settings",
            unlocks = "Sidebar brightness control during gaming sessions (restored when the session ends).",
            granted = writeSettings, stateLabel = if (writeSettings) "Granted" else "Not granted",
            settingsAction = Settings.ACTION_MANAGE_WRITE_SETTINGS
        )

        val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val batteryExempt = pm.isIgnoringBatteryOptimizations(ctx.packageName)
        list += PermissionState(
            id = "battery_exempt", title = "Ignore battery optimizations",
            unlocks = "More reliable background monitoring when you enable it in Settings. NX never asks for this automatically — grant it only if you want it.",
            granted = batteryExempt, stateLabel = if (batteryExempt) "Exempt" else "Optimized (default)",
            settingsAction = Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
        )

        permissions = list
    }

    fun settingsIntent(state: PermissionState): Intent? {
        val action = state.settingsAction ?: return null
        val intent = Intent(action)
        if (state.id == "overlay" || state.id == "write_settings" || state.id == "notifications") {
            intent.data = android.net.Uri.parse("package:" + context.packageName)
        }
        return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    val grantedCount: Int get() = permissions.count { it.granted }
    val totalCount: Int get() = permissions.size
}
