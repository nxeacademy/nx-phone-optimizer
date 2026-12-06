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
fun NetworkScreen() {
    val ctx = LocalContext.current
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = cm.activeNetwork
    val caps = network?.let { cm.getNetworkCapabilities(it) }
    val link = network?.let { cm.getLinkProperties(it) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Network Diagnostics")
        NxCard {
            MetricRow("Connected", if (network != null) "Yes" else "No")
            MetricRow("Transport", when {
                caps == null -> "N/A"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Other" })
            MetricRow("Internet capability", if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) "Yes" else "N/A")
            MetricRow("Validated", if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) "Yes" else "No")
            MetricRow("DNS servers", link?.dnsServers?.joinToString { it.hostAddress ?: "" } ?: "N/A")
            MetricRow("Interface", link?.interfaceName ?: "N/A")
            MetricRow("Downstream", if (caps != null) "${caps.linkDownstreamBandwidthKbps} Kbps (reported cap)" else "N/A")
        }
        val app = ctx.applicationContext as NXOptimizerApp
        val scope = rememberCoroutineScope()
        var latency by remember { mutableStateOf<String?>(null) }
        var testing by remember { mutableStateOf(false) }
        val history by app.repository.networkTests.recent(5).collectAsState(initial = emptyList())
        NxCard {
            Text("Latency test (user-triggered)", fontWeight = FontWeight.SemiBold)
            Text("Opens a TCP connection to 1.1.1.1:443 and times it. This measures connection setup to that endpoint only — NX does not claim to improve ping.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                testing = true
                scope.launch {
                    val (ms, ok) = withContext(Dispatchers.IO) {
                        try {
                            val t0 = System.nanoTime()
                            java.net.Socket().use { it.connect(java.net.InetSocketAddress("1.1.1.1", 443), 5000) }
                            ((System.nanoTime() - t0) / 1_000_000) to true
                        } catch (e: Exception) { -1L to false }
                    }
                    latency = if (ok) "$ms ms to 1.1.1.1:443" else "Failed / offline"
                    app.repository.networkTests.record(com.nx.optimizer.data.local.NetworkTestEntity(timestamp = System.currentTimeMillis(), target = "1.1.1.1:443", latencyMs = ms, success = ok))
                    testing = false
                }
            }, Modifier.fillMaxWidth(), enabled = !testing) { Text(if (testing) "Testing…" else "Run latency test") }
            latency?.let { Text(it, color = NxGreen) }
            history.forEach { h -> Text("${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(h.timestamp))} · ${h.target} · ${if (h.success) "${h.latencyMs} ms" else "failed"}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
        }
        NxCard {
            Text("Data usage (NetworkStatsManager)", fontWeight = FontWeight.SemiBold)
            val hasAccess = com.nx.optimizer.platform.NetworkStatsHelper.hasNetworkStatsAccess(ctx)
            if (!hasAccess) {
                Text("Per-app and device usage totals need Usage Access. Without it Android returns nothing — NX shows N/A rather than guessing.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Button(onClick = { ctx.startActivity(com.nx.optimizer.platform.UsageStatsHelper.usageAccessSettingsIntent()) }, Modifier.fillMaxWidth()) { Text("Grant usage access") }
            } else {
                val (start, end) = com.nx.optimizer.platform.NetworkStatsHelper.currentMonthRange()
                val device = remember { com.nx.optimizer.platform.NetworkStatsHelper.totalDeviceUsage(ctx, start, end) }
                val ownUid = remember { com.nx.optimizer.platform.NetworkStatsHelper.uidForPackage(ctx, ctx.packageName) }
                val own = remember { com.nx.optimizer.platform.NetworkStatsHelper.totalUidUsage(ctx, ownUid, start, end) }
                MetricRow("Device total this month", if (device.isAvailable) Compat.formatBytes(device.totalBytes) else "N/A")
                MetricRow("Downloaded", if (device.isAvailable) Compat.formatBytes(device.rxBytes) else "N/A")
                MetricRow("Uploaded", if (device.isAvailable) Compat.formatBytes(device.txBytes) else "N/A")
                MetricRow("NX app usage this month", if (own.isAvailable) Compat.formatBytes(own.totalBytes) else "N/A")
            }
        }
        PhaseNote("Honesty", "Latency tests are user-triggered only. NX does not claim to improve ping by changing system settings.")
    }
}

