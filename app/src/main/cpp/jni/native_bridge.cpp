#include <jni.h>
#include <mutex>
#include "cpu_monitor.h"
#include "ram_monitor.h"
#include "thermal_analyzer.h"
#include "health_scoring.h"
#include "benchmark_engine.h"
#include "performance_engine.h"
#include "statistics.h"
#include "signal_stats.h"
#include "benchmark_kernels.h"
#include "memory_patterns.h"
#include <chrono>
#include "thermal_analyzer.h"
#include <vector>

static std::mutex gCpuMutex;
static nx::CpuTimes gPrevCpu;
static bool gHasPrev = false;

extern "C" {
JNIEXPORT jstring JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_engineVersion(JNIEnv *env, jobject) {
    return env->NewStringUTF(nx::engineVersion().c_str());
}
JNIEXPORT jdouble JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_cpuUsagePercent(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(gCpuMutex);
    nx::CpuTimes cur;
    if (!nx::readCpuTimes(cur)) return -1.0;
    if (!gHasPrev) { gPrevCpu = cur; gHasPrev = true; return -1.0; } // need two samples for a rate
    double v = nx::cpuUsagePercent(gPrevCpu, cur);
    gPrevCpu = cur;
    return v;
}
JNIEXPORT jint JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_healthScore(JNIEnv *, jobject, jdouble ram, jdouble storage, jdouble batt, jdouble temp, jint thermal) {
    return nx::healthScore(ram, storage, batt, temp, thermal);
}
JNIEXPORT jdouble JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_ramPressure(JNIEnv *, jobject, jlong used, jlong total, jlong avail) {
    return nx::ramPressure(used, total, avail);
}
JNIEXPORT jdouble JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_thermalRisk(JNIEnv *, jobject, jdouble temp, jint status) {
    return nx::thermalRisk(temp, status);
}
JNIEXPORT jdoubleArray JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_benchmarkCpu(JNIEnv *env, jobject, jint iterations) {
    nx::BenchmarkResult r = nx::benchmarkCpu(iterations);
    jdouble vals[2] = { r.intOpsPerSec, r.floatOpsPerSec };
    jdoubleArray out = env->NewDoubleArray(2);
    if (out) env->SetDoubleArrayRegion(out, 0, 2, vals);
    return out;
}
JNIEXPORT jdoubleArray JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_aggregateStats(JNIEnv *env, jobject, jdoubleArray input) {
    jsize n = input ? env->GetArrayLength(input) : 0;
    std::vector<double> vals;
    if (n > 0) { vals.resize(n); env->GetDoubleArrayRegion(input, 0, n, vals.data()); }
    nx::AggregateStats a = nx::aggregate(vals);
    jdouble out[5] = { a.mean, a.min, a.max, a.stddev, static_cast<double>(a.count) };
    jdoubleArray arr = env->NewDoubleArray(5);
    if (arr) env->SetDoubleArrayRegion(arr, 0, 5, out);
    return arr;
}
JNIEXPORT jdoubleArray JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_perCoreUsage(JNIEnv *env, jobject) {
    static std::mutex m; static std::vector<nx::CpuTimes> prev; static bool has = false;
    std::lock_guard<std::mutex> lock(m);
    auto cur = nx::readPerCoreTimes();
    jdoubleArray out = env->NewDoubleArray(static_cast<jsize>(cur.size()));
    if (!has) { prev = cur; has = true; if (out) { std::vector<jdouble> neg(cur.size(), -1.0); env->SetDoubleArrayRegion(out, 0, static_cast<jsize>(cur.size()), neg.data()); } return out; }
    auto usage = nx::perCoreUsagePercent(prev, cur); prev = cur;
    if (out && !usage.empty()) env->SetDoubleArrayRegion(out, 0, static_cast<jsize>(usage.size()), usage.data());
    return out;
}
JNIEXPORT jdoubleArray JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_seriesStats(JNIEnv *env, jobject, jdoubleArray input) {
    jsize n = input ? env->GetArrayLength(input) : 0;
    std::vector<double> vals; if (n > 0) { vals.resize(n); env->GetDoubleArrayRegion(input, 0, n, vals.data()); }
    nx::SeriesStats st = nx::seriesStats(vals);
    jdouble o[9] = { static_cast<double>(st.count), st.mean, st.min, st.max, st.stddev, st.p50, st.p90, st.p95, st.p99 };
    jdoubleArray arr = env->NewDoubleArray(9); if (arr) env->SetDoubleArrayRegion(arr, 0, 9, o); return arr;
}
JNIEXPORT jdouble JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_minutesUntilTemp(JNIEnv *env, jobject, jdoubleArray temps, jdouble intervalSec, jdouble limitC) {
    jsize n = temps ? env->GetArrayLength(temps) : 0;
    std::vector<double> vals; if (n > 0) { vals.resize(n); env->GetDoubleArrayRegion(temps, 0, n, vals.data()); }
    return nx::minutesUntilTemp(vals, intervalSec, limitC);
}
JNIEXPORT jdoubleArray JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_benchmarkExtended(JNIEnv *env, jobject, jint rounds) {
    nx::ExtendedBenchmark b = nx::benchmarkExtended(rounds);
    jdouble o[5] = { b.matrixOpsPerSec, b.sortOpsPerSec, b.hashMBps, b.memLatencyNs, b.memCopyMBps };
    jdoubleArray arr = env->NewDoubleArray(5); if (arr) env->SetDoubleArrayRegion(arr, 0, 5, o); return arr;
}
JNIEXPORT jdouble JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_benchmarkMemory(JNIEnv *, jobject, jint sizeBytes) {
    if (sizeBytes <= 0) return 0.0;
    return nx::benchmarkMemory(static_cast<size_t>(sizeBytes));
}
}

