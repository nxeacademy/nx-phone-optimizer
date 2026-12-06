#pragma once
#include "native_types.h"
#include <string>
#include <vector>
namespace nx {
bool readCpuTimes(CpuTimes &out);
double cpuUsagePercent(const CpuTimes &prev, const CpuTimes &cur);
/** Per-core times parsed from /proc/stat (cpu0..cpuN). Empty when unreadable. */
std::vector<CpuTimes> readPerCoreTimes();
std::vector<double> perCoreUsagePercent(const std::vector<CpuTimes> &prev, const std::vector<CpuTimes> &cur);
/** Parses one "cpu" line of /proc/stat content; exposed for tests. Returns false on malformed input. */
bool parseCpuLine(const std::string &line, CpuTimes &out);
bool parseAggregateCpu(const std::string &content, CpuTimes &out);
}
