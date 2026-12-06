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


