package com.nx.optimizer

import com.nx.optimizer.platform.ProcMeminfoParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcMeminfoParserTest {

    /** Trimmed but realistic Pixel-class /proc/meminfo (8 GB RAM, zram swap). */
    private val fixture = """
        MemTotal:        7792452 kB
        MemFree:          312480 kB
        MemAvailable:    4156388 kB
        Buffers:          131072 kB
        Cached:          2876544 kB
        SwapCached:        24576 kB
        Active:          3980124 kB
        Inactive:        2871232 kB
        Active(anon):    2134568 kB
        Inactive(anon):  1048576 kB
        Active(file):    1845556 kB
        Inactive(file):  1822656 kB
        Unevictable:       65536 kB
        Mlocked:           65536 kB
        SwapTotal:       4194304 kB
        SwapFree:        3145728 kB
        Dirty:              1024 kB
        Writeback:             0 kB
        AnonPages:       3100672 kB
        Mapped:           524288 kB
        Shmem:            131072 kB
        KReclaimable:     262144 kB
        Slab:             393216 kB
        SReclaimable:     262144 kB
        SUnreclaim:       131072 kB
        KernelStack:       32768 kB
        PageTables:        65536 kB
        Bounce:                0 kB
        Committed_AS:   33554432 kB
        VmallocTotal:   263061440 kB
        VmallocUsed:       98304 kB
        CmaTotal:         524288 kB
        CmaFree:          262144 kB
        LowTotal:        7792452 kB
        LowFree:          312480 kB
        HighTotal:             0 kB
        HighFree:              0 kB
        HugePages_Total:       0
        HugePages_Free:        0
        Hugepagesize:       2048 kB
        VendorCustomField:  4242 kB
    """.trimIndent()

    @Test fun headlineFieldsParse() {
        val s = ProcMeminfoParser.parse(fixture)
        assertEquals(7792452L, s.memTotalKb)
        assertEquals(312480L, s.memFreeKb)
        assertEquals(4156388L, s.memAvailableKb)
        assertEquals(4194304L, s.swapTotalKb)
        assertEquals(3145728L, s.swapFreeKb)
        assertEquals(2876544L, s.cachedKb)
        assertEquals(393216L, s.slabKb)
        assertEquals(262144L, s.sReclaimableKb)
        assertEquals(131072L, s.sUnreclaimKb)
    }

    @Test fun parenthesisedKeysParse() {
        val s = ProcMeminfoParser.parse(fixture)
        assertEquals(2134568L, s.activeAnonKb)
        assertEquals(1048576L, s.inactiveAnonKb)
        assertEquals(1845556L, s.activeFileKb)
        assertEquals(1822656L, s.inactiveFileKb)
    }

    @Test fun derivedUsedAndSwapMath() {
        val s = ProcMeminfoParser.parse(fixture)
        assertEquals(7792452L - 4156388L, s.memUsedKb)
        assertEquals(4194304L - 3145728L, s.swapUsedKb)
        assertEquals(25.0, s.swapUsedPct, 0.001)
        assertTrue(s.memUsedPct > 46.0 && s.memUsedPct < 47.0)
    }

    @Test fun derivedBytesAndCache() {
        val s = ProcMeminfoParser.parse(fixture)
        assertEquals(7792452L * 1024, s.memTotalBytes())
        assertEquals(4156388L * 1024, s.memAvailableBytes())
        // cached + buffers + SReclaimable
        assertEquals(2876544L + 131072L + 262144L, s.reclaimableCacheKb)
        assertEquals(3100672L, s.anonUsedKb)
    }

    @Test fun pressureLabelFromFixture() {
        // 4,156,388 / 7,792,452 ≈ 53% available -> Comfortable
        assertEquals("Comfortable", ProcMeminfoParser.parse(fixture).pressureLabel())
        val tight = ProcMeminfoParser.parse("MemTotal: 1000 kB\nMemAvailable: 50 kB")
        assertEquals("Critical", tight.pressureLabel())
    }

    @Test fun unitlessAndUnknownKeysKeptInRaw() {
        val s = ProcMeminfoParser.parse(fixture)
        assertEquals(0L, s.rawKbOrCount["HugePages_Total"])
        assertEquals(4242L, s.rawKbOrCount["VendorCustomField"])
        assertEquals(2048L, s.rawKbOrCount["Hugepagesize"])
    }

    @Test fun parseLineShapes() {
        val kb = ProcMeminfoParser.parseLine("MemTotal:        7792452 kB")!!
        assertEquals("MemTotal", kb.name); assertEquals(7792452L, kb.value); assertTrue(kb.inKb)
        val count = ProcMeminfoParser.parseLine("HugePages_Total:       0")!!
        assertEquals(0L, count.value); assertEquals(false, count.inKb)
        assertNull(ProcMeminfoParser.parseLine("no colon here"))
        assertNull(ProcMeminfoParser.parseLine("Bad: notanumber kB"))
        assertNull(ProcMeminfoParser.parseLine(""))
        assertNull(ProcMeminfoParser.parseLine(": 12 kB"))
    }

    @Test fun emptyContentYieldsUnknowns() {
        val s = ProcMeminfoParser.parse("")
        assertEquals(-1L, s.memTotalKb)
        assertEquals(-1L, s.memUsedKb)
        assertEquals(-1.0, s.memUsedPct, 0.0)
        assertEquals(-1.0, s.swapUsedPct, 0.0)
        assertEquals("Unknown", s.pressureLabel())
        assertTrue(s.rawKbOrCount.isEmpty())
    }

    @Test fun malformedLinesAreSkippedNotFatal() {
        val s = ProcMeminfoParser.parse("garbage line\nMemTotal: 2048 kB\n::: \nMemFree: 1024 kB")
        assertEquals(2048L, s.memTotalKb)
        assertEquals(1024L, s.memFreeKb)
        assertEquals(2, s.rawKbOrCount.size)
    }

    @Test fun noSwapDeviceReportsZeroSwap() {
        val s = ProcMeminfoParser.parse("MemTotal: 4096000 kB\nMemAvailable: 2048000 kB\nSwapTotal: 0 kB\nSwapFree: 0 kB")
        assertEquals(0L, s.swapUsedKb)
        assertEquals(-1.0, s.swapUsedPct, 0.0) // divide-by-zero guarded, not NaN
    }
}
