package com.nx.optimizer

import com.nx.optimizer.data.local.NetworkTestEntity
import com.nx.optimizer.domain.NetworkQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkQualityTest {
    private fun t(ts: Long, ms: Long, ok: Boolean = true) =
        NetworkTestEntity(timestamp = ts, target = "1.1.1.1:443", latencyMs = ms, success = ok)

    @Test fun emptyIsNull() { assertNull(NetworkQuality.analyze(emptyList())) }

    @Test fun gradeThresholds() {
        assertEquals("A", NetworkQuality.gradeFor(50.0, 10.0, 1.0))
        assertEquals("B", NetworkQuality.gradeFor(100.0, 25.0, 0.95))
        assertEquals("C", NetworkQuality.gradeFor(200.0, 50.0, 0.90))
        assertEquals("D", NetworkQuality.gradeFor(400.0, 100.0, 0.75))
        assertEquals("F", NetworkQuality.gradeFor(401.0, 0.0, 1.0))
        assertEquals("F", NetworkQuality.gradeFor(10.0, 0.0, 0.5))
    }
    @Test fun statsComputed() {
        val tests = listOf(t(1, 10), t(2, 20), t(3, 30), t(4, 0, ok = false))
        val r = NetworkQuality.analyze(tests)!!
        assertEquals(4, r.attempts); assertEquals(3, r.successes)
        assertEquals(0.75, r.successRate, 1e-9)
        assertEquals(20.0, r.meanMs, 1e-9)
        assertEquals(10L, r.bestMs); assertEquals(30L, r.worstMs)
    }
    @Test fun allFailed() {
        val r = NetworkQuality.analyze(listOf(t(1, 0, false), t(2, 0, false)))!!
        assertEquals("F", r.grade); assertEquals(0, r.successes)
    }
    @Test fun trendNeedsFour() {
        assertTrue(NetworkQuality.successTrend(listOf(t(1, 10))).contains("Not enough"))
    }
    @Test fun trendImproving() {
        val tests = listOf(t(1, 0, false), t(2, 0, false), t(3, 10), t(4, 12))
        assertTrue(NetworkQuality.successTrend(tests).startsWith("Improving"))
    }
}
