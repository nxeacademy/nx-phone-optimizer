package com.nx.optimizer.presentation.screens

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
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
import com.nx.optimizer.data.local.GameEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.domain.SessionAnalytics
import com.nx.optimizer.domain.usecases.ManageGamesUseCase
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceMetrics
import com.nx.optimizer.platform.DeviceSnapshot
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.viewmodels.GamesViewModel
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
import java.util.TimeZone

@Composable
fun GamesScreen(open: (String) -> Unit, vm: GamesViewModel = viewModel()) {
    val ctx = LocalContext.current
    // All library state (saved games, sessions, search, launchable apps,
    // usage stats) and every write now live in GamesViewModel; this
    // composable only collects the VM's flows and renders them.
    val savedGames by vm.savedGames.collectAsState(initial = emptyList())
    // Every recorded session, used for the per-game totals shown on library rows.
    val allSessions by vm.allSessions.collectAsState(initial = emptyList())
    val sessionStats = remember(allSessions) { vm.sessionStats(allSessions) }
    val totalsByPackage = remember(sessionStats) { vm.totalsByPackage(sessionStats) }
    val lastPlayedByPackage = remember(allSessions) { vm.lastPlayedByPackage(allSessions) }
    // How each game's completed sessions split across the three profiles,
    // e.g. "Performance × 3 · Balanced × 1" — from the recorded rows only.
    val profileSplitByPackage = remember(allSessions) { vm.profileSplitByPackage(allSessions) }
    val launchable = vm.launchable
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Game Library") }
        item { vm.launchStatus?.let { status ->
            NxCard {
                Text(status, style = MaterialTheme.typography.bodySmall, color = if (vm.launchNeedsOverlay) NxAmber else NxGreen)
                if (vm.launchNeedsOverlay) {
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = { runCatching { ctx.startActivity(vm.overlaySettingsIntent(ctx)) } }, Modifier.fillMaxWidth()) { Text("Grant overlay permission") }
                }
            }
        } }
        item { OutlinedTextField(value = vm.query, onValueChange = { vm.onQueryChange(it) }, label = { Text("Search games") }, modifier = Modifier.fillMaxWidth()) }
        item { Text("Launchable apps detected on this device. Mark any of them as a game, pick a profile (Balanced / Performance / Battery Saver), and launch it from here. NX does not overclock or guarantee FPS gains.", color = NxMuted, style = MaterialTheme.typography.bodySmall) }
        item { Button(onClick = { open("gaming_dash") }, Modifier.fillMaxWidth()) { Text("Open Gaming Dashboard") } }
        item { NxCard {
            Text("Detected by usage (UsageStatsManager)", fontWeight = FontWeight.SemiBold)
            val usage = vm.usage
            if (usage == null || !usage.hasAccess) {
                Text("Usage access not granted — detection is off and NX says so. Grant it to see your most-played apps here.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Button(onClick = { ctx.startActivity(com.nx.optimizer.platform.UsageStatsHelper.usageAccessSettingsIntent()) }, Modifier.fillMaxWidth()) { Text("Grant usage access") }
            } else {
                vm.usageAppsLaunchable(usage).take(8).forEach { a ->
                    MetricRow("${a.label} — ${a.totalForegroundMs / 60000} min this week", a.packageName)
                }
                val fg = vm.currentForegroundPackage
                Text("Current foreground app: ${fg ?: "N/A"} — when it matches a saved game, that game's saved profile is the active one (automatic profile selection).", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                // Games-only view of the same usage result: Android itself tags
                // each app with a category, and CATEGORY_GAME is the system's own
                // classification — no guessing from names or icons.
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Detected games (Android category: Game)", fontWeight = FontWeight.SemiBold)
                Text(
                    "The same usage data above, filtered to apps whose AndroidManifest category is \"game\". " +
                        "Foreground time is what UsageStatsManager recorded for the last 7 days — NX does not estimate it.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
                val detectedGames = remember(usage) { vm.detectedGames(usage) }
                if (detectedGames.isEmpty()) {
                    Text(
                        "No app in this week's usage history is categorised as a game by Android. " +
                            "Play a game first, or add any launchable app manually from the library below.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                } else {
                    val detectedTotalMs = vm.detectedGamesTotalMs(detectedGames)
                    val detectedNotSaved = vm.detectedNotSavedCount(detectedGames, savedGames)
                    MetricRow(
                        "All detected games this week",
                        "${formatDurationMs(detectedTotalMs)} across ${detectedGames.size} game${if (detectedGames.size == 1) "" else "s"}",
                        NxCyan
                    )
                    if (detectedNotSaved > 0) {
                        Text(
                            "$detectedNotSaved detected game${if (detectedNotSaved == 1) " is" else "s are"} not in your library yet — " +
                                "tap Add on a row below to profile it.",
                            style = MaterialTheme.typography.bodySmall, color = NxAmber
                        )
                    }
                    detectedGames.take(8).forEach { a ->
                        val alreadySaved = savedGames.find { it.packageName == a.packageName }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(a.label, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${a.packageName} · ${formatDurationMs(a.totalForegroundMs)} foreground this week · last played ${formatDateTime(a.lastUsedMs)}",
                                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                                )
                            }
                            if (alreadySaved != null) {
                                Text("In library · ${alreadySaved.profile}", style = MaterialTheme.typography.bodySmall, color = NxGreen)
                            } else {
                                TextButton(onClick = { vm.addDetectedGame(a) }) { Text("Add") }
                            }
                        }
                    }
                }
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
            val totals = totalsByPackage[pkg]
            val lastPlayed = lastPlayedByPackage[pkg]
            val profileSplit = profileSplitByPackage[pkg]
            NxCard { Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text(label, fontWeight = FontWeight.SemiBold); Text(pkg, style = MaterialTheme.typography.bodySmall, color = NxMuted) }
                    TextButton(onClick = { vm.launchGame(ctx, pkg, label) }) { Text("Launch") }
                }
                // Per-game session totals, grouped by package from the recorded
                // sessions — only shown when this game actually has sessions.
                if (totals != null) {
                    Text(
                        "Played ${formatDurationMs(totals.totalPlayMs)} across ${totals.sessionCount} session${if (totals.sessionCount == 1) "" else "s"}" +
                            " · longest ${formatDurationMs(totals.longestSessionMs)} · average ${formatDurationMs(totals.averageSessionMs)}" +
                            (lastPlayed?.let { " · last played ${formatDateTime(it)}" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = NxCyan
                    )
                    if (profileSplit != null) {
                        Text(
                            "Sessions by profile: $profileSplit",
                            style = MaterialTheme.typography.bodySmall, color = NxMuted
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ManageGamesUseCase.PROFILES.forEach { prof ->
                        FilterChip(selected = (saved?.profile ?: "Balanced") == prof, onClick = {
                            vm.setProfile(saved, pkg, label, prof)
                        }, label = { Text(prof, style = MaterialTheme.typography.bodySmall) })
                    }
                    FilterChip(selected = saved?.favorite == true, onClick = {
                        vm.toggleFavorite(saved, pkg, label)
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
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Gaming Dashboard") }
        item { NxCard {
            Text("Display refresh rate", fontWeight = FontWeight.SemiBold)
            val disp = remember { ctx.display }
            MetricRow("Current refresh rate", if (disp != null) "${disp.refreshRate.toInt()} Hz" else "N/A")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && disp != null) {
                val modes = disp.supportedModes.map { "${it.physicalWidth}x${it.physicalHeight} @ ${it.refreshRate.toInt()}Hz" }.distinct()
                Text("Supported modes: ${modes.joinToString()}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
            Text("Guidance: NX cannot change the system refresh rate (Android reserves that for Settings > Display). Pick the highest mode there for gaming; per-game modes are OEM features.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
        item { NxCard {
            if (s == null) CircularProgressIndicator() else {
                MetricRow("CPU", if (s!!.cpuPct >= 0) String.format("%.1f%%", s!!.cpuPct) else "N/A")
                MetricRow("RAM used", "${s!!.ram.usedPct.toInt()}%")
                MetricRow("Battery", "${s!!.battery.pct}% · ${String.format("%.1f°C", s!!.battery.tempC)}")
                MetricRow("Thermal", Compat.thermalLabel(s!!.thermalStatus))
                MetricRow("Profile", "Balanced")
            }
            Text("Live values from the same real measurement pipeline as the dashboard. FPS is only shown when Android exposes a genuine measurement — otherwise it stays N/A, never invented.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
        item { GamingSessionSection() }
        item { SessionHistorySection() }
    }
}

@Composable
fun GameProfileEditorScreen(vm: GamesViewModel = viewModel()) {
    // Saved games and profile/category writes live in GamesViewModel
    // (shared with the Game Library); this composable only renders them.
    val saved by vm.savedGames.collectAsState(initial = emptyList())
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Game Profile Editor") }
        item { Text("Games you profiled in the Game Library are stored here (Room). Change a profile, category or favorite — changes persist across restarts.", color = NxMuted, style = MaterialTheme.typography.bodySmall) }
        if (saved.isEmpty()) item { Text("No saved games yet — open the Game Library and tap a profile chip.", color = NxMuted) }
        items(saved) { g ->
            NxCard { Column {
                Text(g.label, fontWeight = FontWeight.SemiBold)
                Text(g.packageName, style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ManageGamesUseCase.PROFILES.forEach { prof ->
                        FilterChip(selected = g.profile == prof, onClick = { vm.setProfile(g, prof) }, label = { Text(prof, style = MaterialTheme.typography.bodySmall) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ManageGamesUseCase.CATEGORIES.forEach { cat ->
                        FilterChip(selected = g.category == cat, onClick = { vm.setCategory(g, cat) }, label = { Text(cat, style = MaterialTheme.typography.bodySmall) })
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
                    active = s
                    // Capture the generated row id so End UPDATES this row (previously End
                    // inserted a second row — the double-insert bug found in the depth review).
                    scope.launch { val id = app.repository.sessions.record(s); active = s.copy(id = id) }
                }, Modifier.fillMaxWidth()) { Text("Start session — ${g.label} (${g.profile})") }
            }
        } else {
            val mins = (System.currentTimeMillis() - active!!.startMs) / 60000
            Text("Session running: ${active!!.packageName} · ${active!!.profile} · started ${mins}m ago", color = NxGreen)
            Button(onClick = {
                val done = active!!.copy(endMs = System.currentTimeMillis())
                scope.launch { if (done.id != 0L) app.repository.sessions.update(done) else app.repository.sessions.record(done) }
                active = null
            }, Modifier.fillMaxWidth()) { Text("End session") }
        }
        sessions.filter { it.endMs > 0 }.take(5).forEach { sh ->
            // Sidebar-recorded sessions carry measured deltas (battery + peak temp)
            // on the row itself — show the honest summary for those.
            val line = if (sh.batteryStartPct != null || sh.peakTempC != null)
                "${sh.packageName} · ${sh.profile} · ${com.nx.optimizer.domain.SessionAnalytics.summarize(sh)}"
                else "${sh.packageName} · ${sh.profile} · ${(sh.endMs - sh.startMs) / 60000}m"
            Text(line, style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

/**
 * Full session history for the Gaming Dashboard.
 *
 * Everything shown here is computed from rows NX actually recorded:
 * durations and the profile come straight from [GamingSessionEntity];
 * battery drain and temperature peak are reconstructed from the device
 * metric samples (DeviceMetricEntity) whose timestamps fall inside the
 * session window. The session entity itself stores no battery columns, so
 * a session with no metric samples in its window honestly reports
 * "Not recorded" instead of an invented figure.
 *
 * Note: SessionRepository exposes no delete operation, so history rows are
 * read-only here — there is deliberately no delete button pretending to work.
 */
@Composable
fun SessionHistorySection() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val sessions by app.repository.sessions.recent(50).collectAsState(initial = emptyList())
    val metrics by app.repository.metrics.recent(500).collectAsState(initial = emptyList())
    val games by app.repository.games.all().collectAsState(initial = emptyList())
    val labelByPackage = remember(games) { games.associate { it.packageName to it.label } }

    val completed = remember(sessions) { sessions.filter { it.endMs > it.startMs } }
    val stats = remember(sessions) {
        SessionAnalytics.analyze(SessionAnalytics.fromEntities(sessions), TimeZone.getDefault())
    }
    val byProfile = remember(sessions) {
        SessionAnalytics.sessionsByProfile(SessionAnalytics.fromEntities(sessions))
    }
    val playStreakDays = remember(sessions) {
        SessionAnalytics.longestDailyStreak(SessionAnalytics.fromEntities(sessions), TimeZone.getDefault())
    }
    // Rolling last-7-days window over the same recorded sessions: how much
    // was played this week, and which game took most of it.
    val weekStats = remember(sessions) {
        val cutoff = System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
        val week = sessions.filter { it.endMs > it.startMs && it.startMs >= cutoff }
        val mostPlayed = week.groupBy { it.packageName }
            .mapValues { (_, list) -> list.sumOf { it.endMs - it.startMs } }
            .maxByOrNull { it.value }
        WeekStats(
            sessionCount = week.size,
            totalPlayMs = week.sumOf { it.endMs - it.startMs },
            mostPlayedPackage = mostPlayed?.key,
            mostPlayedMs = mostPlayed?.value ?: 0L
        )
    }
    var expandedId by remember { mutableStateOf<Long?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NxCard {
            Text("Session history", fontWeight = FontWeight.SemiBold)
            Text(
                "Recorded sessions from this device's database. Battery drain and temperature peak are " +
                    "reconstructed from the metric samples NX recorded while each session ran; sessions " +
                    "without samples say \"Not recorded\" rather than guessing.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
            if (completed.isEmpty()) {
                Text(
                    "No completed sessions yet — start one above and end it to see it here.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
            } else {
                MetricRow("Total play time", formatDurationMs(stats.totalPlayMs), NxCyan)
                MetricRow("Sessions recorded", "${stats.sessionCount}", NxCyan)
                MetricRow("Average session", formatDurationMs(stats.averageSessionMs), NxCyan)
                MetricRow("Longest session", formatDurationMs(stats.longestSessionMs), NxCyan)
                MetricRow("Active days", "${stats.activeDays}", NxCyan)
                MetricRow("Longest daily streak", "$playStreakDays day${if (playStreakDays == 1) "" else "s"}", NxCyan)
                val mostPlayedOverall = stats.perGame.firstOrNull()
                if (mostPlayedOverall != null) {
                    MetricRow(
                        "Most played overall",
                        "${labelByPackage[mostPlayedOverall.packageName] ?: mostPlayedOverall.packageName} · ${formatDurationMs(mostPlayedOverall.totalPlayMs)}",
                        NxCyan
                    )
                }
                MetricRow("First recorded session", formatDateTime(completed.minOf { it.startMs }), NxCyan)
                MetricRow("Most recent session", formatDateTime(completed.maxOf { it.startMs }), NxCyan)
                if (byProfile.isNotEmpty()) {
                    Text(
                        "By profile: " + byProfile.entries.joinToString(" · ") { (profile, count) -> "$profile × $count" },
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                }
                if (stats.invalidSessions > 0) {
                    Text(
                        "${stats.invalidSessions} unfinished session record${if (stats.invalidSessions == 1) "" else "s"} " +
                            "(started but never ended) excluded from the totals above.",
                        style = MaterialTheme.typography.bodySmall, color = NxAmber
                    )
                }
            }
        }

        if (completed.isNotEmpty()) {
            NxCard {
                Text("Last 7 days", fontWeight = FontWeight.SemiBold)
                if (weekStats.sessionCount == 0) {
                    Text(
                        "No completed sessions started in the last 7 days.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                } else {
                    MetricRow("Play time this week", formatDurationMs(weekStats.totalPlayMs), NxCyan)
                    MetricRow("Sessions this week", "${weekStats.sessionCount}", NxCyan)
                    if (weekStats.mostPlayedPackage != null) {
                        MetricRow(
                            "Most played this week",
                            "${labelByPackage[weekStats.mostPlayedPackage] ?: weekStats.mostPlayedPackage} · ${formatDurationMs(weekStats.mostPlayedMs)}",
                            NxCyan
                        )
                    }
                }
                if (stats.playMsPerDay.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("Play time by day (session start day)", fontWeight = FontWeight.SemiBold)
                    // Most recent days first; the map is chronological, so reverse it.
                    stats.playMsPerDay.entries.toList().asReversed().take(7).forEach { (day, playMs) ->
                        MetricRow(
                            "$day · ${stats.sessionsPerDay[day] ?: 0} session${if ((stats.sessionsPerDay[day] ?: 0) == 1) "" else "s"}",
                            formatDurationMs(playMs),
                            NxCyan
                        )
                    }
                }
            }

            NxCard {
                Text("Play time by game", fontWeight = FontWeight.SemiBold)
                stats.perGame.forEach { totals ->
                    MetricRow(
                        labelByPackage[totals.packageName] ?: totals.packageName,
                        "${formatDurationMs(totals.totalPlayMs)} · ${totals.sessionCount} session${if (totals.sessionCount == 1) "" else "s"}",
                        NxCyan
                    )
                    val sharePct = if (stats.totalPlayMs > 0L) {
                        totals.totalPlayMs * 100.0 / stats.totalPlayMs
                    } else 0.0
                    Text(
                        "Longest ${formatDurationMs(totals.longestSessionMs)} · average ${formatDurationMs(totals.averageSessionMs)}" +
                            " · ${String.format("%.1f%%", sharePct)} of all recorded play time",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                    val avgTempPeak = averageTempPeakFor(totals.packageName, completed, metrics)
                    if (avgTempPeak != null) {
                        Text(
                            "Average temperature peak across sampled sessions: ${String.format("%.1f°C", avgTempPeak)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (avgTempPeak >= 42.0) NxRed else NxMuted
                        )
                    }
                }
            }

            Text("Recent sessions — tap one for full detail", fontWeight = FontWeight.SemiBold)
            Text(
                "Showing the latest ${completed.size} completed session${if (completed.size == 1) "" else "s"} (history loads the 50 most recent records).",
                style = MaterialTheme.typography.bodySmall, color = NxMuted
            )
            completed.forEach { session ->
                SessionHistoryRow(
                    session = session,
                    label = labelByPackage[session.packageName] ?: session.packageName,
                    metrics = metrics,
                    expanded = expandedId == session.id,
                    onToggle = { expandedId = if (expandedId == session.id) null else session.id }
                )
            }
        }
    }
}

/** One recorded session: summary line, expandable to the full detail view. */
@Composable
private fun SessionHistoryRow(
    session: GamingSessionEntity,
    label: String,
    metrics: List<DeviceMetricEntity>,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val derived = remember(session.id, metrics) { deriveSessionStats(session, metrics) }
    NxCard {
        Column(Modifier.clickable { onToggle() }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, fontWeight = FontWeight.SemiBold)
                Text(if (expanded) "Hide detail" else "Detail", style = MaterialTheme.typography.bodySmall, color = NxCyan)
            }
            Text(session.packageName, style = MaterialTheme.typography.bodySmall, color = NxMuted)
            MetricRow("Duration", formatDurationMs(session.endMs - session.startMs))
            MetricRow("Profile used", session.profile)
            MetricRow("Started", formatDateTime(session.startMs))
            if (!expanded) {
                Text(
                    when {
                        derived == null -> "Battery / temperature: not recorded for this session"
                        derived.batteryDrainPct != null ->
                            "Battery drain ${derived.batteryDrainPct} pts · peak ${derived.tempPeakC?.let { String.format("%.1f°C", it) } ?: "N/A"}"
                        else -> "Temperature peak ${derived.tempPeakC?.let { String.format("%.1f°C", it) } ?: "not recorded"}"
                    },
                    style = MaterialTheme.typography.bodySmall, color = NxMuted
                )
            }
        }
        if (expanded) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SessionDetailBlock(session = session, derived = derived)
        }
    }
}

/** Full detail for one session: exact start/end, duration, profile, and the
 * battery/temperature figures derived from metric samples in its window. */
@Composable
private fun SessionDetailBlock(session: GamingSessionEntity, derived: DerivedSessionStats?) {
    Text("Session detail", fontWeight = FontWeight.SemiBold)
    MetricRow("Game package", session.packageName, NxCyan)
    MetricRow("Profile used", session.profile, NxCyan)
    MetricRow("Started", "${formatDateTime(session.startMs)} (${formatClockTime(session.startMs)})", NxCyan)
    MetricRow("Ended", "${formatDateTime(session.endMs)} (${formatClockTime(session.endMs)})", NxCyan)
    MetricRow("Duration", formatDurationMs(session.endMs - session.startMs), NxCyan)
    MetricRow("Duration (minutes)", "${(session.endMs - session.startMs) / 60000}", NxCyan)
    if (derived == null) {
        Text(
            "No device metric samples were recorded during this session window, so battery drain and " +
                "temperature cannot be reconstructed for it. NX leaves them blank instead of estimating.",
            style = MaterialTheme.typography.bodySmall, color = NxAmber
        )
    } else {
        MetricRow("Metric samples in window", "${derived.sampleCount}", NxCyan)
        if (derived.batteryStartPct != null && derived.batteryEndPct != null) {
            MetricRow("Battery at start", "${derived.batteryStartPct}%", NxCyan)
            MetricRow("Battery at end", "${derived.batteryEndPct}%", NxCyan)
            val drain = derived.batteryDrainPct ?: 0
            MetricRow(
                "Battery drain",
                when {
                    drain > 0 -> "$drain percentage points"
                    drain < 0 -> "Gained ${-drain} points (charging while playing)"
                    else -> "0 points (no net change in samples)"
                },
                if (drain > 20) NxRed else NxCyan
            )
            val hours = (session.endMs - session.startMs) / 3_600_000.0
            if (hours > 0.0 && drain > 0) {
                MetricRow("Drain rate", String.format("%.1f points/hour", drain / hours), NxCyan)
            }
        } else {
            Text("Battery samples incomplete for this window — drain not reported.", style = MaterialTheme.typography.bodySmall, color = NxAmber)
        }
        if (derived.tempPeakC != null) {
            MetricRow(
                "Temperature peak",
                String.format("%.1f°C", derived.tempPeakC),
                if (derived.tempPeakC >= 42.0) NxRed else NxCyan
            )
            if (derived.tempStartC != null) {
                MetricRow("Temperature at start", String.format("%.1f°C", derived.tempStartC), NxCyan)
            }
            if (derived.tempEndC != null) {
                MetricRow("Temperature at end", String.format("%.1f°C", derived.tempEndC), NxCyan)
            }
        } else {
            Text("No temperature samples in this window.", style = MaterialTheme.typography.bodySmall, color = NxAmber)
        }
    }
}

/** Aggregates over the rolling last-7-days window of recorded sessions. */
private data class WeekStats(
    val sessionCount: Int,
    val totalPlayMs: Long,
    val mostPlayedPackage: String?,
    val mostPlayedMs: Long
)

/** Battery/temperature figures reconstructed for one session from the metric
 * samples recorded inside its time window. Null fields mean "not recorded". */
private data class DerivedSessionStats(
    val sampleCount: Int,
    val batteryStartPct: Int?,
    val batteryEndPct: Int?,
    val batteryDrainPct: Int?,
    val tempStartC: Double?,
    val tempEndC: Double?,
    val tempPeakC: Double?
)

/**
 * Reconstructs per-session battery drain and temperature peak from real
 * [DeviceMetricEntity] samples. Returns null when the session is unfinished
 * or no sample falls inside [startMs, endMs] — callers must render that as
 * "not recorded", never as zero.
 */
private fun deriveSessionStats(
    session: GamingSessionEntity,
    metrics: List<DeviceMetricEntity>
): DerivedSessionStats? {
    if (session.endMs <= session.startMs) return null
    val window = metrics
        .filter { it.timestamp in session.startMs..session.endMs }
        .sortedBy { it.timestamp }
    if (window.isEmpty()) return null
    val first = window.first()
    val last = window.last()
    return DerivedSessionStats(
        sampleCount = window.size,
        batteryStartPct = first.batteryPct,
        batteryEndPct = last.batteryPct,
        batteryDrainPct = first.batteryPct - last.batteryPct,
        tempStartC = first.batteryTempC,
        tempEndC = last.batteryTempC,
        tempPeakC = window.maxOf { it.batteryTempC }
    )
}

/**
 * Mean of the per-session temperature peaks for one game, over the sessions
 * that actually have metric samples in their window. Null when no session of
 * this game has samples — the caller then shows nothing rather than a guess.
 */
private fun averageTempPeakFor(
    packageName: String,
    sessions: List<GamingSessionEntity>,
    metrics: List<DeviceMetricEntity>
): Double? {
    val peaks = sessions
        .filter { it.packageName == packageName }
        .mapNotNull { deriveSessionStats(it, metrics)?.tempPeakC }
    return if (peaks.isEmpty()) null else peaks.average()
}

/** True when Android's own app-category for [packageName] is "game"
 * (ApplicationInfo.CATEGORY_GAME). Any lookup failure means "not confirmed
 * as a game" — fail closed rather than guessing from the app name. */
private fun isGameCategory(context: Context, packageName: String): Boolean = try {
    context.packageManager.getApplicationInfo(packageName, 0).category == ApplicationInfo.CATEGORY_GAME
} catch (e: Exception) {
    false
}

/** Human duration for a millisecond span: "2h 15m", "45m 10s", "30s", "0s". */
private fun formatDurationMs(ms: Long): String {
    if (ms <= 0L) return "0s"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m"
        minutes > 0L -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}

private val gamingDateTimeFormat = SimpleDateFormat("EEE, d MMM yyyy · HH:mm", Locale.getDefault())
private val gamingClockFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

/** "Mon, 5 Jan 2026 · 21:43" in the device locale/timezone. */
private fun formatDateTime(ms: Long): String =
    if (ms <= 0L) "N/A" else gamingDateTimeFormat.format(Date(ms))

/** "21:43:07" in the device locale/timezone. */
private fun formatClockTime(ms: Long): String =
    if (ms <= 0L) "N/A" else gamingClockFormat.format(Date(ms))
