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
import com.nx.optimizer.presentation.viewmodels.CategoryFinding
import com.nx.optimizer.presentation.viewmodels.FindingSeverity
import com.nx.optimizer.presentation.viewmodels.OptimizeViewModel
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
private fun FindingCard(f: CategoryFinding) {
    val color = when (f.severity) {
        FindingSeverity.ATTENTION -> NxRed
        FindingSeverity.WATCH -> NxAmber
        FindingSeverity.OK -> NxGreen
    }
    NxCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(f.category, fontWeight = FontWeight.SemiBold)
            Text(f.severity.label, style = MaterialTheme.typography.bodySmall, color = color, fontWeight = FontWeight.SemiBold)
        }
        Text(f.headline, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { 1f },
            modifier = Modifier.fillMaxWidth(),
            color = color,
        )
        Spacer(Modifier.height(4.dp))
        f.detailLines.forEach { line ->
            Text("•  $line", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

/** Human-readable gap between two history records, e.g. "2 d 3 h", "45 min", "just now". */
private fun formatGap(ms: Long): String {
    if (ms < 60_000L) return "under a minute"
    val minutes = ms / 60_000L
    if (minutes < 60) return "$minutes min"
    val hours = minutes / 60
    if (hours < 24) return "$hours h ${minutes % 60} min"
    val days = hours / 24
    return "$days d ${hours % 24} h"
}

@Composable
fun OptimizationScannerScreen(open: (String) -> Unit) {
    val vm: DashboardViewModel = viewModel()
    val ovm: OptimizeViewModel = viewModel()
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
            val findings = ovm.findingsFor(v)
            item {
                val attention = findings.count { it.severity == FindingSeverity.ATTENTION }
                val watch = findings.count { it.severity == FindingSeverity.WATCH }
                val ok = findings.count { it.severity == FindingSeverity.OK }
                Column {
                    Text("Findings by category", fontWeight = FontWeight.SemiBold)
                    Text("$attention need attention · $watch to watch · $ok OK — thresholds are the shared GetOptimizationAdviceUseCase rules applied to the live snapshot above.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            }
            items(findings) { f -> FindingCard(f) }
            item { NxCard {
                Text("Recommendations", fontWeight = FontWeight.SemiBold)
                val tips = ovm.adviceFor(v)
                if (tips.isEmpty()) Text("No issues detected in the current real measurements.", color = NxGreen)
                tips.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
            } }
            item { Button(onClick = { open("cleaner") }, Modifier.fillMaxWidth()) { Text("Open File Cleaner (scan → preview → delete)") } }
            item { Button(onClick = { open("opt_results") }, Modifier.fillMaxWidth()) { Text("See optimization results / history") } }
        }
    }
}

@Composable
fun OptimizationResultsScreen(vm: OptimizeViewModel = viewModel()) {
    val history by vm.history.collectAsState(initial = emptyList())
    val scans by vm.scans.collectAsState(initial = emptyList())
    val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Optimization Results") }
        // ---- Lifetime summary over the recorded history (newest-first list) ----
        item { NxCard {
            Text("Summary", fontWeight = FontWeight.SemiBold)
            val totalFreed = vm.totalFreed(history)
            MetricRow("Total freed (recorded)", Compat.formatBytes(totalFreed))
            MetricRow("Cleanup runs", history.size.toString())
            if (history.isNotEmpty()) {
                MetricRow("Average freed per run", Compat.formatBytes(vm.averageFreed(history)))
                val best = vm.largestRun(history)
                if (best != null) MetricRow("Largest single run", "${Compat.formatBytes(best.freedBytes)} on ${dateFmt.format(Date(best.timestamp))}", NxCyan)
                val zeroRuns = vm.zeroRuns(history)
                if (zeroRuns > 0) MetricRow("Runs that freed 0 B", zeroRuns.toString(), NxAmber)
                val oldest = vm.oldestRun(history)!!
                val newest = vm.latestRun(history)!!
                MetricRow("First recorded run", dateFmt.format(Date(oldest.timestamp)))
                MetricRow("Most recent run", dateFmt.format(Date(newest.timestamp)))
                if (history.size > 1) {
                    MetricRow("History span", formatGap(vm.historySpanMs(history)))
                    MetricRow("Average gap between runs", formatGap(vm.averageGapMs(history)))
                }
            }
        } }
        // ---- Latest recorded cleanup, in full ----
        val latest = vm.latestRun(history)
        if (latest != null) {
            item { NxCard {
                Text("Latest recorded cleanup", fontWeight = FontWeight.SemiBold, color = NxCyan)
                Text(latest.actions)
                MetricRow("When", dateFmt.format(Date(latest.timestamp)))
                MetricRow("Freed", Compat.formatBytes(latest.freedBytes))
                val previous = vm.previousRun(history, latest)
                if (previous != null) {
                    MetricRow("Time since previous run", formatGap(vm.gapAfterPreviousMs(latest, previous)))
                    val delta = vm.freedDelta(latest, previous)
                    MetricRow("Freed vs previous run",
                        (if (delta >= 0) "+" else "−") + Compat.formatBytes(kotlin.math.abs(delta)),
                        if (delta > 0) NxGreen else if (delta < 0) NxAmber else NxMuted)
                }
            } }
        }
        // ---- Per-run history with deltas ----
        // OptimizationEntity stores only timestamp / freedBytes / actions (no
        // before/after device-state fields), so the honest per-run detail is:
        // freed delta vs the previous run, cumulative freed up to that run, and
        // the run's share of the recorded total.
        if (history.isNotEmpty()) item { Text("Cleanup history — newest first", fontWeight = FontWeight.SemiBold) }
        items(history) { o ->
            val older = vm.previousRun(history, o) // next older run (list is newest-first)
            val cumulative = vm.cumulativeFreed(history, o)
            val totalFreed = vm.totalFreed(history)
            NxCard {
                Text(o.actions)
                Text(dateFmt.format(Date(o.timestamp)), style = MaterialTheme.typography.bodySmall, color = NxMuted)
                MetricRow("Freed this run", Compat.formatBytes(o.freedBytes))
                MetricRow("Cumulative freed (this run and all older)", Compat.formatBytes(cumulative))
                if (totalFreed > 0) MetricRow("Share of total freed",
                    String.format("%.1f%%", vm.shareOfTotalPct(o, totalFreed)))
                if (older != null) {
                    val delta = vm.freedDelta(o, older)
                    MetricRow("Freed vs previous run",
                        (if (delta >= 0) "+" else "−") + Compat.formatBytes(kotlin.math.abs(delta)),
                        if (delta > 0) NxGreen else if (delta < 0) NxAmber else NxMuted)
                    MetricRow("Gap after previous run", formatGap(vm.gapAfterPreviousMs(o, older)))
                } else {
                    Text("Oldest recorded run — no previous run to compare against.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            }
        }
        // ---- Storage scan history with deltas ----
        item { Text("Storage scans", fontWeight = FontWeight.SemiBold) }
        if (scans.isNotEmpty()) item { NxCard {
            MetricRow("Recorded scans (shown)", scans.size.toString())
            MetricRow("Files scanned (shown scans)", vm.scansFilesTotal(scans).toString())
            MetricRow("Data scanned (shown scans)", Compat.formatBytes(vm.scansBytesTotal(scans)))
            MetricRow("Large files found (shown scans)", vm.scansLargeTotal(scans).toString())
            MetricRow("Duplicate groups (shown scans)", vm.scansDuplicatesTotal(scans).toString())
        } }
        items(scans) { sc ->
            val older = vm.previousScan(scans, sc)
            NxCard {
                Text(dateFmt.format(Date(sc.timestamp)), fontWeight = FontWeight.SemiBold)
                Text("${sc.filesScanned} files · ${Compat.formatBytes(sc.totalBytes)} · ${sc.largeFiles} large · ${sc.duplicateGroups} duplicate groups", style = MaterialTheme.typography.bodySmall)
                if (older != null) {
                    val delta = vm.scanDelta(sc, older)
                    val dFiles = delta.filesDelta
                    val dBytes = delta.bytesDelta
                    val dLarge = delta.largeFilesDelta
                    Text("Change vs previous scan: ${if (dFiles >= 0) "+" else ""}$dFiles files · ${if (dBytes >= 0) "+" else "−"}${Compat.formatBytes(kotlin.math.abs(dBytes))} · ${if (dLarge >= 0) "+" else ""}$dLarge large",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (dBytes > 0) NxAmber else if (dBytes < 0) NxGreen else NxMuted)
                    Text("Gap after previous scan: ${formatGap(delta.gapMs)}",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            }
        }
        if (history.isEmpty() && scans.isEmpty()) item { Text("Nothing recorded yet — run the File Cleaner.", color = NxMuted) }
        item { PhaseNote("Where records come from", "A cleanup record is written when the File Cleaner deletes files you selected and confirmed; a scan record is written by the File Cleaner scan and by the SAF folder scan on the Storage screen. The Optimization Scanner itself only measures and advises — it writes no record, so there is no persisted 'scanner run' to show here.") }
    }
}

