#include "benchmark_engine.h"
#include <algorithm>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <numeric>
#include <vector>
namespace nx {
static double secondsSince(std::chrono::steady_clock::time_point t0) {
    return std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
}
BenchmarkResult benchmarkCpu(int iterations) {
    BenchmarkResult r;
    if (iterations <= 0) return r;
    {
        auto t0 = std::chrono::steady_clock::now();
        volatile uint64_t sink = 0; uint64_t x = 0x9E3779B97F4A7C15ULL;
        for (int i = 0; i < iterations; ++i) { x ^= x << 13; x ^= x >> 7; x ^= x << 17; x = x * 6364136223846793005ULL + 1442695040888963407ULL; sink += x; }
        double sec = secondsSince(t0);
        r.intOpsPerSec = sec > 0 ? iterations / sec : 0;
    }
    {
        auto t0 = std::chrono::steady_clock::now();
        volatile double sink = 0; double a = 1.0000001, b = 0.9999999;
        for (int i = 0; i < iterations; ++i) { a = a * b + 0.0000001; if (a > 2.0) a = 1.0000001; sink += a; }
        double sec = secondsSince(t0);
        r.floatOpsPerSec = sec > 0 ? iterations / sec : 0;
    }
    return r;
}
double benchmarkMemory(size_t sizeBytes) {
    if (sizeBytes == 0) return 0;
    std::vector<uint8_t> buf(sizeBytes);
    auto t0 = std::chrono::steady_clock::now();
    std::memset(buf.data(), 0xAB, sizeBytes);
    volatile uint64_t sum = 0;
    for (size_t i = 0; i < sizeBytes; i += 4096) sum += buf[i];
    double sec = secondsSince(t0);
    if (sec <= 0) return 0;
    return (sizeBytes / (1024.0 * 1024.0)) / sec;
}
ExtendedBenchmark benchmarkExtended(int rounds) {
    ExtendedBenchmark out;
    if (rounds <= 0) rounds = 1;
    // Matrix multiply 64x64 (naive, cache-unfriendly order on purpose for comparability).
    {
        const int N = 64;
        std::vector<double> a(N * N, 1.0001), b(N * N, 0.9999), c(N * N, 0.0);
        auto t0 = std::chrono::steady_clock::now();
        volatile double sink = 0;
        for (int r = 0; r < rounds; ++r) {
            for (int i = 0; i < N; ++i)
                for (int k = 0; k < N; ++k) {
                    double aik = a[i * N + k];
                    for (int j = 0; j < N; ++j) c[i * N + j] += aik * b[k * N + j];
                }
            sink += c[(r % N) * N];
        }
        double sec = secondsSince(t0);
        double flops = static_cast<double>(rounds) * N * N * N * 2.0;
        out.matrixOpsPerSec = sec > 0 ? flops / sec : 0;
    }
    // Sorting throughput.
    {
        const int N = 10000;
        std::vector<int> data(N);
        uint32_t seed = 12345;
        auto t0 = std::chrono::steady_clock::now();
        int sorts = 0;
        for (int r = 0; r < rounds * 4; ++r) {
            for (int i = 0; i < N; ++i) { seed = seed * 1664525u + 1013904223u; data[i] = static_cast<int>(seed >> 8); }
            std::sort(data.begin(), data.end());
            ++sorts;
        }
        double sec = secondsSince(t0);
        out.sortOpsPerSec = sec > 0 ? sorts / sec : 0;
    }
    // FNV-1a hash throughput.
    {
        const size_t N = 4 * 1024 * 1024;
        std::vector<uint8_t> buf(N, 0x5A);
        auto t0 = std::chrono::steady_clock::now();
        volatile uint64_t sink = 0;
        for (int r = 0; r < rounds; ++r) {
            uint64_t h = 1469598103934665603ULL;
            for (size_t i = 0; i < N; ++i) { h ^= buf[i]; h *= 1099511628211ULL; }
            sink += h;
        }
        double sec = secondsSince(t0);
        out.hashMBps = sec > 0 ? (static_cast<double>(N) * rounds / (1024.0 * 1024.0)) / sec : 0;
    }
    // Pointer-chase memory latency over a shuffled index ring.
    {
        const size_t N = 1 << 20;
        std::vector<uint32_t> ring(N);
        std::iota(ring.begin(), ring.end(), 1u); ring[N - 1] = 0;
        uint32_t seed = 999;
        for (size_t i = N - 1; i > 0; --i) { seed = seed * 1664525u + 1013904223u; size_t j = seed % (i + 1); std::swap(ring[i], ring[j]); }
        auto t0 = std::chrono::steady_clock::now();
        uint32_t idx = 0; const int hops = 200000;
        for (int i = 0; i < hops; ++i) idx = ring[idx];
        double sec = secondsSince(t0);
        volatile uint32_t guard = idx; (void)guard;
        out.memLatencyNs = sec > 0 ? sec * 1e9 / hops : 0;
    }
    // memcpy throughput.
    {
        const size_t N = 16 * 1024 * 1024;
        std::vector<uint8_t> src(N, 0x11), dst(N, 0);
        auto t0 = std::chrono::steady_clock::now();
        for (int r = 0; r < rounds; ++r) std::memcpy(dst.data(), src.data(), N);
        double sec = secondsSince(t0);
        out.memCopyMBps = sec > 0 ? (static_cast<double>(N) * rounds / (1024.0 * 1024.0)) / sec : 0;
    }
    return out;
}
}
