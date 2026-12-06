package com.nx.optimizer.platform

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import java.util.Calendar

/**
 * Per-device and per-app network usage from [NetworkStatsManager] — the only
 * real, non-root source for "how much data did app X use".
 *
 * Permission reality:
 * - Per-UID queries (queryDetailsForUid) require the PACKAGE_USAGE_STATS
 *   grant (same "Usage access" Settings toggle as UsageStatsManager). Without
 *   it they throw SecurityException.
 * - querySummaryForDevice (whole-device totals) is documented under the same
 *   permission umbrella and also throws SecurityException on some builds.
 * Every entry point here catches SecurityException and returns
 * [DataUsage.UNAVAILABLE] (rx = tx = -1) so the UI can show an honest "N/A —
 * grant usage access" state instead of a fabricated 0.
 *
 * A null subscriberId is passed throughout: it matches all subscribers/SIMs
 * and avoids TelephonyManager.getSubscriberId, which needs READ_PHONE_STATE
 * and is blocked for normal apps on API 29+.
 */
data class DataUsage(val rxBytes: Long, val txBytes: Long) {
    val totalBytes: Long get() = if (isAvailable) rxBytes + txBytes else -1L
    val isAvailable: Boolean get() = rxBytes >= 0L && txBytes >= 0L

    companion object {
        /** -1/-1 sentinel: permission missing or platform refused. UI renders "N/A". */
        val UNAVAILABLE = DataUsage(-1L, -1L)
    }
}

object NetworkStatsHelper {

    /** Per-UID network stats need exactly the same grant as usage stats. */
    fun hasNetworkStatsAccess(context: Context): Boolean = UsageStatsHelper.hasUsageAccess(context)

    /** [startMs, endMs] covering the last [days] days up to now. */
    fun lastDaysRange(days: Int): Pair<Long, Long> {
        val end = System.currentTimeMillis()
        val start = end - days.coerceIn(1, 365) * 24L * 60L * 60L * 1000L
        return start to end
    }

    /** [startMs, endMs] from the 1st of the current month (local time) to now. */
    fun currentMonthRange(): Pair<Long, Long> {
        val cal = Calendar.getInstance()
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis to System.currentTimeMillis()
    }

    /**
     * Whole-device usage for one network type ([ConnectivityManager.TYPE_WIFI]
     * or [ConnectivityManager.TYPE_MOBILE]) via querySummaryForDevice.
     * Returns [DataUsage.UNAVAILABLE] on SecurityException / missing manager.
     */
    fun deviceUsage(context: Context, networkType: Int, startMs: Long, endMs: Long): DataUsage {
        return try {
            val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
                ?: return DataUsage.UNAVAILABLE
            val bucket = nsm.querySummaryForDevice(networkType, null, startMs, endMs)
                ?: return DataUsage.UNAVAILABLE
            DataUsage(bucket.rxBytes, bucket.txBytes)
        } catch (e: SecurityException) {
            DataUsage.UNAVAILABLE
        } catch (e: Exception) {
            DataUsage.UNAVAILABLE
        }
    }

    /**
     * Whole-device Wi-Fi + mobile total. Strict honesty rule: if either leg
     * is unavailable the total is UNAVAILABLE — never a partial sum dressed
     * up as the total.
     */
    fun totalDeviceUsage(context: Context, startMs: Long, endMs: Long): DataUsage {
        val wifi = deviceUsage(context, ConnectivityManager.TYPE_WIFI, startMs, endMs)
        val mobile = deviceUsage(context, ConnectivityManager.TYPE_MOBILE, startMs, endMs)
        if (!wifi.isAvailable || !mobile.isAvailable) return DataUsage.UNAVAILABLE
        return DataUsage(wifi.rxBytes + mobile.rxBytes, wifi.txBytes + mobile.txBytes)
    }

    /**
     * Usage for one app [uid] on one network type, summed bucket-by-bucket
     * from queryDetailsForUid. Requires usage access; without it the platform
     * throws SecurityException and this returns [DataUsage.UNAVAILABLE].
     * Note: system UIDs (e.g. UID 1000, or the "removed apps"/tethering
     * pseudo-UIDs the platform reports) are valid inputs — the caller decides
     * which UIDs to present.
     */
    fun uidUsage(context: Context, uid: Int, networkType: Int, startMs: Long, endMs: Long): DataUsage {
        if (uid < 0) return DataUsage.UNAVAILABLE
        var stats: NetworkStats? = null
        return try {
            val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
                ?: return DataUsage.UNAVAILABLE
            val details = nsm.queryDetailsForUid(networkType, null, startMs, endMs, uid)
            stats = details
            val bucket = NetworkStats.Bucket()
            var rx = 0L
            var tx = 0L
            var seen = false
            while (details.hasNextBucket()) {
                details.getNextBucket(bucket)
                rx += bucket.rxBytes
                tx += bucket.txBytes
                seen = true
            }
            if (seen) DataUsage(rx, tx) else DataUsage(0L, 0L)
        } catch (e: SecurityException) {
            DataUsage.UNAVAILABLE
        } catch (e: Exception) {
            DataUsage.UNAVAILABLE
        } finally {
            try {
                stats?.close()
            } catch (e: Exception) {
                // Closing is best-effort; a close failure must not mask the result.
            }
        }
    }

    /** Wi-Fi + mobile usage for one app; same strict rule as [totalDeviceUsage]. */
    fun totalUidUsage(context: Context, uid: Int, startMs: Long, endMs: Long): DataUsage {
        val wifi = uidUsage(context, uid, ConnectivityManager.TYPE_WIFI, startMs, endMs)
        val mobile = uidUsage(context, uid, ConnectivityManager.TYPE_MOBILE, startMs, endMs)
        if (!wifi.isAvailable || !mobile.isAvailable) return DataUsage.UNAVAILABLE
        return DataUsage(wifi.rxBytes + mobile.rxBytes, wifi.txBytes + mobile.txBytes)
    }

    /** UID for an installed package, or -1 when the package is not installed. */
    fun uidForPackage(context: Context, packageName: String): Int {
        return try {
            context.packageManager.getApplicationInfo(packageName, 0).uid
        } catch (e: PackageManager.NameNotFoundException) {
            -1
        } catch (e: Exception) {
            -1
        }
    }
}
