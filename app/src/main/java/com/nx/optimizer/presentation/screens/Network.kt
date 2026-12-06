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
import com.nx.optimizer.platform.DataUsage
import com.nx.optimizer.platform.DeviceMetrics
import com.nx.optimizer.platform.NetworkStatsHelper
import com.nx.optimizer.platform.WifiDiagnostics
import com.nx.optimizer.platform.DeviceSnapshot
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.viewmodels.NetworkViewModel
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
fun NetworkScreen(vm: NetworkViewModel = viewModel()) {
    val ctx = LocalContext.current
    val conn = vm.connectivity
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Network Diagnostics") }
        item { NxCard {
            MetricRow("Connected", if (conn.connected) "Yes" else "No")
            MetricRow("Transport", conn.transportLabel)
            MetricRow("Internet capability", if (conn.hasInternet) "Yes" else "N/A")
            MetricRow("Validated", if (conn.validated) "Yes" else "No")
            MetricRow("DNS servers", conn.dnsServers ?: "N/A")
            MetricRow("Interface", conn.interfaceName ?: "N/A")
            MetricRow("Downstream", if (conn.downstreamKbps != null) "${conn.downstreamKbps} Kbps (reported cap)" else "N/A")
        } }
        item { WifiDiagnosticsSection() }
        val history by vm.historyPreview.collectAsState(initial = emptyList())
        item { NxCard {
            Text("Latency test (user-triggered)", fontWeight = FontWeight.SemiBold)
            Text("Opens a TCP connection to 1.1.1.1:443 and times it. This measures connection setup to that endpoint only — NX does not claim to improve ping.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.runLatencyTest() }, Modifier.fillMaxWidth(), enabled = !vm.testing) { Text(if (vm.testing) "Testing…" else "Run latency test") }
            vm.latencyText?.let { Text(it, color = NxGreen) }
            history.forEach { h -> Text("${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(h.timestamp))} · ${h.target} · ${if (h.success) "${h.latencyMs} ms" else "failed"}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
        } }
        item { LatencyHistorySection() }
        item { NetworkQualityCard() }
        item { TelephonyCard() }
        item { NxCard {
            Text("Data usage (NetworkStatsManager)", fontWeight = FontWeight.SemiBold)
            val hasAccess = vm.hasUsageAccess
            if (!hasAccess) {
                Text("Per-app and device usage totals need Usage Access. Without it Android returns nothing — NX shows N/A rather than guessing.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Button(onClick = { ctx.startActivity(com.nx.optimizer.platform.UsageStatsHelper.usageAccessSettingsIntent()) }, Modifier.fillMaxWidth()) { Text("Grant usage access") }
            } else {
                val device = vm.deviceUsage
                val own = vm.ownUsage
                MetricRow("Device total this month", if (device.isAvailable) Compat.formatBytes(device.totalBytes) else "N/A")
                MetricRow("Downloaded", if (device.isAvailable) Compat.formatBytes(device.rxBytes) else "N/A")
                MetricRow("Uploaded", if (device.isAvailable) Compat.formatBytes(device.txBytes) else "N/A")
                MetricRow("NX app usage this month", if (own.isAvailable) Compat.formatBytes(own.totalBytes) else "N/A")
            }
        } }
        item { PerAppUsageSection() }
        item { PhaseNote("Honesty", "Latency tests are user-triggered only. NX does not claim to improve ping by changing system settings.") }
    }
}


/**
 * Live Wi-Fi diagnostics from [com.nx.optimizer.platform.WifiDiagnostics]
 * (WifiManager), refreshed every 5 s by the ViewModel while the screen is
 * open. Android redacts the SSID/BSSID unless the app holds location
 * permission; when the platform returns its redacted values
 * ("<unknown ssid>" / 02:00:00:00:00:00) the card says exactly that instead
 * of printing the placeholder as if it were a real network name. When the
 * active network is not Wi-Fi, the ViewModel's wifi state is null and the
 * card explains why there is nothing to show.
 */
@Composable
fun WifiDiagnosticsSection(vm: NetworkViewModel = viewModel()) {
    val wifi = vm.wifi
    NxCard {
        Text("Wi-Fi diagnostics", fontWeight = FontWeight.SemiBold)
        val w = wifi
        if (w == null) {
            Text(
                "Not connected to Wi-Fi right now (or Wi-Fi is off). RSSI, link speed, frequency " +
                    "and standard appear here when the active network is Wi-Fi.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
        } else {
            val ssidRedacted = vm.ssidRedacted(w)
            MetricRow("SSID", if (ssidRedacted) "Hidden by Android" else w.ssid)
            if (ssidRedacted) {
                Text(
                    "Android redacts the SSID unless the app holds location permission; NX does not " +
                        "request location just to display a network name.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
            }
            val bssidRedacted = vm.bssidRedacted(w)
            MetricRow("BSSID", if (bssidRedacted) "Hidden by Android" else w.bssid)
            val quality = vm.signalQuality(w)
            MetricRow(
                "Signal (RSSI)", "${w.rssiDbm} dBm",
                when (quality) { "Excellent", "Good" -> NxGreen; "Fair" -> NxAmber; else -> NxRed }
            )
            MetricRow("Signal quality", quality)
            MetricRow("Signal level", "${(w.signalLevel + 1).coerceIn(0, 5)} / 5")
            MetricRow("Link speed", if (w.linkSpeedMbps > 0) "${w.linkSpeedMbps} Mbps" else "N/A")
            val band = vm.bandLabel(w.frequencyMhz)
            MetricRow(
                "Frequency",
                if (w.frequencyMhz > 0) "${w.frequencyMhz} MHz" + (band?.let { " ($it)" } ?: "") else "N/A"
            )
            MetricRow("Standard", w.standard)
            Text(
                "Link speed is the rate negotiated with the access point, not measured throughput — " +
                    "NX reports it as the OS reports it and does not present it as a speed test.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
        }
    }
}

/**
 * Full latency-test history from [com.nx.optimizer.data.NetworkTestRepository]
 * (the latency card above only previews the newest 5): success count over
 * the newest 20 recorded tests, average / best / worst of the successful
 * ones, and the native standard deviation when the engine is loaded. The
 * newest 10 tests are then listed individually. Nothing here is measured
 * in the background — every row exists because the user ran a test.
 */
@Composable
fun LatencyHistorySection(vm: NetworkViewModel = viewModel()) {
    val tests by vm.history.collectAsState(initial = emptyList())
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    NxCard {
        Text("Latency test history", fontWeight = FontWeight.SemiBold)
        if (tests.isEmpty()) {
            Text(
                "No latency tests recorded yet — run one above and it will be stored here.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
        } else {
            val succeeded = vm.succeeded(tests)
            val latencies = vm.latencies(tests)
            MetricRow("Tests recorded (newest 20)", tests.size.toString())
            MetricRow("Succeeded", "${succeeded.size} / ${tests.size}")
            if (latencies.isNotEmpty()) {
                MetricRow("Average latency", "${vm.averageLatencyMs(tests)} ms")
                MetricRow("Best / worst", "${vm.bestLatencyMs(tests)} ms / ${vm.worstLatencyMs(tests)} ms")
                val stdDev = remember(tests) { vm.latencyStdDevMs(tests) }
                if (stdDev != null) {
                    MetricRow("Std-dev (native)", String.format("%.1f ms", stdDev), NxCyan)
                }
            }
            Spacer(Modifier.height(8.dp))
            tests.take(10).forEach { h ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${timeFmt.format(Date(h.timestamp))} · ${h.target}",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                    Text(
                        if (h.success) "${h.latencyMs} ms" else "failed",
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                        color = if (h.success) NxGreen else NxRed
                    )
                }
            }
            if (tests.size > 10) {
                Text(
                    "Showing the 10 most recent of ${tests.size} recorded tests.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
            }
            Text(
                "History is stored locally (Room) from tests you trigger — NX never pings in the background.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
        }
    }
}

/**
 * Top-10 per-app data usage for the current calendar month, built from
 * [NetworkStatsHelper.totalUidUsage] over every installed package. The
 * platform only answers per-UID queries with Usage Access granted; without
 * the grant the card shows the same honest grant state (and grant button)
 * as the device-totals card above, never zeros dressed up as real usage.
 * The scan runs once per screen entry on the IO dispatcher because it
 * queries two NetworkStatsManager buckets per installed app.
 */
@Composable
fun PerAppUsageSection(vm: NetworkViewModel = viewModel()) {
    val ctx = LocalContext.current
    val hasAccess = vm.hasUsageAccess
    NxCard {
        Text("Per-app data usage this month (top 10)", fontWeight = FontWeight.SemiBold)
        if (!hasAccess) {
            Text(
                "Per-app usage comes from NetworkStatsManager, which Android only answers when Usage " +
                    "Access is granted. Without it there is no honest per-app figure to show, so NX " +
                    "asks for the grant instead of guessing.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { ctx.startActivity(com.nx.optimizer.platform.UsageStatsHelper.usageAccessSettingsIntent()) },
                Modifier.fillMaxWidth()
            ) { Text("Grant usage access") }
        } else {
            val rows = vm.perAppRows
            val failed = vm.perAppFailed
            when {
                failed -> Text(
                    "Android refused the per-app query on this device, so no ranking can be shown.",
                    style = MaterialTheme.typography.bodyMedium, color = NxMuted
                )
                rows == null -> Text(
                    "Reading per-app usage…",
                    style = MaterialTheme.typography.bodyMedium, color = NxMuted
                )
                rows.isEmpty() -> Text(
                    "No app has recorded network usage this month yet.",
                    style = MaterialTheme.typography.bodyMedium, color = NxMuted
                )
                else -> {
                    val listedTotal = vm.perAppListedTotalBytes
                    rows.forEach { r ->
                        MetricRow(r.label, Compat.formatBytes(r.usage.totalBytes))
                        Text(
                            "${r.packageName} · ↓ ${Compat.formatBytes(r.usage.rxBytes)} · ↑ ${Compat.formatBytes(r.usage.txBytes)}" +
                                if (listedTotal > 0) " · ${String.format("%.1f", r.sharePct(listedTotal))}% of top 10" else "",
                            style = MaterialTheme.typography.bodySmall, color = NxMuted
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(
                        "Totals combine Wi-Fi + mobile from NetworkStatsManager buckets for the current " +
                            "calendar month. Apps with zero recorded bytes, and UIDs the platform refused " +
                            "to report, are omitted rather than shown as 0.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                }
            }
        }
    }
}

/** Recorded-test quality grade (domain/NetworkQuality): a summary of history, not a live claim. */
@Composable
fun NetworkQualityCard(vm: NetworkViewModel = viewModel()) {
    val history by vm.history.collectAsState(initial = emptyList())
    NxCard {
        Text("Connection quality (from recorded tests)", fontWeight = FontWeight.SemiBold)
        val report = remember(history) { com.nx.optimizer.domain.NetworkQuality.analyze(history) }
        if (report == null) {
            Text("No latency tests recorded yet — run a test above and the grade will be computed from real results.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } else {
            MetricRow("Grade", report.grade, when (report.grade) { "A", "B" -> NxGreen; "C" -> NxCyan; "D" -> NxAmber; else -> NxRed })
            MetricRow("Mean latency", "${report.meanMs.toInt()} ms")
            MetricRow("Jitter (stddev)", "${report.jitterMs.toInt()} ms")
            MetricRow("Success rate", "${(report.successRate * 100).toInt()}% (${report.successes}/${report.attempts})")
            Text(com.nx.optimizer.domain.NetworkQuality.successTrend(history), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Text("Grades: A ≤50 ms & jitter ≤10 & ≥99% success · B ≤100/≤25/≥95% · C ≤200/≤50/≥90% · D ≤400/≤100/≥75% · else F. Computed only from tests recorded in NX.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

/** SIM/carrier facts Android exposes without READ_PHONE_STATE (platform/TelephonyDiagnostics). */
@Composable
fun TelephonyCard() {
    val ctx = LocalContext.current
    val info = remember { com.nx.optimizer.platform.TelephonyDiagnostics.current(ctx) }
    NxCard {
        Text("SIM & carrier (no phone-state permission)", fontWeight = FontWeight.SemiBold)
        if (info == null) {
            Text("Telephony information unavailable on this device.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } else {
            MetricRow("SIM state", info.simState)
            MetricRow("SIM operator", info.simOperatorName)
            MetricRow("Network operator", info.networkOperatorName)
            MetricRow("Network type", info.networkType)
            MetricRow("Data state", info.dataState)
            MetricRow("Roaming", if (info.isNetworkRoaming) "Yes" else "No")
            MetricRow("SIM slots", info.phoneCount.toString())
            MetricRow("SIM country", info.simCountryIso)
            Text("Signal details and cell identity need READ_PHONE_STATE, which NX deliberately does not request.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}
