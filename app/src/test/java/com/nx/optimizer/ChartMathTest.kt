package com.nx.optimizer

import com.nx.optimizer.presentation.charts.ChartMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hand-computed tests for [ChartMath]. Every expected value below was
 * worked out by hand from the documented formulas (see the KDoc in
 * ChartMath.kt), not copied from the implementation's output.
 */
class ChartMathTest {

    private val eps = 0.001f

    private fun assertListEquals(expected: List<Float>, actual: List<Float>) {
        assertEquals("size: expected $expected got $actual", expected.size, actual.size)
        expected.forEachIndexed { i, e -> assertEquals("index $i", e.toDouble(), actual[i].toDouble(), eps.toDouble()) }
    }

    // ---------------------------------------------------------------
    // niceMax / niceFloor — the 1 / 2 / 2.5 / 5 / 10 ladder
    // ---------------------------------------------------------------

    @Test fun niceMax_ladder() {
        assertEquals(1f, ChartMath.niceMax(0f), eps)          // non-positive -> 1
        assertEquals(1f, ChartMath.niceMax(-5f), eps)
        assertEquals(1f, ChartMath.niceMax(Float.NaN), eps)
        assertEquals(1f, ChartMath.niceMax(1f), eps)
        assertEquals(2f, ChartMath.niceMax(2f), eps)
        assertEquals(2.5f, ChartMath.niceMax(2.5f), eps)
        assertEquals(5f, ChartMath.niceMax(3f), eps)          // 3 -> next rung 5
        assertEquals(5f, ChartMath.niceMax(5f), eps)
        assertEquals(10f, ChartMath.niceMax(7f), eps)         // 7 -> 10
        assertEquals(25f, ChartMath.niceMax(23f), eps)        // 2.3 x10 -> 2.5 x10
        assertEquals(100f, ChartMath.niceMax(100f), eps)
        assertEquals(200f, ChartMath.niceMax(101f), eps)      // 1.01 x100 -> 2 x100
        assertEquals(1000f, ChartMath.niceMax(999f), eps)     // 9.99 x100 -> 10 x100
        assertEquals(0.5f, ChartMath.niceMax(0.4f), eps)      // 4 x0.1 -> 5 x0.1
        assertEquals(0.1f, ChartMath.niceMax(0.09f), eps)     // 9 x0.01 -> 10 x0.01
    }

    @Test fun niceFloor_ladder() {
        assertEquals(0f, ChartMath.niceFloor(0f), eps)
        assertEquals(0f, ChartMath.niceFloor(-3f), eps)
        assertEquals(5f, ChartMath.niceFloor(7f), eps)        // 7 -> rung below is 5
        assertEquals(20f, ChartMath.niceFloor(23f), eps)      // 2.3 x10 -> 2 x10
        assertEquals(2.5f, ChartMath.niceFloor(3f), eps)
        assertEquals(100f, ChartMath.niceFloor(100f), eps)
        assertEquals(1f, ChartMath.niceFloor(1.9f), eps)
    }

    // ---------------------------------------------------------------
    // Scales
    // ---------------------------------------------------------------

    @Test fun scaleFor_emptyIsNeutral() {
        assertEquals(ChartMath.Scale(0f, 1f), ChartMath.scaleFor(emptyList()))
        assertEquals(ChartMath.Scale(0f, 1f), ChartMath.scaleFor(listOf(Float.NaN)))
    }

    @Test fun scaleFor_padsDataByFivePercent() {
        // [10,20]: span 10, pad 0.5 each side -> (9.5, 20.5)
        val s = ChartMath.scaleFor(listOf(10f, 20f), includeZero = false)
        assertEquals(9.5f, s.min, eps)
        assertEquals(20.5f, s.max, eps)
        assertEquals(11f, s.range, eps)
        assertEquals(0.5f, s.fractionOf(15f), eps)            // (15-9.5)/11 = 0.5
    }

