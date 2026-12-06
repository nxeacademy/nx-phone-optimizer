package com.nx.optimizer

import com.nx.optimizer.domain.HealthReportBuilder
import com.nx.optimizer.domain.HealthReportBuilder.BatterySection
import com.nx.optimizer.domain.HealthReportBuilder.BenchmarkRun
import com.nx.optimizer.domain.HealthReportBuilder.HealthPoint
import com.nx.optimizer.domain.HealthReportBuilder.HealthReportInput
import com.nx.optimizer.domain.HealthReportBuilder.StorageSection
import com.nx.optimizer.domain.HealthReportBuilder.ThermalSection
import com.nx.optimizer.domain.SessionAnalytics
import com.nx.optimizer.domain.SessionAnalytics.SessionInput
import com.nx.optimizer.domain.StorageForecaster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthReportBuilderTest {

    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024
    private val minute = 60_000L

    // ------------------------------------------------------------------
    // Full hand-computed fixture.
    //
    // Trend (given unsorted): scores 90@3000, 80@1000, 85@2000
    //   -> samples 3, latest 90, average 85.0, best/worst 90/80,
    //      delta +10 -> "improving", latest CPU/RAM/storage 30/55/70.
    // Battery: 75%, Good, 31.5 C, not charging, drain 2.5 %/h,
    //   600 min remaining -> "10h 0m".
    // Thermal: label Moderate, peak 42.0 C, throttling 1 of 4 -> 25.0%.
    // Storage: total 64 GB, free 16 GB -> used 48 GB = 75.0%;
    //   forecast growth 100 MB/day, R2 0.95, 5 samples,
    //   full 2025-01-01 (12:00 UTC fixture, safe for UTC..UTC+12),
    //   in ~30 days.
    // Benchmarks (unsorted): int 1.0M@1000 then 1.1M@2000 -> +10.0%;
    //   memory 800 then 900 -> average 850.0 MB/s.
    // Gaming (via SessionAnalytics, all on 2024-01-01 UTC):
    //   game.b 1 x 120 min; game.a 60 min (battery 90->70) + 30 min
    //   -> 3 sessions, 210 min total, avg 70 min, longest 120 min,
    //      avg drain 20.0% (only the one recorded session counts),
    //      top games: b (120 min) before a (90 min).
    // ------------------------------------------------------------------

    private fun fullInput(): HealthReportInput {
        val day = 1_704_067_200_000L // 2024-01-01 00:00:00 UTC
        val gaming = SessionAnalytics.analyze(
            listOf(
                SessionInput("com.game.b", day + 8 * 60 * minute, day + 10 * 60 * minute, "Performance"),
                SessionInput("com.game.a", day + 12 * 60 * minute, day + 13 * 60 * minute, "Balanced", 90, 70),
                SessionInput("com.game.a", day + 14 * 60 * minute, day + 14 * 60 * minute + 30 * minute, "Balanced"),
            )
        )
        return HealthReportInput(
            generatedAtMillis = 1_735_732_800_000L,
            deviceLabel = "Pixel 8 Test",
            healthTrend = listOf(
                HealthPoint(3000L, 90, 30.0, 55.0, 70.0),
                HealthPoint(1000L, 80, 20.0, 50.0, 60.0),
                HealthPoint(2000L, 85, 25.0, 52.0, 65.0),
            ),
            battery = BatterySection(
                levelPercent = 75, healthLabel = "Good", temperatureC = 31.5,
                charging = false, drainPctPerHour = 2.5, estimatedMinutesRemaining = 600,
            ),
            thermal = ThermalSection(
                currentStatus = 2, currentStatusLabel = "Moderate", peakTempC = 42.0,
                throttlingSamples = 1, totalSamples = 4,
            ),
            storage = StorageSection(
                totalBytes = 64 * gb, freeBytes = 16 * gb,
                largeFileCount = 3, duplicateGroupCount = 2, duplicateWastedBytes = 10 * mb,
                forecast = StorageForecaster.Forecast(
                    growthBytesPerDay = 100.0 * mb, predictedFullAtMs = 1_735_732_800_000L,
                    daysUntilFull = 30, rSquared = 0.95, sampleCount = 5,
                    fittedUsedBytesNow = 48.0 * gb,
                ),
            ),
            benchmarks = listOf(
                BenchmarkRun(2000L, 1_100_000.0, 550_000.0, 900.0, 2.0),
                BenchmarkRun(1000L, 1_000_000.0, 500_000.0, 800.0, 1.5),
            ),
            gaming = gaming,
        )
    }

    // ------------------------------------------------------------------
    // Structure
    // ------------------------------------------------------------------

    @Test fun reportHasTitleDeviceAndAllSectionsInOrder() {
        val report = HealthReportBuilder.build(fullInput())
        assertTrue(report.startsWith("NX Phone Optimizer — Device Health Report"))
        assertTrue(report.contains("Generated: "))
        assertTrue(report.contains("Device: Pixel 8 Test"))
        val headers = listOf(
            "DEVICE HEALTH TREND", "BATTERY", "THERMAL", "STORAGE", "BENCHMARKS", "GAMING",
        )
        val positions = headers.map { report.indexOf(it) }
        assertTrue("all section headers present", positions.all { it >= 0 })
        assertEquals("sections in order", positions.sorted(), positions)
        assertTrue(report.trimEnd().endsWith("— End of report —"))
    }

    @Test fun noDeviceLineWhenLabelMissing() {
        val report = HealthReportBuilder.build(HealthReportInput(generatedAtMillis = 0L))
        assertFalse(report.contains("Device:"))
    }

    // ------------------------------------------------------------------
    // Health trend
    // ------------------------------------------------------------------

    @Test fun healthTrendMatchesHandComputedValues() {
        val report = HealthReportBuilder.build(fullInput())
        assertTrue(report.contains("Samples: 3"))
        assertTrue(report.contains("Latest score: 90 / 100"))
        assertTrue(report.contains("Average score: 85.0"))
        assertTrue(report.contains("Best / worst score: 90 / 80"))
        assertTrue(report.contains("Trend: improving (+10 over the window)"))
        assertTrue(report.contains("Latest CPU: 30.0%  RAM used: 55.0%  Storage used: 70.0%"))
    }

    @Test fun decliningTrendIsReported() {
        val input = HealthReportInput(
            generatedAtMillis = 0L,
            healthTrend = listOf(
                HealthPoint(1000L, 90, 10.0, 10.0, 10.0),
                HealthPoint(2000L, 80, 10.0, 10.0, 10.0),
            ),
        )
        assertTrue(HealthReportBuilder.build(input).contains("Trend: declining (-10 over the window)"))
    }

    @Test fun smallDeltaIsStableNotImproving() {
        // Boundary: the builder only calls it improving/declining beyond +/-2.
        val up = HealthReportInput(
            generatedAtMillis = 0L,
            healthTrend = listOf(
                HealthPoint(1000L, 80, 10.0, 10.0, 10.0),
                HealthPoint(2000L, 82, 10.0, 10.0, 10.0),
            ),
        )
        assertTrue(HealthReportBuilder.build(up).contains("Trend: stable (+2 over the window)"))
        val down = HealthReportInput(
            generatedAtMillis = 0L,
            healthTrend = listOf(
                HealthPoint(1000L, 82, 10.0, 10.0, 10.0),
                HealthPoint(2000L, 80, 10.0, 10.0, 10.0),
            ),
        )
        assertTrue(HealthReportBuilder.build(down).contains("Trend: stable (-2 over the window)"))
    }

    @Test fun emptyTrendSaysNoSamples() {
        val report = HealthReportBuilder.build(HealthReportInput(generatedAtMillis = 0L))
        assertTrue(report.contains("No health samples recorded."))
    }

    // ------------------------------------------------------------------
    // Battery / thermal
    // ------------------------------------------------------------------

    @Test fun batterySectionMatchesFixture() {
        val report = HealthReportBuilder.build(fullInput())
        assertTrue(report.contains("Level: 75%"))
        assertTrue(report.contains("Health: Good"))
        assertTrue(report.contains("Temperature: 31.5°C"))
        assertTrue(report.contains("Charging: no"))
        assertTrue(report.contains("Drain rate: 2.5%/h"))
        assertTrue(report.contains("Estimated time remaining: 10h 0m"))
    }

    @Test fun chargingYesIsRendered() {
        val input = HealthReportInput(generatedAtMillis = 0L, battery = BatterySection(charging = true))
        assertTrue(HealthReportBuilder.build(input).contains("Charging: yes"))
    }

    @Test fun thermalSectionMatchesFixture() {
        val report = HealthReportBuilder.build(fullInput())
        assertTrue(report.contains("Current status: Moderate")) // label wins over the numeric code
        assertTrue(report.contains("Peak temperature: 42.0°C"))
        assertTrue(report.contains("Throttling samples: 1 of 4 (25.0%)"))
    }

    @Test fun thermalStatusFallsBackToNumericCode() {
        val input = HealthReportInput(generatedAtMillis = 0L, thermal = ThermalSection(currentStatus = 3))
        assertTrue(HealthReportBuilder.build(input).contains("Current status: 3"))
    }

    // ------------------------------------------------------------------
    // Storage
    // ------------------------------------------------------------------

    @Test fun storageSectionMatchesFixture() {
        val report = HealthReportBuilder.build(fullInput())
        assertTrue(report.contains("Total: 64.0 GB"))
        assertTrue(report.contains("Used: 48.0 GB (75.0%)"))
        assertTrue(report.contains("Free: 16.0 GB"))
        assertTrue(report.contains("Large files found: 3"))
        assertTrue(report.contains("Duplicate groups: 2"))
        assertTrue(report.contains("Space wasted by duplicates: 10.0 MB"))
        assertTrue(report.contains("Growth rate: 100.0 MB/day (fit R² 0.95, 5 samples)"))
        assertTrue(report.contains("Forecast full: 2025-01-01 (in ~30 days)"))
    }

    @Test fun partialStorageShowsKnownTotalAndNaFree() {
        val input = HealthReportInput(
            generatedAtMillis = 0L,
            storage = StorageSection(totalBytes = 64 * gb, freeBytes = null),
        )
        val report = HealthReportBuilder.build(input)
        assertTrue(report.contains("Total: 64.0 GB"))
        assertTrue(report.contains("Free: n/a"))
        assertFalse(report.contains("Used:")) // cannot compute used without free
    }

    // ------------------------------------------------------------------
    // Benchmarks
    // ------------------------------------------------------------------

    @Test fun benchmarkSectionUsesLatestRunAndComparesToFirst() {
        val report = HealthReportBuilder.build(fullInput())
        assertTrue(report.contains("Runs: 2"))
        assertTrue(report.contains("Integer: 1,100,000 ops/s"))
        assertTrue(report.contains("Float: 550,000 ops/s"))
        assertTrue(report.contains("Memory: 900.0 MB/s"))
        assertTrue(report.contains("Temp rise during run: 2.0°C"))
        assertTrue(report.contains("Integer performance vs first run: +10.0%"))
        assertTrue(report.contains("Average memory bandwidth: 850.0 MB/s"))
    }

    @Test fun singleBenchmarkRunHasNoComparisonLines() {
        val input = HealthReportInput(
            generatedAtMillis = 0L,
            benchmarks = listOf(BenchmarkRun(1000L, 1_000_000.0, 500_000.0, 800.0, 1.5)),
        )
        val report = HealthReportBuilder.build(input)
        assertTrue(report.contains("Runs: 1"))
        assertFalse(report.contains("vs first run"))
        assertFalse(report.contains("Average memory bandwidth"))
    }

    @Test fun emptyBenchmarksSayNoRuns() {
        val report = HealthReportBuilder.build(HealthReportInput(generatedAtMillis = 0L))
        assertTrue(report.contains("No benchmark runs recorded."))
    }

    // ------------------------------------------------------------------
    // Gaming
    // ------------------------------------------------------------------

    @Test fun gamingSectionMatchesFixtureAndOrdersTopGamesByPlayTime() {
        val report = HealthReportBuilder.build(fullInput())
        assertTrue(report.contains("Sessions: 3 over 1 active day(s)"))
        assertTrue(report.contains("Total play time: 3h 30m"))
        assertTrue(report.contains("Average session: 1h 10m"))
        assertTrue(report.contains("Longest session: 2h 0m"))
        assertTrue(report.contains("Avg battery drain/session: 20.0%"))
        val bLine = "    - com.game.b: 2h 0m in 1 session(s)"
        val aLine = "    - com.game.a: 1h 30m in 2 session(s)"
        assertTrue(report.contains(bLine))
        assertTrue(report.contains(aLine))
        assertTrue("most-played game listed first", report.indexOf(bLine) < report.indexOf(aLine))
    }

    @Test fun gamingWithoutBatteryDataShowsNaDrain() {
        val day = 1_704_067_200_000L
        val stats = SessionAnalytics.analyze(
            listOf(SessionInput("com.game.a", day, day + 30 * minute, "Balanced"))
        )
        val report = HealthReportBuilder.build(HealthReportInput(generatedAtMillis = 0L, gaming = stats))
        assertTrue(report.contains("Sessions: 1 over 1 active day(s)"))
        assertTrue(report.contains("Avg battery drain/session: n/a"))
    }

    @Test fun missingOrEmptyGamingSaysNoSessions() {
        val nullGaming = HealthReportBuilder.build(HealthReportInput(generatedAtMillis = 0L, gaming = null))
        assertTrue(nullGaming.contains("No gaming sessions recorded."))
        val emptyStats = SessionAnalytics.analyze(emptyList())
        val emptyGaming = HealthReportBuilder.build(HealthReportInput(generatedAtMillis = 0L, gaming = emptyStats))
        assertTrue(emptyGaming.contains("No gaming sessions recorded."))
    }

    // ------------------------------------------------------------------
    // Honesty: everything missing renders as n/a, never invented numbers
    // ------------------------------------------------------------------

    @Test fun emptyInputRendersNaEverywhere() {
        val report = HealthReportBuilder.build(HealthReportInput(generatedAtMillis = 0L))
        assertTrue(report.contains("Level: n/a"))
        assertTrue(report.contains("Health: n/a"))
        assertTrue(report.contains("Temperature: n/a"))
        assertTrue(report.contains("Charging: n/a"))
        assertTrue(report.contains("Drain rate: n/a"))
        assertTrue(report.contains("Estimated time remaining: n/a"))
        assertTrue(report.contains("Current status: n/a"))
        assertTrue(report.contains("Peak temperature: n/a"))
        assertTrue(report.contains("Throttling samples: n/a"))
        assertTrue(report.contains("Total: n/a"))
        assertTrue(report.contains("Free: n/a"))
        assertTrue(report.contains("Forecast full: n/a (insufficient or flat history)"))
        // And no fabricated figures sneak in:
        assertFalse(report.contains("Latest score"))
        assertFalse(report.contains("Used:"))
    }

    // ------------------------------------------------------------------
    // toReportSummary mapping
    // ------------------------------------------------------------------

    @Test fun toReportSummaryMapsSharedFields() {
        val summary = HealthReportBuilder.toReportSummary(
            fullInput(),
            appsChecked = 42,
            riskyApps = listOf("com.risky.app"),
            warnings = listOf("Sideloaded app found"),
        )
        assertEquals(1_735_732_800_000L, summary.generatedAtMillis)
        assertEquals(42, summary.appsChecked)
        assertEquals(listOf("com.risky.app"), summary.riskyApps)
        assertEquals(listOf("Sideloaded app found"), summary.warnings)
        assertEquals(75, summary.batteryLevelPercent)
        assertEquals(31.5, summary.batteryTempC!!, 1e-9)
        assertEquals("Good", summary.batteryHealth)
        assertEquals(64 * gb, summary.storageTotalBytes)
        assertEquals(16 * gb, summary.storageFreeBytes)
        assertEquals(3, summary.largeFileCount)
        assertEquals(2, summary.duplicateGroupCount)
        assertEquals(10 * mb, summary.duplicateWastedBytes)
        assertEquals(90, summary.healthScore) // score of the latest point (ts 3000)
    }

    @Test fun toReportSummaryUsesLatestPointNotHighestScore() {
        val input = HealthReportInput(
            generatedAtMillis = 0L,
            healthTrend = listOf(
                HealthPoint(1000L, 99, 10.0, 10.0, 10.0), // highest score, but older
                HealthPoint(2000L, 70, 10.0, 10.0, 10.0), // latest
            ),
        )
        assertEquals(70, HealthReportBuilder.toReportSummary(input).healthScore)
    }

    @Test fun toReportSummaryWithNoDataHasNullHealthScore() {
        val summary = HealthReportBuilder.toReportSummary(HealthReportInput(generatedAtMillis = 0L))
        assertNull(summary.healthScore)
        assertNull(summary.batteryLevelPercent)
        assertNull(summary.storageTotalBytes)
        assertEquals(0, summary.appsChecked)
    }

    // ------------------------------------------------------------------
    // Duration formatting (internal helper, same module in tests)
    // ------------------------------------------------------------------

    @Test fun durationFormatting() {
        assertEquals("n/a", HealthReportBuilder.formatDurationMs(-1L))
        assertEquals("0s", HealthReportBuilder.formatDurationMs(0L))
        assertEquals("45s", HealthReportBuilder.formatDurationMs(45_000L))
        assertEquals("1m 30s", HealthReportBuilder.formatDurationMs(90_000L))
        assertEquals("1h 1m", HealthReportBuilder.formatDurationMs(3_660_000L))
        assertEquals("2h 0m", HealthReportBuilder.formatDurationMs(7_200_000L))
    }
}
