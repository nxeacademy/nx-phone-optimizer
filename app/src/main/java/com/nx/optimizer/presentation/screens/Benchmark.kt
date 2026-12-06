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

data class ExtendedResult(val matrixFlops: Double, val sortsPerSec: Double, val hashMBps: Double, val memLatencyNs: Double, val memCopyMBps: Double)

class BenchmarkViewModel(app: android.app.Application) : AndroidViewModel(app) {
    var extended by mutableStateOf<ExtendedResult?>(null); private set
    var runningExtended by mutableStateOf(false); private set
    fun runExtended() {
        if (!NativeBridge.available) return
        runningExtended = true
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { NativeBridge.benchmarkExtended(2) }
            extended = ExtendedResult(r[0], r[1], r[2], r[3], r[4])
            runningExtended = false
        }
    }
    val results = (app as NXOptimizerApp).repository.benchmarks.recent(20)
    var running by mutableStateOf(false); private set
    fun run() {
        if (!NativeBridge.available) return
        running = true
        viewModelScope.launch {
            val appRef = getApplication<NXOptimizerApp>()
            val before = DeviceMetrics.battery(appRef).tempC
            val (intOps, floatOps, mem) = withContext(Dispatchers.Default) {
                val cpu = NativeBridge.benchmarkCpu(2_000_000)
                Triple(cpu[0], cpu[1], NativeBridge.benchmarkMemory(8 * 1024 * 1024))
            }
            val after = DeviceMetrics.battery(appRef).tempC
            appRef.repository.benchmarks.record(BenchmarkEntity(timestamp = System.currentTimeMillis(),
                intOpsPerSec = intOps, floatOpsPerSec = floatOps, memMBps = mem, tempBeforeC = before, tempAfterC = after))
            running = false
        }
    }
}

@Composable
fun BenchmarkScreen(vm: BenchmarkViewModel = viewModel()) {
    val history by vm.results.collectAsState(initial = emptyList())
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Benchmark Center") }
        item { NxCard {
            Text("Real native C++ benchmarks (integer, floating-point, memory throughput) run on this device. Custom tests — not industry-standard scores.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.run() }, enabled = NativeBridge.available && !vm.running, modifier = Modifier.fillMaxWidth()) {
                Text(if (vm.running) "Running…" else if (NativeBridge.available) "Run benchmark" else "Native engine unavailable")
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.runExtended() }, enabled = NativeBridge.available && !vm.runningExtended, modifier = Modifier.fillMaxWidth()) {
                Text(if (vm.runningExtended) "Running extended suite…" else "Run extended suite (matrix / sort / hash / latency / copy)")
            }
            vm.extended?.let { e ->
                Spacer(Modifier.height(8.dp))
                MetricRow("Matrix (FLOPS)", String.format("%,.0f", e.matrixFlops))
                MetricRow("Sort (sorts/s)", String.format("%,.1f", e.sortsPerSec))
                MetricRow("Hash FNV-1a", String.format("%,.0f MB/s", e.hashMBps))
                MetricRow("Memory latency", String.format("%.0f ns/hop", e.memLatencyNs))
                MetricRow("Memory copy", String.format("%,.0f MB/s", e.memCopyMBps))
            }
        } }
        if (history.size >= 2) item { NxCard {
            val verdict = remember(history) { com.nx.optimizer.domain.BenchmarkConsistency.analyze(
                history.map { com.nx.optimizer.domain.BenchmarkConsistency.BenchmarkRun(it.intOpsPerSec, it.floatOpsPerSec, it.memMBps) }).overallVerdict }
            MetricRow("Consistency across ${history.size} runs", verdict, NxAmber)
        } }
        items(history) { b -> NxCard {
            MetricRow("Int", String.format("%,.0f ops/s", b.intOpsPerSec))
            MetricRow("Float", String.format("%,.0f ops/s", b.floatOpsPerSec))
            MetricRow("Memory", String.format("%.0f MB/s", b.memMBps))
            MetricRow("Temp before/after", String.format("%.1f°C / %.1f°C", b.tempBeforeC, b.tempAfterC))
            Text(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(b.timestamp)), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
    }
}