    @Test fun scaleFor_includeZero() {
        val s = ChartMath.scaleFor(listOf(10f, 20f), includeZero = true)
        assertEquals(0f, s.min, eps)
        assertEquals(20f, s.max, eps)
        val neg = ChartMath.scaleFor(listOf(-30f, -10f), includeZero = true)
        assertEquals(-30f, neg.min, eps)
        assertEquals(0f, neg.max, eps)
    }

    @Test fun scaleFor_flatAndSingleExpand() {
        // flat 5: pad = max(1, 0.5) = 1 -> (4, 6)
        val flat = ChartMath.scaleFor(listOf(5f, 5f, 5f))
        assertEquals(4f, flat.min, eps)
        assertEquals(6f, flat.max, eps)
        // flat 0: pad = max(1, 0) = 1 -> (-1, 1)
        val zero = ChartMath.scaleFor(listOf(0f, 0f))
        assertEquals(-1f, zero.min, eps)
        assertEquals(1f, zero.max, eps)
        // single 8: pad = max(1, 0.8) = 1 -> (7, 9)
        val single = ChartMath.scaleFor(listOf(8f))
        assertEquals(7f, single.min, eps)
        assertEquals(9f, single.max, eps)
    }

    @Test fun barScale_usesNiceMaxFromZero() {
        val s = ChartMath.barScale(listOf(3f, 7f))            // niceMax(7) = 10
        assertEquals(0f, s.min, eps)
        assertEquals(10f, s.max, eps)
        assertEquals(ChartMath.Scale(0f, 1f), ChartMath.barScale(emptyList()))
        assertEquals(1f, ChartMath.barScale(listOf(-5f)).max, eps) // all negative -> axis 0..1
    }

    // ---------------------------------------------------------------
    // fraction / normalize / gridValues
    // ---------------------------------------------------------------

    @Test fun fraction_clampsAndHandlesDegenerate() {
        assertEquals(0.5f, ChartMath.fraction(5f, 0f, 10f), eps)
        assertEquals(0f, ChartMath.fraction(-1f, 0f, 10f), eps)   // clamped low
        assertEquals(1f, ChartMath.fraction(11f, 0f, 10f), eps)   // clamped high
        assertEquals(0.5f, ChartMath.fraction(5f, 5f, 5f), eps)   // zero range -> middle
        assertEquals(0.5f, ChartMath.fraction(Float.NaN, 0f, 10f), eps)
    }

    @Test fun normalize_explicitBounds() {
        assertListEquals(listOf(0f, 0.5f, 1f), ChartMath.normalize(listOf(0f, 5f, 10f), 0f, 10f))
        assertListEquals(listOf(0.5f, 0.5f), ChartMath.normalize(listOf(1f, 2f), 5f, 5f))
        assertListEquals(listOf(0f, 1f), ChartMath.normalize(listOf(-5f, 15f), 0f, 10f)) // clamped
    }

    @Test fun normalize_dataBounds() {
        assertListEquals(listOf(0f, 0.5f, 1f), ChartMath.normalize(listOf(10f, 20f, 30f)))
        assertListEquals(listOf(0.5f, 0.5f, 0.5f), ChartMath.normalize(listOf(7f, 7f, 7f))) // flat -> middle
        assertTrue(ChartMath.normalize(emptyList()).isEmpty())
        assertListEquals(listOf(0.5f), ChartMath.normalize(listOf(42f)))                     // single -> middle
    }

    @Test fun gridValues_evenSpacing() {
        assertListEquals(listOf(0f, 2.5f, 5f, 7.5f, 10f), ChartMath.gridValues(ChartMath.Scale(0f, 10f), 5))
        assertListEquals(listOf(0f), ChartMath.gridValues(ChartMath.Scale(0f, 10f), 1))
        assertTrue(ChartMath.gridValues(ChartMath.Scale(0f, 10f), 0).isEmpty())
        assertListEquals(listOf(-4f, 6f), ChartMath.gridValues(ChartMath.Scale(-4f, 6f), 2))
    }

    // ---------------------------------------------------------------
    // Aggregation
    // ---------------------------------------------------------------

