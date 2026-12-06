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
            while (true) {
                val s = DeviceMetrics.snapshot(app)
                _snap.value = s
                repo.db.metricDao().insertMetric(com.nx.optimizer.data.local.DeviceMetricEntity(
                    timestamp = s.timestamp, cpuPct = s.cpuPct, ramUsedPct = s.ram.usedPct,
                    storageUsedPct = s.storage.usedPct, batteryPct = s.battery.pct,
                    batteryTempC = s.battery.tempC, thermalStatus = s.thermalStatus, healthScore = s.health))
                delay(3000)
            }
        }
    }
}

@Composable
fun DashboardScreen(open: (String) -> Unit, vm: DashboardViewModel = viewModel()) {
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
            item { DashboardHistoryChart() }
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
        item { NxCard {
            MetricRow("Status", info.statusText); MetricRow("Charging", if (info.charging) "Yes" else "No")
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
        item { Text("Largest files in the app sandbox (always accessible):", fontWeight = FontWeight.SemiBold) }
        if (ownFiles.isEmpty()) item { Text("No files yet in the app sandbox.", color = NxMuted) }
        items(ownFiles) { (size, name) -> NxCard { MetricRow(name, Compat.formatBytes(size)) } }
        item { PhaseNote("Scoped storage", "MediaStore / Storage Access Framework browsing of shared folders arrives in the Storage phase (Phase 8). Nothing is ever deleted without your preview and confirmation.") }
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
        }
    }
}

class BenchmarkViewModel(app: android.app.Application) : AndroidViewModel(app) {
    val results = (app as NXOptimizerApp).repository.db.benchmarkDao().recent(20)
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
            appRef.repository.db.benchmarkDao().insert(BenchmarkEntity(timestamp = System.currentTimeMillis(),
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
        Button(onClick = { open("apk_inspector") }, Modifier.fillMaxWidth()) { Text("APK Inspector") }
        Button(onClick = { open("perm_analyzer") }, Modifier.fillMaxWidth()) { Text("Permission Analyzer") }
    }
}

@Composable
fun ApkInspectorScreen() {
    val ctx = LocalContext.current
    var result by remember { mutableStateOf<String?>(null) }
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
        PhaseNote("Phase 7", "Picking an arbitrary .apk file via the system file picker is wired in the full Security phase; parsing and hashing use the same code path as above.")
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
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("File Cleaner — scan, preview, confirm") }
        item { NxCard {
            Text("Scans storage NX can legally read (its own folders and app-specific external storage), groups duplicates by SHA-256, and lists APK files and large files. Deletion happens ONLY for items you tick, after this preview. Other apps' private data is never touched.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                scanning = true
                scope.launch {
                    val roots = listOfNotNull(ctx.getExternalFilesDir(null), ctx.filesDir, ctx.cacheDir)
                    val files = withContext(Dispatchers.IO) { com.nx.optimizer.domain.StorageScanner.scan(roots) }
                    scanned = files; selected = emptySet(); scanning = false
                    result = "Scanned ${files.size} files, ${Compat.formatBytes(files.sumOf { it.sizeBytes })} total."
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
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    val toDelete = files.filter { it.path in selected }
                    scope.launch {
                        var freed = 0L; var deleted = 0
                        withContext(Dispatchers.IO) { toDelete.forEach { sf -> val f = java.io.File(sf.path); if (f.exists() && f.delete()) { freed += sf.sizeBytes; deleted++ } } }
                        app.repository.db.optimizationDao().insert(com.nx.optimizer.data.local.OptimizationEntity(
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
    val savedGames by app.repository.db.gameDao().all().collectAsState(initial = emptyList())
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
                            scope.launch { app.repository.db.gameDao().upsert(com.nx.optimizer.data.local.GameEntity(packageName = pkg, label = label, favorite = saved?.favorite ?: false, profile = prof)) }
                        }, label = { Text(prof, style = MaterialTheme.typography.bodySmall) })
                    }
                    FilterChip(selected = saved?.favorite == true, onClick = {
                        scope.launch { app.repository.db.gameDao().upsert(com.nx.optimizer.data.local.GameEntity(packageName = pkg, label = label, favorite = !(saved?.favorite ?: false), profile = saved?.profile ?: "Balanced")) }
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
    }
}

@Composable
fun OverlaySettingsScreen() {
    val ctx = LocalContext.current
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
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
        PhaseNote("Phase 6 — pulled forward", "The floating SIDEBAR is implemented: draggable edge rail with edge-snapping and position persistence, expanding into a live panel (CPU/RAM/battery/temp/thermal + session timer) with real optimization analysis, per-game profiles, brightness control with restore-on-stop, DND/focus toggle, and an honest MediaProjection note for screenshots. Start it here after granting overlay permission.")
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
            Text("Preferences are stored locally in DataStore. Accent color: Cyan (Green selectable in the full Settings phase). Monitoring interval default: 3s on visible screens only — nothing polls permanently in the background.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

@Composable
fun SimpleModuleScreen(title: String, phase: String, body: String, bullets: List<String>) {
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle(title) }
        item { NxCard { Text(body) } }
        items(bullets) { b -> NxCard { Text("•  $b") } }
        item { PhaseNote(phase, "This screen is a real destination in the navigation graph. Its full feature set lands in its scheduled phase; nothing here is a dead button or a fake result.") }
    }
}

@Composable
fun HistoryScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.db.metricDao().recent(15).collectAsState(initial = emptyList())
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
fun DashboardHistoryChart() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val metrics by app.repository.db.metricDao().recent(30).collectAsState(initial = emptyList())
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
    val metrics by app.repository.db.metricDao().recent(60).collectAsState(initial = emptyList())
    val ordered = metrics.reversed()
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Analytics — recorded history") }
        item { NxLineChart("Health score", ordered.map { it.healthScore.toFloat() }, NxGreen) }
        item { NxLineChart("RAM used %", ordered.map { it.ramUsedPct.toFloat() }, NxCyan) }
        item { NxLineChart("Battery %", ordered.map { it.batteryPct.toFloat() }, NxGreen) }
        item { NxLineChart("Battery temperature °C", ordered.map { it.batteryTempC.toFloat() }, NxAmber) }
        item { NxLineChart("Storage used %", ordered.map { it.storageUsedPct.toFloat() }, NxCyan) }
        item { Text("Charts plot real snapshots the dashboard records into Room (newest 60). Empty charts fill in as you use the dashboard — no sample data is ever drawn.", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
    }
}
