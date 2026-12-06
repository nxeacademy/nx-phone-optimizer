package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.OptimizationEntity
import com.nx.optimizer.data.local.StorageScanEntity
import com.nx.optimizer.domain.usecases.GetOptimizationAdviceUseCase
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceSnapshot
import kotlinx.coroutines.flow.Flow

/**
 * Severity of one per-category finding, using the same thresholds as
 * [GetOptimizationAdviceUseCase] so the scanner's cards never disagree
 * with the shared recommendation rules.
 */
enum class FindingSeverity(val label: String) {
    OK("OK"),
    WATCH("Watch"),
    ATTENTION("Needs attention")
}

/** One category's finding: headline, detail lines and severity. */
data class CategoryFinding(
    val category: String,
    val headline: String,
    val detailLines: List<String>,
    val severity: FindingSeverity
) {
    /** Findings in [findings] grouped by severity — the scanner's summary counts. */
    companion object {
        fun countOf(findings: List<CategoryFinding>, severity: FindingSeverity): Int =
            findings.count { it.severity == severity }
    }
}

/** Change of one storage scan against the scan recorded before it. */
data class ScanDelta(
    val filesDelta: Int,
    val bytesDelta: Long,
    val largeFilesDelta: Int,
    /** Milliseconds between the two scans' timestamps. */
    val gapMs: Long
)

/**
 * ViewModel for the Optimization Scanner
 * ([com.nx.optimizer.presentation.screens.OptimizationScannerScreen]) and
 * the Optimization Results screen
 * ([com.nx.optimizer.presentation.screens.OptimizationResultsScreen]),
 * both in Optimize.kt.
 *
 * Extracted from Optimize.kt, mirroring DashboardViewModel /
 * BenchmarkViewModel: an [AndroidViewModel] that owns the findings
 * computation the scanner used to run as a file-private builder over the
 * live snapshot, the shared advice-rules call, and both recorded-history
 * flows plus every aggregate/delta the results screen computed inline in
 * its cards. Behaviour is identical:
 *
 *  - the live snapshot itself still comes from DashboardViewModel (the
 *    scanner screen already shared that VM); this VM only turns a
 *    snapshot into findings and advice, via [findingsFor] / [adviceFor];
 *  - finding thresholds mirror [GetOptimizationAdviceUseCase] exactly:
 *    RAM >85% attention / >70% watch, storage >90% / >80%, battery temp
 *    >42 °C, thermal status >= 3, battery <= 20% while not charging;
 *  - [history] is the newest 20 recorded cleanups and [scans] the newest
 *    10 recorded storage scans, both newest-first as the DAOs return
 *    them; every helper below preserves that ordering assumption, exactly
 *    as the results screen's inline code did.
 */
class OptimizeViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as NXOptimizerApp).repository

    private val adviceUseCase = GetOptimizationAdviceUseCase()

    // ------------------------------------------------------------------
    // Scanner: findings + advice from one live snapshot.
    // ------------------------------------------------------------------

    /**
     * Builds one finding per category from the SAME snapshot fields that
     * are fed to [GetOptimizationAdviceUseCase] (ramUsedPct,
     * storageUsedPct, batteryPct, batteryTempC, thermalStatus, charging,
     * healthScore). Every number comes from the live [DeviceSnapshot].
     * (Moved verbatim from Optimize.kt's file-private buildFindings.)
     */
    fun findingsFor(v: DeviceSnapshot): List<CategoryFinding> {
        val out = mutableListOf<CategoryFinding>()

        // ---- RAM ----
        val ramPct = v.ram.usedPct
        out += CategoryFinding(
            category = "RAM",
            headline = "${ramPct.toInt()}% used · ${Compat.formatBytes(v.ram.avail)} free of ${Compat.formatBytes(v.ram.total)}",
            detailLines = listOf(
                "Used: ${Compat.formatBytes(v.ram.used)}",
                "Available: ${Compat.formatBytes(v.ram.avail)}",
                when {
                    ramPct > 85 -> "Above the 85% high-pressure threshold in the shared advice rules — close unused apps yourself; NX never kills other apps' processes."
                    ramPct > 70 -> "Above the 70% elevated threshold — normal for heavy games, worth watching."
                    else -> "Below the 70% elevated threshold — no memory pressure concern right now."
                }
            ),
            severity = when {
                ramPct > 85 -> FindingSeverity.ATTENTION
                ramPct > 70 -> FindingSeverity.WATCH
                else -> FindingSeverity.OK
            }
        )

        // ---- Storage ----
        val stPct = v.storage.usedPct
        out += CategoryFinding(
            category = "Storage",
            headline = "${stPct.toInt()}% used · ${Compat.formatBytes(v.storage.free)} free of ${Compat.formatBytes(v.storage.total)}",
            detailLines = listOf(
                "Used: ${Compat.formatBytes(v.storage.used)}",
                "Free: ${Compat.formatBytes(v.storage.free)}",
                when {
                    stPct > 90 -> "Above the 90% critical threshold — review large files, duplicates and APKs in the File Cleaner."
                    stPct > 80 -> "Above the 80% filling-up threshold — a cleanup review is recommended soon."
                    else -> "Below the 80% filling-up threshold — space is healthy."
                }
            ),
            severity = when {
                stPct > 90 -> FindingSeverity.ATTENTION
                stPct > 80 -> FindingSeverity.WATCH
                else -> FindingSeverity.OK
            }
        )

        // ---- Thermal (battery temperature + Android thermal status) ----
        val temp = v.battery.tempC
        val tStatus = maxOf(0, v.thermalStatus)
        out += CategoryFinding(
            category = "Thermal",
            headline = "${String.format("%.1f°C", temp)} battery · Android status: ${Compat.thermalLabel(v.thermalStatus)}",
            detailLines = listOf(
                "Battery temperature: ${String.format("%.1f°C", temp)}",
                "Android thermal status: ${Compat.thermalLabel(v.thermalStatus)} ($tStatus)",
                when {
                    temp > 42 -> "Above the 42 °C hot threshold in the shared advice rules — expect thermal throttling; let the device cool."
                    tStatus >= 3 -> "Android reports severe thermal status — pause heavy workloads."
                    temp > 38 || tStatus >= 2 -> "Warm / moderate thermal state — heavy workloads will heat the device further."
                    else -> "Temperatures and thermal status are in the normal range."
                }
            ),
            severity = when {
                temp > 42 || tStatus >= 3 -> FindingSeverity.ATTENTION
                temp > 38 || tStatus >= 2 -> FindingSeverity.WATCH
                else -> FindingSeverity.OK
            }
        )

        // ---- Battery ----
        val pct = v.battery.pct
        out += CategoryFinding(
            category = "Battery",
            headline = "$pct% · ${v.battery.statusText}" + if (v.battery.charging) " (charging)" else "",
            detailLines = listOf(
                "Level: $pct%",
                "Status: ${v.battery.statusText}",
                "Voltage: ${v.battery.voltageMv} mV",
                "Temperature: ${String.format("%.1f°C", temp)}",
                when {
                    pct in 0..20 && !v.battery.charging -> "At or below the 20% low threshold in the shared advice rules — Battery Saver profile recommended."
                    pct in 21..35 && !v.battery.charging -> "Getting low — a charge soon will avoid a mid-session shutdown."
                    v.battery.charging -> "Charging now, so the low-battery rule does not apply."
                    else -> "Charge level is comfortable for current use."
                }
            ),
            severity = when {
                pct in 0..20 && !v.battery.charging -> FindingSeverity.ATTENTION
                pct in 21..35 && !v.battery.charging -> FindingSeverity.WATCH
                else -> FindingSeverity.OK
            }
        )
        return out
    }

    /** Shared-rule recommendations for one live snapshot. */
    fun adviceFor(v: DeviceSnapshot): List<String> = adviceUseCase.advice(
        GetOptimizationAdviceUseCase.Snapshot(
            ramUsedPct = v.ram.usedPct,
            storageUsedPct = v.storage.usedPct,
            batteryPct = v.battery.pct,
            batteryTempC = v.battery.tempC,
            thermalStatus = maxOf(0, v.thermalStatus),
            charging = v.battery.charging,
            healthScore = v.health
        )
    )

    // ------------------------------------------------------------------
    // Results: recorded cleanup history.
    // ------------------------------------------------------------------

    /** Newest 20 recorded cleanups, newest first. */
    val history: Flow<List<OptimizationEntity>> = repository.optimizations.recent(20)

    /** Newest 10 recorded storage scans, newest first. */
    val scans: Flow<List<StorageScanEntity>> = repository.storageScans.recent(10)

    /** Total bytes freed across a newest-first history list. */
    fun totalFreed(history: List<OptimizationEntity>): Long = history.sumOf { it.freedBytes }

    /** Mean freed bytes per run; the caller guards the empty list. */
    fun averageFreed(history: List<OptimizationEntity>): Long =
        if (history.isEmpty()) 0L else totalFreed(history) / history.size

    /** The run that freed the most, or null for an empty history. */
    fun largestRun(history: List<OptimizationEntity>): OptimizationEntity? =
        history.maxByOrNull { it.freedBytes }

    /** How many recorded runs freed nothing at all. */
    fun zeroRuns(history: List<OptimizationEntity>): Int = history.count { it.freedBytes == 0L }

    /** The newest recorded run, or null. */
    fun latestRun(history: List<OptimizationEntity>): OptimizationEntity? = history.firstOrNull()

    /** The oldest run in a newest-first history list, or null. */
    fun oldestRun(history: List<OptimizationEntity>): OptimizationEntity? = history.lastOrNull()

    /** Milliseconds spanned by a newest-first history (newest − oldest). */
    fun historySpanMs(history: List<OptimizationEntity>): Long =
        if (history.size > 1) history.first().timestamp - history.last().timestamp else 0L

    /** Mean gap between consecutive runs over a newest-first history. */
    fun averageGapMs(history: List<OptimizationEntity>): Long =
        if (history.size > 1) historySpanMs(history) / (history.size - 1) else 0L

    /**
     * The run recorded immediately before [run] in a newest-first history
     * (the next older row), or null when [run] is the oldest shown.
     */
    fun previousRun(
        history: List<OptimizationEntity>,
        run: OptimizationEntity
    ): OptimizationEntity? = history.getOrNull(history.indexOf(run) + 1)

    /** Cumulative freed bytes from [run] backwards through all older runs. */
    fun cumulativeFreed(history: List<OptimizationEntity>, run: OptimizationEntity): Long {
        val idx = history.indexOf(run)
        return if (idx < 0) 0L else history.subList(idx, history.size).sumOf { it.freedBytes }
    }

    /** [run]'s share (0–100) of the history's total freed bytes. */
    fun shareOfTotalPct(run: OptimizationEntity, totalFreed: Long): Double =
        if (totalFreed > 0) run.freedBytes * 100.0 / totalFreed else 0.0

    /** Signed freed-bytes delta of [run] against the previous (older) run. */
    fun freedDelta(run: OptimizationEntity, previous: OptimizationEntity): Long =
        run.freedBytes - previous.freedBytes

    /** Milliseconds between [run] and the previous (older) run. */
    fun gapAfterPreviousMs(run: OptimizationEntity, previous: OptimizationEntity): Long =
        run.timestamp - previous.timestamp

    // ------------------------------------------------------------------
    // Results: recorded storage scans.
    // ------------------------------------------------------------------

    /** Files scanned across all scans in a newest-first scans list. */
    fun scansFilesTotal(scans: List<StorageScanEntity>): Int = scans.sumOf { it.filesScanned }

    /** Bytes scanned across all scans in a scans list. */
    fun scansBytesTotal(scans: List<StorageScanEntity>): Long = scans.sumOf { it.totalBytes }

    /** Large files found across all scans in a scans list. */
    fun scansLargeTotal(scans: List<StorageScanEntity>): Int = scans.sumOf { it.largeFiles }

    /** Duplicate groups found across all scans in a scans list. */
    fun scansDuplicatesTotal(scans: List<StorageScanEntity>): Int =
        scans.sumOf { it.duplicateGroups }

    /**
     * The scan recorded immediately before [scan] in a newest-first scans
     * list (the next older row), or null for the oldest shown scan.
     */
    fun previousScan(
        scans: List<StorageScanEntity>,
        scan: StorageScanEntity
    ): StorageScanEntity? = scans.getOrNull(scans.indexOf(scan) + 1)

    /** [scan] compared with [previous]: file/byte/large deltas plus the gap. */
    fun scanDelta(scan: StorageScanEntity, previous: StorageScanEntity): ScanDelta = ScanDelta(
        filesDelta = scan.filesScanned - previous.filesScanned,
        bytesDelta = scan.totalBytes - previous.totalBytes,
        largeFilesDelta = scan.largeFiles - previous.largeFiles,
        gapMs = scan.timestamp - previous.timestamp
    )
}
