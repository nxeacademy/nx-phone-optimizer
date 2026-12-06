package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.OptimizationEntity
import com.nx.optimizer.data.local.StorageScanEntity
import com.nx.optimizer.domain.ScannedFile
import com.nx.optimizer.domain.StorageScanner
import com.nx.optimizer.platform.Compat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lifecycle of one File Cleaner scan, as a state machine the UI renders:
 *
 *  - [Idle]     — no scan has run yet in this ViewModel's lifetime;
 *  - [Scanning] — a scan launched by [CleanerViewModel.runScan] is running;
 *  - [Done]     — the last scan finished; [CleanerViewModel.scanned] holds
 *                 its files (a delete updates that list in place, the state
 *                 stays [Done]);
 *  - [Error]    — the last scan threw; [message] is the exception's message
 *                 as the screen displayed it ("Scan failed: …").
 *
 * Duplicate verification and deletion are actions *on* a [Done] scan, not
 * states of their own — the pre-refactor screen modelled them the same
 * way (separate result text, no mode switch).
 */
sealed interface CleanerScanState {
    data object Idle : CleanerScanState
    data object Scanning : CleanerScanState
    data object Done : CleanerScanState
    data class Error(val message: String?) : CleanerScanState
}

/**
 * ViewModel for the File Cleaner
 * ([com.nx.optimizer.presentation.screens.CleanerScreen] in Storage.kt).
 *
 * Extracted from Storage.kt, mirroring DashboardViewModel /
 * BenchmarkViewModel: an [AndroidViewModel] that owns the scan state, the
 * scanned-file list, the selection set, the hash-verified duplicate
 * groups and every repository write the screen used to launch from its
 * own `rememberCoroutineScope()`. Behaviour is identical to the
 * pre-refactor screen:
 *
 *  - [runScan] scans the same three roots (external-files dir, internal
 *    files dir, cache dir) with [StorageScanner.scan] on Dispatchers.IO,
 *    clears the selection (verified duplicate groups are left as they
 *    were, as the screen left them), sets the "Scanned N files, X total." result
 *    text, and records a [StorageScanEntity] with duplicateGroups = 0
 *    (duplicates are only verified on demand, afterwards);
 *  - a scan failure sets the "Scan failed: …" result text and the
 *    [CleanerScanState.Error] state, and records nothing;
 *  - [verifyDuplicates] groups [scanned] by SHA-256 via
 *    [StorageScanner.duplicates] on Dispatchers.IO and pre-selects the
 *    extra copies (every group member after the first, kept, copy);
 *  - [toggleSelection] / the checkbox handler add and remove single
 *    paths from [selected];
 *  - [deleteSelected] deletes exactly the selected files on
 *    Dispatchers.IO, records an [OptimizationEntity] describing the
 *    user-confirmed deletion, sets the "Deleted N files, freed X."
 *    result text, and drops the deleted rows from [scanned];
 *  - every summary figure the screen rendered (totals, large/APK/zero
 *    counts, per-category detail, same-size duplicate suspicion) is a
 *    derived getter or function here over [scanned] / [selected], so the
 *    composable only formats and renders.
 *
 * The roots are read from the application context: `getExternalFilesDir`,
 * `filesDir` and `cacheDir` on the application context resolve to the
 * same per-app directories the screen read from the activity context.
 */
class CleanerViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as NXOptimizerApp).repository

    companion object {
        /** Files at or above this size count as "large" everywhere here. */
        const val LARGE_FILE_BYTES: Long = 50L * 1024 * 1024
    }

    // ------------------------------------------------------------------
    // Scan state.
    // ------------------------------------------------------------------

    /** Current [CleanerScanState]; see the state machine's documentation. */
    var scanState by mutableStateOf<CleanerScanState>(CleanerScanState.Idle)
        private set

    /** True while a scan is running — the screen's old `scanning` flag. */
    val scanning: Boolean get() = scanState == CleanerScanState.Scanning

    /** Files of the last completed scan, or null before the first scan. */
    var scanned by mutableStateOf<List<ScannedFile>?>(null)
        private set

    /** Paths currently ticked for deletion. */
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    /**
     * Latest human-readable outcome line ("Scanned …", "Scan failed: …",
     * "Deleted …"), or null before anything has happened. The screen
     * renders it verbatim in green under the scan button.
     */
    var result by mutableStateOf<String?>(null)
        private set

    /** SHA-256-verified duplicate groups of the current scan (may be empty). */
    var dupGroups by mutableStateOf<List<List<ScannedFile>>>(emptyList())

    /** Dry-run cleanup plan (domain/CleanerPlanner) over the current scan: review
     * categories with honest reasons; only hash-verified duplicate extra copies and
     * zero-byte files are default-selected. Recomputed when scan/duplicates change. */
    val cleanupPlan: com.nx.optimizer.domain.CleanerPlanner.CleanupPlan?
        get() = scanned?.let { com.nx.optimizer.domain.CleanerPlanner.plan(it, dupGroups) }
        private set

    /** True while [verifyDuplicates] is hashing on Dispatchers.IO. */
    var verifyingDuplicates by mutableStateOf(false)
        private set

    /** True while [deleteSelected] is deleting on Dispatchers.IO. */
    var deleting by mutableStateOf(false)
        private set

    // ------------------------------------------------------------------
    // Scan action.
    // ------------------------------------------------------------------

    /** The roots every scan covers, in the screen's original order. */
    private fun scanRoots(): List<File> {
        val context = getApplication<Application>()
        return listOfNotNull(
            context.getExternalFilesDir(null),
            context.filesDir,
            context.cacheDir
        )
    }

    /**
     * Runs a full scan of [scanRoots]. On success: [scanned] is set, the
     * selection and duplicate groups are cleared, the result text reports
     * the file count and total size, and the scan is recorded into the
     * storage-scan history. On failure: the state becomes
     * [CleanerScanState.Error] and the result text carries the failure,
     * with no history record — both exactly as the screen behaved.
     */
    fun runScan() {
        if (scanning) return
        scanState = CleanerScanState.Scanning
        viewModelScope.launch {
            val files = try {
                withContext(Dispatchers.IO) { StorageScanner.scan(scanRoots()) }
            } catch (e: Exception) {
                scanState = CleanerScanState.Error(e.message)
                result = "Scan failed: ${e.message}"
                return@launch
            }
            scanned = files
            selected = emptySet()
            scanState = CleanerScanState.Done
            result = "Scanned ${files.size} files, ${Compat.formatBytes(files.sumOf { it.sizeBytes })} total."
            repository.storageScans.record(
                StorageScanEntity(
                    timestamp = System.currentTimeMillis(),
                    filesScanned = files.size,
                    totalBytes = files.sumOf { it.sizeBytes },
                    largeFiles = files.count { it.sizeBytes >= LARGE_FILE_BYTES },
                    duplicateGroups = 0
                )
            )
        }
    }

    // ------------------------------------------------------------------
    // Selection actions.
    // ------------------------------------------------------------------

    /** Ticks ([checked] = true) or unticks one file path. */
    fun toggleSelection(path: String, checked: Boolean) {
        selected = if (checked) selected + path else selected - path
    }

    /** Unticks every file without touching the scan itself. */
    fun clearSelection() {
        selected = emptySet()
    }

    /** True when [path] is currently ticked. */
    fun isSelected(path: String): Boolean = path in selected

    // ------------------------------------------------------------------
    // Derived scan summary (all pure over scanned / selected).
    // ------------------------------------------------------------------

    /** Total size of the current scan's files; 0 before any scan. */
    val totalBytes: Long get() = scanned?.sumOf { it.sizeBytes } ?: 0L

    /** Files of the current scan at or above [LARGE_FILE_BYTES]. */
    val largeFiles: List<ScannedFile>
        get() = scanned?.filter { it.sizeBytes >= LARGE_FILE_BYTES } ?: emptyList()

    /** Combined size of [largeFiles]. */
    val largeFilesBytes: Long get() = largeFiles.sumOf { it.sizeBytes }

    /** APK-category files of the current scan. */
    val apkFiles: List<ScannedFile>
        get() = scanned?.filter { it.category == "APKs" } ?: emptyList()

    /** Combined size of [apkFiles]. */
    val apkFilesBytes: Long get() = apkFiles.sumOf { it.sizeBytes }

    /** Zero-byte files in the current scan. */
    val zeroByteCount: Int get() = scanned?.count { it.sizeBytes == 0L } ?: 0

    /** Combined size of the currently selected files. */
    val selectedBytes: Long
        get() = scanned?.filter { it.path in selected }?.sumOf { it.sizeBytes } ?: 0L

    /** Current scan grouped by category (insertion order of the scan). */
    val filesByCategory: Map<String, List<ScannedFile>>
        get() = scanned?.groupBy { it.category } ?: emptyMap()

    /**
     * Category groups sorted by combined size, largest first — the order
     * the "Category detail" card rendered.
     */
    val categoryGroupsBySize: List<Map.Entry<String, List<ScannedFile>>>
        get() = filesByCategory.entries
            .sortedByDescending { e -> e.value.sumOf { it.sizeBytes } }

    /** One category's share (0–100) of the current scan's total size. */
    fun categorySharePct(categoryBytes: Long): Double =
        if (totalBytes > 0) categoryBytes * 100.0 / totalBytes else 0.0

    /** How many files of one category list are currently selected. */
    fun categorySelectedCount(files: List<ScannedFile>): Int =
        files.count { it.path in selected }

    /** How many files of one category list are at or above the large threshold. */
    fun categoryLargeCount(files: List<ScannedFile>): Int =
        files.count { it.sizeBytes >= LARGE_FILE_BYTES }

    /**
     * Same-size groups with more than one member — the *suspected*
     * duplicates the summary shows before hash verification. Zero-byte
     * files are excluded, as the screen excluded them.
     */
    val possibleDuplicateGroups: Map<Long, List<ScannedFile>>
        get() = scanned
            ?.filter { it.sizeBytes > 0 }
            ?.groupBy { it.sizeBytes }
            ?.filterValues { it.size > 1 }
            ?: emptyMap()

    /**
     * Bytes the suspected duplicates may waste: for each same-size group,
     * one copy's size times the number of extra copies.
     */
    val suspectDuplicateBytes: Long
        get() = possibleDuplicateGroups.values
            .sumOf { group -> group.first().sizeBytes * (group.size - 1) }

    // ------------------------------------------------------------------
    // Duplicate verification.
    // ------------------------------------------------------------------

    /**
     * Hash-verifies duplicates of the current scan with
     * [StorageScanner.duplicates] on Dispatchers.IO, stores the groups in
     * [dupGroups], and pre-selects the extra copies of every group (the
     * first copy of each group is the keeper and stays unselected).
     * No-op before the first scan.
     */
    fun verifyDuplicates() {
        val files = scanned ?: return
        if (verifyingDuplicates) return
        verifyingDuplicates = true
        viewModelScope.launch {
            val groups = withContext(Dispatchers.IO) { StorageScanner.duplicates(files) }
            dupGroups = groups
            selected = selected + groups.flatMap { g -> g.drop(1).map { it.path } }
            verifyingDuplicates = false
        }
    }

    /** Extra copies across all verified duplicate groups. */
    val duplicateExtraCopies: Int get() = dupGroups.sumOf { g -> g.size - 1 }

    /** Bytes reclaimable by deleting every verified extra copy. */
    val duplicateReclaimableBytes: Long
        get() = dupGroups.sumOf { g -> g.first().sizeBytes * (g.size - 1) }

    // ------------------------------------------------------------------
    // Delete action.
    // ------------------------------------------------------------------

    /**
     * Deletes exactly the selected files of the current scan, on
     * Dispatchers.IO. Files that no longer exist or fail to delete are
     * skipped silently (and stay out of the freed total), as before.
     * Afterwards: an [OptimizationEntity] recording the user-confirmed
     * deletion is written, the result text reports the deleted count and
     * freed bytes, the deleted rows leave [scanned], and the selection is
     * cleared. (Verified duplicate groups are left untouched, as the
     * screen left them.) No-op with an empty selection.
     */
    fun deleteSelected() {
        val files = scanned ?: return
        if (selected.isEmpty() || deleting) return
        val toDelete = files.filter { it.path in selected }
        deleting = true
        viewModelScope.launch {
            var freed = 0L
            var deleted = 0
            withContext(Dispatchers.IO) {
                toDelete.forEach { sf ->
                    val f = File(sf.path)
                    if (f.exists() && f.delete()) {
                        freed += sf.sizeBytes
                        deleted++
                    }
                }
            }
            repository.optimizations.record(
                OptimizationEntity(
                    timestamp = System.currentTimeMillis(),
                    freedBytes = freed,
                    actions = "User-confirmed deletion of $deleted files from File Cleaner"
                )
            )
            result = "Deleted $deleted files, freed ${Compat.formatBytes(freed)}. " +
                "Recorded in optimization history."
            scanned = files.filter { it.path !in selected }
            selected = emptySet()
            deleting = false
        }
    }
}
