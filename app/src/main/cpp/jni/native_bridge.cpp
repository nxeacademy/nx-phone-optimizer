#include <jni.h>
#include <mutex>
#include "cpu_monitor.h"
#include "ram_monitor.h"
#include "thermal_analyzer.h"
#include "health_scoring.h"
#include "benchmark_engine.h"
#include "performance_engine.h"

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
JNIEXPORT jdouble JNICALL Java_com_nx_optimizer_nativecore_NativeBridge_benchmarkMemory(JNIEnv *, jobject, jint sizeBytes) {
    if (sizeBytes <= 0) return 0.0;
    return nx::benchmarkMemory(static_cast<size_t>(sizeBytes));
}
}
