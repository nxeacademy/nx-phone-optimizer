#include <jni.h>
#include <mutex>
#include "cpu_monitor.h"
#include "ram_monitor.h"
#include "thermal_analyzer.h"
#include "health_scoring.h"
#include "benchmark_engine.h"
#include "performance_engine.h"
#include "statistics.h"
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
