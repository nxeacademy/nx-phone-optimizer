package com.nx.optimizer.presentation.screens

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.Prefs
import com.nx.optimizer.data.dataStore
import androidx.datastore.preferences.core.edit
import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.BatteryAnalyzer
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceMetrics
import com.nx.optimizer.platform.DeviceSnapshot
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.theme.NxAmber
import com.nx.optimizer.presentation.theme.NxCyan
import com.nx.optimizer.presentation.theme.NxGreen
import com.nx.optimizer.presentation.theme.NxMuted
import com.nx.optimizer.presentation.theme.NxRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DashboardViewModel(app: android.app.Application) : AndroidViewModel(app) {
    private val _snap = MutableStateFlow<DeviceSnapshot?>(null)
    val snap: StateFlow<DeviceSnapshot?> = _snap
    init {
        viewModelScope.launch(Dispatchers.IO) {
            val repo = (app as NXOptimizerApp).repository
            val intervalSec = try { app.dataStore.data.first()[androidx.datastore.preferences.core.intPreferencesKey("monitor_interval_sec")] ?: 3 } catch (e: Exception) { 3 }
            while (true) {
                val s = DeviceMetrics.snapshot(app)
                _snap.value = s
                repo.metrics.record(com.nx.optimizer.data.local.DeviceMetricEntity(
                    timestamp = s.timestamp, cpuPct = s.cpuPct, ramUsedPct = s.ram.usedPct,
                    storageUsedPct = s.storage.usedPct, batteryPct = s.battery.pct,
                    batteryTempC = s.battery.tempC, thermalStatus = s.thermalStatus, healthScore = s.health, charging = if (s.battery.charging) 1 else 0))
                delay(intervalSec * 1000L)
            }
        }
    }
}

@Composable
fun DashboardScreen(open: (String) -> Unit, vm: DashboardViewModel = viewModel()) {
    val ctx = LocalContext.current
    val showCharts by ctx.dataStore.data.map { it[androidx.datastore.preferences.core.booleanPreferencesKey("show_charts")] ?: true }.collectAsState(initial = true)
    val showSecurity by ctx.dataStore.data.map { it[androidx.datastore.preferences.core.booleanPreferencesKey("show_security")] ?: true }.collectAsState(initial = true)
    val s by vm.snap.collectAsState()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("NX Phone Optimizer", style = MaterialTheme.typography.headlineMedium) 
               Text("UNLOCK YOUR DEVICE. OPTIMIZE YOUR EXPERIENCE.", color = NxCyan, style = MaterialTheme.typography.bodySmall) }
        if (s == null) { item { CircularProgressIndicator() } } else {
            val v = s!!
            item { GlassCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                MetricRing("Health score", "${v.health}", v.health / 100f, NxGreen)
                MetricRing("RAM used", "${v.ram.usedPct.toInt()}%", (v.ram.usedPct / 100).toFloat(), NxCyan)
            } } }
            if (showCharts) item { DashboardHistoryChart() }
            item { NxCard {
                Text("Optimization opportunities", fontWeight = FontWeight.SemiBold)
                val opps = buildList {
                    if (v.storage.usedPct > 85) add("Storage is ${v.storage.usedPct.toInt()}% full — review large files and duplicates in the File Cleaner.")
                    if (v.ram.usedPct > 85) add("RAM pressure is high (${v.ram.usedPct.toInt()}%) — see Optimization Scanner for guidance.")
                    if (v.battery.tempC > 40) add("Battery temperature is elevated (${String.format("%.1f°C", v.battery.tempC)}).")
                    if (v.battery.pct in 0..20 && !v.battery.charging) add("Battery is low — consider Battery Saver.")
                }
                if (opps.isEmpty()) Text("No opportunities right now — device looks healthy.", color = NxGreen)
                opps.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { open("opt_scan") }, Modifier.fillMaxWidth()) { Text("Open Optimization Scanner") }
            } }
            if (showSecurity) item { DashboardSecuritySummary(open) }
            item { DashboardHealthBreakdownCard(v) }
            item { DashboardBatteryInsightsCard(v, open) }
            item { DashboardStorageForecastCard(v) }
            item { DashboardWarningEventsCard(open) }
            item { NxCard {
                var perCore by remember { mutableStateOf<DoubleArray?>(null) }
                LaunchedEffect(v.timestamp) { perCore = if (NativeBridge.available) withContext(Dispatchers.Default) { NativeBridge.perCoreUsage() } else null }
                MetricRow("CPU usage", if (v.cpuPct >= 0) String.format("%.1f%%", v.cpuPct) else "N/A")
                perCore?.let { cores ->
                    Text("Per-core usage (native /proc/stat)", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    cores.forEachIndexed { i, pct ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Core $i", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                            Text(if (pct >= 0) String.format("%.0f%%", pct) else "sampling…", style = MaterialTheme.typography.bodySmall, color = NxCyan)
                        }
                        LinearProgressIndicator(progress = { (pct.coerceIn(0.0, 100.0) / 100).toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                }
                MetricRow("RAM", "${Compat.formatBytes(v.ram.used)} / ${Compat.formatBytes(v.ram.total)}")
                MetricRow("Storage", "${Compat.formatBytes(v.storage.used)} / ${Compat.formatBytes(v.storage.total)}")
                MetricRow("Battery", "${if (v.battery.pct >= 0) v.battery.pct.toString() + "%" else "N/A"} · ${v.battery.statusText}")
                MetricRow("Battery temp", if (v.battery.tempC >= 0) String.format("%.1f°C", v.battery.tempC) else "N/A")
                MetricRow("Thermal status", Compat.thermalLabel(v.thermalStatus))
                MetricRow("Native engine", if (NativeBridge.available) NativeBridge.engineVersion() else "Unavailable")
                Text("Measured ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(v.timestamp))} · auto-refresh 3s",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
            } }
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { open("opt_scan") }, Modifier.weight(1f)) { Text("Optimize") }
                Button(onClick = { open("games") }, Modifier.weight(1f)) { Text("Game Mode") }
            } }
            item { Button(onClick = { open("hub") }, Modifier.fillMaxWidth()) { Text("All modules") } }
        }
    }
}

