#pragma once
#include <string>
#include <vector>
namespace nx {
std::string engineVersion();
struct AggregateStats { double mean=0, min=0, max=0, stddev=0; int count=0; };
/** Historical metric aggregation used by Analytics: mean/min/max/population stddev over a series. */
AggregateStats aggregate(const std::vector<double> &values);
}
