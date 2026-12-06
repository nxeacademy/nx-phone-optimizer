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
import com.nx.optimizer.presentation.viewmodels.SecurityViewModel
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

/**
 * The known-installer store set and the category -> permission mapping
 * that used to be file-private constants here now live in
 * [com.nx.optimizer.presentation.viewmodels.SecurityViewModel]
 * (KNOWN_STORES / CATEGORY_PERMISSIONS), together with every computation
 * that uses them — see that file for their documentation.
 */

/**
 * Expanded detail for one inventoried app: identity (version, target SDK,
 * system/user, installer) plus every sensitive permission it requests, each
 * with its live grant state from PackageManager.checkPermission. Everything
 * shown comes from the already-loaded [com.nx.optimizer.platform.AppEntry];
 * the grant check is a read-only PackageManager query, not an estimate.
 */
@Composable
private fun SecurityAppDetail(entry: com.nx.optimizer.platform.AppEntry) {
    val ctx = LocalContext.current
    val sensitive = remember(entry.packageName) {
        entry.requestedPermissions.filter { it in com.nx.optimizer.platform.AppInventory.SENSITIVE_PERMISSIONS }
    }
    Spacer(Modifier.height(6.dp))
    MetricRow("Package", entry.packageName)
    MetricRow("Version", entry.versionName.ifBlank { "Unknown" })
    MetricRow("App type", if (entry.isSystem) "System app" else "User app")
    MetricRow("Targets Android API", entry.targetSdk.toString())
    MetricRow("Installed by", entry.installerPackage ?: "No installer recorded")
    MetricRow("Permissions requested (all)", entry.requestedPermissions.size.toString())
    if (sensitive.isEmpty()) {
        Text("Requests none of the sensitive permissions NX tracks.",
            style = MaterialTheme.typography.bodySmall, color = NxMuted)
    } else {
        Text("Sensitive permissions requested:", fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodySmall)
        sensitive.forEach { perm ->
            val granted = remember(entry.packageName, perm) {
                try {
                    ctx.packageManager.checkPermission(perm, entry.packageName) == PackageManager.PERMISSION_GRANTED
                } catch (e: Exception) { false }
            }
            MetricRow(
                perm.substringAfterLast('.'),
                if (granted) "Granted" else "Requested, not granted",
                if (granted) NxAmber else NxMuted
            )
        }
        Text("“Requested” means the permission is in the app's manifest; Android only lets the app use it after you grant it. “Granted” is the live state read from PackageManager.",
            style = MaterialTheme.typography.bodySmall, color = NxMuted)
    }
}

