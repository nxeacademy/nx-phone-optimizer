package com.nx.optimizer.platform

/**
 * Pure Kotlin parser for /proc/meminfo — the kernel's authoritative memory
 * accounting. Kept dependency-free (exactly like [ProcStatParser]) so the
 * parsing and the derived-pressure math are unit-testable on the JVM.
 *
 * /proc/meminfo lines look like:
 *   MemTotal:        8192000 kB
 *   HugePages_Total:       0        <- unitless counters have no "kB" suffix
 *
 * Every parsed line is kept in [MeminfoSnapshot.rawKbOrCount] (values in kB
 * when the line carries the kB unit, raw counts otherwise) so no kernel field
 * is ever silently dropped; the named fields are typed views over that map.
 * A named field is -1 when the kernel did not report it.
 */
data class MeminfoSnapshot(
    val memTotalKb: Long,
    val memFreeKb: Long,
    val memAvailableKb: Long,
    val buffersKb: Long,
    val cachedKb: Long,
    val swapCachedKb: Long,
    val activeKb: Long,
    val inactiveKb: Long,
    val activeAnonKb: Long,
    val inactiveAnonKb: Long,
    val activeFileKb: Long,
    val inactiveFileKb: Long,
    val unevictableKb: Long,
    val mlockedKb: Long,
    val swapTotalKb: Long,
    val swapFreeKb: Long,
    val dirtyKb: Long,
    val writebackKb: Long,
    val anonPagesKb: Long,
    val mappedKb: Long,
    val shmemKb: Long,
    val slabKb: Long,
    val sReclaimableKb: Long,
    val sUnreclaimKb: Long,
    val kernelStackKb: Long,
    val pageTablesKb: Long,
    val bounceKb: Long,
    val committedAsKb: Long,
    val vmallocTotalKb: Long,
    val vmallocUsedKb: Long,
    val cmaTotalKb: Long,
    val cmaFreeKb: Long,
    val lowTotalKb: Long,
    val lowFreeKb: Long,
    val highTotalKb: Long,
    val highFreeKb: Long,
    /** Every line the kernel printed: kB values for kB lines, raw counts for unitless lines. */
    val rawKbOrCount: Map<String, Long>
) {
    /** RAM actually in use: total minus what the kernel says is available for new workloads. */
    val memUsedKb: Long
        get() = if (memTotalKb >= 0 && memAvailableKb >= 0) memTotalKb - memAvailableKb else -1

    val memUsedPct: Double
        get() = if (memUsedKb >= 0 && memTotalKb > 0) memUsedKb * 100.0 / memTotalKb else -1.0

    val swapUsedKb: Long
        get() = if (swapTotalKb >= 0 && swapFreeKb >= 0) swapTotalKb - swapFreeKb else -1

    val swapUsedPct: Double
        get() = if (swapUsedKb >= 0 && swapTotalKb > 0) swapUsedKb * 100.0 / swapTotalKb else -1.0

    /** Page cache + buffers + reclaimable slab: memory that looks used but is reclaimable. */
    val reclaimableCacheKb: Long
        get() = listOf(cachedKb, buffersKb, sReclaimableKb)
            .filter { it >= 0 }.sum()

    /** Anonymous (non-file-backed) memory — the part that cannot simply be dropped. */
    val anonUsedKb: Long get() = anonPagesKb

    fun memTotalBytes(): Long = if (memTotalKb >= 0) memTotalKb * 1024 else -1
    fun memAvailableBytes(): Long = if (memAvailableKb >= 0) memAvailableKb * 1024 else -1
    fun swapTotalBytes(): Long = if (swapTotalKb >= 0) swapTotalKb * 1024 else -1

    /** Coarse pressure label for UI chips; thresholds on MemAvailable share of total. */
    fun pressureLabel(): String {
        if (memTotalKb <= 0 || memAvailableKb < 0) return "Unknown"
        val availPct = memAvailableKb * 100.0 / memTotalKb
        return when {
            availPct >= 40.0 -> "Comfortable"
            availPct >= 20.0 -> "Moderate"
            availPct >= 10.0 -> "High"
            else -> "Critical"
        }
    }
}

object ProcMeminfoParser {

    /** One parsed line: name -> value, plus whether the value was expressed in kB. */
    data class Entry(val name: String, val value: Long, val inKb: Boolean)

    fun parseLine(line: String): Entry? {
        val trimmed = line.trim()
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return null
        val name = trimmed.substring(0, colon).trim()
        if (name.isEmpty()) return null
        val rest = trimmed.substring(colon + 1).trim()
        if (rest.isEmpty()) return null
        val parts = rest.split(Regex("\\s+"))
        val value = parts[0].toLongOrNull() ?: return null
        val inKb = parts.size > 1 && parts[1].equals("kB", ignoreCase = true)
        return Entry(name, value, inKb)
    }

    fun parse(content: String): MeminfoSnapshot {
        val raw = LinkedHashMap<String, Long>()
        for (line in content.lineSequence()) {
            val e = parseLine(line) ?: continue
            raw[e.name] = e.value // a repeated key keeps the kernel's last value
        }
        fun v(key: String): Long = raw[key] ?: -1L
        return MeminfoSnapshot(
            memTotalKb = v("MemTotal"),
            memFreeKb = v("MemFree"),
            memAvailableKb = v("MemAvailable"),
            buffersKb = v("Buffers"),
            cachedKb = v("Cached"),
            swapCachedKb = v("SwapCached"),
            activeKb = v("Active"),
            inactiveKb = v("Inactive"),
            activeAnonKb = v("Active(anon)"),
            inactiveAnonKb = v("Inactive(anon)"),
            activeFileKb = v("Active(file)"),
            inactiveFileKb = v("Inactive(file)"),
            unevictableKb = v("Unevictable"),
            mlockedKb = v("Mlocked"),
            swapTotalKb = v("SwapTotal"),
            swapFreeKb = v("SwapFree"),
            dirtyKb = v("Dirty"),
            writebackKb = v("Writeback"),
            anonPagesKb = v("AnonPages"),
            mappedKb = v("Mapped"),
            shmemKb = v("Shmem"),
            slabKb = v("Slab"),
            sReclaimableKb = v("SReclaimable"),
            sUnreclaimKb = v("SUnreclaim"),
            kernelStackKb = v("KernelStack"),
            pageTablesKb = v("PageTables"),
            bounceKb = v("Bounce"),
            committedAsKb = v("Committed_AS"),
            vmallocTotalKb = v("VmallocTotal"),
            vmallocUsedKb = v("VmallocUsed"),
            cmaTotalKb = v("CmaTotal"),
            cmaFreeKb = v("CmaFree"),
            lowTotalKb = v("LowTotal"),
            lowFreeKb = v("LowFree"),
            highTotalKb = v("HighTotal"),
            highFreeKb = v("HighFree"),
            rawKbOrCount = raw
        )
    }

    /** Live read; empty snapshot (all -1) when /proc is unreadable instead of throwing. */
    fun readProcMeminfo(): MeminfoSnapshot = try {
        parse(java.io.File("/proc/meminfo").readText())
    } catch (e: Exception) {
        parse("")
    }
}
