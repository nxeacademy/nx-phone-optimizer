package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nx.optimizer.nativecore.NativeBridge
import com.nx.optimizer.platform.DeviceMetrics
import com.nx.optimizer.platform.GlInfo
import com.nx.optimizer.platform.MeminfoSnapshot
import com.nx.optimizer.platform.ProcMeminfoParser
import com.nx.optimizer.platform.RamInfo
import com.nx.optimizer.platform.SensorCatalog
import com.nx.optimizer.platform.SensorCatalogReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Immutable snapshot of everything the Device Information card's first
 * block renders: build identity, CPU/ABI facts, total RAM, display
 * geometry, app/native version strings and the raw sensor enumeration the
 * card summarised (count + first names). Captured once from the
 * application context — none of these values can change while the app
 * runs, which is why the screen read them in `remember { }` blocks.
 */
data class DeviceInfoSnapshot(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val cpuCores: Int,
    val supportedAbis: String,
    /** Total RAM from ActivityManager (also exposed as [DeviceViewModel.ram]). */
    val ramTotalBytes: Long,
    val displayWidthPx: Int,
    val displayHeightPx: Int,
    val densityDpi: Int,
    val appVersionText: String,
    /** Native engine version string, or null when libnxengine is not loaded. */
    val nativeEngineVersion: String?,
    /** Names of every sensor SensorManager reports (TYPE_ALL). */
    val sensorNames: List<String>
) {
    /** How many sensors the device exposes in total. */
    val sensorCount: Int get() = sensorNames.size

    /** The first [limit] sensor names joined for the summary line. */
    fun sensorNamesPreview(limit: Int = 12): String = sensorNames.take(limit).joinToString()
}

/**
 * ViewModel for Device Information
 * ([com.nx.optimizer.presentation.screens.DeviceInfoScreen]) and its
 * memory-detail and sensors-summary cards (all in Device.kt).
 *
 * Extracted from Device.kt, mirroring DashboardViewModel /
 * BenchmarkViewModel: an [AndroidViewModel] that owns every one-shot
 * platform read the screen used to do in `remember { }` blocks, the
 * IO-dispatched GPU query its LaunchedEffect ran, and the /proc/meminfo
 * load/refresh state of the memory card. Behaviour is identical:
 *
 *  - [deviceInfo] is captured once at creation (build fields, display
 *    metrics, sensor names — all process-lifetime constants);
 *  - [gpu] is queried once on IO at creation, null until it lands, exactly
 *    the state the card's `gpu` state started in;
 *  - [meminfo] starts null ("Reading /proc/meminfo…"), is parsed from the
 *    real file on IO, and [refreshMeminfo] re-reads it — the card's
 *    refresh-tick LaunchedEffect, as an action;
 *  - [sensorReport] is one [SensorCatalog.catalog] pass at creation.
 */
class DeviceViewModel(app: Application) : AndroidViewModel(app) {

    // ------------------------------------------------------------------
    // One-shot device snapshot, loaded once in init.
    // ------------------------------------------------------------------

    /** RAM totals from ActivityManager at creation. */
    var ram by mutableStateOf<RamInfo>(DeviceMetrics.ram(app))
        private set

    /** Build / display / sensor-name snapshot at creation. */
    var deviceInfo by mutableStateOf<DeviceInfoSnapshot>(loadDeviceInfo(app))
        private set

    private fun loadDeviceInfo(context: Context): DeviceInfoSnapshot {
        val dm = context.resources.displayMetrics
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensors = try {
            sm.getSensorList(Sensor.TYPE_ALL)
        } catch (e: Exception) {
            emptyList()
        }
        return DeviceInfoSnapshot(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            androidRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            supportedAbis = Build.SUPPORTED_ABIS.joinToString(),
            ramTotalBytes = ram.total,
            displayWidthPx = dm.widthPixels,
            displayHeightPx = dm.heightPixels,
            densityDpi = dm.densityDpi,
            appVersionText = "1.0.0 (com.nx.optimizer)",
            nativeEngineVersion = if (NativeBridge.available) NativeBridge.engineVersion() else null,
            sensorNames = sensors.map { it.name }
        )
    }

    // ------------------------------------------------------------------
    // GPU info (queried once, asynchronously).
    // ------------------------------------------------------------------

    /**
     * (renderer, vendor) from the one-shot GL query, or null while the
     * query is in flight / when it fails — the card renders both cases
     * from this single state, as it did from its local `gpu` state.
     */
    var gpu by mutableStateOf<Pair<String, String>?>(null)
        private set

    private fun loadGpu() {
        viewModelScope.launch {
            gpu = withContext(Dispatchers.IO) { GlInfo.query() }
        }
    }

    /** GPU renderer string for display; the querying/unknown placeholder otherwise. */
    val gpuRendererText: String get() = gpu?.first ?: "Querying / N/A"

    /** GPU vendor string for display; blank vendors render as "N/A" too. */
    val gpuVendorText: String get() = gpu?.second?.ifBlank { "N/A" } ?: "N/A"

    // ------------------------------------------------------------------
    // /proc/meminfo state (MemoryDetailCard).
    // ------------------------------------------------------------------

    /**
     * Latest parsed meminfo snapshot, or null while a read is in flight
     * (including before the first one lands). A failed read also leaves
     * this null, which the card renders as its unavailable message when
     * the previous snapshot was unusable — the original getOrNull()
     * contract.
     */
    var meminfo by mutableStateOf<MeminfoSnapshot?>(null)
        private set

    /**
     * Re-reads and re-parses /proc/meminfo on IO. Called once from [init]
     * (the card's first LaunchedEffect pass) and again from the card's
     * Refresh button (its refresh-tick increment).
     */
    fun refreshMeminfo() {
        viewModelScope.launch {
            meminfo = withContext(Dispatchers.IO) {
                runCatching { ProcMeminfoParser.parse(File("/proc/meminfo").readText()) }
                    .getOrNull()
            }
        }
    }

    /** True when a parsed snapshot actually carries a MemTotal figure. */
    val meminfoUsable: Boolean get() = (meminfo?.memTotalKb ?: -1L) >= 0L

    // ------------------------------------------------------------------
    // Sensor catalog (SensorsSummaryCard), loaded once.
    // ------------------------------------------------------------------

    /** Full [SensorCatalog] report captured at creation. */
    var sensorReport by mutableStateOf<SensorCatalogReport>(SensorCatalog.catalog(app))
        private set

    /** Re-runs the catalog pass (the creation-time read, again). */
    fun refreshSensorReport() {
        sensorReport = SensorCatalog.catalog(getApplication())
    }

    // ------------------------------------------------------------------
    // Startup. Declared last on purpose: Kotlin runs property
    // initializers and init blocks in textual order, and the two loads
    // below write the gpu / meminfo delegates declared above, so this
    // block must execute after they have been initialized.
    // ------------------------------------------------------------------

    init {
        loadGpu()
        refreshMeminfo()
    }
}
