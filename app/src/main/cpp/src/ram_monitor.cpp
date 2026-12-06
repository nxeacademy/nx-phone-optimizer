#include "ram_monitor.h"
#include <algorithm>
namespace nx {
double ramUsedPercent(int64_t usedBytes, int64_t totalBytes) {
    if (totalBytes <= 0 || usedBytes < 0) return -1.0;
    return std::clamp(100.0 * static_cast<double>(usedBytes) / static_cast<double>(totalBytes), 0.0, 100.0);
}
double ramPressure(int64_t usedBytes, int64_t totalBytes, int64_t availBytes) {
    if (totalBytes <= 0) return -1.0;
    double availRatio = std::clamp(static_cast<double>(availBytes) / static_cast<double>(totalBytes), 0.0, 1.0);
    double used = ramUsedPercent(usedBytes, totalBytes) / 100.0;
    // Pressure rises as available memory vanishes; weighted toward the low-memory cliff.
    return std::clamp(0.6 * used + 0.4 * (1.0 - availRatio), 0.0, 1.0);
}
}
