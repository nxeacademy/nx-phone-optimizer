package com.nx.optimizer.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

data class AppEntry(
    val packageName: String, val label: String, val isSystem: Boolean,
    val versionName: String, val targetSdk: Int, val requestedPermissions: List<String>,
    val installerPackage: String?
)

/** Installed-app inventory within Android 11+ package-visibility rules (no QUERY_ALL_PACKAGES). */
object AppInventory {
    val SENSITIVE_PERMISSIONS = setOf(
        android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO,
        android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION,
        android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.READ_MEDIA_IMAGES,
        android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.READ_SMS,
        android.Manifest.permission.BODY_SENSORS, android.Manifest.permission.REQUEST_INSTALL_PACKAGES
    )

    fun listVisibleApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val apps = try { pm.getInstalledApplications(PackageManager.GET_META_DATA) } catch (e: Exception) { emptyList() }
        return apps.map { ai ->
            val perms = try {
                pm.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.toList() ?: emptyList()
            } catch (e: Exception) { emptyList() }
            val version = try { pm.getPackageInfo(ai.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
            val installer = try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
                    pm.getInstallSourceInfo(ai.packageName).installingPackageName
                else @Suppress("DEPRECATION") pm.getInstallerPackageName(ai.packageName)
            } catch (e: Exception) { null }
            AppEntry(
                packageName = ai.packageName,
                label = ai.loadLabel(pm).toString(),
                isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                versionName = version,
                targetSdk = ai.targetSdkVersion,
                requestedPermissions = perms,
                installerPackage = installer
            )
        }.sortedBy { it.label.lowercase() }
    }

    fun sensitivePermissionCount(entry: AppEntry): Int =
        entry.requestedPermissions.count { it in SENSITIVE_PERMISSIONS }

    fun sensitiveBreakdown(apps: List<AppEntry>): Map<String, Int> {
        val keys = listOf(
            "Camera" to android.Manifest.permission.CAMERA,
            "Microphone" to android.Manifest.permission.RECORD_AUDIO,
            "Location" to android.Manifest.permission.ACCESS_FINE_LOCATION,
            "Contacts" to android.Manifest.permission.READ_CONTACTS,
            "SMS" to android.Manifest.permission.READ_SMS,
            "Install packages" to android.Manifest.permission.REQUEST_INSTALL_PACKAGES
        )
        return keys.associate { (label, perm) -> label to apps.count { perm in it.requestedPermissions } }
    }

    /** Heuristic only: many sensitive permissions + sideloaded installer. Never a malware verdict. */
    fun heuristicWarnings(entry: AppEntry): List<String> {
        val warnings = mutableListOf<String>()
        val count = sensitivePermissionCount(entry)
        if (count >= 4) warnings.add("Requests $count sensitive permissions")
        if (entry.installerPackage != null && entry.installerPackage !in KNOWN_STORES)
            warnings.add("Installed by '${entry.installerPackage}', not a known store")
        if (entry.targetSdk in 1..27) warnings.add("Targets very old Android (API ${entry.targetSdk}) — legacy permission model")
        return warnings
    }

    private val KNOWN_STORES = setOf(
        "com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket",
        "com.xiaomi.mipicks", "com.amazon.venezia", "com.android.packageinstaller", null
    )
}
