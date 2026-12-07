package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.StorageScanEntity
import com.nx.optimizer.domain.SafScanner
import com.nx.optimizer.domain.ScannedFile
import com.nx.optimizer.domain.StorageScanner
import com.nx.optimizer.platform.DeviceMetrics
import com.nx.optimizer.platform.StorageInfo
import com.nx.optimizer.platform.StorageVolumes
import com.nx.optimizer.platform.VolumeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One MediaStore media-type total: how many files Android indexes for the
 * type and their combined size in bytes.
 */
data class MediaTotal(
    val label: String,
    val count: Int,
    val bytes: Long
) {
    /** This type's share (0–100) of [totalBytes]; 0 when the total is 0. */
    fun sharePct(totalBytes: Long): Double =
        if (totalBytes > 0) bytes * 100.0 / totalBytes else 0.0

    /** Mean file size; only meaningful when [count] > 0. */
    val averageBytes: Long get() = if (count > 0) bytes / count else 0L
}

/**
 * ViewModel for the Storage Manager
 * ([com.nx.optimizer.presentation.screens.StorageScreen]) and its SAF
 * folder section ([com.nx.optimizer.presentation.screens.SafFolderSection]).
 *
 * Extracted from Storage.kt, mirroring DashboardViewModel /
 * BenchmarkViewModel: an [AndroidViewModel] that owns every one-shot read
 * the screen used to do in `remember { }` blocks and the SAF scan state
 * that used to be hoisted between the section and the screen by callback.
 * Behaviour is identical to the pre-refactor screen:
 *
 *  - [storage] is one [DeviceMetrics.storage] snapshot taken in [init];
 *  - [volumes] is one [StorageVolumes.list] pass (internal + removable);
 *  - [mediaTotals] queries MediaStore once for Images / Video / Audio
 *    counts and sizes, swallowing per-type failures into a 0/0 total, as
 *    the screen's inline `totals()` helper did;
 *  - [ownFiles] walks NX's own external-files directory once, largest
 *    first, capped at 20 entries;
 *  - [scanHistory] is the live flow of the newest 10 recorded storage
 *    scans (written by the File Cleaner and by SAF scans);
 *  - the SAF state ([safResult], [safScanning]) lives here instead of in
 *    the section composable: [onSafScanCompleted] stores the result,
 *    records it into the scan history exactly as the section did, and the
 *    screen's merged largest-files view and category detail read
 *    [lastSafScan] (the same value as [safResult]) from here.
 *
 * The folder-picker launcher itself stays in the composable — an
 * ActivityResultLauncher can only be registered from composition — but
 * everything that happens with the picked Uri (persisting the grant is
 * the launcher callback's one-liner; scanning, state and recording) is
 * driven through [startSafScan].
 */
class StorageViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as NXOptimizerApp).repository

    // ------------------------------------------------------------------
    // One-shot storage state, loaded once in init.
    // ------------------------------------------------------------------

    /** Primary-volume totals snapshot (used / free / total + used %). */
    var storage by mutableStateOf<StorageInfo>(DeviceMetrics.storage())
        private set

    /** Every storage volume Android exposes (internal + removable). */
    var volumes by mutableStateOf<List<VolumeInfo>>(emptyList())
        private set

    /** MediaStore totals for Images, Video and Audio, in that order. */
    var mediaTotals by mutableStateOf<List<MediaTotal>>(emptyList())
        private set

    /**
     * NX's own sandbox files (external-files directory), largest first,
     * capped at 20 — one half of the merged largest-files view.
     */
    var ownFiles by mutableStateOf<List<ScannedFile>>(emptyList())
        private set

    init {
        val context: Context = getApplication()
        storage = DeviceMetrics.storage()
        volumes = StorageVolumes.list(context)
        mediaTotals = loadMediaTotals(context)
        ownFiles = loadOwnFiles(context)
    }

    /** Re-reads the primary-volume snapshot AND the MediaStore totals (the
     * media reload matters after the user grants media access at runtime —
     * v1.1.0 never requested it, so the totals silently stayed at zero). */
    fun refreshStorage() {
        val context: Context = getApplication()
        storage = DeviceMetrics.storage()
        mediaTotals = loadMediaTotals(context)
    }

    /** Media access state for the Storage screen's permission card. */
    fun mediaPermissionsGranted(context: Context): Boolean =
        com.nx.optimizer.platform.PermissionRequirements.mediaPermissionsForSdk(android.os.Build.VERSION.SDK_INT)
            .any { androidx.core.content.ContextCompat.checkSelfPermission(context, it) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED }

    // ------------------------------------------------------------------
    // MediaStore totals.
    // ------------------------------------------------------------------

    /**
     * Counts and sizes for one MediaStore collection Uri. Any failure
     * (permission, provider error) yields 0 files / 0 bytes for that type
     * instead of failing the whole card — the screen's original contract.
     */
    private fun mediaTotalsFor(context: Context, uri: Uri): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        try {
            context.contentResolver.query(
                uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null
            )?.use { c ->
                val idx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                while (c.moveToNext()) {
                    count++
                    if (idx >= 0) bytes += c.getLong(idx)
                }
            }
        } catch (e: Exception) {
            // Scoped storage: an unreadable collection contributes nothing.
        }
        return count to bytes
    }

    /** Images / Video / Audio totals, in the screen's display order. */
    private fun loadMediaTotals(context: Context): List<MediaTotal> = listOf(
        "Images" to mediaTotalsFor(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
        "Video" to mediaTotalsFor(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
        "Audio" to mediaTotalsFor(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
    ).map { (label, pair) -> MediaTotal(label = label, count = pair.first, bytes = pair.second) }

    /** Combined byte total across all indexed media types. */
    val mediaTotalBytes: Long get() = mediaTotals.sumOf { it.bytes }

    /** Combined file count across all indexed media types. */
    val mediaTotalCount: Int get() = mediaTotals.sumOf { it.count }

    // ------------------------------------------------------------------
    // Own-sandbox files.
    // ------------------------------------------------------------------

    /**
     * Walks NX's external-files directory (when it exists) into
     * [ScannedFile] rows categorised by [StorageScanner.categoryOf],
     * largest first, capped at 20.
     */
    private fun loadOwnFiles(context: Context): List<ScannedFile> {
        val dir = context.getExternalFilesDir(null)
        return if (dir != null && dir.exists()) {
            dir.walkTopDown().filter { it.isFile }
                .map { f ->
                    ScannedFile(
                        f.absolutePath, f.name, f.length(),
                        StorageScanner.categoryOf(f.name)
                    )
                }
                .sortedByDescending { it.sizeBytes }.take(20).toList()
        } else {
            emptyList()
        }
    }

    // ------------------------------------------------------------------
    // Combined-volumes aggregates (shown when more than one volume exists).
    // ------------------------------------------------------------------

    /** Total capacity across every volume. */
    val allVolumesTotalBytes: Long get() = volumes.sumOf { it.totalBytes }

    /** Total free space across every volume. */
    val allVolumesFreeBytes: Long get() = volumes.sumOf { it.freeBytes }

    /** Total used space across every volume. */
    val allVolumesUsedBytes: Long get() = allVolumesTotalBytes - allVolumesFreeBytes

    // ------------------------------------------------------------------
    // SAF folder scan state.
    //
    // safResult is the section card's own result; lastSafScan is the name
    // the screen-level merged view used for the same value. Both are the
    // same state instance: onSafScanCompleted is the old onResult callback.
    // ------------------------------------------------------------------

    /** Latest SAF scan performed from this screen, or null before any scan. */
    var safResult by mutableStateOf<SafScanner.SafScanResult?>(null)
        private set

    /** True while a SAF scan launched via [startSafScan] is running. */
    var safScanning by mutableStateOf(false)
        private set

    /** Alias the Storage screen's merged view reads: the latest SAF scan. */
    val lastSafScan: SafScanner.SafScanResult? get() = safResult

    /**
     * Stores a completed SAF scan and records it into the persisted scan
     * history — the exact two things the section's launcher callback did
     * with the result (set state, then record a [StorageScanEntity] with
     * duplicateGroups = 0, since SAF scans do not hash for duplicates).
     */
    fun onSafScanCompleted(result: SafScanner.SafScanResult) {
        safResult = result
        safScanning = false
        viewModelScope.launch {
            repository.storageScans.record(
                StorageScanEntity(
                    timestamp = System.currentTimeMillis(),
                    filesScanned = result.files.size,
                    totalBytes = result.files.sumOf { it.sizeBytes },
                    largeFiles = result.files.count { it.sizeBytes >= 50L * 1024 * 1024 },
                    duplicateGroups = 0
                )
            )
        }
    }

    /**
     * Runs the SAF scan for an already-picked tree [uri] off the main
     * thread and routes the result through [onSafScanCompleted]. The
     * caller (the section's launcher callback) persists the read grant
     * before calling this, as it did before the refactor.
     */
    fun startSafScan(uri: Uri) {
        val context: Context = getApplication()
        safScanning = true
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { SafScanner.scan(context, uri) }
            onSafScanCompleted(result)
        }
    }

    /** Files of the latest SAF scan, or an empty list before any scan. */
    val safFiles: List<ScannedFile> get() = safResult?.files ?: emptyList()

    /** Total size of the latest SAF scan's files. */
    val safTotalBytes: Long get() = safFiles.sumOf { it.sizeBytes }

    /**
     * Category groups of the latest SAF scan, largest category first —
     * the grouping the screen's category-detail card rendered.
     */
    val safCategoryGroups: List<Map.Entry<String, List<ScannedFile>>>
        get() = safFiles.groupBy { it.category }.entries
            .sortedByDescending { e -> e.value.sumOf { it.sizeBytes } }

    // ------------------------------------------------------------------
    // Merged largest-files view: app sandbox + latest SAF scan.
    // ------------------------------------------------------------------

    /**
     * [ownFiles] tagged "App sandbox" merged with the latest SAF scan's
     * files tagged "Picked folder (SAF)", one size-sorted list — the
     * merge the screen computed in a `remember(ownFiles, lastSafScan)`.
     */
    val mergedLargest: List<Pair<ScannedFile, String>>
        get() = (ownFiles.map { it to "App sandbox" } +
            safFiles.map { it to "Picked folder (SAF)" })
            .sortedByDescending { it.first.sizeBytes }

    /** Combined size of every file in [mergedLargest]. */
    val mergedTotalBytes: Long get() = mergedLargest.sumOf { it.first.sizeBytes }

    // ------------------------------------------------------------------
    // Persisted scan history.
    // ------------------------------------------------------------------

    /** Newest 10 recorded storage scans, newest first. */
    val scanHistory: Flow<List<StorageScanEntity>> = repository.storageScans.recent(10)

    /** Files scanned across all scans in a history list. */
    fun historyFilesScanned(history: List<StorageScanEntity>): Int =
        history.sumOf { it.filesScanned }

    /** Bytes scanned across all scans in a history list. */
    fun historyTotalBytes(history: List<StorageScanEntity>): Long =
        history.sumOf { it.totalBytes }

    /** Large files found across all scans in a history list. */
    fun historyLargeFiles(history: List<StorageScanEntity>): Int =
        history.sumOf { it.largeFiles }

    /** Duplicate groups found across all scans in a history list. */
    fun historyDuplicateGroups(history: List<StorageScanEntity>): Int =
        history.sumOf { it.duplicateGroups }

    /**
     * The scan recorded immediately before [scan] in a newest-first
     * history list (the next older row), or null for the oldest shown
     * scan — used for the "change vs previous scan" line.
     */
    fun previousScan(
        history: List<StorageScanEntity>,
        scan: StorageScanEntity
    ): StorageScanEntity? = history.getOrNull(history.indexOf(scan) + 1)
}
