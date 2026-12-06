#include <cassert>
#include <cmath>
#include <cstdio>
#include "../app/src/main/cpp/include/health_scoring.h"
#include "../app/src/main/cpp/include/ram_monitor.h"
#include "../app/src/main/cpp/include/thermal_analyzer.h"
#include "../app/src/main/cpp/include/benchmark_engine.h"
#include "../app/src/main/cpp/include/cpu_monitor.h"
#include "../app/src/main/cpp/include/performance_engine.h"
int main() {
    // Health scoring: perfect device = 100
    assert(nx::healthScore(50, 50, 80, 30, 0) == 100);
    // RAM 90% -> -16; storage 85% -> -9; temp 43C -> -10; thermal 2 -> -12; battery 10% -> -5  => 48
    assert(nx::healthScore(90, 85, 10, 43, 2) == 48);
    // Clamps at 0
    assert(nx::healthScore(100, 100, 5, 60, 6) == 0);
    // RAM pressure bounds
    assert(std::fabs(nx::ramPressure(0, 100, 100) - 0.0) < 1e-9);
    assert(nx::ramPressure(100, 100, 0) > 0.99);
    assert(nx::ramPressure(1, 0, 1) == -1.0);
    // Thermal risk
    assert(nx::thermalRisk(30, 0) == 0.0);
    assert(nx::thermalRisk(50, 6) > 0.99);
    // CPU usage math
    nx::CpuTimes a, b; a.user=100; a.idle=900; b.user=200; b.idle=1800;
    assert(std::fabs(nx::cpuUsagePercent(a, b) - 10.0) < 1e-9);
    // Benchmarks produce positive, finite throughput
    auto r = nx::benchmarkCpu(200000);
    assert(r.intOpsPerSec > 0 && std::isfinite(r.intOpsPerSec));
    assert(r.floatOpsPerSec > 0 && std::isfinite(r.floatOpsPerSec));
    double mem = nx::benchmarkMemory(4 * 1024 * 1024);
    assert(mem > 0 && std::isfinite(mem));
    // Aggregate stats: series 10,20,30 -> mean 20, min 10, max 30, stddev ~8.165
    auto agg = nx::aggregate({10, 20, 30});
    assert(agg.count == 3 && std::fabs(agg.mean - 20.0) < 1e-9 && agg.min == 10 && agg.max == 30);
    assert(std::fabs(agg.stddev - 8.1649658) < 1e-6);
    assert(nx::aggregate({}).count == 0);
    std::printf("ALL NATIVE TESTS PASSED int=%.0f float=%.0f mem=%.0f MB/s\n", r.intOpsPerSec, r.floatOpsPerSec, mem);
    return 0;
}
// (aggregate checks are in main2 via separate compile below)
