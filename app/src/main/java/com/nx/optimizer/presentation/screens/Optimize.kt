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

@Composable
fun OptimizationScannerScreen(open: (String) -> Unit) {
    val vm: DashboardViewModel = viewModel()
    val s by vm.snap.collectAsState()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Optimization Scanner") }
        if (s == null) { item { CircularProgressIndicator() } } else {
            val v = s!!
            item { GlassCard {
                Text("Real analysis (native health score ${v.health}/100)", fontWeight = FontWeight.SemiBold)
                MetricRow("CPU", if (v.cpuPct >= 0) String.format("%.1f%%", v.cpuPct) else "N/A")
                MetricRow("RAM pressure", "${v.ram.usedPct.toInt()}% used")
                MetricRow("Storage", "${v.storage.usedPct.toInt()}% used · ${Compat.formatBytes(v.storage.free)} free")
                MetricRow("Battery", "${v.battery.pct}% · ${String.format("%.1f°C", v.battery.tempC)}")
                MetricRow("Thermal", Compat.thermalLabel(v.thermalStatus))
            } }
            item { NxCard {
                Text("Recommendations", fontWeight = FontWeight.SemiBold)
                val tips = com.nx.optimizer.domain.usecases.GetOptimizationAdviceUseCase().advice(
                    com.nx.optimizer.domain.usecases.GetOptimizationAdviceUseCase.Snapshot(
                        ramUsedPct = v.ram.usedPct, storageUsedPct = v.storage.usedPct, batteryPct = v.battery.pct,
                        batteryTempC = v.battery.tempC, thermalStatus = maxOf(0, v.thermalStatus), charging = v.battery.charging, healthScore = v.health))
                if (tips.isEmpty()) Text("No issues detected in the current real measurements.", color = NxGreen)
                tips.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
            } }
            item { Button(onClick = { open("cleaner") }, Modifier.fillMaxWidth()) { Text("Open File Cleaner (scan → preview → delete)") } }
            item { Button(onClick = { open("opt_results") }, Modifier.fillMaxWidth()) { Text("See optimization results / history") } }
        }
    }
}

@Composable
fun OptimizationResultsScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val history by app.repository.optimizations.recent(20).collectAsState(initial = emptyList())
    val scans by app.repository.storageScans.recent(10).collectAsState(initial = emptyList())
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Optimization Results") }
        item { NxCard { MetricRow("Total freed (recorded)", Compat.formatBytes(history.sumOf { it.freedBytes })); MetricRow("Cleanup runs", history.size.toString()) } }
        items(history) { o -> NxCard { Text(o.actions); Text("${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(o.timestamp))} · freed ${Compat.formatBytes(o.freedBytes)}", style = MaterialTheme.typography.bodySmall, color = NxMuted) } }
        item { Text("Storage scans", fontWeight = FontWeight.SemiBold) }
        items(scans) { sc -> NxCard { Text("${sc.filesScanned} files · ${Compat.formatBytes(sc.totalBytes)} · ${sc.largeFiles} large · ${sc.duplicateGroups} duplicate groups", style = MaterialTheme.typography.bodySmall) } }
        if (history.isEmpty() && scans.isEmpty()) item { Text("Nothing recorded yet — run the File Cleaner.", color = NxMuted) }
    }
}

