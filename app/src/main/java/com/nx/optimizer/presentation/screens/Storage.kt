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
fun StorageScreen() {
    val st = remember { DeviceMetrics.storage() }
    val ctx = LocalContext.current
    val ownFiles: List<Pair<Long, String>> = remember {
        val dir = ctx.getExternalFilesDir(null)
        if (dir != null && dir.exists()) dir.walkTopDown().filter { it.isFile }.map { it.length() to it.name }.sortedByDescending { it.first }.take(20).toList()
        else emptyList<Pair<Long, String>>()
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Storage Manager") }
        item { NxCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricRing("Used", "${st.usedPct.toInt()}%", (st.usedPct / 100).toFloat(), NxCyan)
            Column { MetricRow("Total", Compat.formatBytes(st.total)); MetricRow("Used", Compat.formatBytes(st.used)); MetricRow("Free", Compat.formatBytes(st.free)) }
        } } }
        item { NxCard {
            Text("Media library totals (MediaStore)", fontWeight = FontWeight.SemiBold)
            val media = remember {
                fun totals(uri: android.net.Uri): Pair<Int, Long> {
                    var count = 0; var bytes = 0L
                    try {
                        ctx.contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
                            val idx = c.getColumnIndex(android.provider.MediaStore.MediaColumns.SIZE)
                            while (c.moveToNext()) { count++; if (idx >= 0) bytes += c.getLong(idx) }
                        }
                    } catch (e: Exception) { }
                    return count to bytes
                }
                listOf("Images" to totals(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                    "Video" to totals(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
                    "Audio" to totals(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI))
            }
            media.forEach { (label, pair) -> MetricRow("$label (${pair.first})", Compat.formatBytes(pair.second)) }
            Text("Totals cover media Android exposes to NX under scoped storage; on Android 13+ full-library totals need the media permissions, which NX requests only if you use media features.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        } }
        item { Text("Largest files in the app sandbox (always accessible):", fontWeight = FontWeight.SemiBold) }
        if (ownFiles.isEmpty()) item { Text("No files yet in the app sandbox.", color = NxMuted) }
        items(ownFiles) { (size, name) -> NxCard { MetricRow(name, Compat.formatBytes(size)) } }
        item { SafFolderSection() }
        item { PhaseNote("Scoped storage", "The folder scan above uses the Storage Access Framework: you pick the folder, Android grants NX read access to just that folder. Nothing is ever deleted without your preview and confirmation in the File Cleaner.") }
    }
}

@Composable
fun CleanerScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    var scanned by remember { mutableStateOf<List<com.nx.optimizer.domain.ScannedFile>?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var result by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var dupGroups by remember { mutableStateOf<List<List<com.nx.optimizer.domain.ScannedFile>>>(emptyList()) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("File Cleaner — scan, preview, confirm") }
        item { NxCard {
            Text("Scans storage NX can legally read (its own folders and app-specific external storage), groups duplicates by SHA-256, and lists APK files and large files. Deletion happens ONLY for items you tick, after this preview. Other apps' private data is never touched.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                scanning = true
                scope.launch {
                    val roots = listOfNotNull(ctx.getExternalFilesDir(null), ctx.filesDir, ctx.cacheDir)
                    val files = try { withContext(Dispatchers.IO) { com.nx.optimizer.domain.StorageScanner.scan(roots) } }
                        catch (e: Exception) { scanning = false; result = "Scan failed: ${e.message}"; return@launch }
                    scanned = files; selected = emptySet(); scanning = false
                    result = "Scanned ${files.size} files, ${Compat.formatBytes(files.sumOf { it.sizeBytes })} total."
                    app.repository.storageScans.record(com.nx.optimizer.data.local.StorageScanEntity(timestamp = System.currentTimeMillis(),
                        filesScanned = files.size, totalBytes = files.sumOf { it.sizeBytes },
                        largeFiles = files.count { it.sizeBytes >= 50L * 1024 * 1024 }, duplicateGroups = 0))
                }
            }, Modifier.fillMaxWidth(), enabled = !scanning) { Text(if (scanning) "Scanning…" else "Run scan") }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NxGreen) }
        } }
        val files = scanned
        if (files != null) {
            val byCat = files.groupBy { it.category }
            item { NxCard {
                byCat.entries.sortedByDescending { e -> e.value.sumOf { it.sizeBytes } }.forEach { (cat, list) ->
                    MetricRow("$cat (${list.size})", Compat.formatBytes(list.sumOf { it.sizeBytes }))
                }
                val dups = remember(files) { files.filter { it.sizeBytes > 0 }.groupBy { it.sizeBytes }.filterValues { it.size > 1 } }
                MetricRow("Possible duplicate groups (same size, verify in list)", dups.size.toString(), NxAmber)
            } }
            item { Button(onClick = {
                scope.launch {
                    val groups = withContext(Dispatchers.IO) { com.nx.optimizer.domain.StorageScanner.duplicates(files) }
                    dupGroups = groups
                    // pre-select the extra copies (keep the first of each group)
                    selected = selected + groups.flatMap { g -> g.drop(1).map { it.path } }
                }
            }, Modifier.fillMaxWidth()) { Text("Verify duplicates by SHA-256 hash") } }
            if (dupGroups.isNotEmpty()) item { NxCard {
                Text("Duplicate groups (hash-verified): ${dupGroups.size}", fontWeight = FontWeight.SemiBold, color = NxAmber)
                dupGroups.forEach { g -> Text("• ${g.first().name} × ${g.size} copies · ${Compat.formatBytes(g.first().sizeBytes)} each — extra copies are pre-selected below; the first copy is kept.", style = MaterialTheme.typography.bodySmall) }
            } }
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    val toDelete = files.filter { it.path in selected }
                    scope.launch {
                        var freed = 0L; var deleted = 0
                        withContext(Dispatchers.IO) { toDelete.forEach { sf -> val f = java.io.File(sf.path); if (f.exists() && f.delete()) { freed += sf.sizeBytes; deleted++ } } }
                        app.repository.optimizations.record(com.nx.optimizer.data.local.OptimizationEntity(
                            timestamp = System.currentTimeMillis(), freedBytes = freed, actions = "User-confirmed deletion of $deleted files from File Cleaner"))
                        result = "Deleted $deleted files, freed ${Compat.formatBytes(freed)}. Recorded in optimization history."
                        scanned = files.filter { it.path !in selected }; selected = emptySet()
                    }
                }, Modifier.weight(1f), enabled = selected.isNotEmpty()) { Text("Delete selected (${selected.size})") }
            } }
            items(files.take(100)) { f ->
                NxCard { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) { Text(f.name, fontWeight = FontWeight.SemiBold); Text("${f.category} · ${f.path}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
                    Row { Text(Compat.formatBytes(f.sizeBytes)); Checkbox(checked = f.path in selected, onCheckedChange = { on -> selected = if (on) selected + f.path else selected - f.path }) }
                } }
            }
            if (files.size > 100) item { Text("Showing the 100 largest files.", color = NxMuted, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
fun SafFolderSection() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NXOptimizerApp
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<com.nx.optimizer.domain.SafScanner.SafScanResult?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            scanning = true
            scope.launch {
                val r = withContext(Dispatchers.IO) { com.nx.optimizer.domain.SafScanner.scan(ctx, uri) }
                result = r; scanning = false
                app.repository.storageScans.record(com.nx.optimizer.data.local.StorageScanEntity(timestamp = System.currentTimeMillis(),
                    filesScanned = r.files.size, totalBytes = r.files.sumOf { it.sizeBytes }, largeFiles = r.files.count { it.sizeBytes >= 50L * 1024 * 1024 }, duplicateGroups = 0))
            }
        }
    }
    NxCard {
        Text("Scan any folder (Storage Access Framework)", fontWeight = FontWeight.SemiBold)
        Text("Pick a folder — NX lists its files with sizes and categories, from that folder only.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { launcher.launch(null) }, Modifier.fillMaxWidth(), enabled = !scanning) { Text(if (scanning) "Scanning…" else "Pick folder to scan") }
        result?.let { r ->
            Text("${r.files.size} files · ${Compat.formatBytes(r.files.sumOf { it.sizeBytes })} · ${r.skipped} entries skipped (inaccessible)", style = MaterialTheme.typography.bodySmall, color = NxGreen)
            r.files.groupBy { it.category }.entries.sortedByDescending { e -> e.value.sumOf { it.sizeBytes } }.forEach { (cat, list) ->
                Text("$cat: ${list.size} files · ${Compat.formatBytes(list.sumOf { it.sizeBytes })}", style = MaterialTheme.typography.bodySmall)
            }
            r.files.take(10).forEach { f -> Text("• ${f.name} — ${Compat.formatBytes(f.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = NxMuted) }
        }
    }
}

