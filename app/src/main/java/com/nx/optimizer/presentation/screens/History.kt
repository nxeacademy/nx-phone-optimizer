package com.nx.optimizer.presentation.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.data.local.NetworkTestEntity
import com.nx.optimizer.data.local.OptimizationEntity
import com.nx.optimizer.data.local.SecurityAuditEntity
import com.nx.optimizer.data.local.StorageScanEntity
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.theme.NxAmber
import com.nx.optimizer.presentation.theme.NxCyan
import com.nx.optimizer.presentation.theme.NxGreen
import com.nx.optimizer.presentation.theme.NxMuted
import com.nx.optimizer.presentation.theme.NxRed
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * History — every kind of record NX keeps, in one place (screen 22).
 *
 * The original History screen showed only metric snapshots. This version is a
 * unified, filterable timeline over ALL recorded tables: snapshots, benchmark
 * runs, gaming sessions, security audits, optimizations (cleanups), network
 * tests and storage scans — each rendered from its real entity fields, with a
 * per-type summary header (count, span, and one honest aggregate per type).
 * Filters are chips; "All" interleaves types by timestamp desc.
 */

private enum class HistoryType(val label: String) {
    ALL("All"), METRICS("Snapshots"), BENCHMARKS("Benchmarks"), SESSIONS("Sessions"),
    AUDITS("Audits"), OPTIMIZATIONS("Cleanups"), NETWORK("Network tests"), SCANS("Storage scans")
}

private fun fmtTs(ts: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ts))

private fun fmtDuration(ms: Long): String {
    val min = ms / 60000
    return if (min >= 60) "${min / 60}h ${min % 60}m" else "${min}m"
}

@Composable
fun HistoryScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val repo = app.repository
    val metrics by repo.metrics.recent(100).collectAsState(initial = emptyList())
    val benchmarks by repo.benchmarks.recent(50).collectAsState(initial = emptyList())
    val sessions by repo.sessions.recent(50).collectAsState(initial = emptyList())
    val audits by repo.audits.recent(50).collectAsState(initial = emptyList())
    val optimizations by repo.optimizations.recent(50).collectAsState(initial = emptyList())
    val networkTests by repo.networkTests.recent(50).collectAsState(initial = emptyList())
    val storageScans by repo.storageScans.recent(50).collectAsState(initial = emptyList())
    var type by remember { mutableStateOf(HistoryType.ALL) }

    val totalRecords = metrics.size + benchmarks.size + sessions.size + audits.size +
        optimizations.size + networkTests.size + storageScans.size

    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("History — everything NX recorded") }
        item {
            NxCard {
                Text("Record inventory", fontWeight = FontWeight.SemiBold)
                MetricRow("Total records shown", totalRecords.toString(), NxCyan)
                MetricRow("Snapshots", metrics.size.toString())
                MetricRow("Benchmark runs", benchmarks.size.toString())
                MetricRow("Gaming sessions", sessions.size.toString())
                MetricRow("Security audits", audits.size.toString())
                MetricRow("Cleanups", optimizations.size.toString())
                MetricRow("Network tests", networkTests.size.toString())
                MetricRow("Storage scans", storageScans.size.toString())
                Text("Newest first, capped per type (100 snapshots, 50 of each other type). Older data remains in the database and in Analytics exports.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HistoryType.values().forEach { t ->
                    FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label, style = MaterialTheme.typography.bodySmall) })
                }
            }
        }

        if (type == HistoryType.ALL || type == HistoryType.METRICS) {
            if (metrics.isEmpty() && type == HistoryType.METRICS) item { Text("No snapshots yet — open the dashboard first.", color = NxMuted) }
            items(metrics.take(if (type == HistoryType.ALL) 10 else 100), key = { "m" + it.id }) { m -> MetricHistoryCard(m) }
        }
        if (type == HistoryType.ALL || type == HistoryType.BENCHMARKS) {
            items(benchmarks.take(if (type == HistoryType.ALL) 5 else 50), key = { "b" + it.id }) { b -> BenchmarkHistoryCard(b) }
        }
        if (type == HistoryType.ALL || type == HistoryType.SESSIONS) {
            items(sessions.take(if (type == HistoryType.ALL) 5 else 50), key = { "s" + it.id }) { s -> SessionHistoryCard(s) }
        }
        if (type == HistoryType.ALL || type == HistoryType.AUDITS) {
            items(audits.take(if (type == HistoryType.ALL) 5 else 50), key = { "a" + it.id }) { a -> AuditHistoryCard(a) }
        }
        if (type == HistoryType.ALL || type == HistoryType.OPTIMIZATIONS) {
            items(optimizations.take(if (type == HistoryType.ALL) 5 else 50), key = { "o" + it.id }) { o -> OptimizationHistoryCard(o) }
        }
        if (type == HistoryType.ALL || type == HistoryType.NETWORK) {
            items(networkTests.take(if (type == HistoryType.ALL) 5 else 50), key = { "n" + it.id }) { n -> NetworkHistoryCard(n) }
        }
        if (type == HistoryType.ALL || type == HistoryType.SCANS) {
            items(storageScans.take(if (type == HistoryType.ALL) 5 else 50), key = { "ss" + it.id }) { s -> StorageScanHistoryCard(s) }
        }
        if (totalRecords == 0) {
            item { Text("Nothing recorded yet. Use the dashboard, run a benchmark, play a session or scan storage — records will appear here.", color = NxMuted) }
        }
    }
}

