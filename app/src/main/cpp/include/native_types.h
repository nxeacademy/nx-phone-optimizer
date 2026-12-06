#pragma once
#include <cstdint>
namespace nx {
struct CpuTimes { uint64_t user=0,nice=0,system=0,idle=0,iowait=0,irq=0,softirq=0,steal=0; uint64_t total() const { return user+nice+system+idle+iowait+irq+softirq+steal; } uint64_t idleAll() const { return idle+iowait; } };
struct BenchmarkResult { double intOpsPerSec=0; double floatOpsPerSec=0; };
}
