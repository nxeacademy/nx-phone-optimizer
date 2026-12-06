#pragma once
#include "native_types.h"
#include <cstddef>
namespace nx { BenchmarkResult benchmarkCpu(int iterations); double benchmarkMemory(size_t sizeBytes); }
