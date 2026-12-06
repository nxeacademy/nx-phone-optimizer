package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.BatteryAnalyzer
import com.nx.optimizer.platform.BatteryInfo
import com.nx.optimizer.platform.DeviceMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Extra battery readings that only the sticky ACTION_BATTERY_CHANGED intent
 * and BatteryManager's long properties expose. Grouped into one snapshot so
 * the Battery screen's detail card renders fields instead of reaching into
 * system services itself. Values the OS does not expose keep the platform's
 * sentinel values (Long.MIN_VALUE / -1); the label helpers below translate
 * the codes, and the card keeps deciding "N/A" from the sentinels exactly as
 * it did when it read the services inline.
 */
data class BatteryDetails(
    /** BatteryManager.EXTRA_PLUGGED code: AC / USB / WIRELESS / 0. */
    val plugged: Int,
    /** PowerManager.isPowerSaveMode at read time. */
    val powerSaveMode: Boolean,
    /** BATTERY_PROPERTY_CURRENT_NOW in µA; Long.MIN_VALUE when unsupported. */
    val currentUa: Long,
    /** BATTERY_PROPERTY_CAPACITY in percent; Int.MIN_VALUE when unsupported. */
    val capacityPct: Int,
    /** BatteryManager.EXTRA_HEALTH code; -1 when the sticky intent is absent. */
    val healthCode: Int,
    /** BATTERY_PROPERTY_CHARGE_COUNTER in µAh remaining. */
    val chargeCounterUah: Long,
    /** BATTERY_PROPERTY_ENERGY_COUNTER in nWh remaining. */
    val energyCounterNwh: Long
) {
    /** "AC" / "USB" / "Wireless" / "Not plugged in" for [plugged]. */
    val chargingSourceLabel: String
        get() = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "Not plugged in"
        }

    /** Human label for the OS health-status category in [healthCode]. */
    val healthLabel: String
        get() = when (healthCode) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Unspecified failure"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }

    /** Instantaneous current in mA, or null when the OS exposes no value. */
    val currentMa: Long?
        get() = if (currentUa != Long.MIN_VALUE && currentUa != 0L) currentUa / 1000 else null

    /** Remaining charge in mAh from the charge counter, or null. */
    val chargeCounterMah: Long?
        get() = if (chargeCounterUah != Long.MIN_VALUE && chargeCounterUah > 0)
            chargeCounterUah / 1000 else null

    /** Remaining energy in Wh from the energy counter, or null. */
    val energyCounterWh: Double?
        get() = if (energyCounterNwh != Long.MIN_VALUE && energyCounterNwh > 0)
            energyCounterNwh / 1_000_000_000.0 else null
}

/**
 * Native thermal-trend prediction over the recorded temperature series:
 * minutes until 45 °C at the current least-squares trend (negative when not
 * rising toward it) plus the series mean / peak / p95 the card displays.
 */
data class ThermalPrediction(
    val minutesUntil45C: Double,
    val meanTempC: Double,
    val peakTempC: Double,
    val p95TempC: Double
)

/**
 * ViewModel for the Battery Center
 * ([com.nx.optimizer.presentation.screens.BatteryScreen]), its charging /
 * endurance sections and the Thermal Monitor
 * ([com.nx.optimizer.presentation.screens.ThermalScreen] +
 * [com.nx.optimizer.presentation.screens.ThermalPredictionCard], which live
 * in the same Battery.kt file).
 *
 * Extracted from Battery.kt, mirroring DashboardViewModel /
 * BenchmarkViewModel: an [AndroidViewModel] that owns the polling loops the
 * screens used to run in `LaunchedEffect`, the sticky-intent /
 * BatteryManager detail reads the detail card used to do during
 * composition, and every [BatteryAnalyzer] computation over the recorded
 * metric history. Behaviour is identical to the pre-refactor screens:
 *
 *  - [info] refreshes from [DeviceMetrics.battery] every 3 s, the exact
 *    cadence the Battery screen's LaunchedEffect loop used;
 *  - [thermalStatus] refreshes every 5 s, the Thermal screen's cadence;
 *  - [details] is re-read alongside every battery refresh, which is when
 *    the old card re-read it too (it read during recompositions driven by
 *    the 3 s info state);
 *  - [metrics] is the newest 200 recorded snapshots; every analysis helper
 *    below takes that newest-first list and reverses it internally, as the
 *    sections did with `remember(metrics) { metrics.reversed() }`.
 *
 * [BatteryAnalyzer] itself stays a pure platform object; this class only
 * feeds it the recorded rows and the current level.
 */
class BatteryViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as NXOptimizerApp).repository

    // ------------------------------------------------------------------
    // Live battery state (polled).
    // ------------------------------------------------------------------

    private val _info = MutableStateFlow(DeviceMetrics.battery(app))

    /** Latest battery reading; refreshed every 3 s while the VM lives. */
    val info: StateFlow<BatteryInfo> = _info

    private val _thermalStatus = MutableStateFlow(DeviceMetrics.thermalStatus(app))

    /** Latest Android thermal status; refreshed every 5 s. */
    val thermalStatus: StateFlow<Int> = _thermalStatus

    /** Sticky-intent / BatteryManager detail snapshot, refreshed with [info]. */
    var details by mutableStateOf(readDetails(app))
        private set

    init {
        viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(3000)
                _info.value = DeviceMetrics.battery(getApplication())
                details = readDetails(getApplication())
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(5000)
                _thermalStatus.value = DeviceMetrics.thermalStatus(getApplication())
            }
        }
    }

    /**
     * Reads the sticky battery intent, the power-save flag and the
     * BatteryManager long properties into one [BatteryDetails] — the exact
     * set of reads the detail card performed inline during composition.
     */
    private fun readDetails(context: Context): BatteryDetails {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val pmSaver = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return BatteryDetails(
            plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0,
            powerSaveMode = pmSaver.isPowerSaveMode,
            currentUa = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            capacityPct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            healthCode = sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1,
            chargeCounterUah = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
            energyCounterNwh = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
        )
    }

    /** Native thermal-risk gauge for a temperature / status pair (Thermal screen). */
    fun thermalRisk(tempC: Double, status: Int): Double? =
        if (NativeBridge.available) NativeBridge.thermalRisk(tempC, maxOf(0, status)) else null

    // ------------------------------------------------------------------
    // Recorded history: the flow every section below reads.
    // ------------------------------------------------------------------

    /** Newest 200 recorded metric snapshots, newest first (DAO order). */
    val metrics: Flow<List<DeviceMetricEntity>> = repository.metrics.recent(200)

    /** Newest 30 recorded snapshots — the thermal card's shorter window. */
    val thermalMetrics: Flow<List<DeviceMetricEntity>> = repository.metrics.recent(30)

    /** [metrics] in chronological order; analysis wants oldest first. */
    fun ordered(metrics: List<DeviceMetricEntity>): List<DeviceMetricEntity> = metrics.reversed()

    // ------------------------------------------------------------------
    // Charging history (ChargingHistorySection).
    // ------------------------------------------------------------------

    /**
     * (charging sessions detected, snapshots taken while charging) over the
     * recorded history: a session is counted at each not-charging →
     * charging transition in chronological order — the loop the section
     * used to run in `remember(metrics)`.
     */
    fun chargingRuns(metrics: List<DeviceMetricEntity>): Pair<Int, Int> {
        val ordered = ordered(metrics)
        var runs = 0
        var wasCharging = false
        for (m in ordered) {
            val c = m.charging == 1
            if (c && !wasCharging) runs++
            wasCharging = c
        }
        return runs to ordered.count { it.charging == 1 }
    }

    // ------------------------------------------------------------------
    // Drain rate & endurance (BatteryEnduranceSection).
    //
    // All figures come from BatteryAnalyzer over the chronological rows;
    // the current level is read from the live [info] state, as the section
    // read its own fresh DeviceMetrics.battery call.
    // ------------------------------------------------------------------

    /** Measured drain in %/hour over the recorded window, or null. */
    fun drainRatePerHour(metrics: List<DeviceMetricEntity>): Double? =
        BatteryAnalyzer.drainRatePerHour(ordered(metrics))

    /** Estimated hours left at the recorded drain for the current level. */
    fun hoursRemaining(metrics: List<DeviceMetricEntity>): Double? {
        val pct = _info.value.pct
        return if (pct >= 0) BatteryAnalyzer.estimatedHoursRemaining(ordered(metrics), pct) else null
    }

    /** Recorded snapshots taken while discharging. */
    fun dischargingCount(metrics: List<DeviceMetricEntity>): Int =
        metrics.count { it.charging != 1 }

    /** Recorded snapshots taken while charging. */
    fun chargingCount(metrics: List<DeviceMetricEntity>): Int =
        metrics.count { it.charging == 1 }

    /** Minutes of runtime per 1% of charge at the recorded drain rate. */
    fun minutesPerPct(drainRatePerHour: Double): Double = 60.0 / drainRatePerHour

    // ------------------------------------------------------------------
    // Charging sessions (ChargingSessionDetailSection).
    // ------------------------------------------------------------------

    /** Every charging session in the recorded history, chronological. */
    fun chargingSessions(metrics: List<DeviceMetricEntity>): List<BatteryAnalyzer.ChargingSession> =
        BatteryAnalyzer.chargingSessions(ordered(metrics))

    /** True when the newest recorded snapshot was taken while charging. */
    fun lastSessionOngoing(metrics: List<DeviceMetricEntity>): Boolean =
        ordered(metrics).lastOrNull()?.charging == 1

    /** Total percentage points gained across all recorded sessions. */
    fun totalGainedPct(sessions: List<BatteryAnalyzer.ChargingSession>): Int =
        sessions.sumOf { it.gainedPct }

    /** Total recorded minutes spent on the charger across all sessions. */
    fun totalSessionMinutes(sessions: List<BatteryAnalyzer.ChargingSession>): Long =
        sessions.sumOf { it.durationMin }

    /** The newest [limit] sessions, newest first, for display. */
    fun recentSessions(
        sessions: List<BatteryAnalyzer.ChargingSession>,
        limit: Int = 8
    ): List<BatteryAnalyzer.ChargingSession> = sessions.asReversed().take(limit)

    // ------------------------------------------------------------------
    // Thermal prediction (ThermalPredictionCard).
    // ------------------------------------------------------------------

    /** Recorded battery temperatures, chronological, from the 30-row window. */
    fun thermalTemps(metrics: List<DeviceMetricEntity>): List<Double> =
        ordered(metrics).map { it.batteryTempC }

    /**
     * Native trend prediction over [temps], or null when there are fewer
     * than 3 samples or the native engine is unavailable — the two cases
     * the card merges into its "needs at least 3 samples" message.
     * seriesStats layout: [count, mean, min, max, stddev, p50, p90, p95, p99].
     */
    fun thermalPrediction(temps: List<Double>): ThermalPrediction? {
        if (temps.size < 3 || !NativeBridge.available) return null
        val arr = temps.toDoubleArray()
        val stats = NativeBridge.seriesStats(arr)
        if (stats.size < 8) return null
        return ThermalPrediction(
            minutesUntil45C = NativeBridge.minutesUntilTemp(arr, 3.0, 45.0),
            meanTempC = stats[1],
            peakTempC = stats[3],
            p95TempC = stats[7]
        )
    }
}
