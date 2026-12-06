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
import com.nx.optimizer.platform.MeminfoSnapshot
import com.nx.optimizer.platform.ProcMeminfoParser
import com.nx.optimizer.platform.SensorCatalog
import com.nx.optimizer.platform.SensorCategory
import com.nx.optimizer.platform.DeviceSnapshot
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.viewmodels.DeviceViewModel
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
fun DeviceInfoScreen(vm: DeviceViewModel = viewModel()) {
    val info = vm.deviceInfo
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Device Information") }
        item { NxCard {
            MetricRow("Manufacturer", info.manufacturer); MetricRow("Model", info.model)
            MetricRow("Android", "${info.androidRelease} (API ${info.sdkInt})")
            MetricRow("CPU cores", info.cpuCores.toString())
            MetricRow("Supported ABIs", info.supportedAbis)
            MetricRow("RAM total", Compat.formatBytes(info.ramTotalBytes))
            MetricRow("Display", "${info.displayWidthPx} × ${info.displayHeightPx} @ ${info.densityDpi} dpi")
            MetricRow("App version", info.appVersionText)
            MetricRow("Native engine", info.nativeEngineVersion ?: "Unavailable")
            MetricRow("Sensors detected", info.sensorCount.toString())
            Text(info.sensorNamesPreview(), style = MaterialTheme.typography.bodySmall, color = NxMuted)
            MetricRow("GPU renderer", vm.gpuRendererText)
            MetricRow("GPU vendor", vm.gpuVendorText)
        } }
        item { MemoryDetailCard() }
        item { OwnProcessMemoryCard() }
        item { SensorsSummaryCard() }
    }
}


/**
 * Kernel memory detail read straight from /proc/meminfo: the file content
 * is read by the DeviceViewModel with [File] (the same pattern as
 * ProcStatParser.readProcStat) and handed to the pure platform parser
 * [ProcMeminfoParser], whose typed snapshot drives every row. Fields the
 * kernel did not report parse as -1 and render as "N/A" — never estimated.
 * The read happens on the IO dispatcher and re-runs when the user taps
 * Refresh, because meminfo values change constantly as apps run.
 */
