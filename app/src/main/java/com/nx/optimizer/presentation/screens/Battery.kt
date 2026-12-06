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
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.BatteryAnalyzer
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceMetrics
import com.nx.optimizer.platform.DeviceSnapshot
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.viewmodels.BatteryViewModel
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

@Composable
fun BatteryScreen(vm: BatteryViewModel = viewModel()) {
    val ctx = LocalContext.current
    val info by vm.info.collectAsState()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Battery") }
        item { NxCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricRing("Level", "${info.pct}%", info.pct / 100f, NxGreen)
            MetricRing("Temperature", String.format("%.1f°", info.tempC), (info.tempC / 50).toFloat(), NxAmber)
        } } }
        item { ChargingHistorySection() }
        item { BatteryEnduranceSection() }
        item { ChargingSessionDetailSection() }
        item { NxCard {
            MetricRow("Status", info.statusText); MetricRow("Charging", if (info.charging) "Yes" else "No")
            val details = vm.details
            MetricRow("Charging source", details.chargingSourceLabel)
            MetricRow("Battery saver", if (details.powerSaveMode) "ON" else "Off")
            Button(onClick = { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS)) } }, Modifier.fillMaxWidth()) { Text("Open battery saver settings") }
            MetricRow("Voltage", if (info.voltageMv > 0) "${info.voltageMv} mV" else "N/A")
            MetricRow("Current (where OS exposes it)", details.currentMa?.let { "$it mA" } ?: "N/A")
            MetricRow("Capacity property", if (details.capacityPct != Int.MIN_VALUE) "${details.capacityPct}%" else "N/A")
            MetricRow("Health (OS status)", details.healthLabel)
            MetricRow("Charge counter", details.chargeCounterMah?.let { "$it mAh remaining (OS-reported)" } ?: "N/A")
            MetricRow("Energy counter", details.energyCounterWh?.let { String.format("%.2f Wh remaining (OS-reported)", it) } ?: "N/A")
            Text("Current and design capacity are only shown when the OS exposes them; Android does not expose them on all devices. " +
                "Android also reports battery health only as a status category (Good / Overheat / …) from the battery intent — there is no " +
                "OS-provided health percentage, so NX shows the real status instead of inventing a % figure.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
    }
}

