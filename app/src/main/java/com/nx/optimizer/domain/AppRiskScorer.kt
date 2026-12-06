package com.nx.optimizer.domain

import com.nx.optimizer.platform.AppEntry

/**
 * Transparent per-app risk scoring for the Security dashboard (pure Kotlin).
 *
 * The score is a HEURISTIC TRIAGE AID, not a malware verdict — the UI always
 * shows the reasons next to the score. Documented weights:
 *  - each sensitive permission requested: +8 (camera/mic/location/contacts/SMS/
 *    storage/install-packages set from AppInventory.SENSITIVE_PERMISSIONS)
 *  - installed by an unknown source (not a known store): +20
 *  - targets a legacy Android (API ≤ 27, pre-runtime-permission enforcement era): +15
 *  - system app: −20 (preinstalled system apps are baseline, floored at 0)
 * Bands: 0–19 Low, 20–39 Moderate, 40–59 Elevated, 60+ High.
 */
object AppRiskScorer {
    data class RiskAssessment(
        val packageName: String,
        val score: Int,
        val band: String,
        val reasons: List<String>
    )

    const val POINTS_PER_SENSITIVE_PERMISSION = 8
    const val POINTS_UNKNOWN_INSTALLER = 20
    const val POINTS_LEGACY_TARGET = 15
    const val POINTS_SYSTEM_APP_DISCOUNT = -20

    private val KNOWN_STORES = setOf(
        "com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket",
        "com.xiaomi.mipicks", "com.amazon.venezia", "com.android.packageinstaller"
    )

    fun assess(app: AppEntry): RiskAssessment {
        var score = 0
        val reasons = mutableListOf<String>()
        val sensitive = app.requestedPermissions.count { it in SENSITIVE_PERMISSION_NAMES }
        if (sensitive > 0) {
            score += sensitive * POINTS_PER_SENSITIVE_PERMISSION
            reasons.add("$sensitive sensitive permission(s) requested (+${sensitive * POINTS_PER_SENSITIVE_PERMISSION})")
        }
        if (app.installerPackage != null && app.installerPackage !in KNOWN_STORES) {
            score += POINTS_UNKNOWN_INSTALLER
            reasons.add("Installed by '${app.installerPackage}', not a known store (+$POINTS_UNKNOWN_INSTALLER)")
        }
        if (app.targetSdk in 1..27) {
            score += POINTS_LEGACY_TARGET
            reasons.add("Targets legacy Android API ${app.targetSdk} (+$POINTS_LEGACY_TARGET)")
        }
        if (app.isSystem) {
            score += POINTS_SYSTEM_APP_DISCOUNT
            reasons.add("System app baseline ($POINTS_SYSTEM_APP_DISCOUNT)")
        }
        val clamped = score.coerceIn(0, 100)
        return RiskAssessment(app.packageName, clamped, bandFor(clamped), reasons)
    }

    fun bandFor(score: Int): String = when {
        score >= 60 -> "High"
        score >= 40 -> "Elevated"
        score >= 20 -> "Moderate"
        else -> "Low"
    }

    /** Worst-first ordering for the flagged list. */
    fun rank(apps: List<AppEntry>): List<Pair<AppEntry, RiskAssessment>> =
        apps.map { it to assess(it) }.sortedWith(compareByDescending<Pair<AppEntry, RiskAssessment>> { it.second.score }.thenBy { it.first.label.lowercase() })

    private val SENSITIVE_PERMISSION_NAMES = setOf(
        "android.permission.CAMERA", "android.permission.RECORD_AUDIO",
        "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.READ_EXTERNAL_STORAGE", "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_CONTACTS", "android.permission.READ_SMS",
        "android.permission.BODY_SENSORS", "android.permission.REQUEST_INSTALL_PACKAGES"
    )
}
