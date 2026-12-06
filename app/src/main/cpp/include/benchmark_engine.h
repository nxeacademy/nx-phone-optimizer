#pragma once
#include "native_types.h"
#include <cstddef>
namespace nx {
BenchmarkResult benchmarkCpu(int iterations);
double benchmarkMemory(size_t sizeBytes);
/** Extended suite (all deterministic algorithms, results are device-relative). */
struct ExtendedBenchmark {
    double matrixOpsPerSec = 0;   // 64x64 double matrix multiply
    double sortOpsPerSec = 0;     // sorting 10k ints, sorts per second
    double hashMBps = 0;          // FNV-1a over a buffer, MB/s
    double memLatencyNs = 0;      // pointer-chase latency, ns per hop
    double memCopyMBps = 0;       // memcpy throughput, MB/s
};
ExtendedBenchmark benchmarkExtended(int rounds);
}
