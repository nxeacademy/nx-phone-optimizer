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
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.domain.BenchmarkConsistency
import com.nx.optimizer.domain.usecases.AnalyzeBenchmarksUseCase
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceMetrics
import com.nx.optimizer.platform.DeviceSnapshot
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.viewmodels.AnalyticsViewModel
import com.nx.optimizer.presentation.viewmodels.AnalyticsWindow
import com.nx.optimizer.presentation.viewmodels.SeriesSummary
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
fun AnalyticsScreen(vm: AnalyticsViewModel = viewModel()) {
    val ctx = LocalContext.current
    // Fetch a deep history (newest 1000) so the date-window chips below have
    // something real to filter; every chart, average and export on this
    // screen is computed from the filtered list, never the unfiltered one.
    val allMetrics by vm.allMetrics.collectAsState(initial = emptyList())
    val benchmarks by vm.benchmarks.collectAsState(initial = emptyList())
    val sessions by vm.sessions.collectAsState(initial = emptyList())
    val window = vm.window
    val ordered = vm.ordered(allMetrics)
    val healthAgg = remember(ordered) { vm.healthAggregate(ordered) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Analytics — recorded history") }
        item { NxCard {
            Text("Date window", fontWeight = FontWeight.SemiBold)
            Text(
                "Filters every chart, average and export on this screen by snapshot timestamp.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnalyticsWindow.values().forEach { w ->
                    FilterChip(
                        selected = window == w,
                        onClick = { vm.selectWindow(w) },
                        label = { Text(w.label) }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            MetricRow("Snapshots in window", ordered.size.toString())
            MetricRow("Snapshots recorded in total", allMetrics.size.toString())
            if (ordered.isNotEmpty()) {
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                MetricRow("Window covers", "${fmt.format(Date(ordered.first().timestamp))} → ${fmt.format(Date(ordered.last().timestamp))}")
            }
            if (ordered.isEmpty() && allMetrics.isNotEmpty()) {
                Text(
                    "No snapshots fall inside the ${window.label} window — pick a wider window above.",
                    style = MaterialTheme.typography.bodyMedium, color = NxAmber
                )
            }
        } }
        if (healthAgg != null) item { NxCard {
            val agg = healthAgg!!
            Text("Health score statistics (native C++ aggregation)", fontWeight = FontWeight.SemiBold)
            MetricRow("Mean", String.format("%.1f", agg[0])); MetricRow("Min / Max", "${agg[1].toInt()} / ${agg[2].toInt()}")
            MetricRow("Std. deviation", String.format("%.1f", agg[3])); MetricRow("Samples", agg[4].toInt().toString())
        } }
        if (ordered.isNotEmpty()) item { AnalyticsAveragesCard(ordered) }
        item { AnalyticsBenchmarkSummaryCard() }
        item { AnalyticsSessionSummaryCard() }
        item { NxLineChart("Health score", ordered.map { it.healthScore.toFloat() }, NxGreen) }
        item { NxLineChart("CPU % (where measurable)", ordered.map { it.cpuPct.toFloat() }, NxAmber) }
        item { NxLineChart("RAM used %", ordered.map { it.ramUsedPct.toFloat() }, NxCyan) }
        item { NxLineChart("Battery %", ordered.map { it.batteryPct.toFloat() }, NxGreen) }
        item { NxLineChart("Battery temperature °C", ordered.map { it.batteryTempC.toFloat() }, NxAmber) }
        item { NxLineChart("Storage used %", ordered.map { it.storageUsedPct.toFloat() }, NxCyan) }
        item { NxCard {
            Text("Battery level — area view (recorded)", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            com.nx.optimizer.presentation.charts.AreaChart(ordered.map { it.batteryPct.toFloat() }, color = NxGreen)
        } }
        item { NxCard {
            Text("Battery temperature heat strip (recorded)", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            com.nx.optimizer.presentation.charts.HeatStrip(ordered.map { it.batteryTempC.toFloat() })
            Text("Each cell is one recorded snapshot, coloured from cool (cyan) through amber to hot (red) across the recorded range.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
        item { Text("Charts plot real snapshots the dashboard records into Room, filtered to the window selected above. Empty charts fill in as you use the dashboard — no sample data is ever drawn.", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
        item { Button(onClick = {
            val csv = vm.buildCsv(ordered)
            val file = java.io.File(ctx.getExternalFilesDir(null), "nx_metrics_export.csv")
            file.writeText(csv)
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
            val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/csv"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(android.content.Intent.createChooser(share, "Export NX metrics CSV"))
        }, Modifier.fillMaxWidth()) { Text("Export metrics CSV (${window.label} window)") } }
        item { Button(onClick = {
            val json = vm.buildJson(ordered)
            val file = java.io.File(ctx.getExternalFilesDir(null), "nx_metrics_export.json")
            file.writeText(json)
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
            val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "application/json"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(android.content.Intent.createChooser(share, "Export NX metrics JSON"))
        }, Modifier.fillMaxWidth()) { Text("Export metrics JSON (${window.label} window)") } }
        item { Button(onClick = {
            // Full health report (domain/HealthReportBuilder) assembled from the
            // same recorded data the charts show — sections with no data print n/a.
            val snap = com.nx.optimizer.platform.DeviceMetrics.snapshot(ctx)
            val input = com.nx.optimizer.domain.HealthReportBuilder.HealthReportInput(
                deviceLabel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (Android ${android.os.Build.VERSION.RELEASE})",
                healthTrend = ordered.map {
                    com.nx.optimizer.domain.HealthReportBuilder.HealthPoint(it.timestamp, it.healthScore, it.cpuPct, it.ramUsedPct, it.storageUsedPct)
                },
                battery = com.nx.optimizer.domain.HealthReportBuilder.BatterySection(
                    levelPercent = snap.battery.pct, temperatureC = snap.battery.tempC,
                    charging = snap.battery.charging,
                    drainPctPerHour = com.nx.optimizer.platform.BatteryAnalyzer.drainRatePerHour(ordered)
                ),
                thermal = com.nx.optimizer.domain.HealthReportBuilder.ThermalSection(
                    currentStatus = maxOf(0, snap.thermalStatus),
                    currentStatusLabel = com.nx.optimizer.platform.Compat.thermalLabel(snap.thermalStatus),
                    peakTempC = ordered.maxOfOrNull { it.batteryTempC },
                    throttlingSamples = ordered.count { it.thermalStatus >= 3 },
                    totalSamples = ordered.size
                ),
                storage = com.nx.optimizer.domain.HealthReportBuilder.StorageSection(
                    totalBytes = snap.storage.total, freeBytes = snap.storage.free
                ),
                benchmarks = benchmarks.map {
                    com.nx.optimizer.domain.HealthReportBuilder.BenchmarkRun(it.timestamp, it.intOpsPerSec, it.floatOpsPerSec, it.memMBps, it.tempAfterC - it.tempBeforeC)
                },
                gaming = com.nx.optimizer.domain.SessionAnalytics.analyze(
                    com.nx.optimizer.domain.SessionAnalytics.fromEntities(sessions)
                )
            )
            val text = com.nx.optimizer.domain.HealthReportBuilder.build(input)
            val file = java.io.File(ctx.getExternalFilesDir(null), "nx_health_report.txt")
            file.writeText(text)
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
            val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(android.content.Intent.createChooser(share, "Export NX health report"))
        }, Modifier.fillMaxWidth()) { Text("Export full health report (TXT)") } }
    }
}

/**
 * Averages card: mean CPU / RAM / battery temperature / health over the
 * currently selected window, each with its recorded min, max, standard
 * deviation and p95 so a single average never hides spikes. CPU snapshots
 * recorded as -1 ("/proc/stat not readable" on that device) are excluded
 * from the CPU series instead of dragging the average down.
 */
@Composable
fun AnalyticsAveragesCard(ordered: List<DeviceMetricEntity>, vm: AnalyticsViewModel = viewModel()) {
    val averages = remember(ordered) { vm.windowAverages(ordered) }
    val cpu = averages.cpu
    val ram = averages.ram
    val temp = averages.batteryTemp
    val health = averages.health
    val battery = averages.batteryLevel
    NxCard {
        Text("Metric averages over the selected window", fontWeight = FontWeight.SemiBold)
        Text(
            if (NativeBridge.available) "Computed by the native engine (seriesStats) over the recorded snapshots in this window."
            else "Computed in Kotlin over the recorded snapshots in this window (native engine unavailable).",
            style = MaterialTheme.typography.bodySmall, color = NxMuted
        )
        Spacer(Modifier.height(8.dp))
        AverageRow("CPU", cpu, "%", NxAmber, emptyNote = "No measurable CPU snapshots in this window")
        AverageRow("RAM used", ram, "%", NxCyan, emptyNote = "No RAM snapshots in this window")
        AverageRow("Battery temperature", temp, "°C", NxAmber, emptyNote = "No temperature snapshots in this window")
        AverageRow("Health score", health, "/100", NxGreen, emptyNote = "No health snapshots in this window")
        AverageRow("Battery level", battery, "%", NxGreen, emptyNote = "No battery snapshots in this window")
    }
}

/** One metric's average plus its spread (min / max / stddev / p95) over the window. */
@Composable
private fun AverageRow(
    label: String,
    summary: SeriesSummary?,
    unit: String,
    color: androidx.compose.ui.graphics.Color,
    emptyNote: String
) {
    if (summary == null) {
        MetricRow(label, "—", NxMuted)
        Text(emptyNote, style = MaterialTheme.typography.bodySmall, color = NxMuted)
        return
    }
    MetricRow("$label — average", "${String.format("%.1f", summary.mean)} $unit", color)
    Text(
        "min ${String.format("%.1f", summary.min)} · max ${String.format("%.1f", summary.max)} · " +
            "stddev ${String.format("%.1f", summary.stddev)} · p95 ${String.format("%.1f", summary.p95)} · " +
            "${summary.count} samples",
        style = MaterialTheme.typography.bodySmall, color = NxMuted
    )
    Spacer(Modifier.height(4.dp))
}

/**
 * Benchmark summary card: run count, best run, per-metric averages and the
 * consistency verdict from [AnalyzeBenchmarksUseCase] (which wraps
 * BenchmarkConsistency — coefficient of variation per series, worst series
 * decides the verdict). All figures come from benchmark runs actually
 * recorded by the Benchmark screen; with fewer than two runs the verdict is
 * honestly "Insufficient data".
 */
@Composable
fun AnalyticsBenchmarkSummaryCard(vm: AnalyticsViewModel = viewModel()) {
    val benchmarks by vm.benchmarks.collectAsState(initial = emptyList())
    val report = vm.benchmarkReport
    val best = vm.bestBenchmark
    NxCard {
        Text("Benchmark summary (recorded runs)", fontWeight = FontWeight.SemiBold)
        if (benchmarks.isEmpty()) {
            Text(
                "No benchmark runs recorded yet — run one from the Benchmark screen and it will appear here.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
        } else {
            MetricRow("Runs recorded", benchmarks.size.toString())
            val b = best
            if (b != null) {
                MetricRow(
                    "Best run (int + float ops)",
                    String.format("%,.0f ops/s", b.intOpsPerSec + b.floatOpsPerSec), NxGreen
                )
                Text(
                    "Best run measured ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(b.timestamp))} · " +
                        "int ${String.format("%,.0f", b.intOpsPerSec)} · float ${String.format("%,.0f", b.floatOpsPerSec)} · " +
                        "memory ${String.format("%,.0f", b.memMBps)} MB/s",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
            }
            val avgInt = vm.averageIntOps(benchmarks)
            val avgFloat = vm.averageFloatOps(benchmarks)
            val avgMem = vm.averageMemMBps(benchmarks)
            MetricRow("Average int ops", "${String.format("%,.0f", avgInt)} ops/s")
            MetricRow("Average float ops", "${String.format("%,.0f", avgFloat)} ops/s")
            MetricRow("Average memory throughput", "${String.format("%,.0f", avgMem)} MB/s")
            val avgTempRise = vm.averageTempRise(benchmarks)
            MetricRow(
                "Average temperature rise per run",
                "${String.format("%+.1f°C", avgTempRise)}",
                if (avgTempRise >= 3.0) NxAmber else NxGreen
            )
            val r = report
            if (r != null) {
                val verdictColor = when (r.overallVerdict) {
                    BenchmarkConsistency.VERDICT_CONSISTENT -> NxGreen
                    BenchmarkConsistency.VERDICT_VARIABLE -> NxAmber
                    BenchmarkConsistency.VERDICT_UNSTABLE -> NxRed
                    else -> NxMuted
                }
                MetricRow("Consistency verdict", r.overallVerdict, verdictColor)
                if (r.intOps.count >= 2) {
                    Text(
                        "Variation (CV): int ${vm.formatCv(r.intOps.coefficientOfVariationPercent)} · " +
                            "float ${vm.formatCv(r.floatOps.coefficientOfVariationPercent)} · " +
                            "memory ${vm.formatCv(r.memMBps.coefficientOfVariationPercent)} — " +
                            "worst ${vm.formatCv(r.worstCoefficientOfVariationPercent)}. " +
                            "Under 10% counts as consistent; 20% or more suggests thermal throttling across runs.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                } else {
                    Text(
                        "Consistency needs at least two recorded runs — run the benchmark again to get a verdict.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                }
            }
        }
    }
}

/**
 * Gaming-session summary card: totals over the sessions recorded by Game
 * Mode — count, total and average play time, the longest single session and
 * the game with the most recorded play time. Package names are the real
 * recorded ones from the sessions table.
 */
@Composable
fun AnalyticsSessionSummaryCard(vm: AnalyticsViewModel = viewModel()) {
    val sessions by vm.sessions.collectAsState(initial = emptyList())
    NxCard {
        Text("Gaming sessions (recorded)", fontWeight = FontWeight.SemiBold)
        if (sessions.isEmpty()) {
            Text(
                "No gaming sessions recorded yet — sessions appear here after Game Mode tracks a game.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
        } else {
            val totalMin = vm.totalPlayMin(sessions)
            MetricRow("Sessions recorded", sessions.size.toString())
            MetricRow("Total recorded play time", formatPlayTime(totalMin))
            MetricRow("Average session", formatPlayTime(if (sessions.isNotEmpty()) totalMin / sessions.size else 0L))
            val longest = vm.longestSession(sessions)
            if (longest != null) {
                MetricRow("Longest session", "${formatPlayTime(vm.sessionDurationMin(longest))} · ${longest.packageName}")
                Text(
                    "Started ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(longest.startMs))} · profile ${longest.profile}",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
            }
            val topGame = vm.topGame(sessions)
            if (topGame != null && vm.distinctGames(sessions) > 1) {
                MetricRow("Most played (recorded)", "${topGame.key} · ${formatPlayTime(topGame.value)}")
            }
            val latest = sessions.first() // DAO returns newest first by startMs
            MetricRow(
                "Most recent session",
                "${latest.packageName} · ${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(latest.startMs))}"
            )
        }
    }
}

/** "45 min" / "3 h 20 min" formatting for recorded play time. */
private fun formatPlayTime(totalMin: Long): String = when {
    totalMin < 60 -> "$totalMin min"
    else -> "${totalMin / 60} h ${totalMin % 60} min"
}
