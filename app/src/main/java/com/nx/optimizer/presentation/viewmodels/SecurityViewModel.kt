package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.SecurityAuditEntity
import com.nx.optimizer.domain.ReportExporter
import com.nx.optimizer.platform.AppEntry
import com.nx.optimizer.platform.AppInventory
import com.nx.optimizer.platform.Compat
import com.nx.optimizer.platform.DeviceMetrics
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.io.File

/**
 * ViewModel for the Security Center
 * ([com.nx.optimizer.presentation.screens.SecurityScreen]).
 *
 * Extracted from Security.kt, mirroring DashboardViewModel /
 * BenchmarkViewModel: an [AndroidViewModel] that owns the one real
 * inventory pass over the apps visible to NX and every value derived from
 * it, so the overview counts, the permission breakdown, the heuristic
 * warnings and the sideloaded list always agree with each other and with
 * [AppInventory]'s own heuristics — exactly the invariant the screen
 * documented when all of this lived in `remember { }` blocks.
 *
 * State and behaviour, unchanged from the pre-refactor screen:
 *
 *  - [inventory] is loaded once, in [init], via
 *    [AppInventory.listVisibleApps] over the application context (the same
 *    PackageManager visibility the screen had with the activity context).
 *  - [auditAppsChecked] / [auditWarnings] reproduce the screen's audit
 *    pair: visible-app count, and how many apps request at least 3 of the
 *    four "dangerous" permissions (camera, microphone, fine location,
 *    legacy external-storage read).
 *  - [breakdown] is the four-row sensitive-permission breakdown the screen
 *    computed inline (Camera / Microphone / Location / Notifications).
 *  - [categoryBreakdown] comes straight from
 *    [AppInventory.sensitiveBreakdown]; tapping a category sets
 *    [selectedCategory] and [categoryApps] filters the same inventory by
 *    the matching permission from [CATEGORY_PERMISSIONS], so the
 *    per-category lists can never drift from the counts beside them.
 *  - [flaggedApps] pairs every inventoried app with its
 *    [AppInventory.heuristicWarnings], keeps only flagged apps, and sorts
 *    worst-first: most warning reasons, then most sensitive permissions,
 *    then label.
 *  - [sideloadedApps] applies the sideloaded rule documented on
 *    [KNOWN_STORES]: a recorded installer that is not a known store. Apps
 *    with no recorded installer are counted in [noInstallerCount] and are
 *    never labelled sideloaded.
 *  - [audits] is the live flow of the newest 5 recorded audits;
 *    [recordAudit] writes the current [auditAppsChecked] /
 *    [auditWarnings] pair as a new [SecurityAuditEntity] with the same
 *    summary text the screen used.
 *  - [buildReportSummary] / [createReportFile] hold the report-export
 *    data assembly; the chooser intent itself stays in the composable,
 *    because starting an activity belongs to the UI layer.
 */
class SecurityViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as NXOptimizerApp).repository

    companion object {
        /**
         * Store packages treated as "known installers" for the
         * sideloaded-apps section. This mirrors the (private) KNOWN_STORES
         * set inside [AppInventory] so the sideloaded definition matches
         * [AppInventory.heuristicWarnings] exactly: an app is sideloaded
         * when its recorded installer is non-null and not in this set.
         * The system package installer is included because Android itself
         * uses it for several legitimate install flows; a null installer
         * (common for preloaded/system apps) is never counted.
         *
         * (Moved from Security.kt, where it was the file-private
         * SECURITY_KNOWN_STORES constant.)
         */
        val KNOWN_STORES: Set<String> = setOf(
            "com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket",
            "com.xiaomi.mipicks", "com.amazon.venezia", "com.android.packageinstaller"
        )

        /**
         * Category label -> Android permission, in the exact key set and
         * order that [AppInventory.sensitiveBreakdown] produces. Selecting
         * a category filters the loaded inventory by the matching
         * permission.
         *
         * (Moved from Security.kt, where it was the file-private
         * SECURITY_CATEGORY_PERMISSIONS constant.)
         */
        val CATEGORY_PERMISSIONS: List<Pair<String, String>> = listOf(
            "Camera" to android.Manifest.permission.CAMERA,
            "Microphone" to android.Manifest.permission.RECORD_AUDIO,
            "Location" to android.Manifest.permission.ACCESS_FINE_LOCATION,
            "Contacts" to android.Manifest.permission.READ_CONTACTS,
            "SMS" to android.Manifest.permission.READ_SMS,
            "Install packages" to android.Manifest.permission.REQUEST_INSTALL_PACKAGES
        )

        /** Summary text written with every audit recorded from this screen. */
        const val AUDIT_SUMMARY: String = "Visible-apps permission audit from Security Center"
    }

    // ------------------------------------------------------------------
    // Inventory load state.
    // ------------------------------------------------------------------

    /**
     * The one inventory pass every section of the screen is computed
     * from. Loaded once in [init]; there is deliberately no refresh —
     * the pre-refactor screen also loaded it once per composition entry
     * via `remember { }`.
     */
    var inventory by mutableStateOf<List<AppEntry>>(emptyList())
        private set

    /** True once the inventory pass in [init] has completed. */
    var inventoryLoaded by mutableStateOf(false)
        private set

    init {
        inventory = AppInventory.listVisibleApps(getApplication())
        inventoryLoaded = true
    }

    /** Re-runs the inventory pass (same call [init] makes). */
    fun reloadInventory() {
        inventoryLoaded = false
        inventory = AppInventory.listVisibleApps(getApplication())
        inventoryLoaded = true
    }

    // ------------------------------------------------------------------
    // Audit pair: (apps checked, apps requesting 3+ dangerous permissions).
    // ------------------------------------------------------------------

    /**
     * The "dangerous" permission set of the screen's audit computation:
     * camera, microphone, fine location and the legacy external-storage
     * read permission. An app requesting at least 3 of the 4 counts as
     * one heuristic warning in the audit pair.
     */
    private val dangerousPermissions: List<String> = listOf(
        android.Manifest.permission.CAMERA,
        android.Manifest.permission.RECORD_AUDIO,
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.READ_EXTERNAL_STORAGE
    )

    /** Number of visible apps — the first element of the audit pair. */
    val auditAppsChecked: Int get() = inventory.size

    /** Apps requesting 3+ dangerous permissions — the audit pair's second element. */
    val auditWarnings: Int
        get() {
            var warn = 0
            inventory.forEach { entry ->
                if (entry.requestedPermissions.count { it in dangerousPermissions } >= 3) warn++
            }
            return warn
        }

    /** The audit pair as the screen originally held it: (size, warnings). */
    val audit: Pair<Int, Int> get() = auditAppsChecked to auditWarnings

    // ------------------------------------------------------------------
    // Breakdown computations.
    // ------------------------------------------------------------------

    /**
     * Four-row sensitive-permission breakdown (Camera / Microphone /
     * Location / Notifications), counted over [inventory] exactly as the
     * screen's inline `remember(inventory)` block did.
     */
    val breakdown: Map<String, Int>
        get() {
            fun count(perm: String): Int = inventory.count { perm in it.requestedPermissions }
            return mapOf(
                "Camera" to count(android.Manifest.permission.CAMERA),
                "Microphone" to count(android.Manifest.permission.RECORD_AUDIO),
                "Location" to count(android.Manifest.permission.ACCESS_FINE_LOCATION),
                "Notifications" to count(android.Manifest.permission.POST_NOTIFICATIONS)
            )
        }

    /**
     * Category breakdown straight from [AppInventory.sensitiveBreakdown]
     * over the same loaded inventory — the counts the tappable category
     * rows display.
     */
    val categoryBreakdown: Map<String, Int>
        get() = AppInventory.sensitiveBreakdown(inventory)

    /** Number of apps requesting the install-packages permission. */
    val installPackagesCount: Int
        get() = inventory.count {
            android.Manifest.permission.REQUEST_INSTALL_PACKAGES in it.requestedPermissions
        }

    /** Sensitive-permission count for one app, via [AppInventory]. */
    fun sensitivePermissionCount(entry: AppEntry): Int =
        AppInventory.sensitivePermissionCount(entry)

    /** Heuristic warning reasons for one app, via [AppInventory]. */
    fun heuristicWarnings(entry: AppEntry): List<String> =
        AppInventory.heuristicWarnings(entry)

    // ------------------------------------------------------------------
    // Category selection state.
    // ------------------------------------------------------------------

    /** Currently expanded permission category, or null when all are closed. */
    var selectedCategory by mutableStateOf<String?>(null)
        private set

    /** Toggles [selectedCategory]: tapping the open category closes it. */
    fun toggleCategory(category: String) {
        selectedCategory = if (selectedCategory == category) null else category
    }

    /** Closes any open category without selecting a new one. */
    fun clearCategory() {
        selectedCategory = null
    }

    /**
     * Visible apps requesting the selected category's permission, from
     * [CATEGORY_PERMISSIONS]; empty when no category is selected or the
     * category has no mapped permission.
     */
    val categoryApps: List<AppEntry>
        get() {
            val perm = CATEGORY_PERMISSIONS.firstOrNull { it.first == selectedCategory }?.second
            return if (perm == null) emptyList()
            else inventory.filter { perm in it.requestedPermissions }
        }

    // ------------------------------------------------------------------
    // Heuristic warnings, worst first.
    // ------------------------------------------------------------------

    /**
     * Every flagged app paired with its warning reasons, sorted worst
     * first: most warning reasons, then most sensitive permissions, then
     * label (case-insensitive) — the screen's exact ordering.
     */
    val flaggedApps: List<Pair<AppEntry, List<String>>>
        get() = inventory.map { entry -> entry to AppInventory.heuristicWarnings(entry) }
            .filter { it.second.isNotEmpty() }
            .sortedWith(
                compareByDescending<Pair<AppEntry, List<String>>> { it.second.size }
                    .thenByDescending { AppInventory.sensitivePermissionCount(it.first) }
                    .thenBy { it.first.label.lowercase() }
            )

    /** Total number of warning reasons across all flagged apps. */
    val totalWarningReasons: Int get() = flaggedApps.sumOf { it.second.size }

    /** Package whose warning row is expanded, or null. */
    var expandedWarningPkg by mutableStateOf<String?>(null)
        private set

    /** Toggles the expanded warning row for [packageName]. */
    fun toggleExpandedWarning(packageName: String) {
        expandedWarningPkg = if (expandedWarningPkg == packageName) null else packageName
    }

    // ------------------------------------------------------------------
    // Sideloaded apps.
    // ------------------------------------------------------------------

    /**
     * Apps whose recorded installer is not a known store (see
     * [KNOWN_STORES]), sorted by label — the same rule
     * [AppInventory.heuristicWarnings] applies.
     */
    val sideloadedApps: List<AppEntry>
        get() = inventory.filter { entry ->
            val installer = entry.installerPackage
            installer != null && installer !in KNOWN_STORES
        }.sortedBy { it.label.lowercase() }

    /** Apps with no recorded installer — counted separately, never sideloaded. */
    val noInstallerCount: Int get() = inventory.count { it.installerPackage == null }

    /** Package whose sideloaded row is expanded, or null. */
    var expandedSideloadPkg by mutableStateOf<String?>(null)
        private set

    /** Toggles the expanded sideloaded row for [packageName]. */
    fun toggleExpandedSideloaded(packageName: String) {
        expandedSideloadPkg = if (expandedSideloadPkg == packageName) null else packageName
    }

    // ------------------------------------------------------------------
    // Accessibility-services count (read live, as the screen did).
    // ------------------------------------------------------------------

    /**
     * Number of enabled accessibility services, parsed from the secure
     * settings string the screen read inline (colon-separated list;
     * blank means none).
     */
    fun enabledAccessibilityServicesCount(context: Context): Int {
        val a11y = android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: ""
        return if (a11y.isBlank()) 0 else a11y.split(':').size
    }

    // ------------------------------------------------------------------
    // Recorded audits: flow + record action + history comparison helpers.
    // ------------------------------------------------------------------

    /** Newest 5 recorded audits, newest first — the screen's history list. */
    val audits: Flow<List<SecurityAuditEntity>> = repository.audits.recent(5)

    /**
     * Records the current audit pair as a new [SecurityAuditEntity] with
     * [AUDIT_SUMMARY] — the "Record this audit" button's action.
     */
    fun recordAudit() {
        val checked = auditAppsChecked
        val warnings = auditWarnings
        viewModelScope.launch {
            repository.audits.record(
                SecurityAuditEntity(
                    timestamp = System.currentTimeMillis(),
                    appsChecked = checked,
                    warnings = warnings,
                    summary = AUDIT_SUMMARY
                )
            )
        }
    }

    /** Warnings delta of the newest audit against the previous one. */
    fun warningDelta(audits: List<SecurityAuditEntity>): Int =
        if (audits.size >= 2) audits[0].warnings - audits[1].warnings else 0

    /** Apps-checked delta of the newest audit against the previous one. */
    fun appsDelta(audits: List<SecurityAuditEntity>): Int =
        if (audits.size >= 2) audits[0].appsChecked - audits[1].appsChecked else 0

    /** Largest warning count in [audits] (at least 1), for trend bars. */
    fun maxWarnings(audits: List<SecurityAuditEntity>): Int =
        if (audits.isEmpty()) 1 else audits.maxOf { it.warnings }.coerceAtLeast(1)

    // ------------------------------------------------------------------
    // Report export: data assembly (the chooser intent stays in the UI).
    // ------------------------------------------------------------------

    /**
     * Builds the [ReportExporter.ReportSummary] the export button sends:
     * the current audit pair, the three heuristic warning lines (with the
     * thermal status at export time) and a fresh device snapshot for the
     * battery / storage / health fields — identical inputs to the ones
     * the screen assembled inline.
     */
    fun buildReportSummary(): ReportExporter.ReportSummary {
        val context: Context = getApplication()
        val snap = DeviceMetrics.snapshot(context)
        val checked = auditAppsChecked
        val warnings = auditWarnings
        val flagged = flaggedApps
        val reasons = totalWarningReasons
        val sideloaded = sideloadedApps
        return ReportExporter.ReportSummary(
            generatedAtMillis = System.currentTimeMillis(),
            appsChecked = checked,
            warnings = listOf(
                "$warnings visible apps request 3+ sensitive permissions (heuristic warning, not a malware verdict)",
                "${flagged.size} visible apps carry $reasons heuristic warning reason(s)",
                "${sideloaded.size} visible apps were installed outside a known store",
                "Thermal status at export: ${Compat.thermalLabel(snap.thermalStatus)}"
            ),
            batteryLevelPercent = snap.battery.pct,
            batteryTempC = snap.battery.tempC,
            storageTotalBytes = snap.storage.total,
            storageFreeBytes = snap.storage.free,
            healthScore = snap.health
        )
    }

    /**
     * Writes the report for [buildReportSummary] into NX's external-files
     * directory (falling back to internal files), exactly where the
     * screen exported it. Blocking file IO — call off the main thread
     * (the composable wraps it in Dispatchers.IO, as before).
     */
    fun createReportFile(): File {
        val context: Context = getApplication()
        return ReportExporter.export(
            buildReportSummary(),
            context.getExternalFilesDir(null) ?: context.filesDir
        )
    }
}
