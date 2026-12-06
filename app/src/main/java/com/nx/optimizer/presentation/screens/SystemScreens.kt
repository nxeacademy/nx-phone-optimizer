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