@Composable
fun DashboardSecuritySummary(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val audits by app.repository.audits.recent(1).collectAsState(initial = emptyList())
    NxCard {
        Text("Security summary", fontWeight = FontWeight.SemiBold)
        val last = audits.firstOrNull()
        if (last == null) Text("No audit recorded yet — run one from the Security Center.", color = NxMuted)
        else Text("Last audit: ${last.appsChecked} apps checked · ${last.warnings} heuristic warnings · ${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(last.timestamp))}")
        Spacer(Modifier.height(8.dp))
        Button(onClick = { open("security") }, Modifier.fillMaxWidth()) { Text("Open Security Center") }
    }
}

/**
 * Per-domain health sub-scores for the current snapshot.
 *
 * NativeBridge exposes only ONE overall health score (plus the native
 * ramPressure / thermalRisk gauges) — there is no native breakdown API.
 * The sub-scores below are therefore computed on-device, in this file, from
 * the same snapshot fields the overall score is built from, using the
 * documented deduction weights of health_scoring.cpp (mirrored in
 * NativeBridge.safeHealthScore): RAM excess over 70% costs 0.8/point,
 * storage excess over 75% costs 0.9/point, battery heat over 38°C costs
 * 2.0/point and each thermal-status step costs 6 points. Each domain score
 * starts at 100 and subtracts only its own domain's deductions, rescaled so
 * a domain at its worst realistic value reaches 0. The card labels this
 * honestly instead of pretending the native engine returned a breakdown.
 */
