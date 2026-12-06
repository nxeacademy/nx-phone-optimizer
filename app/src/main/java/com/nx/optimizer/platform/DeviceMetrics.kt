package com.nx.optimizer.platform

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.os.Environment
import com.nx.optimizer.nativecore.NativeBridge

data class BatteryInfo(val pct: Int, val charging: Boolean, val tempC: Double, val voltageMv: Int, val statusText: String)
data class RamInfo(val total: Long, val avail: Long) { val used get() = total - avail; val usedPct get() = if (total > 0) used * 100.0 / total else 0.0 }
data class StorageInfo(val total: Long, val free: Long) { val used get() = total - free; val usedPct get() = if (total > 0) used * 100.0 / total else 0.0 }
data class DeviceSnapshot(val cpuPct: Double, val ram: RamInfo, val storage: StorageInfo,
                          val battery: BatteryInfo, val thermalStatus: Int, val health: Int, val timestamp: Long)

object DeviceMetrics {
    fun ram(context: Context): RamInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
        return RamInfo(mi.totalMem, mi.availMem)
    }
    fun storage(): StorageInfo {
        val sf = StatFs(Environment.getDataDirectory().path)
        return StorageInfo(sf.totalBytes, sf.availableBytes)
    }
    fun battery(context: Context): BatteryInfo {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val temp = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1) / 10.0
        val volt = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val text = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            else -> "Unknown"
        }
        return BatteryInfo(pct, charging, temp, volt, text)
    }
    fun thermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1 // unsupported -> UI shows N/A
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.currentThermalStatus
    }
    fun snapshot(context: Context): DeviceSnapshot {
        val ram = ram(context); val st = storage(); val bat = battery(context)
        val thermal = thermalStatus(context)
        val cpu = if (NativeBridge.available) NativeBridge.cpuUsagePercent() else -1.0
        val health = NativeBridge.safeHealthScore(ram.usedPct, st.usedPct, bat.pct.toDouble(), bat.tempC, maxOf(0, thermal))
        return DeviceSnapshot(cpu, ram, st, bat, thermal, health, System.currentTimeMillis())
    }
}

/** AndroidVersionCompat-style availability helpers (spec section 5). */
object Compat {
    val hasThermalApi get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val hasNotificationPermission get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    fun thermalLabel(status: Int): String = when (status) {
        -1 -> "N/A"; 0 -> "None"; 1 -> "Light"; 2 -> "Moderate"; 3 -> "Severe"; 4 -> "Critical"; 5 -> "Emergency"; 6 -> "Shutdown"; else -> "Unknown"
    }
    fun formatBytes(b: Long): String {
        if (b < 0) return "N/A"
        val units = arrayOf("B", "KB", "MB", "GB", "TB"); var v = b.toDouble(); var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return String.format("%.1f %s", v, units[i])
    }
}

/** Section-5 compatibility facades: every API-level decision lives behind these named objects. */
object AndroidVersionCompat { fun atLeast(api: Int): Boolean = Build.VERSION.SDK_INT >= api }
object BatteryCompat { fun info(context: Context) = DeviceMetrics.battery(context) }
object ThermalCompat {
    fun status(context: Context): Int = DeviceMetrics.thermalStatus(context)
    fun label(status: Int): String = Compat.thermalLabel(status)
    val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
}
object StorageCompat { fun totals() = DeviceMetrics.storage() }
object OverlayCompat { fun canDraw(context: Context): Boolean = android.provider.Settings.canDrawOverlays(context) }
object NotificationCompat { val runtimePermissionNeeded get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }
object PackageCompat { val visibilityRestricted get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R }
object UsageStatsCompat { fun hasAccess(context: Context): Boolean = com.nx.optimizer.platform.UsageStatsHelper.hasUsageAccess(context) }
object NetworkCompat { val hasTransportApi get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M }
