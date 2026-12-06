package com.nx.optimizer

import com.nx.optimizer.domain.SeriesForecaster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesForecasterTest {
    private val hour = 3_600_000L
    /** Perfect line: value = 30 + 2/hour starting at t=0. */
    private val line = (0..10).map { i -> (i * hour) to (30.0 + 2.0 * i) }

    @Test fun fitRecoversSlopeAndIntercept() {
        val fit = SeriesForecaster.fit(line)!!
        assertEquals(2.0, fit.slopePerHour, 1e-9)
        assertEquals(30.0, fit.intercept, 1e-9)
        assertEquals(1.0, fit.rSquared, 1e-9)
        assertEquals(0.0, fit.residualStdDev, 1e-9)
    }
    @Test fun hoursUntilLimitExact() {
        // Last sample at hour 10 → value 50. Limit 60 → 10 units / 2 per hour = 5 hours.
        assertEquals(5.0, SeriesForecaster.hoursUntilLimit(line, 60.0)!!, 1e-9)
    }
    @Test fun predictAhead() {
        assertEquals(54.0, SeriesForecaster.predict(line, 2.0)!!, 1e-9)
    }
    @Test fun flatSeriesHasNoCrossing() {
        val flat = (0..5).map { i -> (i * hour) to 40.0 }
        assertNull(SeriesForecaster.hoursUntilLimit(flat, 45.0))
    }
    @Test fun insufficientData() {
        assertNull(SeriesForecaster.fit(listOf(0L to 1.0, hour to 2.0)))
        assertNull(SeriesForecaster.hoursUntilLimit(emptyList(), 10.0))
    }
    @Test fun noisyWeakFitRejected() {
        // Alternating noise: slope exists but R² is tiny → below the 0.5 floor.
        val noisy = (0..9).map { i -> (i * hour) to (if (i % 2 == 0) 40.0 else 41.0) }
        val fit = SeriesForecaster.fit(noisy)!!
        assertTrue(fit.rSquared < 0.5)
        assertNull(SeriesForecaster.hoursUntilLimit(noisy, 45.0))
    }
    @Test fun alreadyPastLimitIsZero() {
        assertEquals(0.0, SeriesForecaster.hoursUntilLimit(line, 45.0)!!, 1e-9)
    }
}