@Composable
fun DashboardHealthBreakdownCard(v: DeviceSnapshot) {
    // Native per-domain gauges, when the engine is loaded. These are real
    // JNI measurements of the current snapshot, not recorded history.
    val nativeRamPressure = remember(v.timestamp) {
        if (NativeBridge.available) NativeBridge.ramPressure(v.ram.used, v.ram.total, v.ram.avail) else -1.0
    }
    val nativeThermalRisk = remember(v.timestamp) {
        if (NativeBridge.available) NativeBridge.thermalRisk(v.battery.tempC, maxOf(0, v.thermalStatus)) else -1.0
    }
    NxCard {
        Text("Health breakdown by domain", fontWeight = FontWeight.SemiBold)
        val nativeBreakdown = remember(v.timestamp) {
            if (NativeBridge.available) NativeBridge.healthBreakdown(v.ram.usedPct, v.storage.usedPct, v.battery.pct.toDouble(), v.battery.tempC, maxOf(0, v.thermalStatus)) else null
        }
        Text(
            if (nativeBreakdown != null)
                "Sub-scores from the native C++ health engine (healthBreakdown) for the current snapshot; overall ${nativeBreakdown[0].toInt()}/100."
            else
                "Native engine unavailable — sub-scores computed on-device from the current snapshot fields with the same documented weights.",
            style = MaterialTheme.typography.bodySmall, color = NxMuted
        )
        Spacer(Modifier.height(8.dp))

        // RAM domain: deduction grows with use above the 70% knee.
        val ramScore = nativeBreakdown?.get(1) ?: (100.0 - maxOf(0.0, v.ram.usedPct - 70.0) * (100.0 / 30.0)).coerceIn(0.0, 100.0)
        HealthDomainRow(
            label = "Memory (RAM)",
            score = ramScore,
            detail = "${v.ram.usedPct.toInt()}% used" +
                if (nativeRamPressure >= 0) " · native pressure ${String.format("%.2f", nativeRamPressure)} (0–1)" else ""
        )
        // Storage domain: deduction grows with use above the 75% knee.
        val storageScore = nativeBreakdown?.get(2) ?: (100.0 - maxOf(0.0, v.storage.usedPct - 75.0) * (100.0 / 25.0)).coerceIn(0.0, 100.0)
        HealthDomainRow(
            label = "Storage",
            score = storageScore,
            detail = "${v.storage.usedPct.toInt()}% used · ${Compat.formatBytes(v.storage.free)} free"
        )
        // Battery domain: charge level, with the documented 5-point penalty
        // at or below 15% and the heat deduction above 38°C.
        val batteryScore = nativeBreakdown?.get(3) ?: (
            (if (v.battery.pct >= 0) v.battery.pct.toDouble() else 0.0)
                - maxOf(0.0, v.battery.tempC - 38.0) * 2.0
                - if (v.battery.pct in 0..15) 5.0 else 0.0
            ).coerceIn(0.0, 100.0)
        HealthDomainRow(
            label = "Battery",
            score = batteryScore,
            detail = "${if (v.battery.pct >= 0) "${v.battery.pct}%" else "N/A"} · ${v.battery.statusText}" +
                if (v.battery.tempC >= 0) " · ${String.format("%.1f°C", v.battery.tempC)}" else ""
        )
        // Thermal domain: thermal-status steps plus heat above 38°C.
        val thermalScore = nativeBreakdown?.get(4) ?: (
            100.0 - maxOf(0, v.thermalStatus) * 6.0 - maxOf(0.0, v.battery.tempC - 38.0) * 2.0
            ).coerceIn(0.0, 100.0)
        HealthDomainRow(
            label = "Thermal",
            score = thermalScore,
            detail = "Status ${Compat.thermalLabel(v.thermalStatus)}" +
                if (nativeThermalRisk >= 0) " · native risk ${String.format("%.2f", nativeThermalRisk)} (0–1)" else ""
        )
        // CPU domain: instantaneous load, inverted so 100 = idle.
        val cpuScore = if (v.cpuPct >= 0) (100.0 - v.cpuPct).coerceIn(0.0, 100.0) else -1.0
        if (cpuScore >= 0) {
            HealthDomainRow(
                label = "Processor (CPU, instantaneous)",
                score = cpuScore,
                detail = "${String.format("%.1f%%", v.cpuPct)} busy right now — this one moves with load, unlike the domains above"
            )
        } else {
            MetricRow("Processor (CPU)", "N/A — /proc/stat not readable on this device")
        }
    }
}

