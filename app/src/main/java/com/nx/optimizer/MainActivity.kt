package com.nx.optimizer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.presentation.screens.*
import com.nx.optimizer.presentation.theme.NXOptimizerTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NXOptimizerTheme { NxApp() } }
    }
}

private val TABS = listOf("dashboard" to "Home", "games" to "Games", "security" to "Security", "battery" to "Battery", "hub" to "All")

@Composable
fun NxApp() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    val open: (String) -> Unit = { route -> if (route != current) nav.navigate(route) }
    Scaffold(
        bottomBar = {
            if (current != "splash") NavigationBar {
                TABS.forEach { (route, label) ->
                    NavigationBarItem(selected = current == route, onClick = { open(route) }, label = { Text(label) },
                        icon = { Text(label.take(1)) })
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad)) {
            NavHost(navController = nav, startDestination = "splash") {
                composable("splash") {
                    LaunchedEffect(Unit) { delay(1200); nav.navigate("onboarding") { popUpTo("splash") { inclusive = true } } }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("NX PHONE OPTIMIZER", style = MaterialTheme.typography.headlineMedium)
                    }
                }
                composable("onboarding") {
                    SimpleModuleScreen("Welcome to NX", "Phase 1",
                        "A genuine, non-root device utility: real measurements only, no fake cleaning, no fake antivirus, no invented FPS. Data stays on your device.",
                        listOf("Real-time dashboard with measured CPU/RAM/storage/battery/thermal data",
                            "Safe, user-confirmed cleanup — preview before anything is deleted",
                            "Game Mode with per-game profiles and a floating assistant",
                            "Security audits that warn heuristically and never cry 'malware' without evidence",
                            "Tap 'All modules' in the bottom bar to explore all 26 screens"))
                }
                composable("permissions") { PermissionCenterScreen() }
                composable("dashboard") { DashboardScreen(open) }
                composable("opt_scan") {
                    SimpleModuleScreen("Optimization Scanner", "Phase 4",
                        "One-tap analysis of CPU, RAM pressure, storage, battery and thermal state, with recommendations computed by the native engine from real measurements.",
                        listOf("Storage analysis: see the Storage Manager for live totals",
                            "Large/duplicate file detection runs in the Storage phase with hash comparison",
                            "Cleanup is always preview-first and user-confirmed — nothing is silently deleted",
                            "NX never kills other apps' processes or promises RAM Android cannot give back"))
                }
                composable("opt_results") {
                    SimpleModuleScreen("Optimization Results", "Phase 4",
                        "Before/after reports appear here after a scan-and-clean run, and are stored in History (Room database).",
                        listOf("Open History from All Modules to see recorded metric snapshots"))
                }
                composable("games") { GamesScreen(open) }
                composable("game_profile") {
                    SimpleModuleScreen("Game Profile Editor", "Phase 5",
                        "Per-game profiles: Balanced, Performance, Battery Saver. Profiles adjust only what Android legitimately allows (shortcuts to DND, brightness, timeout) — no overclocking, no hidden system controls.",
                        listOf("Pick a game in the Game Library, then assign its profile here in the full Phase 5 build"))
                }
                composable("gaming_dash") { GamingDashboardScreen() }
                composable("overlay_settings") { OverlaySettingsScreen() }
                composable("security") { SecurityScreen(open) }
                composable("apk_inspector") { ApkInspectorScreen() }
                composable("perm_analyzer") { PermissionAnalyzerScreen() }
                composable("battery") { BatteryScreen() }
                composable("thermal") { ThermalScreen() }
                composable("storage") { StorageScreen() }
                composable("cleaner") {
                    SimpleModuleScreen("File Cleaner", "Phase 8",
                        "User-confirmed cleanup of files you can access: downloads, large files, duplicate files (hash-verified), and leftover APKs — always with a preview list and per-item selection before deletion.",
                        listOf("Nothing is deleted from this screen in the current pass",
                            "Protected app caches of other apps are never touched"))
                }
                composable("network") { NetworkScreen() }
                composable("device") { DeviceInfoScreen() }
                composable("benchmark") { BenchmarkScreen() }
                composable("analytics") {
                    SimpleModuleScreen("Analytics", "Phase 10",
                        "Historical charts for CPU, RAM, battery, thermal, storage, optimizations, gaming sessions and benchmarks — all from the local Room database. See History for the recorded data today.",
                        listOf("Charts render from real recorded snapshots, never sample data"))
                }
                composable("history") { HistoryScreen() }
                composable("notifications") {
                    SimpleModuleScreen("Notifications", "Phase 10",
                        "Charging-state and thermal-warning notifications. Android 13+ asks for the notification permission in-app before anything is posted; NX posts nothing without it.",
                        listOf("No marketing notifications, ever"))
                }
                composable("privacy") {
                    SimpleModuleScreen("Privacy Center", "Offline-first",
                        "Everything is stored locally on this device. No backend, no analytics, no telemetry, no account. Internet is used only when you run a network diagnostic.",
                        listOf("Export your reports from History/Benchmark at any time",
                            "Delete all local data any time from Settings (full data wipe ships with the Settings phase)",
                            "See PRIVACY.md in the project for the full policy"))
                }
                composable("settings") { SettingsScreen() }
                composable("about") {
                    SimpleModuleScreen("About", "NX Phone Optimizer 1.0.0",
                        "Package com.nx.optimizer · Version 1.0.0 · Android 8–16 (API 26–36) · Non-root. Kotlin + Jetpack Compose + C++17 native engine via JNI/CMake/NDK. Native engine: " +
                            (if (NativeBridge.available) NativeBridge.engineVersion() else "unavailable on this device"),
                        listOf("Tagline: UNLOCK YOUR DEVICE. OPTIMIZE YOUR EXPERIENCE."))
                }
                composable("hub") { HubScreen(open) }
            }
        }
    }
}
