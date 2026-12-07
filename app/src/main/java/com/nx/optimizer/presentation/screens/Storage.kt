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
import com.nx.optimizer.platform.DeviceSnapshot
import com.nx.optimizer.presentation.components.*
import com.nx.optimizer.presentation.viewmodels.CleanerViewModel
import com.nx.optimizer.presentation.viewmodels.StorageViewModel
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
fun StorageScreen(vm: StorageViewModel = viewModel()) {
    // Media access (v1.1.1 correction): MediaStore totals need a runtime media
    // permission; without it they read as zero, which looked like a dead
    // feature on real phones. The card below requests it and reloads on grant.
    val mediaCtx = LocalContext.current
    var mediaGranted by remember { mutableStateOf(vm.mediaPermissionsGranted(mediaCtx)) }
    val mediaLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        mediaGranted = vm.mediaPermissionsGranted(mediaCtx)
        if (mediaGranted) vm.refreshStorage()
    }
    // All one-shot reads (primary totals, volumes, media totals, sandbox
    // files), the SAF scan state and the scan-history flow now live in
    // StorageViewModel; this composable only renders the VM's state.
    val st = vm.storage
    val ctx = LocalContext.current
    // Every storage volume Android exposes (internal + removable), read once by the VM.
    val volumes = vm.volumes
    // Persisted scan history, written by the File Cleaner and the SAF folder scan below.
    val scanHistory by vm.scanHistory.collectAsState(initial = emptyList())
    // Latest SAF folder scan performed on THIS screen (held by the VM, fed by
    // SafFolderSection below) so the category detail and the merged
    // largest-files view below can use the real scan result.
    val lastSafScan = vm.lastSafScan
    val ownFiles: List<com.nx.optimizer.domain.ScannedFile> = vm.ownFiles
    // Merged largest-files view data: app sandbox files + the latest SAF scan on this
    // screen, one size-sorted list, merged by the VM.
    val mergedLargest: List<Pair<com.nx.optimizer.domain.ScannedFile, String>> = vm.mergedLargest
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Storage Manager") }
        if (!mediaGranted) item { NxCard {
            Text("Media access needed for photo/video/audio totals", fontWeight = FontWeight.SemiBold)
            Text("Android requires your permission before NX can count media files via MediaStore. Without it, the media totals below honestly show zero — nothing else on this screen is affected.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { mediaLauncher.launch(com.nx.optimizer.platform.PermissionRequirements.mediaPermissionsForSdk(android.os.Build.VERSION.SDK_INT).toTypedArray()) }, Modifier.fillMaxWidth()) { Text("Grant media access") }
        } }
        item { NxCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricRing("Used", "${st.usedPct.toInt()}%", (st.usedPct / 100).toFloat(), NxCyan)
            Column { MetricRow("Total", Compat.formatBytes(st.total)); MetricRow("Used", Compat.formatBytes(st.used)); MetricRow("Free", Compat.formatBytes(st.free)) }
        } } }
        item { Text("Storage volumes", fontWeight = FontWeight.SemiBold) }
        items(volumes) { vol ->
            NxCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(vol.description, fontWeight = FontWeight.SemiBold)
                    Text(if (vol.isPrimary) "Primary" else "Removable", style = MaterialTheme.typography.bodySmall,
                        color = if (vol.isPrimary) NxCyan else NxAmber)
                }
                Text(vol.path, style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (vol.usedPct / 100.0).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = when {
                        vol.usedPct >= 90.0 -> NxRed
                        vol.usedPct >= 75.0 -> NxAmber
                        else -> NxGreen
                    },
                )
                Spacer(Modifier.height(6.dp))
                MetricRow("Used", "${Compat.formatBytes(vol.usedBytes)} (${String.format("%.1f%%", vol.usedPct)})")
                MetricRow("Free", Compat.formatBytes(vol.freeBytes))
                MetricRow("Total", Compat.formatBytes(vol.totalBytes))
                if (vol.usedPct >= 90.0) Text("This volume is almost full — Android and apps may fail to save data on it.",
                    style = MaterialTheme.typography.bodySmall, color = NxRed)
                else if (vol.usedPct >= 75.0) Text("This volume is filling up — a cleanup review is recommended soon.",
                    style = MaterialTheme.typography.bodySmall, color = NxAmber)
            }
        }
        if (volumes.size > 1) item {
            val totalAll = vm.allVolumesTotalBytes
            val freeAll = vm.allVolumesFreeBytes
            NxCard {
                Text("All volumes combined", fontWeight = FontWeight.SemiBold)
                MetricRow("Volumes", volumes.size.toString())
                MetricRow("Total capacity", Compat.formatBytes(totalAll))
                MetricRow("Total free", Compat.formatBytes(freeAll))
                MetricRow("Total used", Compat.formatBytes(totalAll - freeAll))
            }
        }
        item { NxCard {
            Text("Media library totals (MediaStore)", fontWeight = FontWeight.SemiBold)
            val media = vm.mediaTotals
            val mediaTotalBytes = vm.mediaTotalBytes
            val mediaTotalCount = vm.mediaTotalCount
            media.forEach { total ->
                val label = total.label
                val count = total.count
                val bytes = total.bytes
                MetricRow("$label (${count} files)", Compat.formatBytes(bytes))
                if (count > 0) {
                    val share = total.sharePct(mediaTotalBytes)
                    Text("   ${String.format("%.1f%%", share)} of indexed media · average ${Compat.formatBytes(total.averageBytes)} per file",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            }
            if (mediaTotalCount > 0) MetricRow("All indexed media (${mediaTotalCount} files)", Compat.formatBytes(mediaTotalBytes), NxCyan)
            if (mediaTotalBytes > 0) {
                Spacer(Modifier.height(8.dp))
                com.nx.optimizer.presentation.charts.DonutChart(
                    segments = listOf(
                        com.nx.optimizer.presentation.charts.DonutSegment("Images", media.firstOrNull { it.label == "Images" }?.bytes?.toFloat() ?: 0f, NxCyan),
                        com.nx.optimizer.presentation.charts.DonutSegment("Video", media.firstOrNull { it.label == "Video" }?.bytes?.toFloat() ?: 0f, NxGreen),
                        com.nx.optimizer.presentation.charts.DonutSegment("Audio", media.firstOrNull { it.label == "Audio" }?.bytes?.toFloat() ?: 0f, NxAmber)
                    ),
                    centerLabel = "Indexed media",
                    centerValue = Compat.formatBytes(mediaTotalBytes)
                )
            }
            Text("Totals cover media Android exposes to NX under scoped storage; on Android 13+ full-library totals need the media permissions, which NX requests only if you use media features.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
        item { SafFolderSection(vm = vm) }
        // ---- Merged largest-files view: app sandbox + latest SAF scan on this screen ----
        val safFiles = lastSafScan?.files ?: emptyList()
        item { Text("Largest files (${if (safFiles.isEmpty()) "app sandbox" else "sandbox + picked folder, merged"})", fontWeight = FontWeight.SemiBold) }
        if (mergedLargest.isEmpty()) item { Text("No files yet in the app sandbox, and no folder scanned yet.", color = NxMuted) }
        if (mergedLargest.isNotEmpty()) item { NxCard {
            MetricRow("Files compared", mergedLargest.size.toString())
            MetricRow("From app sandbox", ownFiles.size.toString())
            MetricRow("From picked folder", safFiles.size.toString())
            MetricRow("Combined size", Compat.formatBytes(vm.mergedTotalBytes))
            val biggest = mergedLargest.first().first
            MetricRow("Single largest", "${biggest.name} · ${Compat.formatBytes(biggest.sizeBytes)}", NxAmber)
        } }
        items(mergedLargest.take(15)) { (f, source) ->
            NxCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name, fontWeight = FontWeight.SemiBold)
                        Text("${f.category} · $source", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                        Text(f.path, style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    }
                    Text(Compat.formatBytes(f.sizeBytes), color = if (f.sizeBytes >= 50L * 1024 * 1024) NxAmber else NxGreen)
                }
            }
        }
        if (mergedLargest.size > 15) item { Text("Showing the 15 largest of ${mergedLargest.size} known files.", color = NxMuted, style = MaterialTheme.typography.bodySmall) }
        // ---- Category detail of the latest SAF scan on this screen ----
        val saf = lastSafScan
        if (saf != null && saf.files.isNotEmpty()) {
            val safTotal = vm.safTotalBytes
            item { Text("Picked-folder scan — category detail", fontWeight = FontWeight.SemiBold) }
            item { NxCard {
                Text("${saf.files.size} files · ${Compat.formatBytes(safTotal)} · ${saf.skipped} entries skipped (inaccessible)",
                    style = MaterialTheme.typography.bodySmall, color = NxGreen)
                Spacer(Modifier.height(6.dp))
                vm.safCategoryGroups
                    .forEach { (cat, list) ->
                        val bytes = list.sumOf { it.sizeBytes }
                        val share = if (safTotal > 0) bytes * 100.0 / safTotal else 0.0
                        MetricRow("$cat (${list.size} files)", "${Compat.formatBytes(bytes)} · ${String.format("%.1f%%", share)}")
                        val largest = list.maxByOrNull { it.sizeBytes }
                        if (largest != null) Text("   Largest: ${largest.name} · ${Compat.formatBytes(largest.sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall, color = NxMuted)
                        val largeCount = list.count { it.sizeBytes >= 50L * 1024 * 1024 }
                        if (largeCount > 0) Text("   $largeCount file(s) of 50 MB or more in this category",
                            style = MaterialTheme.typography.bodySmall, color = NxAmber)
                    }
            } }
        }
        // ---- Persisted scan history (File Cleaner + SAF scans record here) ----
        item { Text("Scan history", fontWeight = FontWeight.SemiBold) }
        if (scanHistory.isEmpty()) {
            item { Text("No scans recorded yet — run the File Cleaner or scan a folder above and the result is stored here.", color = NxMuted) }
        } else {
            item { NxCard {
                MetricRow("Recorded scans", scanHistory.size.toString())
                MetricRow("Files scanned (all shown scans)", vm.historyFilesScanned(scanHistory).toString())
                MetricRow("Data scanned (all shown scans)", Compat.formatBytes(vm.historyTotalBytes(scanHistory)))
                MetricRow("Large files found (all shown scans)", vm.historyLargeFiles(scanHistory).toString())
                MetricRow("Duplicate groups found (all shown scans)", vm.historyDuplicateGroups(scanHistory).toString())
                val latest = scanHistory.first()
                MetricRow("Most recent scan", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(latest.timestamp)), NxCyan)
            } }
            items(scanHistory) { sc ->
                val prev = vm.previousScan(scanHistory, sc) // next older scan, list is newest-first
                NxCard {
                    Text(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(sc.timestamp)), fontWeight = FontWeight.SemiBold)
                    MetricRow("Files scanned", sc.filesScanned.toString())
                    MetricRow("Total size", Compat.formatBytes(sc.totalBytes))
                    MetricRow("Large files (≥ 50 MB)", sc.largeFiles.toString())
                    MetricRow("Duplicate groups", sc.duplicateGroups.toString())
                    if (prev != null) {
                        val dFiles = sc.filesScanned - prev.filesScanned
                        val dBytes = sc.totalBytes - prev.totalBytes
                        Text("Change vs previous scan: ${if (dFiles >= 0) "+" else ""}$dFiles files · ${if (dBytes >= 0) "+" else "−"}${Compat.formatBytes(kotlin.math.abs(dBytes))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (dBytes > 0) NxAmber else if (dBytes < 0) NxGreen else NxMuted)
                    }
                }
            }
        }
        item { PhaseNote("Scoped storage", "The folder scan above uses the Storage Access Framework: you pick the folder, Android grants NX read access to just that folder. Nothing is ever deleted without your preview and confirmation in the File Cleaner.") }
    }
}

@Composable
fun CleanerScreen(vm: CleanerViewModel = viewModel()) {
    // Scan state, scanned files, selection, duplicate groups and every
    // repository write now live in CleanerViewModel; this composable only
    // renders the VM's state and forwards taps to its actions.
    val scanned = vm.scanned
    val selected = vm.selected
    val result = vm.result
    val scanning = vm.scanning
    val dupGroups = vm.dupGroups
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("File Cleaner — scan, preview, confirm") }
        item { NxCard {
            Text("Scans storage NX can legally read (its own folders and app-specific external storage), groups duplicates by SHA-256, and lists APK files and large files. Deletion happens ONLY for items you tick, after this preview. Other apps' private data is never touched.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.runScan() }, Modifier.fillMaxWidth(), enabled = !scanning) { Text(if (scanning) "Scanning…" else "Run scan") }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NxGreen) }
        } }
        val files = scanned
        if (files != null) {
            item { NxCard {
                Text("Scan summary", fontWeight = FontWeight.SemiBold)
                val totalBytes = vm.totalBytes
                MetricRow("Files scanned", files.size.toString())
                MetricRow("Total size", Compat.formatBytes(totalBytes))
                val largeFiles = vm.largeFiles
                MetricRow("Large files (≥ 50 MB)", "${largeFiles.size} · ${Compat.formatBytes(vm.largeFilesBytes)}", NxAmber)
                val apkFiles = vm.apkFiles
                MetricRow("APK files", "${apkFiles.size} · ${Compat.formatBytes(vm.apkFilesBytes)}")
                MetricRow("Zero-byte files", vm.zeroByteCount.toString())
                val selectedBytes = vm.selectedBytes
                if (selected.isNotEmpty()) MetricRow("Currently selected", "${selected.size} files · ${Compat.formatBytes(selectedBytes)}", NxCyan)
            } }
            item { NxCard {
                Text("Category detail", fontWeight = FontWeight.SemiBold)
                val totalBytes = vm.totalBytes
                vm.categoryGroupsBySize.forEach { (cat, list) ->
                    val bytes = list.sumOf { it.sizeBytes }
                    val share = vm.categorySharePct(bytes)
                    Spacer(Modifier.height(6.dp))
                    MetricRow("$cat (${list.size} files)", "${Compat.formatBytes(bytes)} · ${String.format("%.1f%%", share)}")
                    val largest = list.maxByOrNull { it.sizeBytes }
                    if (largest != null) Text("   Largest: ${largest.name} · ${Compat.formatBytes(largest.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    if (list.size > 1) Text("   Average: ${Compat.formatBytes(bytes / list.size)} per file",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    val catLarge = vm.categoryLargeCount(list)
                    if (catLarge > 0) Text("   $catLarge file(s) of 50 MB or more",
                        style = MaterialTheme.typography.bodySmall, color = NxAmber)
                    val catSelected = vm.categorySelectedCount(list)
                    if (catSelected > 0) Text("   $catSelected file(s) selected for deletion in this category",
                        style = MaterialTheme.typography.bodySmall, color = NxCyan)
                    // Top files of this category, largest first (scan result is already size-sorted).
                    list.take(3).forEach { f ->
                        Text("   • ${f.name} — ${Compat.formatBytes(f.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    }
                    if (list.size > 3) Text("   • …and ${list.size - 3} more in $cat (see the file list below)",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
                val dups = vm.possibleDuplicateGroups
                Spacer(Modifier.height(6.dp))
                MetricRow("Possible duplicate groups (same size, verify in list)", dups.size.toString(), NxAmber)
                if (dups.isNotEmpty()) {
                    val suspectBytes = vm.suspectDuplicateBytes
                    MetricRow("Space suspect duplicates may waste", Compat.formatBytes(suspectBytes), NxAmber)
                    Text("Same size is only a suspicion — run the SHA-256 verification below before deleting anything.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            } }
            item { Button(onClick = { vm.verifyDuplicates() }, Modifier.fillMaxWidth()) { Text("Verify duplicates by SHA-256 hash") } }
            vm.cleanupPlan?.let { plan ->
                if (plan.totalFiles > 0) item { NxCard {
                    Text("Cleanup plan (dry run — nothing is deleted by the plan)", fontWeight = FontWeight.SemiBold)
                    MetricRow("Safe to reclaim (default-selected only)", Compat.formatBytes(plan.safeReclaimableBytes), NxGreen)
                    MetricRow("Total potential (all review categories)", Compat.formatBytes(plan.totalPotentialBytes))
                    Text("Only hash-verified duplicate extra copies and zero-byte files are pre-selected. Everything else is listed for your review and is never auto-selected.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    plan.groups.forEach { g ->
                        Spacer(Modifier.height(6.dp))
                        Text("${g.category.title}: ${g.items.size} file(s) · ${Compat.formatBytes(g.totalBytes)}", fontWeight = FontWeight.SemiBold, color = NxCyan)
                        g.items.take(3).forEach { item ->
                            Text("• ${item.file.name} — ${item.reason}", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                        }
                        if (g.items.size > 3) Text("…and ${g.items.size - 3} more in this category", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                    }
                } }
            }
            if (dupGroups.isNotEmpty()) item { NxCard {
                Text("Duplicate groups (hash-verified): ${dupGroups.size}", fontWeight = FontWeight.SemiBold, color = NxAmber)
                val reclaimable = vm.duplicateReclaimableBytes
                val extraCopies = vm.duplicateExtraCopies
                MetricRow("Extra copies", extraCopies.toString(), NxAmber)
                MetricRow("Reclaimable if extras are deleted", Compat.formatBytes(reclaimable), NxAmber)
                dupGroups.forEach { g ->
                    Text("• ${g.first().name} × ${g.size} copies · ${Compat.formatBytes(g.first().sizeBytes)} each · ${Compat.formatBytes(g.first().sizeBytes * (g.size - 1))} reclaimable — extra copies are pre-selected below; the first copy is kept.", style = MaterialTheme.typography.bodySmall)
                    g.forEach { f -> Text("   ${f.path}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
                }
            } }
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { vm.deleteSelected() }, Modifier.weight(1f), enabled = selected.isNotEmpty()) { Text("Delete selected (${selected.size})") }
            } }
            items(files.take(100)) { f ->
                NxCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) { Text(f.name, fontWeight = FontWeight.SemiBold); Text("${f.category} · ${f.path}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
                    Row { Text(Compat.formatBytes(f.sizeBytes)); Checkbox(checked = f.path in selected, onCheckedChange = { on -> vm.toggleSelection(f.path, on) }) }
                } }
            }
            if (files.size > 100) item { Text("Showing the 100 largest files.", color = NxMuted, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
fun SafFolderSection(vm: StorageViewModel = viewModel()) {
    val ctx = LocalContext.current
    // Scan state and result live in the shared StorageViewModel (the same
    // instance StorageScreen renders its merged view from); only the
    // folder-picker launcher stays here, as launchers need composition.
    val result = vm.safResult
    val scanning = vm.safScanning
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.startSafScan(uri)
        }
    }
    NxCard {
        Text("Scan any folder (Storage Access Framework)", fontWeight = FontWeight.SemiBold)
        Text("Pick a folder — NX lists its files with sizes and categories, from that folder only.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { launcher.launch(null) }, Modifier.fillMaxWidth(), enabled = !scanning) { Text(if (scanning) "Scanning…" else "Pick folder to scan") }
        result?.let { r ->
            val totalBytes = vm.safTotalBytes
            Text("${r.files.size} files · ${Compat.formatBytes(totalBytes)} · ${r.skipped} entries skipped (inaccessible)", style = MaterialTheme.typography.bodySmall, color = NxGreen)
            Spacer(Modifier.height(6.dp))
            Text("By category", fontWeight = FontWeight.SemiBold)
            vm.safCategoryGroups.forEach { (cat, list) ->
                val bytes = list.sumOf { it.sizeBytes }
                val share = if (totalBytes > 0) bytes * 100.0 / totalBytes else 0.0
                MetricRow("$cat (${list.size} files)", "${Compat.formatBytes(bytes)} · ${String.format("%.1f%%", share)}")
                val largest = list.maxByOrNull { it.sizeBytes }
                if (largest != null) Text("   Largest: ${largest.name} · ${Compat.formatBytes(largest.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
                if (list.size > 1) Text("   Average: ${Compat.formatBytes(bytes / list.size)} per file",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
            val large = r.files.filter { it.sizeBytes >= 50L * 1024 * 1024 }
            if (large.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("Large files (≥ 50 MB): ${large.size} · ${Compat.formatBytes(large.sumOf { it.sizeBytes })}",
                    fontWeight = FontWeight.SemiBold, color = NxAmber)
            }
            val apks = r.files.filter { it.category == "APKs" }
            if (apks.isNotEmpty()) Text("APK files: ${apks.size} · ${Compat.formatBytes(apks.sumOf { it.sizeBytes })} — review installers you no longer need.",
                style = MaterialTheme.typography.bodySmall, color = NxAmber)
            val emptyCount = r.files.count { it.sizeBytes == 0L }
            if (emptyCount > 0) Text("Zero-byte files: $emptyCount", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(6.dp))
            Text("Largest in this folder", fontWeight = FontWeight.SemiBold)
            r.files.take(10).forEach { f -> Text("• ${f.name} (${f.category}) — ${Compat.formatBytes(f.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
            if (r.files.size > 10) Text("…and ${r.files.size - 10} more files (full category detail is in the merged view below).",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
    }
}

