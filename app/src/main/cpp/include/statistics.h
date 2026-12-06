#pragma once
#include <cstddef>
#include <vector>
namespace nx {
/** Descriptive statistics over a metric series. All functions are total:
 * empty input yields zeros (count = 0) instead of NaNs. */
struct SeriesStats {
    int count = 0;
    double mean = 0, min = 0, max = 0, stddev = 0;
    double p50 = 0, p90 = 0, p95 = 0, p99 = 0;
};
SeriesStats seriesStats(const std::vector<double> &values);
double percentile(std::vector<double> sorted, double q); // q in [0,1], input sorted ascending
double ema(const std::vector<double> &values, double alpha); // exponential moving average, alpha in (0,1]
/** Least-squares linear trend: returns slope per sample and intercept. */
struct Trend { double slope = 0, intercept = 0, r2 = 0; };
Trend linearTrend(const std::vector<double> &values);
/** Fixed-capacity ring buffer of doubles with O(1) push and statistics on demand. */
class RingBuffer {
public:
    explicit RingBuffer(size_t capacity) : cap_(capacity), buf_(capacity) {}
    void push(double v);
    void clear() { head_ = 0; size_ = 0; }
    size_t size() const { return size_; }
    bool empty() const { return size_ == 0; }
    std::vector<double> values() const; // oldest -> newest
    double latest() const { return size_ ? buf_[(head_ + cap_ - 1) % cap_] : 0.0; }
private:
    size_t cap_; std::vector<double> buf_; size_t head_ = 0; size_t size_ = 0;
};
}