@Composable
fun MemoryDetailCard(vm: DeviceViewModel = viewModel()) {
    val snap = vm.meminfo
    NxCard {
        Text("Memory detail (/proc/meminfo)", fontWeight = FontWeight.SemiBold)
        val s = snap
        when {
            s == null -> Text(
                "Reading /proc/meminfo…",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
            s.memTotalKb < 0 -> Text(
                "/proc/meminfo could not be read on this device — kernel memory detail is " +
                    "unavailable here rather than estimated.",
                style = MaterialTheme.typography.bodyMedium, color = NxMuted
            )
            else -> {
                fun kb(v: Long): String = if (v >= 0) Compat.formatBytes(v * 1024) else "N/A"
                MetricRow("MemTotal", kb(s.memTotalKb))
                MetricRow("MemAvailable", kb(s.memAvailableKb))
                MetricRow("MemFree", kb(s.memFreeKb))
                MetricRow(
                    "Used (total − available)",
                    if (s.memUsedKb >= 0) "${kb(s.memUsedKb)} (${String.format("%.1f", s.memUsedPct)}%)" else "N/A",
                    NxAmber
                )
                MetricRow(
                    "Memory pressure", s.pressureLabel(),
                    when (s.pressureLabel()) {
                        "Comfortable" -> NxGreen
                        "Moderate" -> NxCyan
                        "High" -> NxAmber
                        else -> NxRed
                    }
                )
                MetricRow("Cached", kb(s.cachedKb))
                MetricRow("Buffers", kb(s.buffersKb))
                MetricRow("Reclaimable cache (cached + buffers + slab)", kb(s.reclaimableCacheKb), NxCyan)
                MetricRow("Anonymous pages", kb(s.anonPagesKb))
                MetricRow("Active / inactive", "${kb(s.activeKb)} / ${kb(s.inactiveKb)}")
                MetricRow("Active anon / file", "${kb(s.activeAnonKb)} / ${kb(s.activeFileKb)}")
                MetricRow("Inactive anon / file", "${kb(s.inactiveAnonKb)} / ${kb(s.inactiveFileKb)}")
                MetricRow("Slab (reclaimable / unreclaimable)", "${kb(s.sReclaimableKb)} / ${kb(s.sUnreclaimKb)}")
                MetricRow("Shmem", kb(s.shmemKb))
                MetricRow("Mapped", kb(s.mappedKb))
                MetricRow("Page tables", kb(s.pageTablesKb))
                MetricRow("Kernel stack", kb(s.kernelStackKb))
                MetricRow("Dirty / writeback", "${kb(s.dirtyKb)} / ${kb(s.writebackKb)}")
                if (s.swapTotalKb > 0) {
                    MetricRow("Swap total", kb(s.swapTotalKb))
                    MetricRow(
                        "Swap used",
                        if (s.swapUsedKb >= 0) "${kb(s.swapUsedKb)} (${String.format("%.1f", s.swapUsedPct)}%)" else "N/A",
                        NxAmber
                    )
                } else {
                    MetricRow("Swap", "None configured (SwapTotal is 0)")
                }
                if (s.cmaTotalKb > 0) {
                    MetricRow("CMA total / free", "${kb(s.cmaTotalKb)} / ${kb(s.cmaFreeKb)}")
                }
                MetricRow("Fields reported by kernel", s.rawKbOrCount.size.toString())
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { vm.refreshMeminfo() }, Modifier.fillMaxWidth()) { Text("Refresh memory detail") }
        Text(
            "Read directly from the kernel's /proc/meminfo when this card loaded or Refresh was " +
                "tapped. \"Used\" follows the kernel's own MemAvailable accounting, so it differs " +
                "from a naive total − free figure: cache the kernel can reclaim is not counted as used.",
            style = MaterialTheme.typography.bodySmall, color = NxMuted
        )
    }
}

/**
 * Sensors summary built on the platform [SensorCatalog]: total count from
 * SensorManager's TYPE_ALL list (the same count the card above shows),
 * per-category counts, wake-up sensor count, and a presence check for each
 * standard sensor type via getDefaultSensor. The existing GPU / sensor-name
 * section above stays untouched; this card is the structured summary.
 * "Combined quoted power" sums each sensor's own datasheet current draw —
 * it is labelled as such and is not a live power measurement.
 */
@Composable
fun SensorsSummaryCard(vm: DeviceViewModel = viewModel()) {
    val report = vm.sensorReport
    NxCard {
        Text("Sensors summary", fontWeight = FontWeight.SemiBold)
        MetricRow("Total sensors (SensorManager)", report.totalCount.toString())
        MetricRow("Wake-up sensors", report.wakeUpCount.toString())
        MetricRow("Combined quoted power", String.format("%.2f mA", report.totalQuotedPowerMa), NxCyan)
        SensorCategory.values().forEach { cat ->
            MetricRow(
                "${cat.name.lowercase().replaceFirstChar { it.uppercase() }} sensors",
                (report.byCategory[cat] ?: 0).toString()
            )
        }
        Spacer(Modifier.height(4.dp))
        Text("Key sensors", fontWeight = FontWeight.SemiBold)
        report.defaultPresence.forEach { (label, present) ->
            MetricRow(label, if (present) "Present" else "Absent", if (present) NxGreen else NxRed)
        }
        Text(
            "Presence is checked with SensorManager.getDefaultSensor for each standard type — " +
                "\"Absent\" means this device exposes no default sensor of that type. Quoted power " +
                "is the sum of the sensors' own datasheet figures, not a live measurement.",
            style = MaterialTheme.typography.bodySmall, color = NxMuted
        )
    }
}

/** NX's OWN process memory from /proc/self (platform/ProcessMemory) — the only
 * process memory Android lets an app read without special access. */
@Composable
fun OwnProcessMemoryCard() {
    var tick by remember { mutableIntStateOf(0) }
    val status = remember(tick) { com.nx.optimizer.platform.ProcessMemory.readSelfStatus() }
    val statm = remember(tick) { com.nx.optimizer.platform.ProcessMemory.readSelfStatm() }
    NxCard {
        Text("NX's own memory (this process)", fontWeight = FontWeight.SemiBold)
        if (status == null) {
            Text("/proc/self is not readable on this device.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } else {
            MetricRow("Resident (RSS)", if (status.vmRssKb >= 0) Compat.formatBytes(status.rssBytes) else "N/A", NxCyan)
            MetricRow("Virtual size", if (status.vmSizeKb >= 0) Compat.formatBytes(status.sizeBytes) else "N/A")
            MetricRow("Peak virtual", if (status.vmPeakKb >= 0) Compat.formatBytes(status.vmPeakKb * 1024) else "N/A")
            MetricRow("Heap+data (VmData)", if (status.vmDataKb >= 0) Compat.formatBytes(status.vmDataKb * 1024) else "N/A")
            MetricRow("Libraries (VmLib)", if (status.vmLibKb >= 0) Compat.formatBytes(status.vmLibKb * 1024) else "N/A")
            MetricRow("Swap used by NX", if (status.vmSwapKb >= 0) Compat.formatBytes(status.vmSwapKb * 1024) else "N/A")
            MetricRow("Threads", if (status.threads >= 0) status.threads.toString() else "N/A")
            statm["shared"]?.let { MetricRow("Shared pages", Compat.formatBytes(it)) }
            Text("Android does not expose other apps' memory to NX — this card is deliberately NX-only.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Button(onClick = { tick++ }, Modifier.fillMaxWidth()) { Text("Refresh") }
        }
    }
}
