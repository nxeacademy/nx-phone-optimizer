package com.nx.optimizer

import com.nx.optimizer.domain.BenchmarkConsistency
import com.nx.optimizer.domain.BenchmarkConsistency.BenchmarkRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for [BenchmarkConsistency]. All expected values are computed
 * by hand from the datasets (population stddev), not copied from the code:
 *
 *  tight    [100,102,98,101,99]  mean 100, var (0+4+4+1+1)/5 = 2,     stddev √2 ≈ 1.41421,  CV ≈ 1.414 %
 *  variable [100,120,80,110,90]  mean 100, var (0+400+400+100+100)/5 = 200, stddev ≈ 14.14214, CV ≈ 14.142 %
 *  unstable [100,150,50]         mean 100, var (0+2500+2500)/3,       stddev ≈ 40.82483, CV ≈ 40.825 %
 */
class BenchmarkConsistencyTest {

    @Test fun tightSeries_meanStddevCvAndVerdict() {
        val s = BenchmarkConsistency.stats(listOf(100.0, 102.0, 98.0, 101.0, 99.0))
        assertEquals(5, s.count)
        assertEquals(100.0, s.mean, 1e-9)
        assertEquals(1.41421356, s.stddev, 1e-6)
        assertEquals(1.41421356, s.coefficientOfVariationPercent, 1e-6)
        assertEquals("Consistent", s.verdict)
    }

    @Test fun constantSeries_zeroVariationIsConsistent() {
        val s = BenchmarkConsistency.stats(listOf(50.0, 50.0, 50.0, 50.0))
        assertEquals(50.0, s.mean, 1e-9)
        assertEquals(0.0, s.stddev, 1e-9)
        assertEquals(0.0, s.coefficientOfVariationPercent, 1e-9)
        assertEquals("Consistent", s.verdict)
    }

    @Test fun spreadSeries_isVariable() {
        val s = BenchmarkConsistency.stats(listOf(100.0, 120.0, 80.0, 110.0, 90.0))
        assertEquals(100.0, s.mean, 1e-9)
        assertEquals(14.14213562, s.stddev, 1e-6)
        assertEquals(14.14213562, s.coefficientOfVariationPercent, 1e-6)
        assertEquals("Variable", s.verdict)
    }

    @Test fun wildSeries_isUnstableThrottlingVerdict() {
        val s = BenchmarkConsistency.stats(listOf(100.0, 150.0, 50.0))
        assertEquals(100.0, s.mean, 1e-9)
        assertEquals(40.82482905, s.stddev, 1e-6)
        assertEquals(40.82482905, s.coefficientOfVariationPercent, 1e-6)
        assertEquals("Unstable — device may be thermally throttling", s.verdict)
    }

    @Test fun verdictBoundaries_areStrict() {
        assertEquals("Consistent", BenchmarkConsistency.verdictFor(0.0))
        assertEquals("Consistent", BenchmarkConsistency.verdictFor(9.99))
        assertEquals("Variable", BenchmarkConsistency.verdictFor(10.0))
        assertEquals("Variable", BenchmarkConsistency.verdictFor(19.99))
        assertEquals("Unstable — device may be thermally throttling", BenchmarkConsistency.verdictFor(20.0))
        assertEquals("Unstable — device may be thermally throttling", BenchmarkConsistency.verdictFor(85.0))
    }

    @Test fun emptyAndSingleSeries_areInsufficientDataNotFakeConsistent() {
        val empty = BenchmarkConsistency.stats(emptyList())
        assertEquals(0, empty.count)
        assertEquals("Insufficient data", empty.verdict)

        val single = BenchmarkConsistency.stats(listOf(123.0))
        assertEquals(1, single.count)
        assertEquals(123.0, single.mean, 1e-9)
        assertEquals(0.0, single.stddev, 1e-9)
        assertEquals("Insufficient data", single.verdict)
    }

    @Test fun nonFiniteValues_areIgnoredAsFailedRuns() {
        val s = BenchmarkConsistency.stats(listOf(100.0, Double.NaN, 102.0, 98.0, Double.POSITIVE_INFINITY))
        assertEquals(3, s.count)
        assertEquals(100.0, s.mean, 1e-9)
        assertEquals("Consistent", s.verdict)
    }

    @Test fun analyzeRuns_worstSeriesDecidesOverallVerdict() {
        // int: tight (CV ≈ 1.41 %), float: variable (CV ≈ 14.14 %), mem: tight (CV ≈ 0.71 %)
        val runs = listOf(
            BenchmarkRun(intOps = 100.0, floatOps = 200.0, memMBps = 1000.0),
            BenchmarkRun(intOps = 102.0, floatOps = 240.0, memMBps = 1010.0),
            BenchmarkRun(intOps = 98.0, floatOps = 160.0, memMBps = 990.0),
            BenchmarkRun(intOps = 101.0, floatOps = 220.0, memMBps = 1005.0),
            BenchmarkRun(intOps = 99.0, floatOps = 180.0, memMBps = 995.0)
        )
        val report = BenchmarkConsistency.analyze(runs)
        assertEquals(100.0, report.intOps.mean, 1e-9)
        assertEquals(200.0, report.floatOps.mean, 1e-9)
        assertEquals(1000.0, report.memMBps.mean, 1e-9)
        assertEquals(28.28427125, report.floatOps.stddev, 1e-6)
        assertEquals(7.07106781, report.memMBps.stddev, 1e-6)
        assertEquals(0.70710678, report.memMBps.coefficientOfVariationPercent, 1e-6)
        assertEquals("Consistent", report.intOps.verdict)
        assertEquals("Variable", report.floatOps.verdict)
        assertEquals("Consistent", report.memMBps.verdict)
        assertEquals("Variable", report.overallVerdict)
        assertEquals(14.14213562, report.worstCoefficientOfVariationPercent, 1e-6)
    }

    @Test fun analyzeParallelLists_matchesRunBasedAnalysis() {
        val report = BenchmarkConsistency.analyze(
            intOps = listOf(100.0, 150.0, 50.0),
            floatOps = listOf(200.0, 200.0, 200.0),
            memMBps = listOf(1000.0, 1000.0, 1000.0)
        )
        assertEquals("Unstable — device may be thermally throttling", report.intOps.verdict)
        assertEquals("Consistent", report.floatOps.verdict)
        assertEquals("Unstable — device may be thermally throttling", report.overallVerdict)
    }

    @Test fun analyzeEmptyHistory_isInsufficientData() {
        val report = BenchmarkConsistency.analyze(emptyList())
        assertEquals("Insufficient data", report.overallVerdict)
        assertTrue(report.intOps.count == 0 && report.floatOps.count == 0 && report.memMBps.count == 0)
    }
}
