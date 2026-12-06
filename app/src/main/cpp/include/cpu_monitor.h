#pragma once
#include "native_types.h"
namespace nx { bool readCpuTimes(CpuTimes &out); double cpuUsagePercent(const CpuTimes &prev, const CpuTimes &cur); }
