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
import kotlinx.coroutines.withContext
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
                        // Real-time wait + read OFF the composition frame clock: delay() inside
                        // withContext(Dispatchers.Default) uses the default executor, not the
                        // MonotonicFrameClock — under instrumentation the frame clock may never
                        // tick (frozen splash), and splash timing should not depend on frame
                        // pacing for real users either. Navigation itself stays on Main.
                        val onboarded = withContext(kotlinx.coroutines.Dispatchers.Default) {
                            delay(1200)
                            try { splashCtx.dataStore.data.first()[androidx.datastore.preferences.core.booleanPreferencesKey("onboarded")] ?: false } catch (e: Exception) { false }
                        }
                        // Launcher shortcuts pass nx_route (dashboard/games); honoured only for
                        // returning users — first run always goes through onboarding.
                        val shortcutRoute = (splashCtx as? android.app.Activity)?.intent?.getStringExtra("nx_route")
                        val dest = if (onboarded) (shortcutRoute ?: "dashboard") else "onboarding"
                        nav.navigate(dest) { popUpTo("splash") { inclusive = true } }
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
                composable("notifications") { NotificationsScreen() }
                composable("privacy") { PrivacyCenterScreen() }
                composable("settings") { SettingsScreen() }
                composable("about") { AboutScreen() }
                composable("hub") { HubScreen(open) }
            }
        }
    }
}
