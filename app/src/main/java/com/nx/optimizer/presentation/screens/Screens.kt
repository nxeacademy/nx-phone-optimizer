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

class DashboardViewModel(app: android.app.Application) : AndroidViewModel(app) {
    private val _snap = MutableStateFlow<DeviceSnapshot?>(null)
    val snap: StateFlow<DeviceSnapshot?> = _snap
    init {
        viewModelScope.launch(Dispatchers.IO) {
            val repo = (app as NXOptimizerApp).repository
            val intervalSec = try { app.dataStore.data.first()[androidx.datastore.preferences.core.intPreferencesKey("monitor_interval_sec")] ?: 3 } catch (e: Exception) { 3 }
            while (true) {
                val s = DeviceMetrics.snapshot(app)
                _snap.value = s
                repo.metrics.record(com.nx.optimizer.data.local.DeviceMetricEntity(
                    timestamp = s.timestamp, cpuPct = s.cpuPct, ramUsedPct = s.ram.usedPct,
                    storageUsedPct = s.storage.usedPct, batteryPct = s.battery.pct,
                    batteryTempC = s.battery.tempC, thermalStatus = s.thermalStatus, healthScore = s.health, charging = if (s.battery.charging) 1 else 0))
                delay(intervalSec * 1000L)
            }
        }
    }
}

