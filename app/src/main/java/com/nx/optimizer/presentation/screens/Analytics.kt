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
fun HistoryScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(15).collectAsState(initial = emptyList())
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("History — recorded device metrics") }
        if (metrics.isEmpty()) item { Text("No snapshots yet — open the dashboard first.", color = NxMuted) }
        items(metrics) { m -> NxCard {
            MetricRow("Health", m.healthScore.toString()); MetricRow("RAM used", "${m.ramUsedPct.toInt()}%")
            MetricRow("Storage used", "${m.storageUsedPct.toInt()}%"); MetricRow("Battery", "${m.batteryPct}% · ${String.format("%.1f°C", m.batteryTempC)}")
            Text(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(m.timestamp)), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
    }
}

@Composable
fun AnalyticsScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(60).collectAsState(initial = emptyList())
    val ordered = metrics.reversed()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Analytics — recorded history") }
        if (ordered.isNotEmpty() && NativeBridge.available) item { NxCard {
            val agg = remember(ordered) { NativeBridge.aggregateStats(ordered.map { it.healthScore.toDouble() }.toDoubleArray()) }
            Text("Health score statistics (native C++ aggregation)", fontWeight = FontWeight.SemiBold)
            MetricRow("Mean", String.format("%.1f", agg[0])); MetricRow("Min / Max", "${agg[1].toInt()} / ${agg[2].toInt()}")
            MetricRow("Std. deviation", String.format("%.1f", agg[3])); MetricRow("Samples", agg[4].toInt().toString())
        } }
        item { NxLineChart("Health score", ordered.map { it.healthScore.toFloat() }, NxGreen) }
        item { NxLineChart("CPU % (where measurable)", ordered.map { it.cpuPct.toFloat() }, NxAmber) }
        item { NxLineChart("RAM used %", ordered.map { it.ramUsedPct.toFloat() }, NxCyan) }
        item { NxLineChart("Battery %", ordered.map { it.batteryPct.toFloat() }, NxGreen) }
        item { NxLineChart("Battery temperature °C", ordered.map { it.batteryTempC.toFloat() }, NxAmber) }
        item { NxLineChart("Storage used %", ordered.map { it.storageUsedPct.toFloat() }, NxCyan) }
        item { Text("Charts plot real snapshots the dashboard records into Room (newest 60). Empty charts fill in as you use the dashboard — no sample data is ever drawn.", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
        item { Button(onClick = {
            val csv = buildString {
                append("timestamp,health,ram_used_pct,storage_used_pct,battery_pct,battery_temp_c,thermal_status\n")
                ordered.forEach { m -> append("${m.timestamp},${m.healthScore},${m.ramUsedPct},${m.storageUsedPct},${m.batteryPct},${m.batteryTempC},${m.thermalStatus}\n") }
            }
            val file = java.io.File(ctx.getExternalFilesDir(null), "nx_metrics_export.csv")
            file.writeText(csv)
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
            val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/csv"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(android.content.Intent.createChooser(share, "Export NX metrics CSV"))
        }, Modifier.fillMaxWidth()) { Text("Export metrics CSV") } }
    }
}