    @Test fun bucketAverage_evenSplit() {
        // {1,2} -> 1.5, {3,4} -> 3.5
        assertListEquals(listOf(1.5f, 3.5f), ChartMath.bucketAverage(listOf(1f, 2f, 3f, 4f), 2))
        // floor(i*3/6): buckets {2,4}, {6,8}, {10,12} -> 3, 7, 11
        assertListEquals(listOf(3f, 7f, 11f), ChartMath.bucketAverage(listOf(2f, 4f, 6f, 8f, 10f, 12f), 3))
    }

    @Test fun bucketAverage_unevenSplitFirstBucketTakesExtra() {
        // floor(i*2/5): i=0,1,2 -> bucket 0; i=3,4 -> bucket 1 => {1,2,3}=2.0, {4,5}=4.5
        assertListEquals(listOf(2.0f, 4.5f), ChartMath.bucketAverage(listOf(1f, 2f, 3f, 4f, 5f), 2))
    }

    @Test fun bucketAverage_edgeCases() {
        assertListEquals(listOf(1f, 2f, 3f), ChartMath.bucketAverage(listOf(1f, 2f, 3f), 5)) // buckets >= size -> copy
        assertTrue(ChartMath.bucketAverage(listOf(1f, 2f), 0).isEmpty())
        assertTrue(ChartMath.bucketAverage(emptyList(), 3).isEmpty())
        assertListEquals(listOf(9f), ChartMath.bucketAverage(listOf(9f), 1))
    }

    @Test fun movingAverage_trailingWindow() {
        // window 2: [1, (1+2)/2, (2+3)/2, (3+4)/2]
        assertListEquals(listOf(1f, 1.5f, 2.5f, 3.5f), ChartMath.movingAverage(listOf(1f, 2f, 3f, 4f), 2))
        // window 3: [2, (2+4)/2, (2+4+6)/3]
        assertListEquals(listOf(2f, 3f, 4f), ChartMath.movingAverage(listOf(2f, 4f, 6f), 3))
        assertListEquals(listOf(5f, 6f), ChartMath.movingAverage(listOf(5f, 6f), 1)) // window 1 -> copy
        assertTrue(ChartMath.movingAverage(emptyList(), 3).isEmpty())
    }

    @Test fun deltaAndDeltaPercent() {
        assertEquals(7f, ChartMath.delta(3f, 10f), eps)
        assertEquals(-7f, ChartMath.delta(10f, 3f), eps)
        assertEquals(50f, ChartMath.deltaPercent(50f, 75f), eps)     // +25 on 50 = +50%
        assertEquals(-25f, ChartMath.deltaPercent(200f, 150f), eps)  // -50 on 200 = -25%
        assertEquals(0f, ChartMath.deltaPercent(80f, 80f), eps)
        assertEquals(0f, ChartMath.deltaPercent(0f, 0f), eps)
        assertEquals(100f, ChartMath.deltaPercent(0f, 5f), eps)      // from zero -> +100 by convention
        assertEquals(-100f, ChartMath.deltaPercent(0f, -5f), eps)
        assertEquals(0f, ChartMath.deltaPercent(Float.NaN, 5f), eps)
    }

    // ---------------------------------------------------------------
    // Donut geometry
    // ---------------------------------------------------------------

    @Test fun donutSweeps_proportional() {
        assertListEquals(listOf(90f, 90f, 180f), ChartMath.donutSweeps(listOf(1f, 1f, 2f)))
        assertListEquals(listOf(180f, 180f), ChartMath.donutSweeps(listOf(50f, 50f)))
        assertListEquals(listOf(0f, 360f), ChartMath.donutSweeps(listOf(-5f, 10f))) // negative counts as 0
        assertListEquals(listOf(360f), ChartMath.donutSweeps(listOf(4f)))
    }

    @Test fun donutSweeps_sumIsExactly360() {
        val sweeps = ChartMath.donutSweeps(listOf(1f, 1f, 1f))
        assertEquals(360f, sweeps.sum(), 0.01f)
        sweeps.forEach { assertEquals(120f, it, 0.01f) }
        val awkward = ChartMath.donutSweeps(listOf(1f, 2f, 3f, 7f, 11f))
        assertEquals(360f, awkward.sum(), 0.01f)
    }

