package com.nx.optimizer.platform

/** Pure Kotlin parser for /proc/stat content — the same format the C++ engine reads.
 * Kept dependency-free so it is unit-testable on the JVM and usable for per-core UI. */
data class CpuTimesKt(val user: Long, val nice: Long, val system: Long, val idle: Long,
                     val iowait: Long, val irq: Long, val softirq: Long, val steal: Long) {
    fun total(): Long = user + nice + system + idle + iowait + irq + softirq + steal
    fun idleAll(): Long = idle + iowait
}

object ProcStatParser {
    fun parseLine(line: String): CpuTimesKt? {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 9) return null
        if (!parts[0].startsWith("cpu")) return null
        val nums = parts.drop(1).map { it.toLongOrNull() ?: return null }
        return CpuTimesKt(nums[0], nums[1], nums[2], nums[3], nums[4], nums[5], nums[6], nums[7])
    }

    fun parseAggregate(content: String): CpuTimesKt? =
        content.lineSequence().firstOrNull { it.startsWith("cpu ") }?.let { parseLine(it) }

    fun parsePerCore(content: String): List<CpuTimesKt> =
        content.lineSequence()
            .filter { it.length > 3 && it.startsWith("cpu") && it[3].isDigit() }
            .mapNotNull { parseLine(it) }
            .toList()

    fun usagePercent(prev: CpuTimesKt, cur: CpuTimesKt): Double {
        val totalDiff = cur.total() - prev.total()
        if (totalDiff <= 0) return -1.0
        val idleDiff = cur.idleAll() - prev.idleAll()
        return 100.0 * (1.0 - idleDiff.toDouble() / totalDiff.toDouble())
    }

    fun readProcStat(): String = try {
        java.io.File("/proc/stat").readText()
    } catch (e: Exception) { "" }
}
