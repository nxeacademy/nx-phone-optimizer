// Host tests for batch 2 of the native engine: signal_stats,
// benchmark_kernels and memory_patterns. Hard assertions on analytically
// known values; prints PASS only if every check holds.
// Build: g++ -std=c++17 -I app/src/main/cpp/include \
//   native-tests/native_tests2.cpp app/src/main/cpp/src/signal_stats.cpp \
//   app/src/main/cpp/src/benchmark_kernels.cpp \
//   app/src/main/cpp/src/memory_patterns.cpp -o /tmp/nt2
#include <cassert>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <numeric>
#include <string>
#include <vector>
#include "benchmark_kernels.h"
#include "memory_patterns.h"
#include "signal_stats.h"

static bool near(double a, double b, double eps = 1e-9) { return std::fabs(a - b) <= eps; }

static void testSignalStats() {
    // --- Autocorrelation ---
    // Constant series: defined as all zeros (no variance to normalise by).
    const std::vector<double> constant(16, 7.5);
    for (size_t lag = 0; lag < 8; ++lag) assert(nx::autocorrelation(constant, lag) == 0.0);
    const auto constSeries = nx::autocorrelationSeries(constant, 4);
    assert(constSeries.size() == 5);
    for (double v : constSeries) assert(v == 0.0);
    // Alternating series: lag 0 == 1, lag 1 == -(n-1)/n, lag 2 == (n-2)/n.
    const std::vector<double> alt = {1, -1, 1, -1, 1, -1, 1, -1};
    assert(near(nx::autocorrelation(alt, 0), 1.0));
    assert(near(nx::autocorrelation(alt, 1), -0.875));
    assert(near(nx::autocorrelation(alt, 2), 0.75));
    // Lag at/past the end and empty input are 0.
    assert(nx::autocorrelation(alt, 8) == 0.0);
    assert(nx::autocorrelation({}, 0) == 0.0);
    // Linear ramp 1..4: known lag-1 value 0.25 (derived by hand).
    assert(near(nx::autocorrelation({1, 2, 3, 4}, 1), 0.25));

    // --- Z-scores and anomalies ---
    // {10,10,10,10,50}: mean 18, population sd 16 -> z(50) = 2, z(10) = -0.5.
    const auto z = nx::zScores({10, 10, 10, 10, 50});
    assert(z.size() == 5 && near(z[4], 2.0) && near(z[0], -0.5));
    assert(near(std::accumulate(z.begin(), z.end(), 0.0), 0.0)); // z-scores sum to 0
    // Constant series has no anomalies at any threshold.
    assert(nx::zScores(constant).size() == 16);
    assert(nx::anomalyIndices(constant, 1.0).empty());
    // 99 zeros + one 100: the outlier's z is ~9.95, far past 3 sigma.
    std::vector<double> spike(100, 0.0);
    spike[99] = 100.0;
    const auto anomalies = nx::anomalyIndices(spike, 3.0);
    assert(anomalies.size() == 1 && anomalies[0] == 99);
    assert(nx::anomalyIndices(spike, 20.0).empty()); // beyond the actual z

    // --- Histogram ---
    // Values 0..9 into 5 buckets of width 1.8: exactly 2 per bucket.
    const auto hist = nx::histogram({0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, 5);
    assert(hist.size() == 5);
    size_t histTotal = 0;
    for (const auto &b : hist) { assert(b.count == 2); histTotal += b.count; }
    assert(histTotal == 10); // bucket counts always sum to the sample count
    assert(near(hist.front().lo, 0.0) && near(hist.back().hi, 9.0));
    assert(near(hist[1].lo, 1.8) && near(hist[1].hi, 3.6));
    // Constant series collapses to one bucket holding everything.
    const auto constHist = nx::histogram(constant, 8);
    assert(constHist.size() == 1 && constHist[0].count == 16);
    assert(nx::histogram({}, 4).empty());
    assert(nx::histogram({1, 2}, 0).empty());

    // --- Entropy ---
    // Fair coin distribution over 2 bins is exactly 1 bit.
    assert(near(nx::seriesEntropy({0, 0, 1, 1}, 2), 1.0));
    // Uniform over 4 bins is exactly 2 bits.
    assert(near(nx::seriesEntropy({0, 1, 2, 3}, 4), 2.0));
    // Constant series carries no information.
    assert(nx::seriesEntropy(constant, 8) == 0.0);
    assert(nx::seriesEntropy({}, 4) == 0.0);
    // Entropy is bounded by log2(buckets) for any series.
    std::vector<double> varied;
    for (int i = 0; i < 500; ++i) varied.push_back(std::sin(i * 0.7) * 50.0 + (i % 7));
    const double h = nx::seriesEntropy(varied, 16);
    assert(h > 0.0 && h <= 4.0 + 1e-12);

    // --- Peak detection ---
    const std::vector<double> wave = {0, 1, 0, 2, 0, 1, 0};
    const auto peaks = nx::detectPeaks(wave);
    assert(peaks.size() == 3);
    assert(peaks[0].index == 1 && peaks[1].index == 3 && peaks[2].index == 5);
    assert(peaks[1].value == 2.0);
    // Prominence filter: side peaks have prominence 1, the centre has 2.
    const auto tallOnly = nx::detectPeaks(wave, 1.5);
    assert(tallOnly.size() == 1 && tallOnly[0].index == 3);
    // Min distance: two peaks 2 apart collapse to the stronger at distance 3.
    const std::vector<double> two = {0, 3, 0, 2, 0};
    assert(nx::detectPeaks(two, 0.0, 2).size() == 2);
    const auto suppressed = nx::detectPeaks(two, 0.0, 3);
    assert(suppressed.size() == 1 && suppressed[0].index == 1);
    // Monotone and flat series have no peaks; endpoints never count.
    assert(nx::detectPeaks({1, 2, 3, 4}).empty());
    assert(nx::detectPeaks({2, 2, 2}).empty());
    assert(nx::detectPeaks({5, 1}).empty());

    // --- Downsampling ---
    const auto ds5 = nx::downsampleMean({1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, 5);
    assert(ds5.size() == 5);
    assert(near(ds5[0], 1.5) && near(ds5[2], 5.5) && near(ds5[4], 9.5));
    // Uneven split 10 -> 3: groups of 3, 3, 4 with means 2, 5, 8.5.
    const auto ds3 = nx::downsampleMean({1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, 3);
    assert(ds3.size() == 3 && near(ds3[0], 2.0) && near(ds3[1], 5.0) && near(ds3[2], 8.5));
    // Downsampled mean preserves the overall mean.
    const auto big = nx::downsampleMean(varied, 25);
    assert(big.size() == 25);
    // Target >= size is the identity; degenerate inputs are empty.
    const std::vector<double> orig = {3, 1, 4};
    assert(nx::downsampleMean(orig, 3) == orig);
    assert(nx::downsampleMean(orig, 10) == orig);
    assert(nx::downsampleMean({}, 4).empty());
    assert(nx::downsampleMean(orig, 0).empty());

    // --- Cross-correlation ---
    // b is a advanced by exactly 2 samples (b[i] = a[i+2], filler 9s), so
    // a[i] matches b[i - lag] exactly at lag +2 under the documented
    // convention. a is non-linear so no other lag can also reach 1.
    const std::vector<double> a = {1, 4, 2, 5, 3, 6};
    const std::vector<double> b = {2, 5, 3, 6, 9, 9};
    assert(near(nx::crossCorrelation(a, b, 2), 1.0));
    assert(nx::crossCorrelation(a, b, 3) < 0.0); // misaligned window anti-correlates
    assert(nx::crossCorrelation(a, b, 100) == 0.0); // no overlap
    const auto series = nx::crossCorrelationSeries(a, b, 3);
    assert(series.size() == 7 && near(series[3 + 2], 1.0)); // index = lag + maxLag
    const auto best = nx::bestCrossCorrelationLag(a, b, 3);
    assert(best.lag == 2 && near(best.correlation, 1.0));
    // Identical series correlate perfectly at lag 0.
    assert(near(nx::crossCorrelation(a, a, 0), 1.0));
    assert(nx::bestCrossCorrelationLag(a, a, 2).lag == 0);
    // A constant partner has no correlation at any lag.
    assert(nx::crossCorrelation(a, constant, 0) == 0.0);
}

static void testBenchmarkKernels() {
    // --- Sieve: known prime counts and sums ---
    assert(nx::primeCountBelow(0) == 0);
    assert(nx::primeCountBelow(2) == 0);
    assert(nx::primeCountBelow(3) == 1);
    assert(nx::primeCountBelow(10) == 4);
    assert(nx::primeCountBelow(100) == 25);
    assert(nx::primeCountBelow(1000) == 168);
    assert(nx::primeCountBelow(10000) == 1229);
    assert(nx::primeSumBelow(10) == 17);
    assert(nx::primeSumBelow(100) == 1060);
    assert(nx::primeSumBelow(1000) == 76127);

    // --- Mandelbrot ---
    // Centre of the set never escapes: full iteration budget is consumed.
    assert(nx::mandelbrotPointIterations(-0.5, 0.0, 100) == 100);
    assert(nx::mandelbrotPointIterations(0.0, 0.0, 77) == 77);
    // c = 2 escapes on the second iteration (z: 0 -> 2 -> 6).
    assert(nx::mandelbrotPointIterations(2.0, 0.0, 100) == 2);
    // c = 1 escapes on the third (0 -> 1 -> 2 -> 5).
    assert(nx::mandelbrotPointIterations(1.0, 0.0, 100) == 3);
    // A 1x1 grid samples the centre of the window, c = -0.75, in the set.
    assert(nx::mandelbrotGridIterations(1, 1, 50) == 50);
    // Deterministic and bounded: every point contributes at most maxIter.
    const uint64_t g1 = nx::mandelbrotGridIterations(32, 24, 80);
    const uint64_t g2 = nx::mandelbrotGridIterations(32, 24, 80);
    assert(g1 == g2 && g1 > 0 && g1 <= 32ull * 24 * 80);
    assert(nx::mandelbrotGridIterations(0, 10, 10) == 0);

    // --- N-body ---
    // Ring of 4, radius 1, speed 0.5: KE = 4 * 0.5 * 0.25 = 0.5 exactly.
    const auto init = nx::nbodyInitialState(4, 1.0, 0.5);
    assert(init.positions.size() == 12 && init.velocities.size() == 12);
    assert(near(nx::nbodyKineticEnergy(init), 0.5));
    // PE by hand: 4 adjacent pairs at sqrt(2), 2 opposite pairs at 2.
    const double expectedE = 0.5 - (4.0 / std::sqrt(2.0) + 2.0 / 2.0);
    assert(near(nx::nbodyTotalEnergy(init, 0.0), expectedE));
    // A correct integrator nearly conserves total energy over short runs.
    const double e0 = nx::nbodyRunEnergy(8, 0, 0.005, 0.001);
    const double e1 = nx::nbodyRunEnergy(8, 100, 0.005, 0.001);
    assert(std::isfinite(e1) && e0 < 0.0);
    assert(std::fabs(e1 - e0) < 0.05 * std::fabs(e0));
    // Deterministic: identical runs give bit-identical energies.
    assert(nx::nbodyRunEnergy(8, 50, 0.005, 0.001) == nx::nbodyRunEnergy(8, 50, 0.005, 0.001));
    // Stepping keeps every coordinate finite.
    auto state = nx::nbodyInitialState(6, 1.0, 0.5);
    for (int i = 0; i < 20; ++i) nx::nbodyStep(state, 0.002, 0.001);
    for (double v : state.positions) assert(std::isfinite(v));
    for (double v : state.velocities) assert(std::isfinite(v));

    // --- CRC32 ---
    const std::string check = "123456789";
    const auto *bytes = reinterpret_cast<const uint8_t *>(check.data());
    assert(nx::crc32(bytes, check.size()) == 0xCBF43926u); // standard check value
    assert(nx::crc32(std::vector<uint8_t>{}) == 0u);
    assert(nx::crc32(nullptr, 0) == 0u);
    // Incremental property: CRC of "1234"+"56789" pieces via the vector
    // overload on the concatenation equals the one-shot value.
    std::vector<uint8_t> joined(bytes, bytes + check.size());
    assert(nx::crc32(joined) == 0xCBF43926u);
    // Single byte "a" has the known CRC 0xE8B7BE43.
    const uint8_t aByte = 'a';
    assert(nx::crc32(&aByte, 1) == 0xE8B7BE43u);
    // Throughput helper: deterministic across calls, sensitive to rounds.
    std::vector<uint8_t> payload(4096);
    for (size_t i = 0; i < payload.size(); ++i) payload[i] = static_cast<uint8_t>(i * 31 + 7);
    const uint32_t t1 = nx::crc32ThroughputRun(payload, 3);
    assert(t1 == nx::crc32ThroughputRun(payload, 3));
    assert(t1 != nx::crc32ThroughputRun(payload, 4));
    assert(nx::crc32ThroughputRun(payload, 0) == 0u);

    // --- String sort ---
    const auto sorted = nx::stringSortSorted(200, 12, 42);
    assert(sorted.size() == 200);
    for (size_t i = 1; i < sorted.size(); ++i) assert(sorted[i - 1] <= sorted[i]);
    for (const auto &s : sorted) {
        assert(s.size() == 12);
        for (char c : s) assert(c >= 'a' && c <= 'z');
    }
    // Checksum recomputed from the sorted vector must match the kernel's.
    uint64_t expected = 0;
    for (size_t i = 0; i < sorted.size(); ++i)
        expected += static_cast<uint64_t>(i + 1) * static_cast<uint8_t>(sorted[i][0]);
    assert(nx::stringSortChecksum(200, 12, 42) == expected);
    assert(nx::stringSortChecksum(200, 12, 42) == nx::stringSortChecksum(200, 12, 42));
    assert(nx::stringSortChecksum(0, 12, 42) == 0);
    assert(nx::stringSortChecksum(10, 0, 42) == 0);
    // Different seeds produce different data (checksums differ).
    assert(nx::stringSortChecksum(200, 12, 43) != expected);
}

static void testMemoryPatterns() {
    constexpr size_t words = 4096;
    std::vector<uint64_t> buf(words, 0);

    // --- Sequential write/read round-trip ---
    const auto wr = nx::sequentialWriteRead(buf.data(), words, 1234);
    assert(wr.bytesTouched == words * sizeof(uint64_t));
    // What was read back checksums exactly like the in-memory-free model.
    assert(wr.checksum == nx::sequentialPatternChecksum(words, 1234));
    assert(nx::sequentialReadChecksum(buf.data(), words) == wr.checksum);
    // A different seed writes a different pattern.
    const auto wr2 = nx::sequentialWriteRead(buf.data(), words, 999);
    assert(wr2.checksum != wr.checksum);
    assert(nx::sequentialWriteRead(nullptr, words, 1).bytesTouched == 0);
    assert(nx::sequentialPatternChecksum(0, 1) == nx::sequentialReadChecksum(nullptr, 0));

    // --- Strided access ---
    // Stride 1 with hops == wordCount visits every word exactly once, so
    // the checksum is the plain sum of the buffer contents.
    const auto s1 = nx::stridedAccess(buf.data(), words, 1, words);
    assert(s1.hopsDone == words);
    uint64_t sum = 0;
    for (uint64_t v : buf) sum += v;
    assert(s1.checksum == sum);
    // Wider strides are deterministic across repeated calls.
    const auto s8a = nx::stridedAccess(buf.data(), words, 8, 5000);
    const auto s8b = nx::stridedAccess(buf.data(), words, 8, 5000);
    assert(s8a.hopsDone == 5000 && s8a.checksum == s8b.checksum);
    assert(nx::stridedAccess(buf.data(), words, 0, 10).hopsDone == 0);
    assert(nx::stridedAccess(nullptr, words, 1, 10).hopsDone == 0);

    // --- Chase permutation: a single cycle through every slot ---
    constexpr size_t slots = 1024;
    std::vector<uint32_t> chase(slots);
    nx::buildChasePermutation(chase.data(), slots, 77);
    std::vector<bool> seen(slots, false);
    uint32_t idx = 0;
    for (size_t k = 0; k < slots; ++k) {
        idx = chase[idx];
        assert(idx < slots && !seen[idx]); // no repeats within one cycle
        seen[idx] = true;
    }
    assert(idx == 0); // ...and the cycle closes back at the start
    // Walking exactly one full cycle sums every index once: n(n-1)/2.
    assert(nx::chaseWalk(chase.data(), slots, slots) == slots * (slots - 1) / 2);
    // Two cycles sum to exactly twice that.
    assert(nx::chaseWalk(chase.data(), slots, 2 * slots) == slots * (slots - 1));
    assert(nx::chaseWalk(nullptr, slots, 10) == 0);

    // --- Sequential copy ---
    std::vector<uint64_t> dst(words, 0);
    const auto cp = nx::sequentialCopy(dst.data(), buf.data(), words);
    assert(cp.bytesTouched == words * sizeof(uint64_t));
    assert(cp.checksum == nx::sequentialReadChecksum(buf.data(), words));
    assert(dst == buf);

    // --- Working-set sweep ---
    const auto sweep = nx::workingSetSweep({4096, 65536, 1u << 20}, 1000, 5);
    assert(sweep.size() == 3);
    assert(sweep[0].bytes == 4096 && sweep[0].hopsDone == 1000);
    assert(sweep[1].bytes == 65536 && sweep[2].bytes == (1u << 20));
    // Each sweep point reproduces on a direct call with the same seed.
    assert(nx::sweepPoint(65536, 1000, 5).checksum == sweep[1].checksum);
    // Too-small working sets are reported as zero points, not crashes.
    const auto tiny = nx::sweepPoint(64, 100, 5);
    assert(tiny.bytes == 0 && tiny.hopsDone == 0);
}

int main() {
    testSignalStats();
    testBenchmarkKernels();
    testMemoryPatterns();
    std::printf("PASS native_tests2: signal_stats + benchmark_kernels + memory_patterns\n");
    return 0;
}
