package com.nx.optimizer.nativecore

/** JNI bridge to the C++17 native engine (libnxengine.so). All inputs are validated on the Kotlin side. */
object NativeBridge {
    val available: Boolean = try { System.loadLibrary("nxengine"); true } catch (t: Throwable) { false }

    external fun engineVersion(): String
    external fun cpuUsagePercent(): Double            // -1.0 when /proc/stat is not readable
    external fun healthScore(ramUsedPct: Double, storageUsedPct: Double, batteryPct: Double,
                             batteryTempC: Double, thermalStatus: Int): Int  // 0..100, documented weights in health_scoring.cpp
    external fun ramPressure(usedBytes: Long, totalBytes: Long, availBytes: Long): Double // 0..1
    external fun thermalRisk(batteryTempC: Double, thermalStatus: Int): Double            // 0..1
    external fun benchmarkCpu(iterations: Int): DoubleArray   // [intOpsPerSec, floatOpsPerSec]
    external fun benchmarkMemory(sizeBytes: Int): Double      // MB/s throughput
    external fun aggregateStats(values: DoubleArray): DoubleArray // [mean, min, max, stddev, count]
    external fun perCoreUsage(): DoubleArray                 // per-core %, -1 for a core without two samples
    external fun seriesStats(values: DoubleArray): DoubleArray // [count, mean, min, max, stddev, p50, p90, p95, p99]
    external fun minutesUntilTemp(temps: DoubleArray, intervalSec: Double, limitC: Double): Double // -1 = not rising/insufficient
    external fun benchmarkExtended(rounds: Int): DoubleArray   // [matrixFlops, sortsPerSec, hashMBps, memLatencyNs, memCopyMBps]
    external fun healthBreakdown(ramUsedPct: Double, storageUsedPct: Double, batteryPct: Double, batteryTempC: Double, thermalStatus: Int): DoubleArray // [overall, memory, storage, battery, thermal]
    external fun anomalyCount(values: DoubleArray, threshold: Double): Int  // samples with |z| >= threshold (signal_stats)
    external fun seriesEntropy(values: DoubleArray, buckets: Int): Double   // Shannon entropy in bits of the binned series
    external fun kernelBenchmark(rounds: Int): DoubleArray     // [primesPerSec, mandelbrotIterPerSec, crcMBps, sortStringsPerSec]
    external fun memorySweepNs(): DoubleArray                  // ns/hop for working sets 4KB,16KB,64KB,256KB,1MB,4MB,8MB

    fun safeHealthScore(ram: Double, storage: Double, batt: Double, temp: Double, thermal: Int): Int =
        if (available) healthScore(ram, storage, batt, temp, thermal)
        else { // documented Kotlin fallback with identical weights (see health_scoring.cpp)
            var s = 100.0
            s -= maxOf(0.0, ram - 70.0) * 0.8
            s -= maxOf(0.0, storage - 75.0) * 0.9
            s -= maxOf(0.0, 38.0 - temp) * -0.0 + maxOf(0.0, temp - 38.0) * 2.0
            s -= thermal * 6.0
            if (batt in 0.0..15.0) s -= 5.0
            s.toInt().coerceIn(0, 100)
        }
}
