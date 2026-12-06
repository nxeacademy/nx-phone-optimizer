#include <cassert>
#include <cmath>
#include <cstdio>
#include "../app/src/main/cpp/include/health_scoring.h"
#include "../app/src/main/cpp/include/ram_monitor.h"
#include "../app/src/main/cpp/include/thermal_analyzer.h"
#include "../app/src/main/cpp/include/benchmark_engine.h"
#include "../app/src/main/cpp/include/cpu_monitor.h"
#include "../app/src/main/cpp/include/performance_engine.h"
#include "../app/src/main/cpp/include/statistics.h"
#include "../app/src/main/cpp/include/thermal_analyzer.h"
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
    // Statistics: percentiles + EMA + trend
    auto st = nx::seriesStats({1,2,3,4,5,6,7,8,9,10});
    assert(st.count == 10 && std::fabs(st.mean - 5.5) < 1e-9 && std::fabs(st.p50 - 5.5) < 1e-9);
    assert(st.p99 > 9.8 && st.p99 <= 10.0);
    assert(std::fabs(nx::ema({10, 10, 10}, 0.5) - 10.0) < 1e-9);
    auto tr = nx::linearTrend({0, 1, 2, 3});
    assert(std::fabs(tr.slope - 1.0) < 1e-9 && std::fabs(tr.r2 - 1.0) < 1e-9);
    // Ring buffer wraps correctly
    nx::RingBuffer rb(3); rb.push(1); rb.push(2); rb.push(3); rb.push(4);
    auto rv = rb.values(); assert(rv.size() == 3 && rv[0] == 2 && rv[2] == 4 && rb.latest() == 4);
    // /proc/stat parsing
    nx::CpuTimes parsed;
    assert(nx::parseAggregateCpu("cpu  100 0 100 800 0 0 0 0 0 0\ncpu0 1 2 3 4 5 6 7 8\n", parsed) && parsed.user == 100);
    assert(!nx::parseCpuLine("intr 123", parsed));
    // Thermal prediction: rising 0.5C per 10s sample from 40C -> 45C in 100s = 1.667 min
    double mins = nx::minutesUntilTemp({40, 40.5, 41, 41.5}, 10.0, 45.0);
    assert(mins > 1.0 && mins < 1.35); // (45-41.5)/0.5 = 7 samples x 10s = 70s
    assert(nx::minutesUntilTemp({41, 40.5, 40}, 10.0, 45.0) == -1.0);
    assert(nx::thermalTrendClass({40, 40.5, 41, 41.5}, 10.0) == 1);
    // Health breakdown consistency with the documented overall score
    auto hb = nx::healthBreakdown(90, 85, 10, 43, 2);
    assert(hb.overall == 48 && hb.memoryScore < 100 && hb.storageScore < 100);
    // Extended benchmark produces sane positive values
    auto eb = nx::benchmarkExtended(1);
    assert(eb.matrixOpsPerSec > 0 && eb.sortOpsPerSec > 0 && eb.hashMBps > 0 && eb.memLatencyNs > 0 && eb.memCopyMBps > 0);
    std::printf("ALL NATIVE TESTS PASSED int=%.0f float=%.0f mem=%.0f MB/s\n", r.intOpsPerSec, r.floatOpsPerSec, mem);
    return 0;
}
// (aggregate checks are in main2 via separate compile below)