/** One labelled sub-score row: name, 0–100 value, progress bar and the raw inputs behind it. */
@Composable
private fun HealthDomainRow(label: String, score: Double, detail: String) {
    val color = when {
        score >= 70 -> NxGreen
        score >= 40 -> NxAmber
        else -> NxRed
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text("${score.toInt()} / 100", style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
    LinearProgressIndicator(
        progress = { (score.coerceIn(0.0, 100.0) / 100.0).toFloat() },
        modifier = Modifier.fillMaxWidth(),
        color = color
    )
    Text(detail, style = MaterialTheme.typography.bodySmall, color = NxMuted)
}

/** "5.2 h" / "2 d 4 h" style formatting for an estimated number of hours. */
private fun formatEstimatedHours(hours: Double): String = when {
    hours < 1.0 -> "${(hours * 60).toInt()} min"
    hours < 48.0 -> String.format("%.1f h", hours)
    else -> "${(hours / 24).toInt()} d ${(hours % 24).toInt()} h"
}

/**
 * Battery drain-rate and estimated-hours card, derived entirely from the
 * snapshots the dashboard itself records into Room (up to the newest 200),
 * analysed with the pure-Kotlin [BatteryAnalyzer]. Nothing is shown as a
 * number until the recorded data can actually support it: with fewer than
 * two discharging snapshots, or no measured drain, the card says so.
 */
@Composable
fun DashboardBatteryInsightsCard(v: DeviceSnapshot, open: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(200).collectAsState(initial = emptyList())
    val ordered = remember(metrics) { metrics.reversed() } // DAO returns newest-first; analysis wants chronological
    val drainRate = remember(ordered) { BatteryAnalyzer.drainRatePerHour(ordered) }
    val hoursLeft = remember(ordered, v.battery.pct) {
        if (v.battery.pct >= 0) BatteryAnalyzer.estimatedHoursRemaining(ordered, v.battery.pct) else null
    }
    val sessions = remember(ordered) { BatteryAnalyzer.chargingSessions(ordered) }
    val lastSession = sessions.lastOrNull()
    NxCard {
        Text("Battery drain & endurance (recorded)", fontWeight = FontWeight.SemiBold)
        if (ordered.size < 2) {
            Text(
                "Not enough recorded snapshots yet — keep the dashboard open and this card " +
                    "will compute a real drain rate from your own usage history.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
        } else {
            MetricRow("Snapshots analysed", ordered.size.toString())
            if (drainRate != null && drainRate > 0) {
                MetricRow("Drain rate (discharging)", "${String.format("%.1f", drainRate)} %/hour", NxAmber)
            } else {
                MetricRow("Drain rate (discharging)", "No drain measured in the recorded window", NxMuted)
            }
            when {
                v.battery.charging ->
                    Text(
                        "Charging now — the endurance estimate below applies once you unplug, " +
                            "at the drain rate recorded so far.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                hoursLeft != null ->
                    MetricRow("Estimated time remaining", "~${formatEstimatedHours(hoursLeft)} at recorded drain", NxGreen)
                else ->
                    Text(
                        "No endurance estimate yet: an estimate needs a measurable drain " +
                            "across at least two discharging snapshots.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
            }
            if (v.battery.charging && hoursLeft != null) {
                MetricRow("Estimated time remaining (once unplugged)", "~${formatEstimatedHours(hoursLeft)}", NxGreen)
            }
            Spacer(Modifier.height(4.dp))
            MetricRow("Charging sessions recorded", sessions.size.toString())
            if (lastSession != null && lastSession.durationMin > 0) {
                MetricRow(
                    "Last charging session",
                    "${lastSession.startPct}% → ${lastSession.endPct}% in ${lastSession.durationMin} min"
                )
                if (lastSession.gainedPct > 0) {
                    MetricRow("Last session charge rate", "${String.format("%.1f", lastSession.pctPerHour)} %/hour", NxCyan)
                }
            }
            Text(
                "Estimates are simple linear extrapolations of recorded snapshots — " +
                    "real endurance varies with what you run next.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { open("battery") }, Modifier.fillMaxWidth()) { Text("Open Battery Center") }
    }
}

/**
 * Least-squares slope of storageUsedPct over time, in percent per day.
 * Returns null when there are fewer than two snapshots or they do not span
 * any time (a slope over a zero-length window is meaningless).
 */
private fun storageSlopePctPerDay(ordered: List<DeviceMetricEntity>): Double? {
    if (ordered.size < 2) return null
    val first = ordered.first()
    val spanDays = (ordered.last().timestamp - first.timestamp) / 86_400_000.0
    if (spanDays <= 0.0) return null
    val xs = ordered.map { (it.timestamp - first.timestamp) / 86_400_000.0 }
    val ys = ordered.map { it.storageUsedPct }
    val meanX = xs.average()
    val meanY = ys.average()
    var numerator = 0.0
    var denominator = 0.0
    for (i in xs.indices) {
        numerator += (xs[i] - meanX) * (ys[i] - meanY)
        denominator += (xs[i] - meanX) * (xs[i] - meanX)
    }
    if (denominator == 0.0) return null
    return numerator / denominator
}

/**
 * Storage forecast from the recorded storageUsedPct series: a least-squares
 * trend line over the recorded snapshots, extrapolated to the 90% review
 * threshold and to 100% full. Labelled as an estimate throughout — if the
 * recorded trend is flat or falling, the card says storage is not filling
 * instead of inventing a date.
 */
@Composable
fun DashboardStorageForecastCard(v: DeviceSnapshot) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(200).collectAsState(initial = emptyList())
    val ordered = remember(metrics) { metrics.reversed() }
    val slopePerDay = remember(ordered) { storageSlopePctPerDay(ordered) }
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
    NxCard {
        Text("Storage forecast (estimate)", fontWeight = FontWeight.SemiBold)
        MetricRow("Storage used now", "${v.storage.usedPct.toInt()}% · ${Compat.formatBytes(v.storage.free)} free")
        when {
            ordered.size < 2 -> Text(
                "A forecast needs at least two recorded snapshots at different times — " +
                    "only ${ordered.size} recorded so far.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
            slopePerDay == null -> Text(
                "Recorded snapshots do not span enough time yet to fit a trend line.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
            slopePerDay <= 0.01 -> Text(
                "Recorded trend: storage use is flat or falling " +
                    "(${String.format("%+.2f", slopePerDay)} %/day over ${ordered.size} snapshots) — " +
                    "no fill-up date to forecast.",
                style = MaterialTheme.typography.bodyMedium, color = NxGreen
            )
            else -> {
                val lastPct = ordered.last().storageUsedPct
                val lastTs = ordered.last().timestamp
                val daysTo90 = if (lastPct < 90.0) (90.0 - lastPct) / slopePerDay else 0.0
                val daysToFull = (100.0 - lastPct) / slopePerDay
                MetricRow("Recorded growth rate", "${String.format("+%.2f", slopePerDay)} %/day", NxAmber)
                if (lastPct < 90.0) {
                    MetricRow(
                        "Estimate: 90% full around",
                        "${dateFmt.format(Date(lastTs + (daysTo90 * 86_400_000).toLong()))} (~${daysTo90.toInt()} days)"
                    )
                } else {
                    MetricRow("Estimate: already past 90%", "Review large files in the File Cleaner", NxRed)
                }
                if (daysToFull > 0) {
                    MetricRow(
                        "Estimate: completely full around",
                        "${dateFmt.format(Date(lastTs + (daysToFull * 86_400_000).toLong()))} (~${daysToFull.toInt()} days)"
                    )
                }
                Text(
                    "Estimate only: a straight-line fit over ${ordered.size} recorded snapshots. " +
                        "Installing one large app or clearing the cache changes the real date.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
            }
        }
    }
}

/**
 * Warning-events card: counts the recorded snapshots that crossed the
 * BatteryAnalyzer warning thresholds (battery ≥ 43°C or thermal status
 * ≥ SEVERE), shows the most recent one in detail, and links onward to the
 * Battery and Thermal screens where the underlying state lives.
 */
@Composable
fun DashboardWarningEventsCard(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(200).collectAsState(initial = emptyList())
    val ordered = remember(metrics) { metrics.reversed() }
    val warnings = remember(ordered) { BatteryAnalyzer.warningEvents(ordered) }
    val dayAgo = remember(ordered) { System.currentTimeMillis() - 24 * 3_600_000L }
    val warningsLast24h = remember(warnings, dayAgo) { warnings.count { it.timestamp >= dayAgo } }
    val latest = warnings.lastOrNull()
    NxCard {
        Text("Warning events (recorded)", fontWeight = FontWeight.SemiBold)
        if (warnings.isEmpty()) {
            Text(
                "No warning events in the recorded history — no snapshot has crossed " +
                    "43°C battery temperature or SEVERE thermal status.",
                style = MaterialTheme.typography.bodyMedium, color = NxGreen
            )
        } else {
            MetricRow("Warning snapshots recorded", warnings.size.toString(), NxAmber)
            MetricRow("Warning snapshots in last 24 h", warningsLast24h.toString(), NxAmber)
            if (latest != null) {
                MetricRow(
                    "Most recent warning",
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(latest.timestamp)),
                    NxRed
                )
                MetricRow("Battery temp then", "${String.format("%.1f°C", latest.batteryTempC)}", NxRed)
                MetricRow("Thermal status then", Compat.thermalLabel(latest.thermalStatus), NxRed)
                MetricRow("Battery level then", "${latest.batteryPct}%")
            }
            Text(
                "A warning event is a recorded snapshot at ≥ 43°C battery temperature " +
                    "or thermal status SEVERE or worse (BatteryAnalyzer thresholds).",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { open("thermal") }, Modifier.weight(1f)) { Text("Thermal") }
            Button(onClick = { open("battery") }, Modifier.weight(1f)) { Text("Battery") }
        }
    }
}

@Composable
fun DashboardHistoryChart() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(30).collectAsState(initial = emptyList())
    val ordered = metrics.reversed()
    NxCard {
        Text("Recorded history — health / RAM / battery (shared 0–100 scale)", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        com.nx.optimizer.presentation.charts.LineChart(
            series = listOf(
                com.nx.optimizer.presentation.charts.ChartSeries("Health", ordered.map { it.healthScore.toFloat() }, NxGreen),
                com.nx.optimizer.presentation.charts.ChartSeries("RAM %", ordered.map { it.ramUsedPct.toFloat() }, NxCyan),
                com.nx.optimizer.presentation.charts.ChartSeries("Battery %", ordered.map { it.batteryPct.toFloat() }, NxAmber)
            )
        )
        Text("All three series come from the same recorded snapshots in Room — nothing is simulated.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
    }
}

