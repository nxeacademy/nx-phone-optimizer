package com.nx.optimizer

import com.nx.optimizer.platform.ProcStatParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProcStatParserTest {
    private val sample = """
        cpu  100 0 100 800 0 0 0 0 0 0
        cpu0 60 0 40 300 0 0 0 0 0 0
        cpu1 40 0 60 500 0 0 0 0 0 0
        intr 12345
    """.trimIndent()

    @Test fun aggregateParses() {
        val agg = ProcStatParser.parseAggregate(sample)
        assertEquals(100L, agg!!.user); assertEquals(800L, agg.idle)
    }
    @Test fun perCoreParses() {
        val cores = ProcStatParser.parsePerCore(sample)
        assertEquals(2, cores.size); assertEquals(60L, cores[0].user)
    }
    @Test fun usageMath() {
        val a = ProcStatParser.parseLine("cpu 100 0 0 900 0 0 0 0")!!
        val b = ProcStatParser.parseLine("cpu 200 0 0 1800 0 0 0 0")!!
        assertEquals(10.0, ProcStatParser.usagePercent(a, b), 0.001)
    }
    @Test fun malformedReturnsNull() {
        assertNull(ProcStatParser.parseLine("intr 1 2 3"))
        assertNull(ProcStatParser.parseLine("cpu x y z"))
    }
}
