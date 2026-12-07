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
fun OverlaySettingsScreen(vm: com.nx.optimizer.presentation.viewmodels.OverlayViewModel = viewModel()) {
    val ctx = LocalContext.current
    // Re-check the overlay grant on return from system Settings.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) vm.refreshPermission()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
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
            MetricRow("Overlay permission", if (vm.canOverlay) "Granted" else "Not granted")
            Text("The floating assistant (CPU/RAM/battery/temp, session timer, quick shortcuts) needs the 'Display over other apps' permission. It is optional and requested only here.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { ctx.startActivity(vm.overlaySettingsIntent()) }, Modifier.fillMaxWidth()) { Text("Grant / manage permission") }
            Button(onClick = { vm.refreshPermission() }, Modifier.fillMaxWidth()) { Text("Re-check") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { vm.startSidebar() }, Modifier.weight(1f)) { Text("Start sidebar") }
            Button(onClick = { vm.stopSidebar() }, Modifier.weight(1f)) { Text("Stop sidebar") }
        }
        NxCard {
            Text("Sidebar appearance", fontWeight = FontWeight.SemiBold)
            Text("Opacity: ${vm.opacityPct.toInt()}%", color = NxMuted, style = MaterialTheme.typography.bodySmall)
            Slider(value = vm.opacityPct, onValueChange = { vm.setOpacity(it) }, valueRange = com.nx.optimizer.presentation.viewmodels.OverlayViewModel.OPACITY_MIN..com.nx.optimizer.presentation.viewmodels.OverlayViewModel.OPACITY_MAX)
            Text("Button size: ${vm.sizePct.toInt()}%", color = NxMuted, style = MaterialTheme.typography.bodySmall)
            Slider(value = vm.sizePct, onValueChange = { vm.setSize(it) }, valueRange = com.nx.optimizer.presentation.viewmodels.OverlayViewModel.SIZE_MIN..com.nx.optimizer.presentation.viewmodels.OverlayViewModel.SIZE_MAX)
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
        PhaseNote("Floating sidebar", "Draggable edge rail with edge-snapping and position persistence, expanding into a live panel (CPU/RAM/battery/temp/thermal + session timer) with real optimization analysis, per-game profiles (auto-applied when a profiled game is in front), brightness control with restore-on-stop, DND/focus toggle, opacity/size controls, and MediaProjection-consented screenshots. Sessions of 30s+ are recorded to gaming history when usage access identifies the game.")
    }
}

