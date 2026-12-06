package com.nx.optimizer

import com.nx.optimizer.domain.StorageForecaster
import com.nx.optimizer.domain.StorageForecaster.StorageSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageForecasterTest {

    private val dayMs = 86_400_000L
    private val gb = 1024L * 1024 * 1024
    private val t0 = 1_700_000_000_000L

    /** Perfect line: starts at 10 GB, grows exactly 1 GB/day. */
    private fun linearSamples(days: Int): List<StorageSample> =
        (0 until days).map { d -> StorageSample(t0 + d * dayMs, 10 * gb + d * gb) }

    @Test fun perfectLinearDataGivesExactSlopeAndDate() {
        // 10 samples, days 0..9, used = 10GB + 1GB/day, capacity 100 GB.
        // Line reaches 100 GB at day 90 -> full at t0 + 90 days.
        // Newest sample is day 9 -> 81 days remain.
        val f = StorageForecaster.forecast(linearSamples(10), totalBytes = 100 * gb)
        assertNotNull(f)
        f!!
        assertEquals(1.0 * gb, f.growthBytesPerDay, 1.0) // within 1 byte/day
        assertEquals(t0 + 90 * dayMs, f.predictedFullAtMs)
        assertEquals(81L, f.daysUntilFull)
        assertEquals(1.0, f.rSquared, 1e-9)
        assertEquals(10, f.sampleCount)
        assertEquals(19.0 * gb, f.fittedUsedBytesNow, 1.0)
    }

    @Test fun growthRateMatchesKnownSlope() {
        val rate = StorageForecaster.growthRateBytesPerDay(linearSamples(5))
        assertNotNull(rate)
        assertEquals(1.0 * gb, rate!!, 1.0)
    }

    @Test fun tooFewSamplesGiveNoForecast() {
        assertNull(StorageForecaster.forecast(linearSamples(2), 100 * gb))
        assertNull(StorageForecaster.forecast(emptyList(), 100 * gb))
        assertNull(StorageForecaster.growthRateBytesPerDay(linearSamples(2)))
    }

    @Test fun flatUsageGivesNoForecast() {
        val flat = (0 until 6).map { d -> StorageSample(t0 + d * dayMs, 50 * gb) }
        assertNull(StorageForecaster.forecast(flat, 100 * gb))
        // Growth rate itself is legitimately ~0, not null.
        val rate = StorageForecaster.growthRateBytesPerDay(flat)
        assertNotNull(rate)
        assertEquals(0.0, rate!!, 1.0)
    }

    @Test fun shrinkingUsageGivesNoForecastButNegativeRate() {
        val shrinking = (0 until 6).map { d -> StorageSample(t0 + d * dayMs, 60 * gb - d * gb) }
        assertNull(StorageForecaster.forecast(shrinking, 100 * gb))
        val rate = StorageForecaster.growthRateBytesPerDay(shrinking)
        assertNotNull(rate)
        assertTrue(rate!! < 0)
        assertEquals(-1.0 * gb, rate, 1.0)
    }

    @Test fun sameTimestampSamplesGiveNoForecast() {
        val sameTime = (0 until 5).map { StorageSample(t0, 10 * gb + it * gb) }
        assertNull(StorageForecaster.forecast(sameTime, 100 * gb))
        assertNull(StorageForecaster.growthRateBytesPerDay(sameTime))
    }

    @Test fun wildlyNoisyDataIsRejectedByRSquared() {
        // Alternating 10 GB / 90 GB: slope exists but the line explains
        // almost nothing, so no date may be reported.
        val noisy = (0 until 10).map { d ->
            StorageSample(t0 + d * dayMs, if (d % 2 == 0) 10 * gb else 90 * gb)
        }
        assertNull(StorageForecaster.forecast(noisy, 100 * gb))
    }

    @Test fun unsortedInputIsHandled() {
        val shuffled = linearSamples(10).reversed()
        val f = StorageForecaster.forecast(shuffled, 100 * gb)
        assertNotNull(f)
        assertEquals(t0 + 90 * dayMs, f!!.predictedFullAtMs)
    }

    @Test fun alreadyOverCapacityGivesNoForecast() {
        // Fitted line is already past 100 GB at the first sample.
        val over = (0 until 5).map { d -> StorageSample(t0 + d * dayMs, 110 * gb + d * gb) }
        assertNull(StorageForecaster.forecast(over, 100 * gb))
    }

    @Test fun invalidCapacityGivesNoForecast() {
        assertNull(StorageForecaster.forecast(linearSamples(10), 0))
        assertNull(StorageForecaster.forecast(linearSamples(10), -5))
    }

    @Test fun linearFitRecoversKnownLine() {
        // y = 3 + 2x exactly.
        val fit = StorageForecaster.linearFit(
            doubleArrayOf(0.0, 1.0, 2.0, 3.0, 4.0),
            doubleArrayOf(3.0, 5.0, 7.0, 9.0, 11.0),
        )
        assertNotNull(fit)
        assertEquals(2.0, fit!!.slopePerDay, 1e-9)
        assertEquals(3.0, fit.intercept, 1e-9)
        assertEquals(1.0, fit.rSquared, 1e-9)
    }

    @Test fun residualStdDevIsZeroForPerfectLine() {
        val sd = StorageForecaster.residualStdDevBytes(linearSamples(8))
        assertNotNull(sd)
        assertEquals(0.0, sd!!, 1.0)
    }
}
