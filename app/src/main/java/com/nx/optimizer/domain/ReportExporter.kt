package com.nx.optimizer.domain

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds and exports a plain-text security / optimization report.
 *
 * Pure Kotlin + java.io only: no Android APIs, so [buildReport] is fully
 * unit-testable on the JVM. The caller supplies real measured values in
 * [ReportSummary] — this class never invents numbers; anything not supplied
 * is printed as "n/a" rather than a fabricated figure.
 *
 * Typical use: build a summary from the security scan + DeviceMetrics, then
 * `export(summary, context.getExternalFilesDir(null) ?: context.filesDir)`
 * and share the returned File. Writing is blocking IO — call off the main
 * thread (e.g. `withContext(Dispatchers.IO)`).
 */
object ReportExporter {

    /**
     * All data a report can contain. Counts/strings default to empty and the
     * measured numbers are nullable so missing measurements stay visibly
     * missing in the output.
     */
    data class ReportSummary(
        val generatedAtMillis: Long = System.currentTimeMillis(),
        /** Security section. */
        val appsChecked: Int = 0,
        val riskyApps: List<String> = emptyList(),
        val warnings: List<String> = emptyList(),
        /** Battery section (percent 0..100, temp in °C). */
        val batteryLevelPercent: Int? = null,
        val batteryTempC: Double? = null,
        val batteryHealth: String? = null,
        /** Storage section (bytes). */
        val storageTotalBytes: Long? = null,
        val storageFreeBytes: Long? = null,
        val largeFileCount: Int = 0,
        val duplicateGroupCount: Int = 0,
        val duplicateWastedBytes: Long = 0,
        /** Overall device health score 0..100 (e.g. NativeBridge.safeHealthScore). */
        val healthScore: Int? = null,
    )

    /** Renders [summary] as a human-readable plain-text report. */
    fun buildReport(summary: ReportSummary): String {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("NX Phone Optimizer — Security & Optimization Report")
        sb.appendLine("Generated: ${dateFmt.format(Date(summary.generatedAtMillis))}")
        sb.appendLine("==================================================")
        sb.appendLine()

        sb.appendLine("DEVICE HEALTH")
        sb.appendLine("  Health score: ${summary.healthScore?.let { "$it / 100" } ?: "n/a"}")
        sb.appendLine()

        sb.appendLine("SECURITY")
        sb.appendLine("  Apps checked: ${summary.appsChecked}")
        sb.appendLine("  Risky apps: ${summary.riskyApps.size}")
        summary.riskyApps.forEach { sb.appendLine("    - $it") }
        sb.appendLine("  Warnings: ${summary.warnings.size}")
        summary.warnings.forEach { sb.appendLine("    - $it") }
        sb.appendLine()

        sb.appendLine("BATTERY")
        sb.appendLine("  Level: ${summary.batteryLevelPercent?.let { "$it%" } ?: "n/a"}")
        sb.appendLine("  Temperature: ${summary.batteryTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "n/a"}")
        sb.appendLine("  Health: ${summary.batteryHealth ?: "n/a"}")
        sb.appendLine()

        sb.appendLine("STORAGE")
        val total = summary.storageTotalBytes
        val free = summary.storageFreeBytes
        if (total != null && free != null && total > 0) {
            val used = total - free
            val usedPct = used * 100.0 / total
            sb.appendLine("  Total: ${formatBytes(total)}")
            sb.appendLine("  Used: ${formatBytes(used)} (${String.format(Locale.US, "%.1f", usedPct)}%)")
            sb.appendLine("  Free: ${formatBytes(free)}")
        } else {
            sb.appendLine("  Total: ${total?.let { formatBytes(it) } ?: "n/a"}")
            sb.appendLine("  Free: ${free?.let { formatBytes(it) } ?: "n/a"}")
        }
        sb.appendLine("  Large files found: ${summary.largeFileCount}")
        sb.appendLine("  Duplicate groups: ${summary.duplicateGroupCount}")
        sb.appendLine("  Space wasted by duplicates: ${formatBytes(summary.duplicateWastedBytes)}")
        sb.appendLine()
        sb.appendLine("— End of report —")
        return sb.toString()
    }

    /**
     * Writes [buildReport] output into [directory] (created if missing) and
     * returns the written File. Default name: `nx-report-yyyyMMdd-HHmmss.txt`.
     * A caller-supplied [fileName] is sanitized to a plain file name so it
     * cannot escape [directory].
     *
     * @throws java.io.IOException if the directory cannot be created or the
     * file cannot be written — the caller decides how to surface that.
     */
    fun export(summary: ReportSummary, directory: File, fileName: String? = null): File {
        if (!directory.exists()) directory.mkdirs()
        val name = (fileName?.takeIf { it.isNotBlank() } ?: defaultFileName(summary.generatedAtMillis))
            .let { File(it).name } // strip any path components
            .ifBlank { defaultFileName(summary.generatedAtMillis) }
        val out = File(directory, name)
        out.bufferedWriter(Charsets.UTF_8).use { it.write(buildReport(summary)) }
        return out
    }

    private fun defaultFileName(atMillis: Long): String =
        "nx-report-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(atMillis)) + ".txt"

    /** Human-readable byte size, e.g. 1536 -> "1.5 KB". */
    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "n/a"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = "B"
        for (u in units) {
            if (value < 1024.0) break
            value /= 1024.0
            unit = u
        }
        return String.format(Locale.US, "%.1f %s", value, unit)
    }
}