@Composable
fun DashboardScreen(open: (String) -> Unit, vm: DashboardViewModel = viewModel()) {
    val ctx = LocalContext.current
    val showCharts by ctx.dataStore.data.map { it[androidx.datastore.preferences.core.booleanPreferencesKey("show_charts")] ?: true }.collectAsState(initial = true)
    val showSecurity by ctx.dataStore.data.map { it[androidx.datastore.preferences.core.booleanPreferencesKey("show_security")] ?: true }.collectAsState(initial = true)
    val s by vm.snap.collectAsState()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("NX Phone Optimizer", style = MaterialTheme.typography.headlineMedium) 
               Text("UNLOCK YOUR DEVICE. OPTIMIZE YOUR EXPERIENCE.", color = NxCyan, style = MaterialTheme.typography.bodySmall) }
        if (s == null) { item { CircularProgressIndicator() } } else {
            val v = s!!
            item { GlassCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                MetricRing("Health score", "${v.health}", v.health / 100f, NxGreen)
                MetricRing("RAM used", "${v.ram.usedPct.toInt()}%", (v.ram.usedPct / 100).toFloat(), NxCyan)
            } } }
            if (showCharts) item { DashboardHistoryChart() }
            item { NxCard {
                Text("Optimization opportunities", fontWeight = FontWeight.SemiBold)
                val opps = buildList {
                    if (v.storage.usedPct > 85) add("Storage is ${v.storage.usedPct.toInt()}% full — review large files and duplicates in the File Cleaner.")
                    if (v.ram.usedPct > 85) add("RAM pressure is high (${v.ram.usedPct.toInt()}%) — see Optimization Scanner for guidance.")
                    if (v.battery.tempC > 40) add("Battery temperature is elevated (${String.format("%.1f°C", v.battery.tempC)}).")
                    if (v.battery.pct in 0..20 && !v.battery.charging) add("Battery is low — consider Battery Saver.")
                }
                if (opps.isEmpty()) Text("No opportunities right now — device looks healthy.", color = NxGreen)
                opps.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { open("opt_scan") }, Modifier.fillMaxWidth()) { Text("Open Optimization Scanner") }
            } }
            if (showSecurity) item { DashboardSecuritySummary(open) }
            item { NxCard {
                MetricRow("CPU usage", if (v.cpuPct >= 0) String.format("%.1f%%", v.cpuPct) else "N/A")
                MetricRow("RAM", "${Compat.formatBytes(v.ram.used)} / ${Compat.formatBytes(v.ram.total)}")
                MetricRow("Storage", "${Compat.formatBytes(v.storage.used)} / ${Compat.formatBytes(v.storage.total)}")
                MetricRow("Battery", "${if (v.battery.pct >= 0) v.battery.pct.toString() + "%" else "N/A"} · ${v.battery.statusText}")
                MetricRow("Battery temp", if (v.battery.tempC >= 0) String.format("%.1f°C", v.battery.tempC) else "N/A")
                MetricRow("Thermal status", Compat.thermalLabel(v.thermalStatus))
                MetricRow("Native engine", if (NativeBridge.available) NativeBridge.engineVersion() else "Unavailable")
                Text("Measured ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(v.timestamp))} · auto-refresh 3s",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
            } }
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { open("opt_scan") }, Modifier.weight(1f)) { Text("Optimize") }
                Button(onClick = { open("games") }, Modifier.weight(1f)) { Text("Game Mode") }
            } }
            item { Button(onClick = { open("hub") }, Modifier.fillMaxWidth()) { Text("All modules") } }
        }
    }
}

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
fun ThermalScreen() {
    val ctx = LocalContext.current
    var status by remember { mutableIntStateOf(DeviceMetrics.thermalStatus(ctx)) }
    var bat by remember { mutableStateOf(DeviceMetrics.battery(ctx)) }
    LaunchedEffect(Unit) { while (true) { status = DeviceMetrics.thermalStatus(ctx); bat = DeviceMetrics.battery(ctx); delay(5000) } }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Thermal Monitor")
        NxCard {
            MetricRow("Android thermal status", Compat.thermalLabel(status))
            MetricRow("Battery temperature", if (bat.tempC >= 0) String.format("%.1f°C", bat.tempC) else "N/A")
            MetricRow("Native thermal risk", if (NativeBridge.available) String.format("%.2f", NativeBridge.thermalRisk(bat.tempC, maxOf(0, status))) else "N/A")
            Text("Thermal status uses PowerManager (API 29+). On older Android it shows N/A. NX never bypasses system thermal protection.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

@Composable
fun StorageScreen() {
    val st = remember { DeviceMetrics.storage() }
    val ctx = LocalContext.current
    val ownFiles: List<Pair<Long, String>> = remember {
        val dir = ctx.getExternalFilesDir(null)
        if (dir != null && dir.exists()) dir.walkTopDown().filter { it.isFile }.map { it.length() to it.name }.sortedByDescending { it.first }.take(20).toList()
        else emptyList<Pair<Long, String>>()
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Storage Manager") }
        item { NxCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricRing("Used", "${st.usedPct.toInt()}%", (st.usedPct / 100).toFloat(), NxCyan)
            Column { MetricRow("Total", Compat.formatBytes(st.total)); MetricRow("Used", Compat.formatBytes(st.used)); MetricRow("Free", Compat.formatBytes(st.free)) }
        } } }
        item { NxCard {
            Text("Media library totals (MediaStore)", fontWeight = FontWeight.SemiBold)
            val media = remember {
                fun totals(uri: android.net.Uri): Pair<Int, Long> {
                    var count = 0; var bytes = 0L
                    try {
                        ctx.contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
                            val idx = c.getColumnIndex(android.provider.MediaStore.MediaColumns.SIZE)
                            while (c.moveToNext()) { count++; if (idx >= 0) bytes += c.getLong(idx) }
                        }
                    } catch (e: Exception) { }
                    return count to bytes
                }
                listOf("Images" to totals(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                    "Video" to totals(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
                    "Audio" to totals(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI))
            }
            media.forEach { (label, pair) -> MetricRow("$label (${pair.first})", Compat.formatBytes(pair.second)) }
            Text("Totals cover media Android exposes to NX under scoped storage; on Android 13+ full-library totals need the media permissions, which NX requests only if you use media features.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
        item { Text("Largest files in the app sandbox (always accessible):", fontWeight = FontWeight.SemiBold) }
        if (ownFiles.isEmpty()) item { Text("No files yet in the app sandbox.", color = NxMuted) }
        items(ownFiles) { (size, name) -> NxCard { MetricRow(name, Compat.formatBytes(size)) } }
        item { SafFolderSection() }
        item { PhaseNote("Scoped storage", "The folder scan above uses the Storage Access Framework: you pick the folder, Android grants NX read access to just that folder. Nothing is ever deleted without your preview and confirmation in the File Cleaner.") }
    }
}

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

@Composable
fun DeviceInfoScreen() {
    val ctx = LocalContext.current
    val ram = remember { DeviceMetrics.ram(ctx) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Device Information")
        NxCard {
            MetricRow("Manufacturer", Build.MANUFACTURER); MetricRow("Model", Build.MODEL)
            MetricRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            MetricRow("CPU cores", Runtime.getRuntime().availableProcessors().toString())
            MetricRow("Supported ABIs", Build.SUPPORTED_ABIS.joinToString())
            MetricRow("RAM total", Compat.formatBytes(ram.total))
            MetricRow("Display", "${ctx.resources.displayMetrics.widthPixels} × ${ctx.resources.displayMetrics.heightPixels} @ ${ctx.resources.displayMetrics.densityDpi} dpi")
            MetricRow("App version", "1.0.0 (com.nx.optimizer)")
            MetricRow("Native engine", if (NativeBridge.available) NativeBridge.engineVersion() else "Unavailable")
            val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
            val sensors = remember { sm.getSensorList(android.hardware.Sensor.TYPE_ALL) }
            MetricRow("Sensors detected", sensors.size.toString())
            Text(sensors.take(12).joinToString { it.name }, style = MaterialTheme.typography.bodySmall, color = NxMuted)
            var gpu by remember { mutableStateOf<Pair<String, String>?>(null) }
            LaunchedEffect(Unit) { gpu = withContext(Dispatchers.IO) { com.nx.optimizer.platform.GlInfo.query() } }
            MetricRow("GPU renderer", gpu?.first ?: "Querying / N/A")
            MetricRow("GPU vendor", gpu?.second?.ifBlank { "N/A" } ?: "N/A")
        }
    }
}

class BenchmarkViewModel(app: android.app.Application) : AndroidViewModel(app) {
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

@Composable
fun SecurityScreen(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val audit = remember {
        val pm = ctx.packageManager
        val apps = try { pm.getInstalledApplications(PackageManager.GET_META_DATA) } catch (e: Exception) { emptyList() }
        val dangerous = listOf(android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.READ_EXTERNAL_STORAGE)
        var warn = 0
        apps.forEach { ai ->
            try {
                val pi = pm.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS)
                val req = pi.requestedPermissions?.toList() ?: emptyList()
                if (req.count { it in dangerous } >= 3) warn++
            } catch (e: Exception) { }
        }
        apps.size to warn
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Security Center")
        NxCard {
            MetricRow("Apps visible to NX", audit.first.toString())
            MetricRow("Apps requesting 3+ sensitive permissions", audit.second.toString(), NxAmber)
            Text("Visibility follows Android 11+ package-visibility rules (no QUERY_ALL_PACKAGES). A permission request is a heuristic warning, never a malware verdict. NX is not an antivirus.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        val breakdown = remember {
            val pm = ctx.packageManager
            fun count(perm: String): Int = try { pm.getInstalledApplications(PackageManager.GET_META_DATA).count { ai ->
                try { pm.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(perm) == true } catch (e: Exception) { false } } } catch (e: Exception) { 0 }
            mapOf("Camera" to count(android.Manifest.permission.CAMERA), "Microphone" to count(android.Manifest.permission.RECORD_AUDIO),
                "Location" to count(android.Manifest.permission.ACCESS_FINE_LOCATION), "Notifications" to count(android.Manifest.permission.POST_NOTIFICATIONS))
        }
        NxCard {
            Text("Sensitive-permission breakdown (visible apps)", fontWeight = FontWeight.SemiBold)
            breakdown.forEach { (k, v) -> MetricRow(k, v.toString()) }
            val a11y = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            MetricRow("Accessibility services enabled", if (a11y.isBlank()) "0" else a11y.split(':').size.toString())
            Text("Review any accessibility service you do not recognise in Android Settings > Accessibility.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        val app = ctx.applicationContext as NXOptimizerApp
        val scope = rememberCoroutineScope()
        val audits by app.repository.audits.recent(5).collectAsState(initial = emptyList())
        Button(onClick = {
            scope.launch { app.repository.audits.record(com.nx.optimizer.data.local.SecurityAuditEntity(timestamp = System.currentTimeMillis(),
                appsChecked = audit.first, warnings = audit.second, summary = "Visible-apps permission audit from Security Center")) }
        }, Modifier.fillMaxWidth()) { Text("Record this audit") }
        audits.forEach { a -> NxCard { Text("${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(a.timestamp))} · ${a.appsChecked} apps · ${a.warnings} warnings", style = MaterialTheme.typography.bodySmall) } }
        NxCard {
            Text("Install-source safety", fontWeight = FontWeight.SemiBold)
            val canInstall = remember { try { ctx.packageManager.getInstalledApplications(PackageManager.GET_META_DATA).count { ai ->
                try { ctx.packageManager.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES) == true } catch (e: Exception) { false } } } catch (e: Exception) { 0 } }
            MetricRow("Visible apps requesting install-packages permission", canInstall.toString(), NxAmber)
            Text("Apps that can install packages are a real risk surface — review them in Android Settings > Apps > Special access > Install unknown apps.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        Button(onClick = {
            val snap = DeviceMetrics.snapshot(ctx)
            val summary = com.nx.optimizer.domain.ReportExporter.ReportSummary(
                generatedAtMillis = System.currentTimeMillis(), appsChecked = audit.first,
                warnings = listOf("${audit.second} visible apps request 3+ sensitive permissions (heuristic warning, not a malware verdict)",
                    "Thermal status at export: ${Compat.thermalLabel(snap.thermalStatus)}"),
                batteryLevelPercent = snap.battery.pct, batteryTempC = snap.battery.tempC,
                storageTotalBytes = snap.storage.total, storageFreeBytes = snap.storage.free,
                healthScore = snap.health)
            scope.launch {
                val file = withContext(Dispatchers.IO) { com.nx.optimizer.domain.ReportExporter.export(summary, ctx.getExternalFilesDir(null) ?: ctx.filesDir) }
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
                ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(android.content.Intent.EXTRA_STREAM, uri); addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Export NX report"))
            }
        }, Modifier.fillMaxWidth()) { Text("Export security report (.txt)") }
        Button(onClick = { open("apk_inspector") }, Modifier.fillMaxWidth()) { Text("APK Inspector") }
        Button(onClick = { open("perm_analyzer") }, Modifier.fillMaxWidth()) { Text("Permission Analyzer") }
    }
}

@Composable
fun ApkInspectorScreen() {
    val ctx = LocalContext.current
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var inspecting by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            inspecting = true
            scope.launch {
                result = withContext(Dispatchers.IO) {
                    try {
                        val tmp = java.io.File(ctx.cacheDir, "inspect_${System.currentTimeMillis()}.apk")
                        ctx.contentResolver.openInputStream(uri)?.use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
                            ?: return@withContext "Could not read the picked file."
                        val pm = ctx.packageManager
                        val pi = pm.getPackageArchiveInfo(tmp.absolutePath, PackageManager.GET_PERMISSIONS)
                            ?: return@withContext "Not a valid APK (package archive could not be parsed)."
                        @Suppress("DEPRECATION") val perms = pi.requestedPermissions?.toList() ?: emptyList()
                        val hash = com.nx.optimizer.domain.StorageScanner.sha256(tmp)
                        tmp.delete()
                        "Package: ${pi.packageName}\nVersion: ${pi.versionName} (code ${pi.versionCode})\nPermissions requested: ${perms.size}\n${perms.take(12).joinToString("\n") { "• " + it.substringAfterLast('.') }}\nAPK SHA-256: $hash\nNote: permission requests are information, not a malware verdict."
                    } catch (e: Exception) { "Inspection failed: ${e.message}" }
                }
                inspecting = false
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("APK Inspector")
        NxCard {
            Text("Inspects NX's own installed package as a working demonstration: signing certificate and SHA-256 of the APK file.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                result = try {
                    val pm = ctx.packageManager
                    val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                        pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    else @Suppress("DEPRECATION") pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES)
                    val sig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                        pi.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
                    else @Suppress("DEPRECATION") pi.signatures?.firstOrNull()?.toByteArray()
                    val certHash = sig?.let { java.security.MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { b -> "%02x".format(b) } } ?: "N/A"
                    val file = File(ctx.applicationInfo.sourceDir)
                    val fileHash = file.inputStream().use { ins ->
                        val md = java.security.MessageDigest.getInstance("SHA-256"); val buf = ByteArray(8192)
                        while (true) { val n = ins.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
                        md.digest().joinToString("") { b -> "%02x".format(b) }
                    }
                    "Package: ${pi.packageName}\nVersion: ${pi.versionName}\nCert SHA-256: $certHash\nAPK SHA-256: $fileHash\nAPK size: ${Compat.formatBytes(file.length())}"
                } catch (e: Exception) { "Inspection failed: ${e.message}" }
            }, Modifier.fillMaxWidth()) { Text("Inspect installed APK") }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        NxCard {
            Text("Inspect ANY .apk file", fontWeight = FontWeight.SemiBold)
            Text("Pick an APK from your storage: NX copies it to its private cache, parses the manifest (package, version, permissions) and hashes it — the copy is deleted afterwards.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }, Modifier.fillMaxWidth(), enabled = !inspecting) { Text(if (inspecting) "Inspecting…" else "Pick an APK file") }
        }
    }
}

@Composable
fun CleanerScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    var scanned by remember { mutableStateOf<List<com.nx.optimizer.domain.ScannedFile>?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var result by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var dupGroups by remember { mutableStateOf<List<List<com.nx.optimizer.domain.ScannedFile>>>(emptyList()) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("File Cleaner — scan, preview, confirm") }
        item { NxCard {
            Text("Scans storage NX can legally read (its own folders and app-specific external storage), groups duplicates by SHA-256, and lists APK files and large files. Deletion happens ONLY for items you tick, after this preview. Other apps' private data is never touched.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                scanning = true
                scope.launch {
                    val roots = listOfNotNull(ctx.getExternalFilesDir(null), ctx.filesDir, ctx.cacheDir)
                    val files = try { withContext(Dispatchers.IO) { com.nx.optimizer.domain.StorageScanner.scan(roots) } }
                        catch (e: Exception) { scanning = false; result = "Scan failed: ${e.message}"; return@launch }
                    scanned = files; selected = emptySet(); scanning = false
                    result = "Scanned ${files.size} files, ${Compat.formatBytes(files.sumOf { it.sizeBytes })} total."
                    app.repository.storageScans.record(com.nx.optimizer.data.local.StorageScanEntity(timestamp = System.currentTimeMillis(),
                        filesScanned = files.size, totalBytes = files.sumOf { it.sizeBytes },
                        largeFiles = files.count { it.sizeBytes >= 50L * 1024 * 1024 }, duplicateGroups = 0))
                }
            }, Modifier.fillMaxWidth(), enabled = !scanning) { Text(if (scanning) "Scanning…" else "Run scan") }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NxGreen) }
        } }
        val files = scanned
        if (files != null) {
            val byCat = files.groupBy { it.category }
            item { NxCard {
                byCat.entries.sortedByDescending { e -> e.value.sumOf { it.sizeBytes } }.forEach { (cat, list) ->
                    MetricRow("$cat (${list.size})", Compat.formatBytes(list.sumOf { it.sizeBytes }))
                }
                val dups = remember(files) { files.filter { it.sizeBytes > 0 }.groupBy { it.sizeBytes }.filterValues { it.size > 1 } }
                MetricRow("Possible duplicate groups (same size, verify in list)", dups.size.toString(), NxAmber)
            } }
            item { Button(onClick = {
                scope.launch {
                    val groups = withContext(Dispatchers.IO) { com.nx.optimizer.domain.StorageScanner.duplicates(files) }
                    dupGroups = groups
                    // pre-select the extra copies (keep the first of each group)
                    selected = selected + groups.flatMap { g -> g.drop(1).map { it.path } }
                }
            }, Modifier.fillMaxWidth()) { Text("Verify duplicates by SHA-256 hash") } }
            if (dupGroups.isNotEmpty()) item { NxCard {
                Text("Duplicate groups (hash-verified): ${dupGroups.size}", fontWeight = FontWeight.SemiBold, color = NxAmber)
                dupGroups.forEach { g -> Text("• ${g.first().name} × ${g.size} copies · ${Compat.formatBytes(g.first().sizeBytes)} each — extra copies are pre-selected below; the first copy is kept.", style = MaterialTheme.typography.bodySmall) }
            } }
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    val toDelete = files.filter { it.path in selected }
                    scope.launch {
                        var freed = 0L; var deleted = 0
                        withContext(Dispatchers.IO) { toDelete.forEach { sf -> val f = java.io.File(sf.path); if (f.exists() && f.delete()) { freed += sf.sizeBytes; deleted++ } } }
                        app.repository.optimizations.record(com.nx.optimizer.data.local.OptimizationEntity(
                            timestamp = System.currentTimeMillis(), freedBytes = freed, actions = "User-confirmed deletion of $deleted files from File Cleaner"))
                        result = "Deleted $deleted files, freed ${Compat.formatBytes(freed)}. Recorded in optimization history."
                        scanned = files.filter { it.path !in selected }; selected = emptySet()
                    }
                }, Modifier.weight(1f), enabled = selected.isNotEmpty()) { Text("Delete selected (${selected.size})") }
            } }
            items(files.take(100)) { f ->
                NxCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) { Text(f.name, fontWeight = FontWeight.SemiBold); Text("${f.category} · ${f.path}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
                    Row { Text(Compat.formatBytes(f.sizeBytes)); Checkbox(checked = f.path in selected, onCheckedChange = { on -> selected = if (on) selected + f.path else selected - f.path }) }
                } }
            }
            if (files.size > 100) item { Text("Showing the 100 largest files.", color = NxMuted, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
fun PermissionAnalyzerScreen() {
    val ctx = LocalContext.current
    val perms = remember {
        try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
            pi.requestedPermissions?.toList() ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Permission Analyzer — NX itself") }
        item { Text("NX requests only these permissions (special access is granted separately, in-app):", color = NxMuted) }
        items(perms) { p -> NxCard { Text(p.substringAfterLast('.'), fontWeight = FontWeight.SemiBold); Text(p, style = MaterialTheme.typography.bodySmall, color = NxMuted) } }
    }
}

@Composable
fun GamesScreen(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    val savedGames by app.repository.games.all().collectAsState(initial = emptyList())
    var query by remember { mutableStateOf("") }
    val launchableAll = remember {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        try { ctx.packageManager.queryIntentActivities(intent, 0).map { it.loadLabel(ctx.packageManager).toString() to it.activityInfo.packageName }.distinctBy { it.second }.sortedBy { it.first } }
        catch (e: Exception) { emptyList() }
    }
    val launchable = if (query.isBlank()) launchableAll else launchableAll.filter { it.first.contains(query, ignoreCase = true) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Game Library") }
        item { OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Search games") }, modifier = Modifier.fillMaxWidth()) }
        item { Text("Launchable apps detected on this device. Mark any of them as a game, pick a profile (Balanced / Performance / Battery Saver), and launch it from here. NX does not overclock or guarantee FPS gains.", color = NxMuted, style = MaterialTheme.typography.bodySmall) }
        item { Button(onClick = { open("gaming_dash") }, Modifier.fillMaxWidth()) { Text("Open Gaming Dashboard") } }
        item { NxCard {
            Text("Detected by usage (UsageStatsManager)", fontWeight = FontWeight.SemiBold)
            val usage = remember { com.nx.optimizer.platform.UsageStatsHelper.queryForegroundApps(ctx, 7) }
            if (!usage.hasAccess) {
                Text("Usage access not granted — detection is off and NX says so. Grant it to see your most-played apps here.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Button(onClick = { ctx.startActivity(com.nx.optimizer.platform.UsageStatsHelper.usageAccessSettingsIntent()) }, Modifier.fillMaxWidth()) { Text("Grant usage access") }
            } else {
                val launchablePkgs = launchableAll.map { it.second }.toSet()
                usage.apps.filter { it.packageName in launchablePkgs }.take(8).forEach { a ->
                    MetricRow("${a.label} — ${a.totalForegroundMs / 60000} min this week", a.packageName)
                }
                val fg = com.nx.optimizer.platform.UsageStatsHelper.currentForegroundPackage(ctx)
                Text("Current foreground app: ${fg ?: "N/A"} — when it matches a saved game, that game's saved profile is the active one (automatic profile selection).", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        } }
        item { NxCard {
            Text("Gaming shortcuts (system settings)", fontWeight = FontWeight.SemiBold)
            Button(onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("Do Not Disturb access") }
            Button(onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("Brightness / display settings") }
            Button(onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("Screen timeout (in Display settings)") }
        } }
        items(launchable) { (label, pkg) ->
            val saved = savedGames.find { it.packageName == pkg }
            NxCard { Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text(label, fontWeight = FontWeight.SemiBold); Text(pkg, style = MaterialTheme.typography.bodySmall, color = NxMuted) }
                    TextButton(onClick = { ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it) } }) { Text("Launch") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Balanced", "Performance", "Battery Saver").forEach { prof ->
                        FilterChip(selected = (saved?.profile ?: "Balanced") == prof, onClick = {
                            scope.launch { app.repository.games.save(com.nx.optimizer.data.local.GameEntity(packageName = pkg, label = label, favorite = saved?.favorite ?: false, profile = prof)) }
                        }, label = { Text(prof, style = MaterialTheme.typography.bodySmall) })
                    }
                    FilterChip(selected = saved?.favorite == true, onClick = {
                        scope.launch { app.repository.games.save(com.nx.optimizer.data.local.GameEntity(packageName = pkg, label = label, favorite = !(saved?.favorite ?: false), profile = saved?.profile ?: "Balanced")) }
                    }, label = { Text("★ Favorite", style = MaterialTheme.typography.bodySmall) })
                }
            } }
        }
    }
}

@Composable
fun GamingDashboardScreen() {
    val vm: DashboardViewModel = viewModel()
    val s by vm.snap.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Gaming Dashboard")
        val ctx = LocalContext.current
        NxCard {
            Text("Display refresh rate", fontWeight = FontWeight.SemiBold)
            val disp = remember { ctx.display }
            MetricRow("Current refresh rate", if (disp != null) "${disp.refreshRate.toInt()} Hz" else "N/A")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && disp != null) {
                val modes = disp.supportedModes.map { "${it.physicalWidth}x${it.physicalHeight} @ ${it.refreshRate.toInt()}Hz" }.distinct()
                Text("Supported modes: ${modes.joinToString()}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
            Text("Guidance: NX cannot change the system refresh rate (Android reserves that for Settings > Display). Pick the highest mode there for gaming; per-game modes are OEM features.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        NxCard {
            if (s == null) CircularProgressIndicator() else {
                MetricRow("CPU", if (s!!.cpuPct >= 0) String.format("%.1f%%", s!!.cpuPct) else "N/A")
                MetricRow("RAM used", "${s!!.ram.usedPct.toInt()}%")
                MetricRow("Battery", "${s!!.battery.pct}% · ${String.format("%.1f°C", s!!.battery.tempC)}")
                MetricRow("Thermal", Compat.thermalLabel(s!!.thermalStatus))
                MetricRow("Profile", "Balanced")
            }
            Text("Live values from the same real measurement pipeline as the dashboard. FPS is only shown when Android exposes a genuine measurement — otherwise it stays N/A, never invented.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        GamingSessionSection()
    }
}

@Composable
fun OverlaySettingsScreen() {
    val ctx = LocalContext.current
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    val overlayPrefs = remember { ctx.getSharedPreferences("nx_overlay", Context.MODE_PRIVATE) }
    var opacity by remember { mutableFloatStateOf(overlayPrefs.getInt("opacity_pct", 90).toFloat()) }
    var sizePct by remember { mutableFloatStateOf(overlayPrefs.getInt("size_pct", 100).toFloat()) }
    val shotLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK && res.data != null) {
            val svc = android.content.Intent(ctx, com.nx.optimizer.services.screenshot.ScreenshotService::class.java).apply {
                putExtra(com.nx.optimizer.services.screenshot.ScreenshotService.EXTRA_RESULT_CODE, res.resultCode)
                putExtra(com.nx.optimizer.services.screenshot.ScreenshotService.EXTRA_DATA, res.data)
            }
            androidx.core.content.ContextCompat.startForegroundService(ctx, svc)
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Floating Assistant Settings")
        NxCard {
            MetricRow("Overlay permission", if (canOverlay) "Granted" else "Not granted")
            Text("The floating assistant (CPU/RAM/battery/temp, session timer, quick shortcuts) needs the 'Display over other apps' permission. It is optional and requested only here.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)))
            }, Modifier.fillMaxWidth()) { Text("Grant / manage permission") }
            Button(onClick = { canOverlay = Settings.canDrawOverlays(ctx) }, Modifier.fillMaxWidth()) { Text("Re-check") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                if (Settings.canDrawOverlays(ctx)) {
                    androidx.core.content.ContextCompat.startForegroundService(ctx, android.content.Intent(ctx, com.nx.optimizer.services.overlay.FloatingAssistantService::class.java))
                }
            }, Modifier.weight(1f)) { Text("Start sidebar") }
            Button(onClick = { ctx.stopService(android.content.Intent(ctx, com.nx.optimizer.services.overlay.FloatingAssistantService::class.java)) }, Modifier.weight(1f)) { Text("Stop sidebar") }
        }
        NxCard {
            Text("Sidebar appearance", fontWeight = FontWeight.SemiBold)
            Text("Opacity: ${opacity.toInt()}%", color = NxMuted, style = MaterialTheme.typography.bodySmall)
            Slider(value = opacity, onValueChange = { opacity = it; overlayPrefs.edit().putInt("opacity_pct", it.toInt()).apply() }, valueRange = 40f..100f)
            Text("Button size: ${sizePct.toInt()}%", color = NxMuted, style = MaterialTheme.typography.bodySmall)
            Slider(value = sizePct, onValueChange = { sizePct = it; overlayPrefs.edit().putInt("size_pct", it.toInt()).apply() }, valueRange = 70f..150f)
            Text("Changes apply the next time the sidebar starts.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        NxCard {
            Text("Screenshot (MediaProjection)", fontWeight = FontWeight.SemiBold)
            Text("Android requires your explicit consent for screen capture. Grant it here and NX captures exactly one screenshot to Pictures/NX, then the capture session ends.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
                shotLauncher.launch(mpm.createScreenCaptureIntent())
            }, Modifier.fillMaxWidth()) { Text("Grant consent & take screenshot") }
        }
        PhaseNote("Phase 6 — pulled forward", "The floating SIDEBAR is implemented: draggable edge rail with edge-snapping and position persistence, expanding into a live panel (CPU/RAM/battery/temp/thermal + session timer) with real optimization analysis, per-game profiles, brightness control with restore-on-stop, DND/focus toggle, opacity/size controls, and MediaProjection-consented screenshots.")
    }
}

@Composable
fun PermissionCenterScreen() {
    val ctx = LocalContext.current
    val usageAccess = remember {
        try {
            val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis(); val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60_000, now)
            if (stats.isNullOrEmpty()) "Not granted (or no recent usage)" else "Granted"
        } catch (e: Exception) { "N/A" }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Permission Center")
        NxCard {
            MetricRow("Notifications", if (Build.VERSION.SDK_INT < 33) "Not required on this Android" else "Requested in-app when first needed")
            MetricRow("Usage access", usageAccess)
            MetricRow("Overlay", if (Settings.canDrawOverlays(ctx)) "Granted" else "Not granted")
            Text("Every special permission is optional, explained before it is requested, and has a skip path. Denied permissions degrade only their own feature.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("Open usage access settings") }
        }
    }
}

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var dark by remember { mutableStateOf(true) }
    var notif by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { dark = Prefs.darkTheme(ctx).first() }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Settings")
        NxCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Dark theme"); Switch(checked = dark, onCheckedChange = { dark = it; scope.launch { Prefs.setDarkTheme(ctx, it) } })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Notifications"); Switch(checked = notif, onCheckedChange = { notif = it; scope.launch { Prefs.setNotifications(ctx, it) } })
            }
            var confirmWipe by remember { mutableStateOf(false) }
            Button(onClick = {
                if (!confirmWipe) { confirmWipe = true } else {
                    scope.launch {
                        val app = ctx.applicationContext as NXOptimizerApp
                        withContext(Dispatchers.IO) { app.repository.clearAllData() }
                        ctx.dataStore.edit { it.clear() }
                        confirmWipe = false
                    }
                }
            }, Modifier.fillMaxWidth()) { Text(if (confirmWipe) "Tap again to DELETE ALL local NX data" else "Clear history & delete all local data", color = NxRed) }
            var showCharts by remember { mutableStateOf(true) }
            var showSecurity by remember { mutableStateOf(true) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Dashboard history charts"); Switch(checked = showCharts, onCheckedChange = { showCharts = it; scope.launch { ctx.dataStore.edit { p -> p[androidx.datastore.preferences.core.booleanPreferencesKey("show_charts")] = it } } })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Dashboard security card"); Switch(checked = showSecurity, onCheckedChange = { showSecurity = it; scope.launch { ctx.dataStore.edit { p -> p[androidx.datastore.preferences.core.booleanPreferencesKey("show_security")] = it } } })
            }
            var accent by remember { mutableStateOf("Cyan") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Cyan", "Green").forEach { a ->
                    FilterChip(selected = accent == a, onClick = { accent = a; scope.launch { Prefs.setAccent(ctx, a) } }, label = { Text("$a accent") })
                }
            }
            var interval by remember { mutableIntStateOf(3) }
            Text("Monitoring interval (dashboard): ${interval}s — applies on next app start", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Slider(value = interval.toFloat(), onValueChange = { v -> interval = v.toInt(); scope.launch { ctx.dataStore.edit { p -> p[androidx.datastore.preferences.core.intPreferencesKey("monitor_interval_sec")] = v.toInt() } } }, valueRange = 1f..10f, steps = 8)
            Text("Preferences are stored locally in DataStore and applied on next launch. Monitoring runs only while screens are visible — nothing polls permanently in the background.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}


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
fun DashboardSecuritySummary(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val audits by app.repository.audits.recent(1).collectAsState(initial = emptyList())
    NxCard {
        Text("Security summary", fontWeight = FontWeight.SemiBold)
        val last = audits.firstOrNull()
        if (last == null) Text("No audit recorded yet — run one from the Security Center.", color = NxMuted)
        else Text("Last audit: ${last.appsChecked} apps checked · ${last.warnings} heuristic warnings · ${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(last.timestamp))}")
        Spacer(Modifier.height(8.dp))
        Button(onClick = { open("security") }, Modifier.fillMaxWidth()) { Text("Open Security Center") }
    }
}

@Composable
fun DashboardHistoryChart() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(30).collectAsState(initial = emptyList())
    val healthSeries = metrics.reversed().map { it.healthScore.toFloat() }
    val ramSeries = metrics.reversed().map { it.ramUsedPct.toFloat() }
    NxLineChart("Health score history (recorded)", healthSeries, NxGreen)
    Spacer(Modifier.height(12.dp))
    NxLineChart("RAM used % history (recorded)", ramSeries, NxCyan)
}

val ALL_SCREENS: List<Triple<String, String, String>> = listOf(
    Triple("splash", "Splash", "1"), Triple("onboarding", "Onboarding", "2"), Triple("permissions", "Permission Center", "3"),
    Triple("dashboard", "Dashboard", "4"), Triple("opt_scan", "Optimization Scanner", "5"), Triple("opt_results", "Optimization Results", "6"),
    Triple("games", "Game Library", "7"), Triple("game_profile", "Game Profile Editor", "8"), Triple("gaming_dash", "Gaming Dashboard", "9"),
    Triple("overlay_settings", "Floating Assistant Settings", "10"), Triple("security", "Security Dashboard", "11"), Triple("apk_inspector", "APK Inspector", "12"),
    Triple("perm_analyzer", "Permission Analyzer", "13"), Triple("battery", "Battery Dashboard", "14"), Triple("thermal", "Thermal Monitor", "15"),
    Triple("storage", "Storage Manager", "16"), Triple("cleaner", "File Cleaner", "17"), Triple("network", "Network Diagnostics", "18"),
    Triple("device", "Device Information", "19"), Triple("benchmark", "Benchmark Center", "20"), Triple("analytics", "Analytics", "21"),
    Triple("history", "History", "22"), Triple("notifications", "Notifications", "23"), Triple("privacy", "Privacy Center", "24"),
    Triple("settings", "Settings", "25"), Triple("about", "About", "26")
)

@Composable
fun HubScreen(open: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { SectionTitle("All Modules (26 screens)") }
        items(ALL_SCREENS) { (route, label, num) ->
            NxCard(Modifier.clickable { open(route) }) { Text("$num.  $label", fontWeight = FontWeight.SemiBold) }
        }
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
                val tips = buildList {
                    if (v.ram.usedPct > 85) add("RAM pressure is high — close unused apps yourself; NX never kills other apps' processes.")
                    if (v.storage.usedPct > 90) add("Storage nearly full — run the File Cleaner to review large files, duplicates and APKs with preview before deletion.")
                    if (v.battery.tempC > 42) add("Device is hot — expect thermal throttling; pause heavy games and remove the case while charging.")
                    if (v.battery.pct in 0..20 && !v.battery.charging) add("Battery is low — enable Battery Saver from Android quick settings.")
                    if (v.thermalStatus >= 3) add("Thermal status is severe — let the device cool before benchmarking or long gaming sessions.")
                }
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

@Composable
fun GameProfileEditorScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    val saved by app.repository.games.all().collectAsState(initial = emptyList())
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Game Profile Editor") }
        item { Text("Games you profiled in the Game Library are stored here (Room). Change a profile, category or favorite — changes persist across restarts.", color = NxMuted, style = MaterialTheme.typography.bodySmall) }
        if (saved.isEmpty()) item { Text("No saved games yet — open the Game Library and tap a profile chip.", color = NxMuted) }
        items(saved) { g ->
            NxCard { Column {
                Text(g.label, fontWeight = FontWeight.SemiBold)
                Text(g.packageName, style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Balanced", "Performance", "Battery Saver").forEach { prof ->
                        FilterChip(selected = g.profile == prof, onClick = { scope.launch { app.repository.games.save(g.copy(profile = prof)) } }, label = { Text(prof, style = MaterialTheme.typography.bodySmall) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("General", "Action", "RPG", "Racing", "Puzzle", "Sports").forEach { cat ->
                        FilterChip(selected = g.category == cat, onClick = { scope.launch { app.repository.games.save(g.copy(category = cat)) } }, label = { Text(cat, style = MaterialTheme.typography.bodySmall) })
                    }
                }
            } }
        }
    }
}

@Composable
fun GamingSessionSection() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    val saved by app.repository.games.all().collectAsState(initial = emptyList())
    val sessions by app.repository.sessions.recent(10).collectAsState(initial = emptyList())
    var active by remember { mutableStateOf<com.nx.optimizer.data.local.GamingSessionEntity?>(null) }
    NxCard {
        Text("Gaming sessions", fontWeight = FontWeight.SemiBold)
        if (active == null) {
            if (saved.isEmpty()) Text("Profile a game in the Game Library first, then start a session for it here.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            saved.take(5).forEach { g ->
                Button(onClick = {
                    val s = com.nx.optimizer.data.local.GamingSessionEntity(packageName = g.packageName, startMs = System.currentTimeMillis(), endMs = 0, profile = g.profile)
                    active = s; scope.launch { app.repository.sessions.record(s) }
                }, Modifier.fillMaxWidth()) { Text("Start session — ${g.label} (${g.profile})") }
            }
        } else {
            val mins = (System.currentTimeMillis() - active!!.startMs) / 60000
            Text("Session running: ${active!!.packageName} · ${active!!.profile} · started ${mins}m ago", color = NxGreen)
            Button(onClick = {
                val done = active!!.copy(endMs = System.currentTimeMillis())
                scope.launch { app.repository.sessions.record(done) }; active = null
            }, Modifier.fillMaxWidth()) { Text("End session") }
        }
        sessions.filter { it.endMs > 0 }.take(5).forEach { sh ->
            Text("${sh.packageName} · ${sh.profile} · ${(sh.endMs - sh.startMs) / 60000}m", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}


@Composable
fun OnboardingScreen(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun finish(route: String) { scope.launch { ctx.dataStore.edit { it[androidx.datastore.preferences.core.booleanPreferencesKey("onboarded")] = true } }; open(route) }
    var page by remember { mutableIntStateOf(0) }
    val pages = listOf(
        "Welcome to NX" to "A genuine, non-root device utility: real measurements only — no fake cleaning, no fake antivirus, no invented FPS. Everything stays on your device.",
        "Optimize for real" to "Live dashboard, native C++ health scoring, a file cleaner that previews before deleting, and game profiles with a floating sidebar that actually works.",
        "Private by design" to "No account, no backend, no analytics. Permissions are minimal and asked only when a feature needs them. You can delete all local data any time in Settings."
    )
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text(pages[page].first, style = MaterialTheme.typography.headlineMedium, color = NxCyan)
        Spacer(Modifier.height(12.dp))
        Text(pages[page].second, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Text("Step ${page + 1} of ${pages.size}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        Spacer(Modifier.height(20.dp))
        if (page < pages.lastIndex) {
            Button(onClick = { page++ }, Modifier.fillMaxWidth()) { Text("Next") }
            TextButton(onClick = { finish("dashboard") }, Modifier.fillMaxWidth()) { Text("Skip") }
        } else {
            Button(onClick = { finish("dashboard") }, Modifier.fillMaxWidth()) { Text("Get started") }
            TextButton(onClick = { finish("permissions") }, Modifier.fillMaxWidth()) { Text("Review permissions first") }
        }
    }
}


@Composable
fun SafFolderSection() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<com.nx.optimizer.domain.SafScanner.SafScanResult?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            scanning = true
            scope.launch {
                val r = withContext(Dispatchers.IO) { com.nx.optimizer.domain.SafScanner.scan(ctx, uri) }
                result = r; scanning = false
                app.repository.storageScans.record(com.nx.optimizer.data.local.StorageScanEntity(timestamp = System.currentTimeMillis(),
                    filesScanned = r.files.size, totalBytes = r.files.sumOf { it.sizeBytes }, largeFiles = r.files.count { it.sizeBytes >= 50L * 1024 * 1024 }, duplicateGroups = 0))
            }
        }
    }
    NxCard {
        Text("Scan any folder (Storage Access Framework)", fontWeight = FontWeight.SemiBold)
        Text("Pick a folder — NX lists its files with sizes and categories, from that folder only.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { launcher.launch(null) }, Modifier.fillMaxWidth(), enabled = !scanning) { Text(if (scanning) "Scanning…" else "Pick folder to scan") }
        result?.let { r ->
            Text("${r.files.size} files · ${Compat.formatBytes(r.files.sumOf { it.sizeBytes })} · ${r.skipped} entries skipped (inaccessible)", style = MaterialTheme.typography.bodySmall, color = NxGreen)
            r.files.groupBy { it.category }.entries.sortedByDescending { e -> e.value.sumOf { it.sizeBytes } }.forEach { (cat, list) ->
                Text("$cat: ${list.size} files · ${Compat.formatBytes(list.sumOf { it.sizeBytes })}", style = MaterialTheme.typography.bodySmall)
            }
            r.files.take(10).forEach { f -> Text("• ${f.name} — ${Compat.formatBytes(f.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
        }
    }
}

@Composable
fun NotificationsScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.metrics.recent(60).collectAsState(initial = emptyList())
    val warnings = metrics.filter { it.batteryTempC >= 43.0 || it.thermalStatus >= 3 }
    var workerOn by remember { mutableStateOf(true) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Notifications") }
        item { NxCard {
            val granted = if (Build.VERSION.SDK_INT >= 33)
                androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            else true
            MetricRow("Notification permission", if (granted) "Granted" else "Not granted (warnings stay in-app)")
            MetricRow("Warning worker", if (workerOn) "Scheduled (every 15 min, WorkManager)" else "Off")
            Text("NX posts only device warnings: battery temperature ≥ 43°C or severe thermal status, checked by a periodic WorkManager job. No marketing notifications, ever.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    if (workerOn) com.nx.optimizer.services.monitoring.WarningWorker.cancel(ctx) else com.nx.optimizer.services.monitoring.WarningWorker.schedule(ctx)
                    workerOn = !workerOn
                }, Modifier.weight(1f)) { Text(if (workerOn) "Turn worker off" else "Turn worker on") }
                Button(onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }, Modifier.weight(1f)) { Text("System settings") }
            }
        } }
        item { Text("Warning history (from recorded metrics)", fontWeight = FontWeight.SemiBold) }
        if (warnings.isEmpty()) item { Text("No overheating events in the recorded history.", color = NxMuted) }
        items(warnings) { m -> NxCard { Text("Battery ${String.format("%.1f°C", m.batteryTempC)} · thermal ${Compat.thermalLabel(m.thermalStatus)} · ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(m.timestamp))}", style = MaterialTheme.typography.bodySmall) } }
    }
}

@Composable
fun PrivacyCenterScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    val metrics by app.repository.metrics.recent(1000).collectAsState(initial = emptyList())
    val benchmarks by app.repository.benchmarks.recent(1000).collectAsState(initial = emptyList())
    val audits by app.repository.audits.recent(1000).collectAsState(initial = emptyList())
    val sessions by app.repository.sessions.recent(1000).collectAsState(initial = emptyList())
    var confirmWipe by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Privacy Center") }
        item { NxCard {
            Text("Everything below lives ONLY on this device (Room + DataStore). No backend, no account, no analytics, no telemetry. Internet is used only when you run a network diagnostic.", style = MaterialTheme.typography.bodyMedium)
        } }
        item { NxCard {
            Text("Your local data inventory", fontWeight = FontWeight.SemiBold)
            MetricRow("Metric snapshots", metrics.size.toString())
            MetricRow("Benchmark results", benchmarks.size.toString())
            MetricRow("Security audits", audits.size.toString())
            MetricRow("Gaming sessions", sessions.size.toString())
        } }
        item { NxCard {
            Text("Permissions NX holds", fontWeight = FontWeight.SemiBold)
            val perms = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.toList() ?: emptyList() } catch (e: Exception) { emptyList() } }
            perms.forEach { p ->
                val granted = androidx.core.content.ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
                MetricRow(p.substringAfterLast('.'), if (granted) "Granted" else "Not granted")
            }
            Button(onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))) }, Modifier.fillMaxWidth()) { Text("Manage in system settings") }
        } }
        item { Button(onClick = {
            if (!confirmWipe) confirmWipe = true else scope.launch {
                withContext(Dispatchers.IO) { app.repository.clearAllData() }
                ctx.dataStore.edit { it.clear() }; confirmWipe = false
            }
        }, Modifier.fillMaxWidth()) { Text(if (confirmWipe) "Tap again to permanently delete ALL local NX data" else "Delete all local data", color = NxRed) } }
        item { Text("Full policy: PRIVACY.md in the open-source repository (github.com/nxeacademy/nx-phone-optimizer).", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
    }
}

