package com.nx.optimizer.platform

/**
 * The permission contract of the app, as data (unit-tested, and cross-checked
 * against the real AndroidManifest.xml by ManifestPermissionsTest).
 *
 * v1.1.0 shipped with only 6 manifest declarations — SYSTEM_ALERT_WINDOW and
 * PACKAGE_USAGE_STATS were missing, so the floating sidebar and game
 * detection could NEVER work on a real phone no matter how correct their
 * code was. This object is the single list every feature's requirement is
 * checked against, so that class of failure is caught by a test, not a user.
 */
object PermissionRequirements {
    /** Every uses-permission the app must declare, by feature. */
    val REQUIRED_MANIFEST_PERMISSIONS: Map<String, String> = linkedMapOf(
        "android.permission.INTERNET" to "Latency test + connectivity (Module I)",
        "android.permission.ACCESS_NETWORK_STATE" to "Connectivity snapshot (Module I)",
        "android.permission.VIBRATE" to "Warning notifications",
        "android.permission.POST_NOTIFICATIONS" to "Battery/thermal warning notifications",
        "android.permission.FOREGROUND_SERVICE" to "Foreground services (monitoring, sidebar, screenshot)",
        "android.permission.FOREGROUND_SERVICE_SPECIAL_USE" to "MonitoringService + FloatingAssistantService (specialUse)",
        "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" to "ScreenshotService (mediaProjection FGS type)",
        "android.permission.SYSTEM_ALERT_WINDOW" to "Floating sidebar overlay (Module D)",
        "android.permission.PACKAGE_USAGE_STATS" to "Game detection + per-app usage (Modules C/I)",
        "android.permission.QUERY_ALL_PACKAGES" to "Game Library + security app inventory (Modules C/E)",
        "android.permission.ACCESS_NOTIFICATION_POLICY" to "Sidebar focus mode (DND filter)",
        "android.permission.READ_MEDIA_IMAGES" to "MediaStore image totals (Module H)",
        "android.permission.READ_MEDIA_VIDEO" to "MediaStore video totals (Module H)",
        "android.permission.READ_MEDIA_AUDIO" to "MediaStore audio totals (Module H)",
        "android.permission.READ_EXTERNAL_STORAGE" to "MediaStore totals on Android <= 12 (Module H)"
    )

    /** Runtime-requested media permissions per API level (Module H). */
    fun mediaPermissionsForSdk(sdkInt: Int): List<String> = if (sdkInt >= 33) listOf(
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO"
    ) else listOf("android.permission.READ_EXTERNAL_STORAGE")
}
