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
import com.nx.optimizer.data.dataStore
import com.nx.optimizer.nativecore.NativeBridge
import kotlinx.coroutines.flow.first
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
                    val splashCtx = androidx.compose.ui.platform.LocalContext.current
                    LaunchedEffect(Unit) {
                        delay(1200)
                        val onboarded = try { splashCtx.dataStore.data.first()[androidx.datastore.preferences.core.booleanPreferencesKey("onboarded")] ?: false } catch (e: Exception) { false }
                        nav.navigate(if (onboarded) "dashboard" else "onboarding") { popUpTo("splash") { inclusive = true } }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("NX PHONE OPTIMIZER", style = MaterialTheme.typography.headlineMedium)
                    }
                }
                composable("onboarding") { OnboardingScreen(open) }
                composable("permissions") { PermissionCenterScreen() }
                composable("dashboard") { DashboardScreen(open) }
                composable("opt_scan") { OptimizationScannerScreen(open) }
                composable("opt_results") { OptimizationResultsScreen() }
                composable("games") { GamesScreen(open) }
                composable("game_profile") { GameProfileEditorScreen() }
                composable("gaming_dash") { GamingDashboardScreen() }
                composable("overlay_settings") { OverlaySettingsScreen() }
                composable("security") { SecurityScreen(open) }
                composable("apk_inspector") { ApkInspectorScreen() }
                composable("perm_analyzer") { PermissionAnalyzerScreen() }
                composable("battery") { BatteryScreen() }
                composable("thermal") { ThermalScreen() }
                composable("storage") { StorageScreen() }
                composable("cleaner") { CleanerScreen() }
                composable("network") { NetworkScreen() }
                composable("device") { DeviceInfoScreen() }
                composable("benchmark") { BenchmarkScreen() }
                composable("analytics") { AnalyticsScreen() }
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