namespace {
std::vector<double> toVec(JNIEnv *env, jdoubleArray arr) {
    if (arr == nullptr) return {};
    const jsize n = env->GetArrayLength(arr);
    std::vector<double> v(static_cast<size_t>(n));
    if (n > 0) env->GetDoubleArrayRegion(arr, 0, n, v.data());
    return v;
}
jdoubleArray fromVec(JNIEnv *env, const std::vector<double> &v) {
    jdoubleArray out = env->NewDoubleArray(static_cast<jsize>(v.size()));
    if (!v.empty()) env->SetDoubleArrayRegion(out, 0, static_cast<jsize>(v.size()), v.data());
    return out;
}
template <typename F> double timedSeconds(F &&f) {
    const auto t0 = std::chrono::steady_clock::now();
    f();
    const auto t1 = std::chrono::steady_clock::now();
    return std::chrono::duration<double>(t1 - t0).count();
}
}  // namespace

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_nx_optimizer_nativecore_NativeBridge_healthBreakdown(JNIEnv *env, jobject,
        jdouble ramUsedPct, jdouble storageUsedPct, jdouble batteryPct, jdouble batteryTempC, jint thermalStatus) {
    const nx::HealthBreakdown b = nx::healthBreakdown(ramUsedPct, storageUsedPct, batteryPct, batteryTempC, thermalStatus);
    std::vector<double> out = {static_cast<double>(b.overall), static_cast<double>(b.memoryScore),
        static_cast<double>(b.storageScore), static_cast<double>(b.batteryScore), static_cast<double>(b.thermalScore)};
    return fromVec(env, out);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nx_optimizer_nativecore_NativeBridge_anomalyCount(JNIEnv *env, jobject, jdoubleArray values, jdouble threshold) {
    return static_cast<jint>(nx::anomalyIndices(toVec(env, values), threshold).size());
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_nx_optimizer_nativecore_NativeBridge_seriesEntropy(JNIEnv *env, jobject, jdoubleArray values, jint buckets) {
    return nx::seriesEntropy(toVec(env, values), static_cast<size_t>(std::max(1, buckets)));
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_nx_optimizer_nativecore_NativeBridge_kernelBenchmark(JNIEnv *env, jobject, jint rounds) {
    // Deterministic work, timed: [primesPerSec, mandelbrotIterPerSec, crcMBps, sortStringsPerSec]
    const int r = std::max(1, rounds);
    uint64_t primes = 0;
    const double tPrimes = timedSeconds([&] { for (int i = 0; i < r; ++i) primes = nx::primeCountBelow(1000000); });
    uint64_t iters = 0;
    const double tMand = timedSeconds([&] { for (int i = 0; i < r; ++i) iters = nx::mandelbrotGridIterations(120, 90, 256); });
    std::vector<uint8_t> blob(1 << 20, 0xAB);
    uint32_t crc = 0;
    const double tCrc = timedSeconds([&] { crc = nx::crc32ThroughputRun(blob, r * 4); });
    uint64_t checksum = 0;
    const double tSort = timedSeconds([&] { for (int i = 0; i < r; ++i) checksum = nx::stringSortChecksum(20000, 24, 42); });
    (void) crc; (void) checksum;
    std::vector<double> out(4);
    out[0] = tPrimes > 0 ? primes * r / tPrimes : 0.0;
    out[1] = tMand > 0 ? iters * r / tMand : 0.0;
    out[2] = tCrc > 0 ? (blob.size() * static_cast<size_t>(r) * 4.0 / (1024.0 * 1024.0)) / tCrc : 0.0;
    out[3] = tSort > 0 ? 20000.0 * r / tSort : 0.0;
    return fromVec(env, out);
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_nx_optimizer_nativecore_NativeBridge_memorySweepNs(JNIEnv *env, jobject) {
    // Working-set sweep: ns per chase hop for 4KB..8MB — exposes cache hierarchy honestly.
    const std::vector<size_t> sizes = {4 << 10, 16 << 10, 64 << 10, 256 << 10, 1 << 20, 4 << 20, 8 << 20};
    std::vector<double> out;
    out.reserve(sizes.size());
    for (const size_t bytes : sizes) {
        nx::WorkingSetPoint pt{};
        const double secs = timedSeconds([&] { pt = nx::sweepPoint(bytes, 200000, 12345); });
        out.push_back(pt.hopsDone > 0 ? secs * 1e9 / static_cast<double>(pt.hopsDone) : -1.0);
    }
    return fromVec(env, out);
}
