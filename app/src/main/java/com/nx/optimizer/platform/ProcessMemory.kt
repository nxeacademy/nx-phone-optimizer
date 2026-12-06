package com.nx.optimizer.platform

/** Own-process memory from /proc/self/status + /proc/self/statm (pure parsers + readers).
 * NX reports only its OWN memory — Android gives no legitimate way to read other
 * apps' memory without special access, and NX does not pretend otherwise. */
data class ProcessStatus(
    val vmSizeKb: Long, val vmRssKb: Long, val vmDataKb: Long, val vmStkKb: Long,
    val vmExeKb: Long, val vmLibKb: Long, val vmSwapKb: Long, val threads: Int, val vmPeakKb: Long
) {
    val rssBytes get() = vmRssKb * 1024
    val sizeBytes get() = vmSizeKb * 1024
}

object ProcessMemory {
    fun parseStatus(content: String): ProcessStatus {
        fun kb(key: String): Long {
            val line = content.lineSequence().firstOrNull { it.startsWith("$key:") } ?: return -1
            return line.filter { it.isDigit() }.toLongOrNull() ?: -1
        }
        fun num(key: String): Int {
            val line = content.lineSequence().firstOrNull { it.startsWith("$key:") } ?: return -1
            return line.filter { it.isDigit() }.toIntOrNull() ?: -1
        }
        return ProcessStatus(
            vmSizeKb = kb("VmSize"), vmRssKb = kb("VmRSS"), vmDataKb = kb("VmData"),
            vmStkKb = kb("VmStk"), vmExeKb = kb("VmExe"), vmLibKb = kb("VmLib"),
            vmSwapKb = kb("VmSwap"), threads = num("Threads"), vmPeakKb = kb("VmPeak")
        )
    }

    /** statm fields are in pages: size, resident, shared, text, lib, data, dirty. */
    fun parseStatm(content: String, pageSizeBytes: Long = 4096): Map<String, Long> {
        val parts = content.trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
        if (parts.size < 7) return emptyMap()
        val keys = listOf("size", "resident", "shared", "text", "lib", "data", "dirty")
        return keys.zip(parts.map { it * pageSizeBytes }).toMap()
    }

    fun readSelfStatus(): ProcessStatus? = try {
        parseStatus(java.io.File("/proc/self/status").readText())
    } catch (e: Exception) { null }

    fun readSelfStatm(): Map<String, Long> = try {
        parseStatm(java.io.File("/proc/self/statm").readText())
    } catch (e: Exception) { emptyMap() }
}
