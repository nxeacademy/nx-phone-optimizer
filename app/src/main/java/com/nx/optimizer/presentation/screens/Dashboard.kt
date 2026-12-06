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

@Composable
fun DashboardHistoryChart() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(30).collectAsState(initial = emptyList())
    val healthSeries = metrics.reversed().map { it.healthScore.toFloat() }
    val ramSeries = metrics.reversed().map { it.ramUsedPct.toFloat() }
    NxLineChart("Health score history (recorded)", healthSeries, NxGreen)
    Spacer(Modifier.height(12.dp))
    NxLineChart("RAM used % history (recorded)", ramSeries, NxCyan)
}

