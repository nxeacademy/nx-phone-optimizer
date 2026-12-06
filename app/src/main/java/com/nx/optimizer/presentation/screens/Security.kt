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
fun SecurityScreen(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val audit = remember {
        val pm = ctx.packageManager
        val apps = try { pm.getInstalledApplications(PackageManager.GET_META_DATA) } catch (e: Exception) { emptyList() }
        val dangerous = listOf(android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.READ_EXTERNAL_STORAGE)
        var warn = 0
        apps.forEach { ai ->
            try {
                val pi = pm.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS)
                val req = pi.requestedPermissions?.toList() ?: emptyList()
                if (req.count { it in dangerous } >= 3) warn++
            } catch (e: Exception) { }
        }
        apps.size to warn
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Security Center")
        NxCard {
            MetricRow("Apps visible to NX", audit.first.toString())
            MetricRow("Apps requesting 3+ sensitive permissions", audit.second.toString(), NxAmber)
            Text("Visibility follows Android 11+ package-visibility rules (no QUERY_ALL_PACKAGES). A permission request is a heuristic warning, never a malware verdict. NX is not an antivirus.",
                style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        val breakdown = remember {
            val pm = ctx.packageManager
            fun count(perm: String): Int = try { pm.getInstalledApplications(PackageManager.GET_META_DATA).count { ai ->
                try { pm.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(perm) == true } catch (e: Exception) { false } } } catch (e: Exception) { 0 }
            mapOf("Camera" to count(android.Manifest.permission.CAMERA), "Microphone" to count(android.Manifest.permission.RECORD_AUDIO),
                "Location" to count(android.Manifest.permission.ACCESS_FINE_LOCATION), "Notifications" to count(android.Manifest.permission.POST_NOTIFICATIONS))
        }
        NxCard {
            Text("Sensitive-permission breakdown (visible apps)", fontWeight = FontWeight.SemiBold)
            breakdown.forEach { (k, v) -> MetricRow(k, v.toString()) }
            val a11y = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            MetricRow("Accessibility services enabled", if (a11y.isBlank()) "0" else a11y.split(':').size.toString())
            Text("Review any accessibility service you do not recognise in Android Settings > Accessibility.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        val app = ctx.applicationContext as NXOptimizerApp
        val scope = rememberCoroutineScope()
        val audits by app.repository.audits.recent(5).collectAsState(initial = emptyList())
        Button(onClick = {
            scope.launch { app.repository.audits.record(com.nx.optimizer.data.local.SecurityAuditEntity(timestamp = System.currentTimeMillis(),
                appsChecked = audit.first, warnings = audit.second, summary = "Visible-apps permission audit from Security Center")) }
        }, Modifier.fillMaxWidth()) { Text("Record this audit") }
        audits.forEach { a -> NxCard { Text("${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(a.timestamp))} · ${a.appsChecked} apps · ${a.warnings} warnings", style = MaterialTheme.typography.bodySmall) } }
        NxCard {
            Text("Install-source safety", fontWeight = FontWeight.SemiBold)
            val canInstall = remember { try { ctx.packageManager.getInstalledApplications(PackageManager.GET_META_DATA).count { ai ->
                try { ctx.packageManager.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES) == true } catch (e: Exception) { false } } } catch (e: Exception) { 0 } }
            MetricRow("Visible apps requesting install-packages permission", canInstall.toString(), NxAmber)
            Text("Apps that can install packages are a real risk surface — review them in Android Settings > Apps > Special access > Install unknown apps.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
        }
        Button(onClick = {
            val snap = DeviceMetrics.snapshot(ctx)
            val summary = com.nx.optimizer.domain.ReportExporter.ReportSummary(
                generatedAtMillis = System.currentTimeMillis(), appsChecked = audit.first,
                warnings = listOf("${audit.second} visible apps request 3+ sensitive permissions (heuristic warning, not a malware verdict)",
                    "Thermal status at export: ${Compat.thermalLabel(snap.thermalStatus)}"),
                batteryLevelPercent = snap.battery.pct, batteryTempC = snap.battery.tempC,
                storageTotalBytes = snap.storage.total, storageFreeBytes = snap.storage.free,
                healthScore = snap.health)
            scope.launch {
                val file = withContext(Dispatchers.IO) { com.nx.optimizer.domain.ReportExporter.export(summary, ctx.getExternalFilesDir(null) ?: ctx.filesDir) }
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
                ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(android.content.Intent.EXTRA_STREAM, uri); addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Export NX report"))
            }
        }, Modifier.fillMaxWidth()) { Text("Export security report (.txt)") }
        Button(onClick = { open("apk_inspector") }, Modifier.fillMaxWidth()) { Text("APK Inspector") }
        Button(onClick = { open("perm_analyzer") }, Modifier.fillMaxWidth()) { Text("Permission Analyzer") }
    }
}

@Composable
fun ApkInspectorScreen() {
    val ctx = LocalContext.current
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var inspecting by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            inspecting = true
            scope.launch {
                result = withContext(Dispatchers.IO) {
                    try {
                        val tmp = java.io.File(ctx.cacheDir, "inspect_${System.currentTimeMillis()}.apk")
                        ctx.contentResolver.openInputStream(uri)?.use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
                            ?: return@withContext "Could not read the picked file."
                        val pm = ctx.packageManager
                        val pi = pm.getPackageArchiveInfo(tmp.absolutePath, PackageManager.GET_PERMISSIONS)
                            ?: return@withContext "Not a valid APK (package archive could not be parsed)."
                        @Suppress("DEPRECATION") val perms = pi.requestedPermissions?.toList() ?: emptyList()
                        val hash = com.nx.optimizer.domain.StorageScanner.sha256(tmp)
                        tmp.delete()
                        "Package: ${pi.packageName}\nVersion: ${pi.versionName} (code ${pi.versionCode})\nPermissions requested: ${perms.size}\n${perms.take(12).joinToString("\n") { "• " + it.substringAfterLast('.') }}\nAPK SHA-256: $hash\nNote: permission requests are information, not a malware verdict."
                    } catch (e: Exception) { "Inspection failed: ${e.message}" }
                }
                inspecting = false
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("APK Inspector")
        NxCard {
            Text("Inspects NX's own installed package as a working demonstration: signing certificate and SHA-256 of the APK file.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                result = try {
                    val pm = ctx.packageManager
                    val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                        pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    else @Suppress("DEPRECATION") pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES)
                    val sig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                        pi.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
                    else @Suppress("DEPRECATION") pi.signatures?.firstOrNull()?.toByteArray()
                    val certHash = sig?.let { java.security.MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { b -> "%02x".format(b) } } ?: "N/A"
                    val file = File(ctx.applicationInfo.sourceDir)
                    val fileHash = file.inputStream().use { ins ->
                        val md = java.security.MessageDigest.getInstance("SHA-256"); val buf = ByteArray(8192)
                        while (true) { val n = ins.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
                        md.digest().joinToString("") { b -> "%02x".format(b) }
                    }
                    "Package: ${pi.packageName}\nVersion: ${pi.versionName}\nCert SHA-256: $certHash\nAPK SHA-256: $fileHash\nAPK size: ${Compat.formatBytes(file.length())}"
                } catch (e: Exception) { "Inspection failed: ${e.message}" }
            }, Modifier.fillMaxWidth()) { Text("Inspect installed APK") }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        NxCard {
            Text("Inspect ANY .apk file", fontWeight = FontWeight.SemiBold)
            Text("Pick an APK from your storage: NX copies it to its private cache, parses the manifest (package, version, permissions) and hashes it — the copy is deleted afterwards.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }, Modifier.fillMaxWidth(), enabled = !inspecting) { Text(if (inspecting) "Inspecting…" else "Pick an APK file") }
        }
    }
}

@Composable
fun PermissionAnalyzerScreen() {
    val ctx = LocalContext.current
    val perms = remember {
        try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
            pi.requestedPermissions?.toList() ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Permission Analyzer — NX itself") }
        item { Text("NX requests only these permissions (special access is granted separately, in-app):", color = NxMuted) }
        items(perms) { p -> NxCard { Text(p.substringAfterLast('.'), fontWeight = FontWeight.SemiBold); Text(p, style = MaterialTheme.typography.bodySmall, color = NxMuted) } }
    }
}

