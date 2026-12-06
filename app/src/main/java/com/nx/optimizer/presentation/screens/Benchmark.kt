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
import androidx.compose.ui.graphics.Color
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
    var kernel by mutableStateOf<DoubleArray?>(null); private set
    var runningKernel by mutableStateOf(false); private set
    var sweep by mutableStateOf<DoubleArray?>(null); private set
    var runningSweep by mutableStateOf(false); private set
    fun runKernel() {
        if (!NativeBridge.available) return
        runningKernel = true
        viewModelScope.launch {
            kernel = withContext(Dispatchers.Default) { NativeBridge.kernelBenchmark(2) }
            runningKernel = false
        }
    }
    fun runSweep() {
        if (!NativeBridge.available) return
        runningSweep = true
        viewModelScope.launch {
            sweep = withContext(Dispatchers.Default) { NativeBridge.memorySweepNs() }
            runningSweep = false
        }
    }
    /** Wall-clock time the current extended result finished; 0 = never run. Session-only, like the result itself. */
    var extendedRunAtMs by mutableStateOf(0L); private set
    var runningExtended by mutableStateOf(false); private set
    fun runExtended() {
        if (!NativeBridge.available) return
        runningExtended = true
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { NativeBridge.benchmarkExtended(2) }
            extended = ExtendedResult(r[0], r[1], r[2], r[3], r[4])
            extendedRunAtMs = System.currentTimeMillis()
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
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.runKernel() }, enabled = NativeBridge.available && !vm.runningKernel, modifier = Modifier.fillMaxWidth()) {
                Text(if (vm.runningKernel) "Running kernel suite…" else "Run kernel suite (sieve / fractal / CRC32 / string sort)")
            }
            vm.kernel?.let { k ->
                Spacer(Modifier.height(8.dp))
                MetricRow("Prime sieve", String.format("%,.0f primes/s", k[0]))
                MetricRow("Mandelbrot", String.format("%,.0f iter/s", k[1]))
                MetricRow("CRC32", String.format("%,.0f MB/s", k[2]))
                MetricRow("String sort", String.format("%,.0f strings/s", k[3]))
                Text("Kernel suite results are session-only (not written to history).", style = MaterialTheme.typography.bodySmall, color = NxAmber)
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.runSweep() }, enabled = NativeBridge.available && !vm.runningSweep, modifier = Modifier.fillMaxWidth()) {
                Text(if (vm.runningSweep) "Running memory sweep…" else "Memory working-set sweep (cache latency curve)")
            }
            vm.sweep?.let { sw ->
                Spacer(Modifier.height(8.dp))
                val sizes = listOf("4 KB", "16 KB", "64 KB", "256 KB", "1 MB", "4 MB", "8 MB")
                sw.forEachIndexed { i, ns ->
                    MetricRow("Working set ${sizes.getOrElse(i) { "?" }}", String.format("%.1f ns/hop", ns))
                }
                Text("Pointer-chase latency per working-set size — steps up where the working set outgrows each cache level. Session-only.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
            vm.extended?.let { e ->
                Spacer(Modifier.height(8.dp))
                MetricRow("Matrix (FLOPS)", String.format("%,.0f", e.matrixFlops))
                MetricRow("Sort (sorts/s)", String.format("%,.1f", e.sortsPerSec))
                MetricRow("Hash FNV-1a", String.format("%,.0f MB/s", e.hashMBps))
                MetricRow("Memory latency", String.format("%.0f ns/hop", e.memLatencyNs))
                MetricRow("Memory copy", String.format("%,.0f MB/s", e.memCopyMBps))
                if (vm.extendedRunAtMs > 0) {
                    Text(
                        "Ran at ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(vm.extendedRunAtMs))}",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                }
                Text(
                    "Extended results are session-only: they are held in memory by this screen's " +
                        "ViewModel and are NOT written to the benchmark history below — leaving this " +
                        "screen (or restarting the app) discards them. Only the standard suite is recorded.",
                    style = MaterialTheme.typography.bodySmall, color = NxAmber
                )
            }
        } }
        if (history.size >= 2) item { NxCard {
            val verdict = remember(history) { com.nx.optimizer.domain.BenchmarkConsistency.analyze(
                history.map { com.nx.optimizer.domain.BenchmarkConsistency.BenchmarkRun(it.intOpsPerSec, it.floatOpsPerSec, it.memMBps) }).overallVerdict }
            MetricRow("Consistency across ${history.size} runs", verdict, NxAmber)
        } }
        if (history.size >= 2) item { BenchmarkHistoryChartCard(history) }
        if (history.size >= 2) item { BenchmarkComparisonCard(history) }
        if (history.size >= 2) item { BenchmarkAggregateCard(history) }
        items(history) { b -> NxCard {
            MetricRow("Int", String.format("%,.0f ops/s", b.intOpsPerSec))
            MetricRow("Float", String.format("%,.0f ops/s", b.floatOpsPerSec))
            MetricRow("Memory", String.format("%.0f MB/s", b.memMBps))
            MetricRow("Temp before/after", String.format("%.1f°C / %.1f°C", b.tempBeforeC, b.tempAfterC))
            Text(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(b.timestamp)), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
    }
}


/** " (+3.2%)" style suffix for [cur] vs the previous run; empty for the first recorded run. */
private fun benchmarkDeltaSuffix(cur: Double, prev: Double?): String {
    if (prev == null || prev <= 0.0) return ""
    val pct = (cur - prev) / prev * 100.0
    return String.format(" (%+.1f%%)", pct)
}

/** Green when a run matched or beat the previous one, red when it fell, muted when there is no previous run. */
private fun benchmarkDeltaColor(cur: Double, prev: Double?): Color = when {
    prev == null || prev <= 0.0 -> NxMuted
    cur >= prev -> NxGreen
    else -> NxRed
}

/**
 * Run-history comparison table: the newest 8 recorded standard-suite runs,
 * each shown with its delta against the run immediately before it (the next
 * older row in the newest-first history, so the oldest shown run is compared
 * against a run that may itself not be displayed). Percentages are computed
 * from the stored values only — a run with no predecessor shows no delta.
 * Temperature is shown as the recorded before/after pair without a delta,
 * because a temperature change is context, not a score.
 */
@Composable
fun BenchmarkHistoryChartCard(history: List<com.nx.optimizer.data.local.BenchmarkEntity>) {
    if (history.size < 2) return
    NxCard {
        Text("Recorded runs — integer throughput", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        val last = history.take(8).reversed()
        com.nx.optimizer.presentation.charts.BarChart(
            data = last.map { com.nx.optimizer.presentation.charts.BarDatum(
                java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it.timestamp)),
                (it.intOpsPerSec / 1_000_000.0).toFloat()) }
        )
        Text("Bars are recorded integer ops/s in millions, oldest → newest (last ${last.size} runs).", style = MaterialTheme.typography.bodySmall, color = NxMuted)
    }
}

