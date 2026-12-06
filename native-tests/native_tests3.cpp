// Host tests batch 3: health breakdown + statistics edge cases + thermal prediction.
#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>
#include "health_scoring.h"
#include "statistics.h"
#include "thermal_analyzer.h"

static bool near(double a, double b, double eps = 1e-9) { return std::fabs(a - b) <= eps; }

int main() {
    // Health breakdown: perfect device → all 100.
    auto perfect = nx::healthBreakdown(0, 0, 100, 25, 0);
    assert(perfect.overall == 100 && perfect.memoryScore == 100 && perfect.storageScore == 100);
    assert(perfect.batteryScore == 100 && perfect.thermalScore == 100);
    // Stressed device: RAM 100%, storage 100%, battery 10% at 50C, thermal SEVERE(3).
    auto stressed = nx::healthBreakdown(100, 100, 10, 50, 3);
    assert(stressed.memoryScore < perfect.memoryScore);
    assert(stressed.storageScore < perfect.storageScore);
    // Exact documented weights: battery = 100 − (50−38)*2.0 − 5 (≤15%) = 71;
    // thermal = 100 − 3*6 − (50−42)*1.5 = 70; memory = 100 − 30*0.8 − 10*0.7 = 69.
    assert(stressed.batteryScore >= 70 && stressed.batteryScore <= 72);
    assert(stressed.thermalScore >= 69 && stressed.thermalScore <= 71);
    assert(stressed.memoryScore >= 68 && stressed.memoryScore <= 70);
    assert(stressed.overall < 40);
    // Breakdown overall must equal the scalar healthScore for identical inputs (continuity contract).
    assert(stressed.overall == nx::healthScore(100, 100, 10, 50, 3));
    assert(perfect.overall == nx::healthScore(0, 0, 100, 25, 0));

    // Statistics: percentiles on 1..100 via seriesStats.
    std::vector<double> v;
    for (int i = 1; i <= 100; ++i) v.push_back(i);
    auto st = nx::seriesStats(v);
    assert(st.count == 100);
    assert(near(st.mean, 50.5));
    assert(near(st.min, 1) && near(st.max, 100));
    assert(st.p50 >= 49 && st.p50 <= 51);
    assert(st.p95 >= 94 && st.p95 <= 96);
    assert(st.p99 >= 98);
    // Empty series: defined zeros, no NaN.
    auto empty = nx::seriesStats({});
    assert(empty.count == 0 && empty.mean == 0 && !std::isnan(empty.stddev));
    // Constant series: stddev 0, percentiles equal the constant.
    auto flat = nx::seriesStats({7, 7, 7, 7});
    assert(near(flat.stddev, 0) && near(flat.p50, 7));

    // EMA: constant input stays constant; step input converges upward but not past the step.
    assert(near(nx::ema({5, 5, 5}, 0.5), 5.0));
    double ema = nx::ema({0, 0, 0, 10, 10, 10, 10, 10}, 0.3);
    assert(ema > 5.0 && ema < 10.0);

    // Linear trend over sample index: values 1,3,5,... (slope 2 per sample, intercept 1, R² = 1).
    std::vector<double> ys;
    for (int i = 0; i < 10; ++i) ys.push_back(2.0 * i + 1);
    auto trend = nx::linearTrend(ys);
    assert(near(trend.slope, 2.0, 1e-9) && near(trend.intercept, 1.0, 1e-9) && near(trend.r2, 1.0, 1e-9));
    // Flat trend: slope 0.
    auto flatTrend = nx::linearTrend({4, 4, 4, 4});
    assert(near(flatTrend.slope, 0.0));

    // Thermal prediction: falling temps never predict reaching the limit.
    double falling = nx::minutesUntilTemp({44, 43, 42, 41}, 10.0, 45.0);
    assert(falling < 0);
    // Thermal trend classification returns a valid class index for flat data.
    assert(nx::thermalTrendClass({30, 30.1, 30.2}, 10.0) >= 0);

    // RingBuffer: overwrite oldest, ordered readback, latest().
    nx::RingBuffer rb(3);
    rb.push(1); rb.push(2); rb.push(3); rb.push(4);
    auto vals = rb.values();
    assert(vals.size() == 3 && vals[0] == 2 && vals[1] == 3 && vals[2] == 4);
    assert(near(rb.latest(), 4.0));
    rb.clear();
    assert(rb.empty() && rb.size() == 0);

    std::printf("PASS native_tests3: health breakdown + statistics + thermal prediction\n");
    return 0;
}