    @Test fun donutSweeps_emptyAndZeroTotal() {
        assertTrue(ChartMath.donutSweeps(emptyList()).isEmpty())
        assertTrue(ChartMath.donutSweeps(listOf(0f, 0f)).isEmpty())
    }

    @Test fun percentages_basic() {
        assertListEquals(listOf(25f, 75f), ChartMath.percentages(listOf(1f, 3f)))
        assertListEquals(listOf(0f, 0f), ChartMath.percentages(listOf(0f, 0f)))
        assertTrue(ChartMath.percentages(emptyList()).isEmpty())
        assertEquals(100f, ChartMath.percentages(listOf(1f, 1f, 2f)).sum(), eps)
    }

    // ---------------------------------------------------------------
    // Heat colour mapping: cyan (0.196, 0.847, 1.0) -> amber
    // (1.0, 0.722, 0.302) -> red (1.0, 0.333, 0.439)
    // ---------------------------------------------------------------

    @Test fun heatRgb_endpoints() {
        val cyan = ChartMath.heatRgb(0f)
        assertEquals(0x32 / 255f, cyan[0], eps); assertEquals(0xD8 / 255f, cyan[1], eps); assertEquals(1f, cyan[2], eps)
        val amber = ChartMath.heatRgb(0.5f)
        assertEquals(1f, amber[0], eps); assertEquals(0xB8 / 255f, amber[1], eps); assertEquals(0x4D / 255f, amber[2], eps)
        val red = ChartMath.heatRgb(1f)
        assertEquals(1f, red[0], eps); assertEquals(0x55 / 255f, red[1], eps); assertEquals(0x70 / 255f, red[2], eps)
    }

    @Test fun heatRgb_midpointsAreChannelAverages() {
        // t=0.25 is halfway cyan->amber: ((0.196+1)/2, (0.847+0.722)/2, (1+0.302)/2)
        val q = ChartMath.heatRgb(0.25f)
        assertEquals(0.598f, q[0], 0.002f)
        assertEquals(0.784f, q[1], 0.002f)
        assertEquals(0.651f, q[2], 0.002f)
        // t=0.75 is halfway amber->red: (1, (0.722+0.333)/2, (0.302+0.439)/2)
        val tq = ChartMath.heatRgb(0.75f)
        assertEquals(1f, tq[0], eps)
        assertEquals(0.527f, tq[1], 0.002f)
        assertEquals(0.371f, tq[2], 0.002f)
    }

    @Test fun heatRgb_clampsOutsideRange() {
        val over = ChartMath.heatRgb(2f)
        val atMax = ChartMath.heatRgb(1f)
        assertTrue(over.contentEquals(atMax))
        val under = ChartMath.heatRgb(-1f)
        assertTrue(under.contentEquals(ChartMath.heatRgb(0f)))
    }

    @Test fun heatFraction_matchesFraction() {
        assertEquals(0.5f, ChartMath.heatFraction(50f, 0f, 100f), eps)
        assertEquals(0f, ChartMath.heatFraction(-10f, 0f, 100f), eps)
        assertEquals(1f, ChartMath.heatFraction(110f, 0f, 100f), eps)
    }

    // ---------------------------------------------------------------
    // Downsampling
    // ---------------------------------------------------------------

    @Test fun downsample_keepsLastPointExact() {
        assertListEquals(listOf(1f, 2f, 3f), ChartMath.downsample(listOf(1f, 2f, 3f), 5))
        // bucketAverage([1,2,3,4], 2) = [1.5, 3.5]; last bucket replaced by raw last value 4
        assertListEquals(listOf(1.5f, 4f), ChartMath.downsample(listOf(1f, 2f, 3f, 4f), 2))
        assertTrue(ChartMath.downsample(listOf(1f, 2f), 0).isEmpty())
        assertTrue(ChartMath.downsample(emptyList(), 4).isEmpty())
    }
}
