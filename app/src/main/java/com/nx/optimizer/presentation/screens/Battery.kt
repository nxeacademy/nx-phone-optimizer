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
fun BatteryScreen() {
    val ctx = LocalContext.current
    var info by remember { mutableStateOf(DeviceMetrics.battery(ctx)) }
    LaunchedEffect(Unit) { while (true) { info = DeviceMetrics.battery(ctx); delay(3000) } }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Battery") }
        item { NxCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricRing("Level", "${info.pct}%", info.pct / 100f, NxGreen)
            MetricRing("Temperature", String.format("%.1f°", info.tempC), (info.tempC / 50).toFloat(), NxAmber)
        } } }
        item { ChargingHistorySection() }
        item { NxCard {
            MetricRow("Status", info.statusText); MetricRow("Charging", if (info.charging) "Yes" else "No")
            val sticky = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val plugged = sticky?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            MetricRow("Charging source", when (plugged) { android.os.BatteryManager.BATTERY_PLUGGED_AC -> "AC"; android.os.BatteryManager.BATTERY_PLUGGED_USB -> "USB"; android.os.BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"; else -> "Not plugged in" })
            val pmSaver = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            MetricRow("Battery saver", if (pmSaver.isPowerSaveMode) "ON" else "Off")
            Button(onClick = { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS)) } }, Modifier.fillMaxWidth()) { Text("Open battery saver settings") }
            MetricRow("Voltage", if (info.voltageMv > 0) "${info.voltageMv} mV" else "N/A")
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
            val currentUa = bm.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            MetricRow("Current (where OS exposes it)", if (currentUa != Long.MIN_VALUE && currentUa != 0L) "${currentUa / 1000} mA" else "N/A")
            val capacityPct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            MetricRow("Capacity property", if (capacityPct != Int.MIN_VALUE) "$capacityPct%" else "N/A")
            Text("Current and design capacity are only shown when the OS exposes them; Android does not expose them on all devices.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
    }
}

@Composable
fun ChargingHistorySection() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(200).collectAsState(initial = emptyList())
    val chargingRuns = remember(metrics) {
        val ordered = metrics.reversed()
        var runs = 0; var wasCharging = false
        for (m in ordered) { val c = m.charging == 1; if (c && !wasCharging) runs++; wasCharging = c }
        runs to ordered.count { it.charging == 1 }
    }
    NxCard {
        Text("Charging history (recorded snapshots)", fontWeight = FontWeight.SemiBold)
        MetricRow("Charging sessions detected", chargingRuns.first.toString())
        MetricRow("Snapshots while charging", chargingRuns.second.toString())
        Text("Derived from the metric snapshots the dashboard records — open the dashboard to grow this history.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
    }
}

@Composable
fun ThermalPredictionCard() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(30).collectAsState(initial = emptyList())
    NxCard {
        Text("Thermal trend & prediction (native)", fontWeight = FontWeight.SemiBold)
        val temps = metrics.reversed().map { it.batteryTempC }
        if (temps.size < 3 || !NativeBridge.available) {
            Text("Needs at least 3 recorded temperature samples (the dashboard records them).", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } else {
            val mins = remember(temps) { NativeBridge.minutesUntilTemp(temps.toDoubleArray(), 3.0, 45.0) }
            val stats = remember(temps) { NativeBridge.seriesStats(temps.toDoubleArray()) }
            MetricRow("Mean temp (recorded)", String.format("%.1f°C", stats[1]))
            MetricRow("Peak temp (recorded)", String.format("%.1f°C", stats[3]))
            MetricRow("p95 temp", String.format("%.1f°C", stats[7]))
            MetricRow("Minutes until 45°C at current trend", if (mins >= 0) String.format("%.1f min", mins) else "Not rising toward 45°C", NxAmber)
            Text("Prediction is a least-squares trend over recorded samples — an estimate, not a guarantee.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

@Composable
fun ThermalScreen() {
    val ctx = LocalContext.current
    var status by remember { mutableIntStateOf(DeviceMetrics.thermalStatus(ctx)) }
    var bat by remember { mutableStateOf(DeviceMetrics.battery(ctx)) }
    LaunchedEffect(Unit) { while (true) { status = DeviceMetrics.thermalStatus(ctx); bat = DeviceMetrics.battery(ctx); delay(5000) } }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Thermal Monitor")
        ThermalPredictionCard()
        NxCard {
            MetricRow("Android thermal status", Compat.thermalLabel(status))
            MetricRow("Battery temperature", if (bat.tempC >= 0) String.format("%.1f°C", bat.tempC) else "N/A")
            MetricRow("Native thermal risk", if (NativeBridge.available) String.format("%.2f", NativeBridge.thermalRisk(bat.tempC, maxOf(0, status))) else "N/A")
            Text("Thermal status uses PowerManager (API 29+). On older Android it shows N/A. NX never bypasses system thermal protection.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

