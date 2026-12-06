package com.nx.optimizer.platform

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * Real usage-stats access for Game Mode / app detection.
 *
 * Everything here is backed by [UsageStatsManager] only — no heuristics, no
 * fabricated numbers. Usage stats are gated by the special "Usage access"
 * grant (android.permission.PACKAGE_USAGE_STATS), which is NOT a normal
 * runtime permission: the user must enable it in Settings. When the grant is
 * missing, queries return empty results instead of throwing, so callers must
 * check [hasUsageAccess] (or the flag on [ForegroundAppsResult]) and show a
 * "grant usage access" state rather than a fake empty library.
 */
data class AppUsageInfo(
    val packageName: String,
    val label: String,
    val totalForegroundMs: Long,
    val lastUsedMs: Long
)

/** [apps] is empty when [hasAccess] is false — distinguish "no access" from "no usage". */
data class ForegroundAppsResult(
    val hasAccess: Boolean,
    val apps: List<AppUsageInfo>
)

object UsageStatsHelper {

    /**
     * True only when the user has granted Usage Access to this app.
     * Checked via AppOpsManager's GET_USAGE_STATS op (MODE_ALLOWED).
     * unsafeCheckOpNoThrow is API 29+; checkOpNoThrow covers API 26–28.
     * Any failure is treated as "not granted" (fail closed, never fake it).
     */
    fun hasUsageAccess(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }

    /** Intent that opens the system Usage Access settings screen for the user grant. */
    fun usageAccessSettingsIntent(): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Aggregated foreground usage for the last [days] days, most-used first.
     *
     * Uses queryAndAggregateUsageStats, which merges the system's daily
     * buckets into one total per package over the whole range (plain
     * queryUsageStats with INTERVAL_DAILY would need manual bucket merging
     * and double-counts nothing but is easy to get wrong).
     *
     * No permission -> ForegroundAppsResult(hasAccess = false, apps = empty).
     * With permission, packages with zero foreground time are omitted; a
     * package that was uninstalled mid-range keeps its stats row but falls
     * back to its package name as the label.
     */
    fun queryForegroundApps(context: Context, days: Int): ForegroundAppsResult {
        if (!hasUsageAccess(context)) return ForegroundAppsResult(hasAccess = false, apps = emptyList())
        val windowDays = days.coerceIn(1, 365)
        val end = System.currentTimeMillis()
        val start = end - windowDays * 24L * 60L * 60L * 1000L
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return ForegroundAppsResult(hasAccess = false, apps = emptyList())
            val aggregated = usm.queryAndAggregateUsageStats(start, end)
            if (aggregated.isEmpty()) {
                // AppOps said allowed but the system returned nothing at all:
                // on some OEM builds this still means the grant is not effective.
                return ForegroundAppsResult(hasAccess = false, apps = emptyList())
            }
            val pm = context.packageManager
            val apps = aggregated.values
                .filter { it.totalTimeInForeground > 0L }
                .map { stats ->
                    AppUsageInfo(
                        packageName = stats.packageName,
                        label = appLabel(pm, stats.packageName),
                        totalForegroundMs = stats.totalTimeInForeground,
                        lastUsedMs = stats.lastTimeUsed
                    )
                }
                .sortedByDescending { it.totalForegroundMs }
            ForegroundAppsResult(hasAccess = true, apps = apps)
        } catch (e: SecurityException) {
            ForegroundAppsResult(hasAccess = false, apps = emptyList())
        } catch (e: Exception) {
            ForegroundAppsResult(hasAccess = false, apps = emptyList())
        }
    }

    /**
     * Package name of the app most recently brought to the foreground, from
     * the usage-events stream over the last [lookbackMs] ms — the basis for
     * live game detection ("is a game in the foreground right now?").
     * Returns null when there is no usage access or no resume event in the
     * window. ACTIVITY_RESUMED is API 29+; MOVE_TO_FOREGROUND covers 26–28.
     */
    fun currentForegroundPackage(context: Context, lookbackMs: Long = 15_000L): String? {
        if (!hasUsageAccess(context)) return null
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return null
            val end = System.currentTimeMillis()
            val events = usm.queryEvents(end - lookbackMs.coerceAtLeast(1_000L), end) ?: return null
            val event = UsageEvents.Event()
            var foreground: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isResume = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
                } else {
                    @Suppress("DEPRECATION")
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
                }
                if (isResume) foreground = event.packageName
            }
            foreground
        } catch (e: Exception) {
            null
        }
    }

    private fun appLabel(pm: PackageManager, packageName: String): String {
        return try {
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName
        } catch (e: Exception) {
            packageName
        }
    }
}