@Composable
fun PermissionCenterScreen(vm: com.nx.optimizer.presentation.viewmodels.PermissionsViewModel = viewModel()) {
    val ctx = LocalContext.current
    // Re-check every grant when returning from system Settings, so the states
    // below are never stale after the user changes one (v1.1.1 correction).
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) vm.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Permission Center") }
        item { NxCard {
            MetricRow("Special permissions granted", "${vm.grantedCount} of ${vm.totalCount}", NxCyan)
            Text("Every special permission is optional, explained before it is requested, and has a skip path. Denied permissions degrade only their own feature. States below are read live from Android's own APIs — tap Refresh after changing one in system settings.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.refresh() }, Modifier.fillMaxWidth()) { Text("Refresh states") }
        } }
        items(vm.permissions, key = { it.id }) { perm ->
            NxCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(perm.title, fontWeight = FontWeight.SemiBold)
                    Text(perm.stateLabel, color = if (perm.granted) NxGreen else NxAmber, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                }
                Text(perm.unlocks, style = MaterialTheme.typography.bodySmall, color = NxMuted)
                vm.settingsIntent(perm)?.let { intent ->
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = { runCatching { ctx.startActivity(intent) } }, Modifier.fillMaxWidth()) {
                        Text(if (perm.granted) "Manage in system settings" else "Open settings to grant")
                    }
                }
            }
        }
        item { PhaseNote("Minimal by design", "NX holds no location, contacts, SMS, camera or microphone permission and never will for these features. The full permission list NX declares is visible in Privacy Center.") }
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
            var bgMonitoring by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                bgMonitoring = try { ctx.dataStore.data.first()[androidx.datastore.preferences.core.booleanPreferencesKey("bg_monitoring")] ?: false } catch (e: Exception) { false }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Background monitoring service")
                Switch(checked = bgMonitoring, onCheckedChange = { on ->
                    bgMonitoring = on
                    scope.launch { ctx.dataStore.edit { p -> p[androidx.datastore.preferences.core.booleanPreferencesKey("bg_monitoring")] = on } }
                    if (on) com.nx.optimizer.services.monitoring.MonitoringService.start(ctx)
                    else com.nx.optimizer.services.monitoring.MonitoringService.stop(ctx)
                })
            }
            Text("When ON, a foreground service records the same real snapshots while the app is closed, with a persistent notification (Android requires it). Background sampling is floored at 30s to save battery, even if the dashboard interval above is shorter. When OFF, monitoring runs only while screens are visible.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
            var accent by remember { mutableStateOf("Cyan") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Cyan", "Green").forEach { a ->
                    FilterChip(selected = accent == a, onClick = { accent = a; scope.launch { Prefs.setAccent(ctx, a) } }, label = { Text("$a accent") })
                }
            }
            var interval by remember { mutableIntStateOf(3) }
            Text("Monitoring interval (dashboard): ${interval}s — applies on next app start", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Slider(value = interval.toFloat(), onValueChange = { v -> interval = v.toInt(); scope.launch { ctx.dataStore.edit { p -> p[androidx.datastore.preferences.core.intPreferencesKey("monitor_interval_sec")] = v.toInt() } } }, valueRange = 1f..10f, steps = 8)
            Text("Preferences are stored locally in DataStore and applied on next launch.",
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


/**
 * One-shot WorkManager query for the warning worker's real state.
 *
 * Uses the unique-work name the worker itself schedules under
 * ([com.nx.optimizer.services.monitoring.WarningWorker.WORK_NAME] =
 * "nx_warning_worker") and blocks on the ListenableFuture, so callers must
 * run it off the main thread. Any failure (WorkManager not initialised,
 * database error) yields an empty list, which the UI reports honestly as
 * "no work record" instead of guessing a state.
 */
private suspend fun nxWarningWorkerInfos(context: Context): List<androidx.work.WorkInfo> =
    withContext(Dispatchers.IO) {
        try {
            androidx.work.WorkManager.getInstance(context.applicationContext)
                .getWorkInfosForUniqueWork(com.nx.optimizer.services.monitoring.WarningWorker.WORK_NAME)
                .get()
        } catch (e: Exception) { emptyList() }
    }

/** Human label + accent colour for a WorkInfo state, from the real state value. */
private fun nxWorkStateLabel(state: androidx.work.WorkInfo.State): String = when (state) {
    androidx.work.WorkInfo.State.ENQUEUED -> "Scheduled (waiting for its window)"
    androidx.work.WorkInfo.State.RUNNING -> "Running now"
    androidx.work.WorkInfo.State.BLOCKED -> "Blocked (waiting on constraints/chain)"
    androidx.work.WorkInfo.State.SUCCEEDED -> "Finished"
    androidx.work.WorkInfo.State.FAILED -> "Failed"
    androidx.work.WorkInfo.State.CANCELLED -> "Cancelled (not scheduled)"
}

@Composable
fun NotificationsScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    val metrics by app.repository.metrics.recent(60).collectAsState(initial = emptyList())
    val warnings = metrics.filter { it.batteryTempC >= 43.0 || it.thermalStatus >= 3 }
    var workerOn by remember { mutableStateOf(true) }
    // Real WorkManager state for the unique warning work; null while the
    // first query is in flight so the UI can say "querying" instead of
    // assuming the worker is scheduled.
    var workerInfos by remember { mutableStateOf<List<androidx.work.WorkInfo>?>(null) }
    fun refreshWorkerStatus() {
        scope.launch {
            val infos = nxWarningWorkerInfos(ctx)
            workerInfos = infos
            // Keep the toggle honest: it reflects whether WorkManager holds
            // an active (enqueued/running/blocked) record for the worker.
            workerOn = infos.any {
                it.state == androidx.work.WorkInfo.State.ENQUEUED ||
                    it.state == androidx.work.WorkInfo.State.RUNNING ||
                    it.state == androidx.work.WorkInfo.State.BLOCKED
            }
        }
    }
    LaunchedEffect(Unit) { refreshWorkerStatus() }
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val fullFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }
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
                    // Re-query after WorkManager has applied the change so the
                    // status card below shows the resulting real state.
                    scope.launch { delay(600); refreshWorkerStatus() }
                }, Modifier.weight(1f)) { Text(if (workerOn) "Turn worker off" else "Turn worker on") }
                Button(onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }, Modifier.weight(1f)) { Text("System settings") }
            }
        } }
        item { NxCard {
            Text("Worker status (live from WorkManager)", fontWeight = FontWeight.SemiBold)
            Text("Queried by unique work name '${com.nx.optimizer.services.monitoring.WarningWorker.WORK_NAME}' via WorkManager.getWorkInfosForUniqueWork — this is the scheduler's own record, not a NX-side flag.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            val infos = workerInfos
            when {
                infos == null -> Text("Querying WorkManager…", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                infos.isEmpty() -> Text("No work record found — the warning worker is not scheduled with WorkManager right now.",
                    style = MaterialTheme.typography.bodySmall, color = NxAmber)
                else -> infos.forEach { info ->
                    MetricRow(
                        "State",
                        nxWorkStateLabel(info.state),
                        when (info.state) {
                            androidx.work.WorkInfo.State.ENQUEUED,
                            androidx.work.WorkInfo.State.RUNNING -> NxGreen
                            androidx.work.WorkInfo.State.CANCELLED,
                            androidx.work.WorkInfo.State.FAILED -> NxRed
                            else -> NxAmber
                        }
                    )
                    val nextRun = try { info.nextScheduleTimeMillis } catch (e: Exception) { 0L }
                    MetricRow(
                        "Next scheduled run",
                        if (nextRun > 0L) fullFmt.format(Date(nextRun)) else "Not reported by WorkManager"
                    )
                    MetricRow("Run attempts (current period)", info.runAttemptCount.toString())
                    MetricRow("Work id", info.id.toString().take(13) + "…")
                    if (info.tags.isNotEmpty()) {
                        Text("Tags: ${info.tags.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { refreshWorkerStatus() }, Modifier.fillMaxWidth()) { Text("Refresh worker status") }
        } }
        item { NxCard {
            Text("When does NX warn? (thresholds, exactly as coded)", fontWeight = FontWeight.SemiBold)
            MetricRow(
                "Battery temperature warning",
                "≥ ${com.nx.optimizer.services.monitoring.WarningWorker.BATTERY_TEMP_WARNING_C}°C",
                NxAmber
            )
            MetricRow("Thermal warning", "Thermal status ≥ SEVERE (3)", NxAmber)
            MetricRow("Check interval", "Every ${com.nx.optimizer.services.monitoring.WarningWorker.PERIOD_MINUTES} min (WorkManager minimum)", NxCyan)
            MetricRow("Notification channel", com.nx.optimizer.services.monitoring.WarningWorker.CHANNEL_ID, NxCyan)
            Text("How a check works: the worker reads the CURRENT battery temperature from the sticky ACTION_BATTERY_CHANGED intent and the CURRENT thermal status from PowerManager (API 29+). A notification is posted only when one of the two thresholds above is actually crossed at check time — nothing is estimated or extrapolated between checks. If a reading is unavailable (no temperature extra, or thermal API unsupported) that trigger simply cannot fire. On Android 13+ the worker also needs the POST_NOTIFICATIONS permission; without it the check still runs and returns success, it just skips posting silently. Repeated warnings update the same notification (id ${com.nx.optimizer.services.monitoring.WarningWorker.NOTIFICATION_ID}) instead of stacking new ones. The history below is separate: it is computed from the metric snapshots the dashboard recorded, using the same two thresholds, so it can show hot moments the 15-minute worker checks did not coincide with.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
        item { Text("Warning history (from recorded metrics)", fontWeight = FontWeight.SemiBold) }
        if (warnings.isEmpty()) {
            item { Text("No overheating events in the recorded history.", color = NxMuted) }
        } else {
            item { NxCard {
                val hottest = warnings.maxOf { it.batteryTempC }
                val tempTriggers = warnings.count { it.batteryTempC >= 43.0 }
                val thermalTriggers = warnings.count { it.thermalStatus >= 3 }
                MetricRow("Warning snapshots (of last ${metrics.size} recorded)", warnings.size.toString(), NxAmber)
                MetricRow("Hottest battery in a warning", String.format("%.1f°C", hottest), NxRed)
                MetricRow("Triggered by temperature ≥ 43°C", tempTriggers.toString())
                MetricRow("Triggered by thermal ≥ SEVERE", thermalTriggers.toString())
                MetricRow("Most recent warning", dateFmt.format(Date(warnings.first().timestamp)))
                Text("A snapshot can trigger on temperature, on thermal status, or on both — the two trigger counts can therefore add up to more than the snapshot count.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
            } }
            items(warnings, key = { "warn_" + it.id }) { m ->
                val tempHit = m.batteryTempC >= 43.0
                val thermalHit = m.thermalStatus >= 3
                NxCard {
                    Text(fullFmt.format(Date(m.timestamp)), fontWeight = FontWeight.SemiBold)
                    if (tempHit) {
                        Text(
                            "• Battery temperature ${String.format("%.1f°C", m.batteryTempC)} — ${String.format("%.1f°C", m.batteryTempC - 43.0)} over the 43.0°C warning threshold",
                            style = MaterialTheme.typography.bodySmall, color = NxRed
                        )
                    }
                    if (thermalHit) {
                        Text(
                            "• Thermal status ${Compat.thermalLabel(m.thermalStatus)} (${m.thermalStatus}) — at or above SEVERE (3), the thermal warning threshold",
                            style = MaterialTheme.typography.bodySmall, color = NxRed
                        )
                    }
                    MetricRow("Battery level", "${m.batteryPct}%")
                    MetricRow("Charging at snapshot", if (m.charging != 0) "Yes" else "No")
                    MetricRow("Health score at snapshot", m.healthScore.toString())
                    MetricRow("RAM used at snapshot", "${m.ramUsedPct.toInt()}%")
                    MetricRow("Storage used at snapshot", "${m.storageUsedPct.toInt()}%")
                }
            }
        }
    }
}
@Composable
fun PrivacyCenterScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    // Real row counts for EVERY Room table NX keeps, read through the
    // repository layer (the same flows the rest of the app uses). The
    // inventory below is computed from these lists — nothing is estimated.
    val metrics by app.repository.metrics.recent(1000).collectAsState(initial = emptyList())
    val benchmarks by app.repository.benchmarks.recent(1000).collectAsState(initial = emptyList())
    val games by app.repository.games.all().collectAsState(initial = emptyList())
    val audits by app.repository.audits.recent(1000).collectAsState(initial = emptyList())
    val sessions by app.repository.sessions.recent(1000).collectAsState(initial = emptyList())
    val optimizations by app.repository.optimizations.recent(1000).collectAsState(initial = emptyList())
    val networkTests by app.repository.networkTests.recent(1000).collectAsState(initial = emptyList())
    val storageScans by app.repository.storageScans.recent(1000).collectAsState(initial = emptyList())
    var confirmWipe by remember { mutableStateOf(false) }
    var confirmClearMetrics by remember { mutableStateOf(false) }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    val totalRows = metrics.size + benchmarks.size + games.size + audits.size + sessions.size +
        optimizations.size + networkTests.size + storageScans.size
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    fun newestLabel(timestamps: List<Long>): String =
        if (timestamps.isEmpty()) "No records" else "Newest ${dateFmt.format(Date(timestamps.max()))}"
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Privacy Center") }
        item { NxCard {
            Text("Everything below lives ONLY on this device (Room + DataStore). No backend, no account, no analytics, no telemetry. Internet is used only when you run a network diagnostic.", style = MaterialTheme.typography.bodyMedium)
        } }
        item { NxCard {
            Text("Your local data inventory (per table)", fontWeight = FontWeight.SemiBold)
            Text("Row counts are the live sizes of each Room table, capped at the newest 1,000 rows per table — the same limit the history screens read. “Newest” is that table's most recent record.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            MetricRow("Metric snapshots (device_metrics)", metrics.size.toString(), NxCyan)
            Text(newestLabel(metrics.map { it.timestamp }), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            MetricRow("Benchmark results (benchmarks)", benchmarks.size.toString(), NxCyan)
            Text(newestLabel(benchmarks.map { it.timestamp }), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            MetricRow("Saved games (games)", games.size.toString(), NxCyan)
            Text(
                if (games.isEmpty()) "No records" else "${games.count { it.favorite }} favourite(s) · profiles: ${games.map { it.profile }.distinct().joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
            MetricRow("Gaming sessions (gaming_sessions)", sessions.size.toString(), NxCyan)
            Text(newestLabel(sessions.map { it.startMs }), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            MetricRow("Security audits (security_audits)", audits.size.toString(), NxCyan)
            Text(newestLabel(audits.map { it.timestamp }), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            MetricRow("Optimizations (optimizations)", optimizations.size.toString(), NxCyan)
            Text(newestLabel(optimizations.map { it.timestamp }), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            MetricRow("Network tests (network_tests)", networkTests.size.toString(), NxCyan)
            Text(newestLabel(networkTests.map { it.timestamp }), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            MetricRow("Storage scans (storage_scans)", storageScans.size.toString(), NxCyan)
            Text(newestLabel(storageScans.map { it.timestamp }), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(4.dp))
            MetricRow("Total recorded rows", totalRows.toString(), NxGreen)
        } }
        item { NxCard {
            Text("Clear data, table by table", fontWeight = FontWeight.SemiBold)
            Text("Every table can now be cleared on its own — each repository exposes a real clearAll() (a DELETE FROM for exactly that table). Each button needs two taps and deletes only its own table; “Delete all local data” below remains for a full wipe.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            // label, row count, clear action — one honest row per table.
            val tableClears = listOf(
                Triple("Metric snapshots", metrics.size) { scope.launch { withContext(Dispatchers.IO) { app.repository.metrics.clearAll() } } },
                Triple("Benchmark results", benchmarks.size) { scope.launch { withContext(Dispatchers.IO) { app.repository.benchmarks.clearAll() } } },
                Triple("Saved games", games.size) { scope.launch { withContext(Dispatchers.IO) { app.repository.games.clearAll() } } },
                Triple("Gaming sessions", sessions.size) { scope.launch { withContext(Dispatchers.IO) { app.repository.sessions.clearAll() } } },
                Triple("Security audits", audits.size) { scope.launch { withContext(Dispatchers.IO) { app.repository.audits.clearAll() } } },
                Triple("Optimizations", optimizations.size) { scope.launch { withContext(Dispatchers.IO) { app.repository.optimizations.clearAll() } } },
                Triple("Network tests", networkTests.size) { scope.launch { withContext(Dispatchers.IO) { app.repository.networkTests.clearAll() } } },
                Triple("Storage scans", storageScans.size) { scope.launch { withContext(Dispatchers.IO) { app.repository.storageScans.clearAll() } } }
            )
            tableClears.forEach { (label, count, clear) ->
                var armed by remember(label) { mutableStateOf(false) }
                Button(onClick = {
                    if (!armed) armed = true else { clear(); armed = false }
                }, Modifier.fillMaxWidth(), enabled = count > 0) {
                    Text(
                        if (armed) "Tap again to delete all $count — $label" else "Clear $label ($count)",
                        color = NxRed
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
        } }
        item { NxCard {
            Text("Export my data", fontWeight = FontWeight.SemiBold)
            Text("Builds one JSON file containing every recorded row from all eight tables above (up to the newest 1,000 per table) plus your saved games, and shares it through the system share sheet — the same FileProvider pattern the Analytics CSV/JSON exports use. The file is written to NX's own external files folder; nothing is uploaded anywhere by NX itself.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                scope.launch {
                    val json = nxBuildDataExportJson(
                        exportedAtMillis = System.currentTimeMillis(),
                        metrics = metrics, benchmarks = benchmarks, games = games,
                        sessions = sessions, audits = audits, optimizations = optimizations,
                        networkTests = networkTests, storageScans = storageScans
                    )
                    val file = withContext(Dispatchers.IO) {
                        val f = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "nx_my_data_export.json")
                        f.writeText(json); f
                    }
                    exportStatus = "Exported ${file.name} (${Compat.formatBytes(file.length())}) with $totalRows recorded rows."
                    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
                    val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "application/json"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    ctx.startActivity(android.content.Intent.createChooser(share, "Export my NX data (JSON)"))
                }
            }, Modifier.fillMaxWidth()) { Text("Export my data (JSON, $totalRows rows)") }
            exportStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NxGreen) }
        } }
        item { BackupRestoreCard() }
        item { DataIntegrityCard() }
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

/** Minimal JSON string escaping for the free-text fields NX records (labels, summaries, actions). */
private fun nxJsonEscape(raw: String): String = buildString {
    for (ch in raw) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append(String.format("\\u%04x", ch.code)) else append(ch)
        }
    }
}

/**
 * Full "export my data" document: every row of every Room table the Privacy
 * Center inventories, in the same field shape the Analytics JSON export
 * uses for metrics (epoch millis plus an ISO-style local timestamp).
 * Values are the real recorded ones; tables with no rows export as empty
 * arrays with an honest count of 0.
 */
private fun nxBuildDataExportJson(
    exportedAtMillis: Long,
    metrics: List<com.nx.optimizer.data.local.DeviceMetricEntity>,
    benchmarks: List<BenchmarkEntity>,
    games: List<com.nx.optimizer.data.local.GameEntity>,
    sessions: List<com.nx.optimizer.data.local.GamingSessionEntity>,
    audits: List<com.nx.optimizer.data.local.SecurityAuditEntity>,
    optimizations: List<com.nx.optimizer.data.local.OptimizationEntity>,
    networkTests: List<com.nx.optimizer.data.local.NetworkTestEntity>,
    storageScans: List<com.nx.optimizer.data.local.StorageScanEntity>
): String {
    val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
    fun iso(millis: Long): String = isoFmt.format(Date(millis))
    return buildString {
        append("{\n")
        append("  \"exportedBy\": \"NX Phone Optimizer — Privacy Center\",\n")
        append("  \"exportedAtMillis\": $exportedAtMillis,\n")
        append("  \"exportedAt\": \"${iso(exportedAtMillis)}\",\n")
        append("  \"device\": \"${nxJsonEscape(Build.MANUFACTURER + " " + Build.MODEL)}\",\n")
        append("  \"android\": \"${nxJsonEscape(Build.VERSION.RELEASE)} (API ${Build.VERSION.SDK_INT})\",\n")
        append("  \"counts\": {")
        append("\"device_metrics\": ${metrics.size}, \"benchmarks\": ${benchmarks.size}, ")
        append("\"games\": ${games.size}, \"gaming_sessions\": ${sessions.size}, ")
        append("\"security_audits\": ${audits.size}, \"optimizations\": ${optimizations.size}, ")
        append("\"network_tests\": ${networkTests.size}, \"storage_scans\": ${storageScans.size}}\n")
        append("  ,\n")
        append("  \"device_metrics\": [\n")
        metrics.forEachIndexed { i, m ->
            append("    {\"id\": ${m.id}, \"timestamp\": ${m.timestamp}, \"timestampIso\": \"${iso(m.timestamp)}\", ")
            append("\"cpuPct\": ${m.cpuPct}, \"ramUsedPct\": ${m.ramUsedPct}, \"storageUsedPct\": ${m.storageUsedPct}, ")
            append("\"batteryPct\": ${m.batteryPct}, \"batteryTempC\": ${m.batteryTempC}, \"thermalStatus\": ${m.thermalStatus}, ")
            append("\"healthScore\": ${m.healthScore}, \"charging\": ${m.charging}}")
            if (i < metrics.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"benchmarks\": [\n")
        benchmarks.forEachIndexed { i, b ->
            append("    {\"id\": ${b.id}, \"timestamp\": ${b.timestamp}, \"timestampIso\": \"${iso(b.timestamp)}\", ")
            append("\"intOpsPerSec\": ${b.intOpsPerSec}, \"floatOpsPerSec\": ${b.floatOpsPerSec}, \"memMBps\": ${b.memMBps}, ")
            append("\"tempBeforeC\": ${b.tempBeforeC}, \"tempAfterC\": ${b.tempAfterC}}")
            if (i < benchmarks.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"games\": [\n")
        games.forEachIndexed { i, g ->
            append("    {\"packageName\": \"${nxJsonEscape(g.packageName)}\", \"label\": \"${nxJsonEscape(g.label)}\", ")
            append("\"favorite\": ${g.favorite}, \"category\": \"${nxJsonEscape(g.category)}\", \"profile\": \"${nxJsonEscape(g.profile)}\"}")
            if (i < games.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"gaming_sessions\": [\n")
        sessions.forEachIndexed { i, s ->
            append("    {\"id\": ${s.id}, \"packageName\": \"${nxJsonEscape(s.packageName)}\", ")
            append("\"startMs\": ${s.startMs}, \"startIso\": \"${iso(s.startMs)}\", \"endMs\": ${s.endMs}, \"endIso\": \"${iso(s.endMs)}\", ")
            append("\"profile\": \"${nxJsonEscape(s.profile)}\"}")
            if (i < sessions.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"security_audits\": [\n")
        audits.forEachIndexed { i, a ->
            append("    {\"id\": ${a.id}, \"timestamp\": ${a.timestamp}, \"timestampIso\": \"${iso(a.timestamp)}\", ")
            append("\"appsChecked\": ${a.appsChecked}, \"warnings\": ${a.warnings}, \"summary\": \"${nxJsonEscape(a.summary)}\"}")
            if (i < audits.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"optimizations\": [\n")
        optimizations.forEachIndexed { i, o ->
            append("    {\"id\": ${o.id}, \"timestamp\": ${o.timestamp}, \"timestampIso\": \"${iso(o.timestamp)}\", ")
            append("\"freedBytes\": ${o.freedBytes}, \"actions\": \"${nxJsonEscape(o.actions)}\"}")
            if (i < optimizations.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"network_tests\": [\n")
        networkTests.forEachIndexed { i, n ->
            append("    {\"id\": ${n.id}, \"timestamp\": ${n.timestamp}, \"timestampIso\": \"${iso(n.timestamp)}\", ")
            append("\"target\": \"${nxJsonEscape(n.target)}\", \"latencyMs\": ${n.latencyMs}, \"success\": ${n.success}}")
            if (i < networkTests.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        append("  \"storage_scans\": [\n")
        storageScans.forEachIndexed { i, s ->
            append("    {\"id\": ${s.id}, \"timestamp\": ${s.timestamp}, \"timestampIso\": \"${iso(s.timestamp)}\", ")
            append("\"filesScanned\": ${s.filesScanned}, \"totalBytes\": ${s.totalBytes}, ")
            append("\"largeFiles\": ${s.largeFiles}, \"duplicateGroups\": ${s.duplicateGroups}}")
            if (i < storageScans.lastIndex) append(",")
            append("\n")
        }
        append("  ]\n")
        append("}\n")
    }
}
@Composable
fun AboutScreen() {
    val ctx = LocalContext.current
    val pInfo = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0) } catch (e: Exception) { null } }
    // Real on-disk footprint of NX itself: the installed APK file plus a
    // recursive walk of NX's own data directory (files, cache, databases,
    // shared prefs) and its app-specific external files folder. Other apps'
    // storage is never read — Android would not allow it, and NX does not try.
    val storageInfo = remember {
        val apkBytes = try { File(ctx.applicationInfo.sourceDir).length() } catch (e: Exception) { 0L }
        val dataBytes = try { nxDirectorySizeBytes(File(ctx.applicationInfo.dataDir)) } catch (e: Exception) { 0L }
        val cacheBytes = try { nxDirectorySizeBytes(ctx.cacheDir) } catch (e: Exception) { 0L }
        val externalBytes = try { ctx.getExternalFilesDir(null)?.let { nxDirectorySizeBytes(it) } ?: 0L } catch (e: Exception) { 0L }
        val databaseBytes = try {
            val dbDir = File(ctx.applicationInfo.dataDir, "databases")
            if (dbDir.exists()) nxDirectorySizeBytes(dbDir) else 0L
        } catch (e: Exception) { 0L }
        apkBytes to (dataBytes to (cacheBytes to (externalBytes to databaseBytes)))
    }
    val (apkBytes, rest1) = storageInfo
    val (dataBytes, rest2) = rest1
    val (cacheBytes, rest3) = rest2
    val (externalBytes, databaseBytes) = rest3
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("About NX Phone Optimizer") }
        item { NxCard {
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
        } }
        item { NxCard {
            Text("This device & build (from android.os.Build)", fontWeight = FontWeight.SemiBold)
            MetricRow("Device model", "${Build.MANUFACTURER} ${Build.MODEL}", NxCyan)
            MetricRow("Device codename", Build.DEVICE, NxCyan)
            MetricRow("Product", Build.PRODUCT)
            MetricRow("Board", Build.BOARD)
            MetricRow("Hardware", Build.HARDWARE)
            MetricRow("Build ID", Build.ID)
            MetricRow("Build type / tags", "${Build.TYPE} / ${Build.TAGS}")
            MetricRow("Incremental", Build.VERSION.INCREMENTAL)
            if (Build.VERSION.SDK_INT >= 23) {
                MetricRow("Security patch", Build.VERSION.SECURITY_PATCH)
            }
            MetricRow("All supported ABIs", Build.SUPPORTED_ABIS.joinToString(", "))
            Text("Build fingerprint (the exact build this device is running):", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
            Text(Build.FINGERPRINT, style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
        item { NxCard {
            Text("Storage used by NX itself", fontWeight = FontWeight.SemiBold)
            MetricRow("Installed APK", Compat.formatBytes(apkBytes), NxCyan)
            MetricRow("Internal data (files, databases, prefs)", Compat.formatBytes(dataBytes), NxCyan)
            MetricRow("  of which Room databases", Compat.formatBytes(databaseBytes))
            MetricRow("  of which cache", Compat.formatBytes(cacheBytes))
            MetricRow("External app files (exports, reports)", Compat.formatBytes(externalBytes), NxCyan)
            MetricRow("Total on-device footprint", Compat.formatBytes(apkBytes + dataBytes + externalBytes), NxGreen)
            Text("Measured by walking NX's own directories at the moment this screen opened (data dir = ${ctx.applicationInfo.dataDir}). Cache and databases are subfolders of the internal-data figure, so they are shown for detail and not added twice into the total.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
    }
}

/**
 * Total size in bytes of every regular file under [root], computed with an
 * explicit stack walk (no recursion-depth risk on deep cache trees).
 * Unreadable entries are skipped rather than failing the whole walk; a
 * missing root counts as 0. Symbolic links are not followed.
 */
private fun nxDirectorySizeBytes(root: File): Long {
    if (!root.exists()) return 0L
    if (root.isFile) return root.length()
    var total = 0L
    val stack = ArrayDeque<File>()
    stack.addLast(root)
    while (stack.isNotEmpty()) {
        val current = stack.removeLast()
        val children = try { current.listFiles() } catch (e: Exception) { null } ?: continue
        for (child in children) {
            when {
                child.isDirectory -> stack.addLast(child)
                child.isFile -> total += try { child.length() } catch (e: Exception) { 0L }
            }
        }
    }
    return total
}

/**
 * Backup & restore (data/backup/BackupManager): export writes the full
 * eight-table JSON backup and shares it; restore parses a user-picked backup
 * file, shows exactly what it contains, and — only after a two-tap confirm —
 * clears all tables and restores into the empty database (the only safe flow,
 * because preserved row ids would otherwise collide under Room's ABORT
 * conflict strategy; documented in BackupManager).
 */
@Composable
fun BackupRestoreCard() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var parsed by remember { mutableStateOf<com.nx.optimizer.data.backup.ParsedBackup?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                status = withContext(Dispatchers.IO) {
                    try {
                        val tmp = java.io.File(ctx.cacheDir, "nx_restore_import.json")
                        ctx.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                            ?: return@withContext "Could not read the selected file."
                        val p = com.nx.optimizer.data.backup.BackupManager.importFromFile(tmp)
                        parsed = p; confirmRestore = false
                        "Backup parsed: ${p.data.totalRows} rows (schema v${p.schemaVersion}) — review below, then restore."
                    } catch (e: Exception) {
                        parsed = null
                        "Import failed: ${e.message ?: "not a valid NX backup file"}"
                    }
                }
            }
        }
    }
    NxCard {
        Text("Backup & restore", fontWeight = FontWeight.SemiBold)
        Text("A backup is one JSON file with every recorded row from all eight tables. Export shares it via the system sheet; restore replaces ALL current local data with the backup's contents (clear-then-restore, two taps).",
            style = MaterialTheme.typography.bodySmall, color = NxMuted)
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    com.nx.optimizer.data.backup.BackupManager.exportToFile(ctx)
                }
                val file = result.file
                status = "Backup written: ${file.name} (${Compat.formatBytes(result.bytesWritten)}, ${result.totalRows} rows)."
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
                val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "application/json"; putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(android.content.Intent.createChooser(share, "Share NX backup"))
            }
        }, Modifier.fillMaxWidth()) { Text("Export backup (JSON)") }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { picker.launch(arrayOf("application/json", "text/plain")) }, Modifier.fillMaxWidth()) {
            Text("Pick a backup file to restore…")
        }
        parsed?.let { p ->
            Spacer(Modifier.height(8.dp))
            MetricRow("Metrics", p.data.metrics.size.toString())
            MetricRow("Benchmarks", p.data.benchmarks.size.toString())
            MetricRow("Games", p.data.games.size.toString())
            MetricRow("Sessions", p.data.sessions.size.toString())
            MetricRow("Audits", p.data.audits.size.toString())
            MetricRow("Optimizations", p.data.optimizations.size.toString())
            MetricRow("Network tests", p.data.networkTests.size.toString())
            MetricRow("Storage scans", p.data.storageScans.size.toString())
            Button(onClick = {
                if (!confirmRestore) { confirmRestore = true } else {
                    scope.launch {
                        val restored = withContext(Dispatchers.IO) {
                            app.repository.clearAllData()
                            com.nx.optimizer.data.backup.BackupManager.restoreInto(app.repository, p.data)
                        }
                        status = "Restore complete: $restored rows written. Current data was replaced by the backup."
                        parsed = null; confirmRestore = false
                    }
                }
            }, Modifier.fillMaxWidth()) {
                Text(if (confirmRestore) "Tap again to REPLACE all local data with this backup (${p.data.totalRows} rows)" else "Restore this backup", color = NxRed)
            }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NxGreen) }
    }
}

/**
 * Local data integrity check (domain/DataIntegrity): validates every recorded
 * table — timestamp ordering, duplicate timestamps, recording gaps, and value
 * ranges (percentages 0–100, sane temperatures, session end ≥ start). This is
 * a data-quality check of NX's own database, not a device scan.
 */
@Composable
fun DataIntegrityCard() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<com.nx.optimizer.domain.DataIntegrity.IntegrityReport?>(null) }
    var running by remember { mutableStateOf(false) }
    NxCard {
        Text("Data integrity check", fontWeight = FontWeight.SemiBold)
        Text("Validates NX's own recorded data: ordering, duplicate timestamps, recording gaps (>3× the median interval) and value ranges. Runs fully on-device over the real tables.",
            style = MaterialTheme.typography.bodySmall, color = NxMuted)
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            running = true
            scope.launch {
                report = withContext(Dispatchers.IO) {
                    val data = com.nx.optimizer.data.backup.BackupManager.collectAll(app.repository)
                    com.nx.optimizer.domain.DataIntegrity.checkAll(
                        data.metrics, data.benchmarks, data.games, data.sessions,
                        data.audits, data.optimizations, data.networkTests, data.storageScans)
                }
                running = false
            }
        }, Modifier.fillMaxWidth(), enabled = !running) { Text(if (running) "Checking…" else "Run integrity check") }
        report?.let { r ->
            Spacer(Modifier.height(8.dp))
            MetricRow("Rows checked", r.totalRows.toString())
            MetricRow("Issues found", r.totalIssues.toString(), if (r.isClean) NxGreen else NxAmber)
            r.tables.forEach { t ->
                if (t.issues.isNotEmpty()) {
                    Text("${t.table}: ${t.issues.size} issue(s)", fontWeight = FontWeight.SemiBold, color = NxAmber)
                    t.issues.take(5).forEach { issue ->
                        Text("• ${issue.kind}: ${issue.detail}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    }
                    if (t.issues.size > 5) Text("…and ${t.issues.size - 5} more in this table", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            }
            if (r.isClean) Text("All recorded data passed every check.", style = MaterialTheme.typography.bodySmall, color = NxGreen)
        }
    }
}
