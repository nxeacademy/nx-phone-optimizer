package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.NetworkTestEntity
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.DataUsage
import com.nx.optimizer.platform.NetworkStatsHelper
import com.nx.optimizer.platform.WifiDiagnostics
import com.nx.optimizer.platform.WifiInfo2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/**
 * One-shot snapshot of the active network's connectivity state — everything
 * the Network screen's first card renders, captured from ConnectivityManager
 * (active network, its capabilities and its link properties) in one pass.
 */
data class ConnectivitySnapshot(
    val connected: Boolean,
    /** "Wi-Fi" / "Mobile" / "Ethernet" / "Other" / "N/A" (no capabilities). */
    val transportLabel: String,
    val hasInternet: Boolean,
    val validated: Boolean,
    /** DNS server addresses joined for display, or null when unknown. */
    val dnsServers: String?,
    val interfaceName: String?,
    /** Reported downstream bandwidth cap in Kbps; only set with capabilities. */
    val downstreamKbps: Int?
)

/** One row of the per-app usage ranking: label + package + combined usage. */
data class AppUsageRow(
    val label: String,
    val packageName: String,
    val usage: DataUsage
) {
    /** This row's share (0–100) of a listed total; 0 when the total is 0. */
    fun sharePct(listedTotalBytes: Long): Double =
        if (listedTotalBytes > 0) usage.totalBytes * 100.0 / listedTotalBytes else 0.0
}

/**
 * ViewModel for Network Diagnostics
 * ([com.nx.optimizer.presentation.screens.NetworkScreen]) and its Wi-Fi,
 * latency-history and per-app-usage sections (all in Network.kt).
 *
 * Extracted from Network.kt, mirroring DashboardViewModel /
 * BenchmarkViewModel: an [AndroidViewModel] that owns the connectivity
 * snapshot the screen used to read from ConnectivityManager during
 * composition, the 5-second Wi-Fi polling loop, the user-triggered latency
 * test (socket timing + Room record) the card used to run in a
 * rememberCoroutineScope, and the NetworkStatsManager loads (device totals,
 * this app's totals and the per-app top-10 scan). Behaviour is identical:
 *
 *  - [connectivity] is read once at creation; the old card re-read the same
 *    system values on every recomposition, which in practice only happened
 *    when other state on the screen changed;
 *  - [wifi] refreshes every 5 s, the section's original cadence;
 *  - [runLatencyTest] times a TCP connect to 1.1.1.1:443 with a 5 s
 *    timeout, records a [NetworkTestEntity] either way, and exposes the
 *    same result text the card showed;
 *  - usage figures load once; without Usage Access nothing is queried and
 *    the sections keep showing their grant prompts, driven by
 *    [hasUsageAccess].
 */
class NetworkViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as NXOptimizerApp).repository

    // ------------------------------------------------------------------
    // Connectivity snapshot.
    // ------------------------------------------------------------------

    /** Active-network snapshot taken at creation. */
    var connectivity by mutableStateOf(readConnectivity(app))
        private set

    /** Re-reads the connectivity snapshot (the creation-time read, again). */
    fun refreshConnectivity() {
        connectivity = readConnectivity(getApplication())
    }

    private fun readConnectivity(context: Context): ConnectivitySnapshot {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val link = network?.let { cm.getLinkProperties(it) }
        return ConnectivitySnapshot(
            connected = network != null,
            transportLabel = when {
                caps == null -> "N/A"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Other"
            },
            hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            dnsServers = link?.dnsServers?.joinToString { it.hostAddress ?: "" },
            interfaceName = link?.interfaceName,
            downstreamKbps = caps?.linkDownstreamBandwidthKbps
        )
    }

    // ------------------------------------------------------------------
    // Wi-Fi diagnostics (polled every 5 s).
    // ------------------------------------------------------------------

    /** Latest Wi-Fi reading, or null when the active network is not Wi-Fi. */
    var wifi by mutableStateOf<WifiInfo2?>(WifiDiagnostics.current(app))
        private set

    /** True when Android redacts this SSID (blank or "<unknown ssid>"). */
    fun ssidRedacted(w: WifiInfo2): Boolean = w.ssid.isBlank() || w.ssid == "<unknown ssid>"

    /** True when Android redacts this BSSID (the fixed placeholder MAC). */
    fun bssidRedacted(w: WifiInfo2): Boolean = w.bssid == "02:00:00:00:00:00"

    /** "2.4 GHz band" / "5 GHz band" / "6 GHz band" for a frequency, or null. */
    fun bandLabel(frequencyMhz: Int): String? = when (frequencyMhz) {
        in 2400..2500 -> "2.4 GHz band"
        in 4900..5900 -> "5 GHz band"
        in 5925..7125 -> "6 GHz band"
        else -> null
    }

    /** Signal-quality word for an RSSI value (WifiDiagnostics thresholds). */
    fun signalQuality(w: WifiInfo2): String = WifiDiagnostics.signalQualityLabel(w.rssiDbm)

    // ------------------------------------------------------------------
    // Latency test: user-triggered action + recorded history.
    // ------------------------------------------------------------------

    /** Result text of the most recent test this session, or null before any. */
    var latencyText by mutableStateOf<String?>(null)
        private set

    /** True while a latency test is running. */
    var testing by mutableStateOf(false)
        private set

    /** Newest 5 recorded tests — the latency card's preview list. */
    val historyPreview: Flow<List<NetworkTestEntity>> = repository.networkTests.recent(5)

    /** Newest 20 recorded tests — the history section's full list. */
    val history: Flow<List<NetworkTestEntity>> = repository.networkTests.recent(20)

    /**
     * Times a TCP connection to 1.1.1.1:443 (5 s timeout) on IO, records
     * the outcome into Room and updates [latencyText] — the exact body the
     * card's button used to launch in its own coroutine scope.
     */
    fun runLatencyTest() {
        if (testing) return
        testing = true
        viewModelScope.launch {
            val (ms, ok) = withContext(Dispatchers.IO) {
                try {
                    val t0 = System.nanoTime()
                    Socket().use { it.connect(InetSocketAddress("1.1.1.1", 443), 5000) }
                    ((System.nanoTime() - t0) / 1_000_000) to true
                } catch (e: Exception) {
                    -1L to false
                }
            }
            latencyText = if (ok) "$ms ms to 1.1.1.1:443" else "Failed / offline"
            repository.networkTests.record(
                NetworkTestEntity(
                    timestamp = System.currentTimeMillis(),
                    target = "1.1.1.1:443",
                    latencyMs = ms,
                    success = ok
                )
            )
            testing = false
        }
    }

    /** Successful tests within a recorded history list. */
    fun succeeded(tests: List<NetworkTestEntity>): List<NetworkTestEntity> =
        tests.filter { it.success }

    /** Latencies (ms) of the successful tests in a history list. */
    fun latencies(tests: List<NetworkTestEntity>): List<Long> =
        succeeded(tests).map { it.latencyMs }

    /** Mean latency of the successful tests, truncated to whole ms. */
    fun averageLatencyMs(tests: List<NetworkTestEntity>): Long =
        latencies(tests).average().toLong()

    /** Best (lowest) recorded latency in a history list. */
    fun bestLatencyMs(tests: List<NetworkTestEntity>): Long = latencies(tests).min()

    /** Worst (highest) recorded latency in a history list. */
    fun worstLatencyMs(tests: List<NetworkTestEntity>): Long = latencies(tests).max()

    /**
     * Native standard deviation of the successful latencies, or null when
     * the engine is unavailable or returns too few values — the history
     * section only renders the row when this is non-null.
     */
    fun latencyStdDevMs(tests: List<NetworkTestEntity>): Double? {
        if (!NativeBridge.available) return null
        val stats = NativeBridge.aggregateStats(latencies(tests).map { it.toDouble() }.toDoubleArray())
        return if (stats.size >= 5) stats[3] else null
    }

    // ------------------------------------------------------------------
    // NetworkStatsManager usage: device totals + this app's totals.
    // ------------------------------------------------------------------

    /** Whether Usage Access (which NetworkStatsManager requires) is granted. */
    var hasUsageAccess by mutableStateOf(NetworkStatsHelper.hasNetworkStatsAccess(app))
        private set

    /** Whole-device usage for the current calendar month. */
    var deviceUsage by mutableStateOf<DataUsage>(DataUsage.UNAVAILABLE)
        private set

    /** This app's own usage for the current calendar month. */
    var ownUsage by mutableStateOf<DataUsage>(DataUsage.UNAVAILABLE)
        private set

    /**
     * Loads the device and own-app month totals once, when access is
     * granted — the two `remember { }` queries the totals card used to run.
     * Without access both stay [DataUsage.UNAVAILABLE] and the card shows
     * its grant prompt instead.
     */
    private fun loadUsage() {
        if (!hasUsageAccess) return
        val context: Context = getApplication()
        val (start, end) = NetworkStatsHelper.currentMonthRange()
        deviceUsage = NetworkStatsHelper.totalDeviceUsage(context, start, end)
        val ownUid = NetworkStatsHelper.uidForPackage(context, context.packageName)
        ownUsage = NetworkStatsHelper.totalUidUsage(context, ownUid, start, end)
    }

    // ------------------------------------------------------------------
    // Per-app usage ranking (top 10, current month).
    // ------------------------------------------------------------------

    /**
     * Top-10 rows, or null while the scan is still running — the section's
     * three display states (loading / failed / loaded) map to
     * [perAppFailed] and this list exactly as its local state did.
     */
    var perAppRows by mutableStateOf<List<AppUsageRow>?>(null)
        private set

    /** True when the platform refused the per-app query outright. */
    var perAppFailed by mutableStateOf(false)
        private set

    /** Combined bytes of the listed top-10 rows (share denominators). */
    val perAppListedTotalBytes: Long get() = perAppRows?.sumOf { it.usage.totalBytes } ?: 0L

    /**
     * Scans every installed package's combined Wi-Fi + mobile usage for
     * the current month on IO and keeps the 10 largest non-zero rows —
     * the scan the section used to launch from its LaunchedEffect. Only
     * runs with Usage Access; without it the section shows the grant
     * prompt and no scan is attempted.
     */
    private fun loadPerAppUsage() {
        if (!hasUsageAccess) return
        viewModelScope.launch {
            val context: Context = getApplication()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val (start, end) = NetworkStatsHelper.currentMonthRange()
                    val pm = context.packageManager
                    val found = ArrayList<AppUsageRow>()
                    for (ai in pm.getInstalledApplications(0)) {
                        val usage = NetworkStatsHelper.totalUidUsage(context, ai.uid, start, end)
                        if (usage.isAvailable && usage.totalBytes > 0) {
                            val label = runCatching { pm.getApplicationLabel(ai).toString() }
                                .getOrDefault(ai.packageName)
                            found.add(AppUsageRow(label, ai.packageName, usage))
                        }
                    }
                    found.sortedByDescending { it.usage.totalBytes }.take(10)
                }
            }
            result.onSuccess { perAppRows = it }.onFailure { perAppFailed = true }
        }
    }

    // ------------------------------------------------------------------
    // Startup. Declared last on purpose: Kotlin runs property
    // initializers and init blocks in textual order, and the loads below
    // read/write the mutableState delegates declared above (connectivity,
    // wifi, hasUsageAccess, deviceUsage, perAppRows…), so this block must
    // execute after every one of them has been initialized.
    // ------------------------------------------------------------------

    init {
        viewModelScope.launch {
            while (true) {
                delay(5000)
                wifi = WifiDiagnostics.current(getApplication())
            }
        }
        loadUsage()
        loadPerAppUsage()
    }
}