@Composable
fun ChargingHistorySection(vm: BatteryViewModel = viewModel()) {
    val metrics by vm.metrics.collectAsState(initial = emptyList())
    val chargingRuns = remember(metrics) { vm.chargingRuns(metrics) }
    NxCard {
        Text("Charging history (recorded snapshots)", fontWeight = FontWeight.SemiBold)
        MetricRow("Charging sessions detected", chargingRuns.first.toString())
        MetricRow("Snapshots while charging", chargingRuns.second.toString())
        Text("Derived from the metric snapshots the dashboard records — open the dashboard to grow this history.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
    }
}

/** "5.2 h" / "2 d 4 h" style formatting for an estimated number of hours. */
private fun formatBatteryHours(hours: Double): String = when {
    hours < 1.0 -> "${(hours * 60).toInt()} min"
    hours < 48.0 -> String.format("%.1f h", hours)
    else -> "${(hours / 24).toInt()} d ${(hours % 24).toInt()} h"
}

/**
 * Drain-rate and estimated-hours card for the Battery screen, mirroring the
 * dashboard's approach: the newest 200 recorded metric snapshots are read
 * back from Room and analysed with the pure-Kotlin [BatteryAnalyzer]. No
 * number is rendered until the recorded data can support it — with fewer
 * than two discharging snapshots, or no measured drain, the card says so
 * instead of estimating from nothing.
 */
@Composable
fun BatteryEnduranceSection(vm: BatteryViewModel = viewModel()) {
    val current by vm.info.collectAsState()
    val metrics by vm.metrics.collectAsState(initial = emptyList())
    val ordered = remember(metrics) { vm.ordered(metrics) } // DAO is newest-first; analysis wants chronological
    val drainRate = remember(ordered) { vm.drainRatePerHour(metrics) }
    val hoursLeft = remember(ordered, current.pct) { vm.hoursRemaining(metrics) }
    val dischargingCount = remember(ordered) { vm.dischargingCount(metrics) }
    val chargingCount = remember(ordered) { vm.chargingCount(metrics) }
    NxCard {
        Text("Drain rate & endurance (recorded)", fontWeight = FontWeight.SemiBold)
        if (ordered.size < 2) {
            Text(
                "Not enough recorded snapshots yet — the dashboard records one snapshot per refresh, " +
                    "and a real drain rate needs at least two of them while discharging.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
        } else {
            MetricRow("Snapshots analysed", ordered.size.toString())
            MetricRow("Discharging / charging snapshots", "$dischargingCount / $chargingCount")
            if (drainRate != null && drainRate > 0) {
                MetricRow("Drain rate (discharging)", "${String.format("%.2f", drainRate)} %/hour", NxAmber)
            } else {
                MetricRow("Drain rate (discharging)", "No drain measured in the recorded window", NxMuted)
            }
            when {
                current.charging -> {
                    Text(
                        "Charging now — no endurance estimate applies until you unplug; the figure below " +
                            "projects the drain rate recorded so far onto the current level.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                    if (hoursLeft != null) {
                        MetricRow("Estimated time remaining (once unplugged)", "~${formatBatteryHours(hoursLeft)}", NxGreen)
                    }
                }
                hoursLeft != null ->
                    MetricRow("Estimated time remaining", "~${formatBatteryHours(hoursLeft)} at recorded drain", NxGreen)
                else ->
                    Text(
                        "No endurance estimate yet: an estimate needs a measurable level drop across " +
                            "at least two discharging snapshots, and the recorded window does not show one.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
            }
            if (drainRate != null && drainRate > 0 && current.pct in 1..100) {
                val minutesPerPct = vm.minutesPerPct(drainRate)
                MetricRow("Recorded pace", String.format("%.1f min per 1%% at current drain", minutesPerPct), NxCyan)
            }
            Text(
                "Estimates are simple linear extrapolations of your own recorded snapshots — " +
                    "real endurance varies with what you run next.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
        }
    }
}

/**
 * Per-session charging detail: every charging run found in the recorded
 * snapshots by [BatteryAnalyzer.chargingSessions], newest first, with its
 * start/end clock time, start → end level, duration and average charge
 * rate in %/hour. A session is a run of consecutive charging snapshots;
 * when the newest snapshot is still charging, the last session is marked
 * as in progress and its figures keep growing as more snapshots land.
 */
@Composable
fun ChargingSessionDetailSection(vm: BatteryViewModel = viewModel()) {
    val metrics by vm.metrics.collectAsState(initial = emptyList())
    val ordered = remember(metrics) { vm.ordered(metrics) } // chronological for the session splitter
    val sessions = remember(ordered) { vm.chargingSessions(metrics) }
    val lastIsOngoing = remember(ordered) { vm.lastSessionOngoing(metrics) }
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    NxCard {
        Text("Charging sessions (detail)", fontWeight = FontWeight.SemiBold)
        if (sessions.isEmpty()) {
            Text(
                "No charging sessions in the recorded snapshots yet. Sessions appear once the dashboard " +
                    "has recorded snapshots while the device was plugged in.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
        } else {
            MetricRow("Sessions recorded", sessions.size.toString())
            MetricRow("Total charge gained (recorded)", "+${vm.totalGainedPct(sessions)}%")
            MetricRow("Total time on charger (recorded)", "${vm.totalSessionMinutes(sessions)} min")
            val shown = vm.recentSessions(sessions)
            shown.forEachIndexed { idx, s ->
                val number = sessions.size - idx
                val ongoing = idx == 0 && lastIsOngoing
                Spacer(Modifier.height(8.dp))
                Text(
                    "Session $number · ${timeFmt.format(Date(s.startMs))} → ${timeFmt.format(Date(s.endMs))}" +
                        if (ongoing) " · in progress" else "",
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    color = if (ongoing) NxCyan else MaterialTheme.colorScheme.onSurface
                )
                MetricRow(
                    "Charge",
                    "${s.startPct}% → ${s.endPct}% (${if (s.gainedPct >= 0) "+" else ""}${s.gainedPct}%)"
                )
                MetricRow("Duration", "${s.durationMin} min")
                MetricRow(
                    "Average rate",
                    if (s.durationMin > 0 && s.gainedPct > 0) "${String.format("%.1f", s.pctPerHour)} %/hour"
                    else "N/A (too short or no gain recorded)",
                    NxCyan
                )
            }
            if (sessions.size > shown.size) {
                Text(
                    "Showing the ${shown.size} most recent of ${sessions.size} sessions.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
            }
            Text(
                "Session boundaries come from the charging flag in each recorded snapshot, so a session's " +
                    "start/end levels are the levels of its first and last snapshots — brief plug/unplug " +
                    "gaps between snapshots are not visible in this history.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
        }
    }
}

@Composable
fun ThermalPredictionCard(vm: BatteryViewModel = viewModel()) {
    val metrics by vm.thermalMetrics.collectAsState(initial = emptyList())
    NxCard {
        Text("Thermal trend & prediction (native)", fontWeight = FontWeight.SemiBold)
        val temps = vm.thermalTemps(metrics)
        val prediction = remember(temps) { vm.thermalPrediction(temps) }
        if (prediction == null) {
            Text("Needs at least 3 recorded temperature samples (the dashboard records them).", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } else {
            MetricRow("Mean temp (recorded)", String.format("%.1f°C", prediction.meanTempC))
            MetricRow("Peak temp (recorded)", String.format("%.1f°C", prediction.peakTempC))
            MetricRow("p95 temp", String.format("%.1f°C", prediction.p95TempC))
            MetricRow("Minutes until 45°C at current trend", if (prediction.minutesUntil45C >= 0) String.format("%.1f min", prediction.minutesUntil45C) else "Not rising toward 45°C", NxAmber)
            // Independent Kotlin cross-check (domain/SeriesForecaster) over the same
            // timestamped samples — shown so the two implementations can be compared.
            val kotlinHours = remember(metrics) {
                com.nx.optimizer.domain.SeriesForecaster.hoursUntilLimit(
                    metrics.map { it.timestamp to it.batteryTempC }, 45.0)
            }
            MetricRow("Cross-check (Kotlin forecaster)", if (kotlinHours != null) String.format("%.1f min", kotlinHours * 60) else "No reliable rising trend (weak fit or flat)", NxCyan)
            val anomalies = remember(temps) {
                if (com.nx.optimizer.nativecore.NativeBridge.available && temps.size >= 5)
                    com.nx.optimizer.nativecore.NativeBridge.anomalyCount(temps.toDoubleArray(), 2.5) else -1
            }
            if (anomalies >= 0) MetricRow("Anomalous temp samples (|z| ≥ 2.5, native)", anomalies.toString(), if (anomalies > 0) NxAmber else NxGreen)
            val entropy = remember(temps) {
                if (com.nx.optimizer.nativecore.NativeBridge.available && temps.isNotEmpty())
                    com.nx.optimizer.nativecore.NativeBridge.seriesEntropy(temps.toDoubleArray(), 8) else -1.0
            }
            if (entropy >= 0) MetricRow("Temperature variability (entropy, bits)", String.format("%.2f", entropy))
            Text("Prediction is a least-squares trend over recorded samples — an estimate, not a guarantee.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

@Composable
fun ThermalScreen(vm: BatteryViewModel = viewModel()) {
    val status by vm.thermalStatus.collectAsState()
    val bat by vm.info.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Thermal Monitor")
        ThermalPredictionCard()
        NxCard {
            MetricRow("Android thermal status", Compat.thermalLabel(status))
            MetricRow("Battery temperature", if (bat.tempC >= 0) String.format("%.1f°C", bat.tempC) else "N/A")
            MetricRow("Native thermal risk", vm.thermalRisk(bat.tempC, status)?.let { String.format("%.2f", it) } ?: "N/A")
            Text("Thermal status uses PowerManager (API 29+). On older Android it shows N/A. NX never bypasses system thermal protection.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

