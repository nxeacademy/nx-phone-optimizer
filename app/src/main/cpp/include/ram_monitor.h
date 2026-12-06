#pragma once
#include <cstdint>
namespace nx { double ramPressure(int64_t usedBytes, int64_t totalBytes, int64_t availBytes); double ramUsedPercent(int64_t usedBytes, int64_t totalBytes); }
