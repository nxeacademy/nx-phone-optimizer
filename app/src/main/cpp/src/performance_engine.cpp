#include "performance_engine.h"
#include <algorithm>
#include <cmath>
namespace nx {
std::string engineVersion() { return "NXEngine 1.0.0 (C++17, JNI)"; }
AggregateStats aggregate(const std::vector<double> &values) {
    AggregateStats out;
    if (values.empty()) return out;
    out.count = static_cast<int>(values.size());
    double sum = 0; out.min = values[0]; out.max = values[0];
    for (double v : values) { sum += v; out.min = std::min(out.min, v); out.max = std::max(out.max, v); }
    out.mean = sum / values.size();
    double sq = 0; for (double v : values) sq += (v - out.mean) * (v - out.mean);
    out.stddev = std::sqrt(sq / values.size());
    return out;
}
}