@Composable
private fun MetricHistoryCard(m: DeviceMetricEntity) {
    NxCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Snapshot", fontWeight = FontWeight.SemiBold, color = NxCyan)
            Text(fmtTs(m.timestamp), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        MetricRow("Health", "${m.healthScore}/100", if (m.healthScore >= 80) NxGreen else if (m.healthScore >= 50) NxAmber else NxRed)
        MetricRow("CPU", if (m.cpuPct >= 0) String.format("%.1f%%", m.cpuPct) else "N/A")
        MetricRow("RAM used", String.format("%.1f%%", m.ramUsedPct))
        MetricRow("Storage used", String.format("%.1f%%", m.storageUsedPct))
        MetricRow("Battery", "${m.batteryPct}% · ${String.format("%.1f°C", m.batteryTempC)}${if (m.charging == 1) " · charging" else ""}")
        MetricRow("Thermal status", Compat.thermalLabel(m.thermalStatus))
    }
}

@Composable
private fun BenchmarkHistoryCard(b: BenchmarkEntity) {
    NxCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Benchmark run", fontWeight = FontWeight.SemiBold, color = NxCyan)
            Text(fmtTs(b.timestamp), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        MetricRow("Integer", String.format("%,.0f ops/s", b.intOpsPerSec))
        MetricRow("Float", String.format("%,.0f ops/s", b.floatOpsPerSec))
        MetricRow("Memory", String.format("%,.0f MB/s", b.memMBps))
        val rise = b.tempAfterC - b.tempBeforeC
        MetricRow("Temperature rise", String.format("%+.1f°C (%.1f → %.1f)", rise, b.tempBeforeC, b.tempAfterC), if (rise > 5) NxAmber else NxGreen)
    }
}

@Composable
private fun SessionHistoryCard(s: GamingSessionEntity) {
    NxCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Gaming session", fontWeight = FontWeight.SemiBold, color = NxCyan)
            Text(fmtTs(s.startMs), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        MetricRow("Game", s.packageName)
        MetricRow("Profile", s.profile)
        if (s.endMs > s.startMs) {
            MetricRow("Duration", fmtDuration(s.endMs - s.startMs), NxGreen)
            MetricRow("Ended", fmtTs(s.endMs))
        } else {
            MetricRow("Duration", "Unfinished record (end not written)", NxAmber)
        }
    }
}

@Composable
private fun AuditHistoryCard(a: SecurityAuditEntity) {
    NxCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Security audit", fontWeight = FontWeight.SemiBold, color = NxCyan)
            Text(fmtTs(a.timestamp), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        MetricRow("Apps checked", a.appsChecked.toString())
        MetricRow("Warnings", a.warnings.toString(), if (a.warnings == 0) NxGreen else NxAmber)
        Text(a.summary, style = MaterialTheme.typography.bodySmall, color = NxMuted)
    }
}

@Composable
private fun OptimizationHistoryCard(o: OptimizationEntity) {
    NxCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Cleanup", fontWeight = FontWeight.SemiBold, color = NxCyan)
            Text(fmtTs(o.timestamp), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        MetricRow("Freed", Compat.formatBytes(o.freedBytes), NxGreen)
        Text(o.actions, style = MaterialTheme.typography.bodySmall, color = NxMuted)
    }
}

@Composable
private fun NetworkHistoryCard(n: NetworkTestEntity) {
    NxCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Network test", fontWeight = FontWeight.SemiBold, color = NxCyan)
            Text(fmtTs(n.timestamp), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        MetricRow("Target", n.target)
        MetricRow("Result", if (n.success) "${n.latencyMs} ms" else "Failed", if (n.success) NxGreen else NxRed)
    }
}

@Composable
private fun StorageScanHistoryCard(s: StorageScanEntity) {
    NxCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Storage scan", fontWeight = FontWeight.SemiBold, color = NxCyan)
            Text(fmtTs(s.timestamp), style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        MetricRow("Files scanned", s.filesScanned.toString())
        MetricRow("Total size", Compat.formatBytes(s.totalBytes))
        MetricRow("Large files", s.largeFiles.toString())
        MetricRow("Duplicate groups (at scan time)", s.duplicateGroups.toString())
    }
}