@Composable
fun BenchmarkComparisonCard(history: List<BenchmarkEntity>) {
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    NxCard {
        Text("Run history comparison", fontWeight = FontWeight.SemiBold)
        Text(
            "Each run is compared with the run immediately before it (Δ vs previous). " +
                "Positive is faster; a small negative delta is normal run-to-run variance.",
            style = MaterialTheme.typography.bodySmall, color = NxMuted
        )
        history.take(8).forEachIndexed { i, b ->
            val prev = history.getOrNull(i + 1)
            Spacer(Modifier.height(8.dp))
            Text(
                dateFmt.format(Date(b.timestamp)) + if (prev == null) " · first recorded run" else "",
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold
            )
            MetricRow(
                "Int",
                String.format("%,.0f ops/s", b.intOpsPerSec) + benchmarkDeltaSuffix(b.intOpsPerSec, prev?.intOpsPerSec),
                benchmarkDeltaColor(b.intOpsPerSec, prev?.intOpsPerSec)
            )
            MetricRow(
                "Float",
                String.format("%,.0f ops/s", b.floatOpsPerSec) + benchmarkDeltaSuffix(b.floatOpsPerSec, prev?.floatOpsPerSec),
                benchmarkDeltaColor(b.floatOpsPerSec, prev?.floatOpsPerSec)
            )
            MetricRow(
                "Memory",
                String.format("%.0f MB/s", b.memMBps) + benchmarkDeltaSuffix(b.memMBps, prev?.memMBps),
                benchmarkDeltaColor(b.memMBps, prev?.memMBps)
            )
            MetricRow("Temp before/after", String.format("%.1f°C / %.1f°C", b.tempBeforeC, b.tempAfterC), NxAmber)
        }
        if (history.size > 8) {
            Text(
                "Showing the 8 most recent of ${history.size} runs; every run still appears in the list below.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
        }
    }
}

/**
 * Aggregate statistics over every recorded standard-suite run, computed by
 * the native engine's aggregateStats ([mean, min, max, stddev, count]) for
 * the int, float and memory series, plus the mean per-run temperature rise
 * from the stored before/after values. These aggregates describe this
 * device's own recorded history only — they are not a comparison against
 * other devices, and with the native engine unavailable the card says so
 * instead of falling back to silently different math.
 */
@Composable
fun BenchmarkAggregateCard(history: List<BenchmarkEntity>) {
    NxCard {
        Text("Aggregate across recorded runs (native)", fontWeight = FontWeight.SemiBold)
        if (!NativeBridge.available) {
            Text(
                "Native engine unavailable — aggregate statistics need libnxengine, so none are shown.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
        } else {
            val intStats = remember(history) {
                NativeBridge.aggregateStats(history.map { it.intOpsPerSec }.toDoubleArray())
            }
            val floatStats = remember(history) {
                NativeBridge.aggregateStats(history.map { it.floatOpsPerSec }.toDoubleArray())
            }
            val memStats = remember(history) {
                NativeBridge.aggregateStats(history.map { it.memMBps }.toDoubleArray())
            }
            if (intStats.size >= 5) {
                MetricRow("Runs aggregated", intStats[4].toInt().toString())
                MetricRow("Int mean", String.format("%,.0f ops/s", intStats[0]))
                MetricRow("Int min / max", String.format("%,.0f / %,.0f ops/s", intStats[1], intStats[2]))
                MetricRow(
                    "Int std-dev",
                    String.format("%,.0f ops/s (%.1f%% of mean)", intStats[3],
                        if (intStats[0] > 0) intStats[3] * 100.0 / intStats[0] else 0.0),
                    NxCyan
                )
            }
            if (floatStats.size >= 5) {
                MetricRow("Float mean", String.format("%,.0f ops/s", floatStats[0]))
                MetricRow("Float min / max", String.format("%,.0f / %,.0f ops/s", floatStats[1], floatStats[2]))
                MetricRow(
                    "Float std-dev",
                    String.format("%,.0f ops/s (%.1f%% of mean)", floatStats[3],
                        if (floatStats[0] > 0) floatStats[3] * 100.0 / floatStats[0] else 0.0),
                    NxCyan
                )
            }
            if (memStats.size >= 5) {
                MetricRow("Memory mean", String.format("%.0f MB/s", memStats[0]))
                MetricRow("Memory min / max", String.format("%.0f / %.0f MB/s", memStats[1], memStats[2]))
                MetricRow(
                    "Memory std-dev",
                    String.format("%.0f MB/s (%.1f%% of mean)", memStats[3],
                        if (memStats[0] > 0) memStats[3] * 100.0 / memStats[0] else 0.0),
                    NxCyan
                )
            }
            val avgRise = remember(history) { history.map { it.tempAfterC - it.tempBeforeC }.average() }
            MetricRow("Avg temperature rise per run", String.format("%+.1f°C", avgRise), NxAmber)
            val bestInt = remember(history) { history.maxByOrNull { it.intOpsPerSec } }
            if (bestInt != null) {
                MetricRow(
                    "Best int run",
                    "${String.format("%,.0f", bestInt.intOpsPerSec)} ops/s · " +
                        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(bestInt.timestamp)),
                    NxGreen
                )
            }
            Text(
                "Aggregates are computed by the native engine over every run stored in Room " +
                    "(the screen loads the newest 20). They describe this device's own history " +
                    "only — NX does not rank this device against others.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
        }
    }
}