@Composable
fun AboutScreen() {
    val ctx = LocalContext.current
    val pInfo = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0) } catch (e: Exception) { null } }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("About NX Phone Optimizer")
        NxCard {
            MetricRow("App", "NX Phone Optimizer")
            MetricRow("Version", "${pInfo?.versionName ?: "1.1.0"} (code ${if (Build.VERSION.SDK_INT >= 28) pInfo?.longVersionCode ?: 2 else @Suppress("DEPRECATION") (pInfo?.versionCode ?: 2)})")
            MetricRow("Package", ctx.packageName)
            MetricRow("Tagline", "UNLOCK YOUR DEVICE. OPTIMIZE YOUR EXPERIENCE.")
            MetricRow("Device Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            MetricRow("Supported range", "Android 8–16 (API 26–36)")
            MetricRow("Native engine", if (NativeBridge.available) NativeBridge.engineVersion() else "Unavailable")
            MetricRow("Primary ABI", Build.SUPPORTED_ABIS.firstOrNull() ?: "N/A")
            MetricRow("Stack", "Kotlin · Jetpack Compose · Material 3 · C++17/JNI · Room · DataStore")
            MetricRow("Source", "github.com/nxeacademy/nx-phone-optimizer")
            Text("Signed with the NX release key (Nex Academy, Dhaka). NX never fabricates metrics: unsupported measurements show N/A.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}
