#include "benchmark_engine.h"
#include <chrono>
#include <cstdint>
#include <cstring>
#include <vector>
namespace nx {
BenchmarkResult benchmarkCpu(int iterations) {
    BenchmarkResult r;
    if (iterations <= 0) return r;
    // Integer: xorshift + multiply-accumulate chain (dependency chain, hard to optimize away).
    {
        auto t0 = std::chrono::steady_clock::now();
        volatile uint64_t sink = 0; uint64_t x = 0x9E3779B97F4A7C15ULL;
        for (int i = 0; i < iterations; ++i) { x ^= x << 13; x ^= x >> 7; x ^= x << 17; x = x * 6364136223846793005ULL + 1442695040888963407ULL; sink += x; }
        auto t1 = std::chrono::steady_clock::now();
        double sec = std::chrono::duration<double>(t1 - t0).count();
        r.intOpsPerSec = sec > 0 ? iterations / sec : 0;
    }
    // Floating point: fused multiply-add style chain on doubles.
    {
        auto t0 = std::chrono::steady_clock::now();
        volatile double sink = 0; double a = 1.0000001, b = 0.9999999;
        for (int i = 0; i < iterations; ++i) { a = a * b + 0.0000001; if (a > 2.0) a = 1.0000001; sink += a; }
        auto t1 = std::chrono::steady_clock::now();
        double sec = std::chrono::duration<double>(t1 - t0).count();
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
    auto t1 = std::chrono::steady_clock::now();
    double sec = std::chrono::duration<double>(t1 - t0).count();
    if (sec <= 0) return 0;
    return (sizeBytes / (1024.0 * 1024.0)) / sec; // MB/s write throughput
}
}
