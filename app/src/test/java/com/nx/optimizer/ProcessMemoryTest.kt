package com.nx.optimizer

import com.nx.optimizer.platform.ProcessMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessMemoryTest {
    private val status = """
        Name:   com.nx.optimizer
        VmPeak:   512000 kB
        VmSize:   500000 kB
        VmRSS:     80000 kB
        VmData:    60000 kB
        VmStk:       132 kB
        VmExe:       100 kB
        VmLib:     20000 kB
        VmSwap:        0 kB
        Threads:   24
    """.trimIndent()

    @Test fun parsesStatus() {
        val s = ProcessMemory.parseStatus(status)
        assertEquals(500_000L, s.vmSizeKb); assertEquals(80_000L, s.vmRssKb)
        assertEquals(24, s.threads); assertEquals(512_000L, s.vmPeakKb)
        assertEquals(80_000L * 1024, s.rssBytes)
    }
    @Test fun missingFieldsAreMinusOne() {
        val s = ProcessMemory.parseStatus("Name: x")
        assertEquals(-1L, s.vmRssKb); assertEquals(-1, s.threads)
    }
    @Test fun parsesStatmPagesToBytes() {
        val m = ProcessMemory.parseStatm("1000 250 100 10 0 800 0", 4096)
        assertEquals(1000L * 4096, m["size"]); assertEquals(250L * 4096, m["resident"])
    }
    @Test fun statmTooShortIsEmpty() { assertTrue(ProcessMemory.parseStatm("1 2").isEmpty()) }
}