@Composable
fun SecurityScreen(open: (String) -> Unit, vm: SecurityViewModel = viewModel()) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // One real inventory pass over the apps visible to NX, owned by
    // SecurityViewModel; every section on this screen (overview, breakdown,
    // warnings, sideloaded list) is computed by the VM from that single
    // loaded list, so the numbers always agree with each other and with
    // AppInventory's own heuristics. This composable only renders them.
    val inventory = vm.inventory
    val audit = vm.audit
    val breakdown = vm.breakdown
    // Category breakdown + per-category app lists, straight from AppInventory (via the VM).
    val categoryBreakdown = vm.categoryBreakdown
    val selectedCategory = vm.selectedCategory
    val categoryApps = vm.categoryApps
    // Per-app heuristic warnings, worst first: most warning reasons, then most
    // sensitive permissions, so the apps worth reviewing surface at the top.
    val flaggedApps = vm.flaggedApps
    val totalWarningReasons = vm.totalWarningReasons
    val expandedWarningPkg = vm.expandedWarningPkg
    // Sideloaded: a recorded installer that is not a known store (the same
    // rule heuristicWarnings applies). Apps with no recorded installer are
    // counted separately and never labelled sideloaded.
    val sideloadedApps = vm.sideloadedApps
    val noInstallerCount = vm.noInstallerCount
    val expandedSideloadPkg = vm.expandedSideloadPkg
    val audits by vm.audits.collectAsState(initial = emptyList())
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Security Center") }
        item {
            NxCard {
                MetricRow("Apps visible to NX", audit.first.toString())
                MetricRow("Apps requesting 3+ sensitive permissions", audit.second.toString(), NxAmber)
                Text("Visibility follows Android 11+ package-visibility rules (no QUERY_ALL_PACKAGES). A permission request is a heuristic warning, never a malware verdict. NX is not an antivirus.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        item {
            NxCard {
                Text("Sensitive-permission breakdown (visible apps)", fontWeight = FontWeight.SemiBold)
                breakdown.forEach { (k, v) -> MetricRow(k, v.toString()) }
                MetricRow("Accessibility services enabled", vm.enabledAccessibilityServicesCount(ctx).toString())
                Text("Review any accessibility service you do not recognise in Android Settings > Accessibility.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        item {
            NxCard {
                Text("Sensitive permissions by category — tap to inspect", fontWeight = FontWeight.SemiBold)
                Text("Counts come from AppInventory.sensitiveBreakdown over the same loaded inventory. Tap a category to list exactly which visible apps request that permission.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
                Spacer(Modifier.height(8.dp))
                categoryBreakdown.forEach { (category, count) ->
                    val selected = selectedCategory == category
                    Column(Modifier.fillMaxWidth().clickable {
                        vm.toggleCategory(category)
                    }.padding(vertical = 4.dp)) {
                        MetricRow(
                            if (selected) "$category — tap to close" else category,
                            "$count apps",
                            if (count > 0) NxAmber else NxGreen
                        )
                        LinearProgressIndicator(
                            progress = { if (inventory.isEmpty()) 0f else count.toFloat() / inventory.size.toFloat() },
                            modifier = Modifier.fillMaxWidth(),
                            color = if (count > 0) NxAmber else NxGreen
                        )
                    }
                }
            }
        }
        if (selectedCategory != null) {
            item {
                Text(
                    "${selectedCategory}: ${categoryApps.size} visible app(s) request it",
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (categoryApps.isEmpty()) {
                item { Text("No visible app requests this permission.", color = NxMuted) }
            }
            items(categoryApps.take(40), key = { "cat_" + it.packageName }) { entry ->
                NxCard {
                    Text(entry.label, fontWeight = FontWeight.SemiBold)
                    MetricRow("Package", entry.packageName)
                    MetricRow(
                        "Sensitive permissions (total)",
                        vm.sensitivePermissionCount(entry).toString(),
                        NxAmber
                    )
                    MetricRow("Installed by", entry.installerPackage ?: "No installer recorded")
                }
            }
            if (categoryApps.size > 40) {
                item {
                    Text("…and ${categoryApps.size - 40} more app(s) in this category (list capped at 40 rows).",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            }
        }
        item {
            NxCard {
                Text("Heuristic warnings by app", fontWeight = FontWeight.SemiBold)
                MetricRow("Apps with at least one warning", flaggedApps.size.toString(), if (flaggedApps.isEmpty()) NxGreen else NxAmber)
                MetricRow("Warning reasons in total", totalWarningReasons.toString(), if (totalWarningReasons == 0) NxGreen else NxAmber)
                Text("Reasons come from AppInventory.heuristicWarnings: many sensitive permissions, a non-store installer, or a very old target API (legacy permission model). Tap an app to see its exact reasons and permission detail. A warning is a prompt to review — never a malware verdict.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        if (flaggedApps.isEmpty()) {
            item { Text("No visible app trips a heuristic warning right now.", color = NxMuted) }
        }
        items(flaggedApps, key = { "warn_" + it.first.packageName }) { (entry, warnings) ->
            val expanded = expandedWarningPkg == entry.packageName
            NxCard(Modifier.clickable { vm.toggleExpandedWarning(entry.packageName) }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(entry.label, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${warnings.size} warning(s)",
                        color = NxRed, fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(entry.packageName, style = MaterialTheme.typography.bodySmall, color = NxMuted)
                val risk = remember(entry.packageName) { com.nx.optimizer.domain.AppRiskScorer.assess(entry) }
                Text(
                    "Risk score ${risk.score}/100 · ${risk.band} (heuristic triage, not a malware verdict)",
                    style = MaterialTheme.typography.bodySmall,
                    color = when (risk.band) { "High" -> NxRed; "Elevated" -> NxAmber; "Moderate" -> NxCyan; else -> NxGreen }
                )
                warnings.forEach { reason ->
                    Text("⚠ $reason", style = MaterialTheme.typography.bodySmall, color = NxAmber)
                }
                if (expanded) {
                    SecurityAppDetail(entry)
                } else {
                    Text("Tap for permission detail", style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            }
        }
        item {
            NxCard {
                Text("Sideloaded apps (not installed by a known store)", fontWeight = FontWeight.SemiBold)
                MetricRow("Sideloaded visible apps", sideloadedApps.size.toString(), if (sideloadedApps.isEmpty()) NxGreen else NxAmber)
                MetricRow("Apps with no recorded installer", noInstallerCount.toString())
                Text("An app counts as sideloaded when PackageManager records an installer package that is not a known store (Play Store, Galaxy Store, AppGallery, Mi Picks, Amazon Appstore or the system package installer) — the same rule AppInventory.heuristicWarnings uses. Apps with no recorded installer (often preloaded or system apps) are listed separately and are not called sideloaded. Sideloading is not proof of harm, but these apps bypass store review, so they deserve a manual check.",
                    style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        if (sideloadedApps.isEmpty()) {
            item { Text("No visible app was installed from outside a known store.", color = NxMuted) }
        }
        items(sideloadedApps, key = { "side_" + it.packageName }) { entry ->
            val expanded = expandedSideloadPkg == entry.packageName
            NxCard(Modifier.clickable { vm.toggleExpandedSideloaded(entry.packageName) }) {
                Text(entry.label, fontWeight = FontWeight.SemiBold)
                MetricRow("Package", entry.packageName)
                MetricRow("Installed by", entry.installerPackage ?: "No installer recorded", NxAmber)
                MetricRow(
                    "Sensitive permissions (total)",
                    vm.sensitivePermissionCount(entry).toString(),
                    NxAmber
                )
                if (expanded) SecurityAppDetail(entry)
                else Text("Tap for permission detail", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        item {
            Button(onClick = { vm.recordAudit() }, Modifier.fillMaxWidth()) { Text("Record this audit") }
        }
        if (audits.size >= 2) {
            item {
                val latest = audits[0]
                val previous = audits[1]
                val warningDelta = vm.warningDelta(audits)
                val appsDelta = vm.appsDelta(audits)
                val maxWarnings = vm.maxWarnings(audits)
                NxCard {
                    Text("Audit history comparison (latest vs previous)", fontWeight = FontWeight.SemiBold)
                    MetricRow("Latest audit", dateFmt.format(Date(latest.timestamp)))
                    MetricRow("Previous audit", dateFmt.format(Date(previous.timestamp)))
                    MetricRow(
                        "Warnings change",
                        when {
                            warningDelta > 0 -> "+$warningDelta more warning(s)"
                            warningDelta < 0 -> "${-warningDelta} fewer warning(s)"
                            else -> "No change"
                        },
                        when {
                            warningDelta > 0 -> NxRed
                            warningDelta < 0 -> NxGreen
                            else -> NxMuted
                        }
                    )
                    MetricRow(
                        "Apps checked change",
                        when {
                            appsDelta > 0 -> "+$appsDelta app(s)"
                            appsDelta < 0 -> "${-appsDelta} app(s)"
                            else -> "No change"
                        }
                    )
                    Text(
                        when {
                            warningDelta > 0 -> "More visible apps trip the 3+ sensitive-permission heuristic than at the previous audit. New installs, app updates adding permissions, or apps becoming visible can all cause this — review the warning list above."
                            warningDelta < 0 -> "Fewer visible apps trip the heuristic than at the previous audit — an app was uninstalled, updated, or stopped requesting a sensitive permission."
                            else -> "The warning count is unchanged since the previous audit."
                        },
                        style = MaterialTheme.typography.bodySmall, color = NxMuted
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("Warning trend (recorded audits, newest first)", fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodySmall)
                    audits.forEach { a ->
                        MetricRow(dateFmt.format(Date(a.timestamp)), "${a.warnings} warning(s) · ${a.appsChecked} apps")
                        LinearProgressIndicator(
                            progress = { a.warnings.toFloat() / maxWarnings.toFloat() },
                            modifier = Modifier.fillMaxWidth(),
                            color = if (a.warnings > 0) NxAmber else NxGreen
                        )
                    }
                }
            }
        } else if (audits.size == 1) {
            item {
                NxCard {
                    Text("Audit history comparison", fontWeight = FontWeight.SemiBold)
                    Text("Only one audit is recorded so far. Record another audit later and NX will compare its warning count against this one here.",
                        style = MaterialTheme.typography.bodySmall, color = NxMuted)
                }
            }
        }
        items(audits, key = { "audit_" + it.id }) { a ->
            NxCard {
                Text("${dateFmt.format(Date(a.timestamp))} · ${a.appsChecked} apps · ${a.warnings} warnings", style = MaterialTheme.typography.bodySmall)
                if (a.summary.isNotBlank()) Text(a.summary, style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        item {
            NxCard {
                Text("Install-source safety", fontWeight = FontWeight.SemiBold)
                val canInstall = vm.installPackagesCount
                MetricRow("Visible apps requesting install-packages permission", canInstall.toString(), NxAmber)
                Text("Apps that can install packages are a real risk surface — review them in Android Settings > Apps > Special access > Install unknown apps.", style = MaterialTheme.typography.bodySmall, color = NxMuted)
            }
        }
        item {
            Button(onClick = {
                // Summary assembly + file export live in the VM; only the
                // chooser intent (an activity start) stays in the UI layer.
                scope.launch {
                    val file = withContext(Dispatchers.IO) { vm.createReportFile() }
                    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "com.nx.optimizer.fileprovider", file)
                    ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(android.content.Intent.EXTRA_STREAM, uri); addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Export NX report"))
                }
            }, Modifier.fillMaxWidth()) { Text("Export security report (.txt)") }
        }
        item { Button(onClick = { open("apk_inspector") }, Modifier.fillMaxWidth()) { Text("APK Inspector") } }
        item { Button(onClick = { open("perm_analyzer") }, Modifier.fillMaxWidth()) { Text("Permission Analyzer") } }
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
                        // Magic-byte verification (domain/FileTypeInspector): the file must
                        // really be a ZIP-family archive with APK structure, not just named .apk.
                        val header = tmp.inputStream().use { ins -> val b = ByteArray(64); val n = ins.read(b); if (n <= 0) ByteArray(0) else b.copyOf(n) }
                        val type = com.nx.optimizer.domain.FileTypeInspector.detect(header)
                        val entryNames = try {
                            java.util.zip.ZipFile(tmp).use { z -> z.entries().toList().map { it.name } }
                        } catch (e: Exception) { emptyList() }
                        val looksApk = com.nx.optimizer.domain.FileTypeInspector.looksLikeApk(entryNames)
                        val magicLine = "Content check: detected ${type.name} (magic bytes); APK structure (AndroidManifest.xml + dex): ${if (looksApk) "present" else "NOT found"}"
                        val pm = ctx.packageManager
                        val pi = pm.getPackageArchiveInfo(tmp.absolutePath, PackageManager.GET_PERMISSIONS)
                            ?: return@withContext "$magicLine\nNot a valid APK (package archive could not be parsed)."
                        @Suppress("DEPRECATION") val perms = pi.requestedPermissions?.toList() ?: emptyList()
                        val hash = com.nx.optimizer.domain.StorageScanner.sha256(tmp)
                        tmp.delete()
                        "$magicLine\nPackage: ${pi.packageName}\nVersion: ${pi.versionName} (code ${pi.versionCode})\nPermissions requested: ${perms.size}\n${perms.take(12).joinToString("\n") { "• " + it.substringAfterLast('.') }}\nAPK SHA-256: $hash\nNote: permission requests are information, not a malware verdict."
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

