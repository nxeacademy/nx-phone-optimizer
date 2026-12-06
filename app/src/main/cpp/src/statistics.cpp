#include "statistics.h"
#include <algorithm>
#include <cmath>
namespace nx {
double percentile(std::vector<double> sorted, double q) {
    if (sorted.empty()) return 0.0;
    if (sorted.size() == 1) return sorted[0];
    double rank = q * (sorted.size() - 1);
    size_t lo = static_cast<size_t>(std::floor(rank));
    size_t hi = static_cast<size_t>(std::ceil(rank));
    if (lo == hi) return sorted[lo];
    double frac = rank - lo;
    return sorted[lo] * (1.0 - frac) + sorted[hi] * frac;
}
SeriesStats seriesStats(const std::vector<double> &values) {
    SeriesStats s;
    if (values.empty()) return s;
    s.count = static_cast<int>(values.size());
    std::vector<double> sorted = values;
    std::sort(sorted.begin(), sorted.end());
    s.min = sorted.front(); s.max = sorted.back();
    double sum = 0; for (double v : values) sum += v;
    s.mean = sum / values.size();
    double sq = 0; for (double v : values) sq += (v - s.mean) * (v - s.mean);
    s.stddev = std::sqrt(sq / values.size());
    s.p50 = percentile(sorted, 0.50); s.p90 = percentile(sorted, 0.90);
    s.p95 = percentile(sorted, 0.95); s.p99 = percentile(sorted, 0.99);
    return s;
}
double ema(const std::vector<double> &values, double alpha) {
    if (values.empty() || alpha <= 0) return 0.0;
    if (alpha > 1) alpha = 1;
    double out = values[0];
    for (size_t i = 1; i < values.size(); ++i) out = alpha * values[i] + (1 - alpha) * out;
    return out;
}
Trend linearTrend(const std::vector<double> &values) {
    Trend t;
    size_t n = values.size();
    if (n < 2) { if (n == 1) t.intercept = values[0]; return t; }
    double sx = 0, sy = 0;
    for (size_t i = 0; i < n; ++i) { sx += static_cast<double>(i); sy += values[i]; }
    double mx = sx / n, my = sy / n;
    double sxy = 0, sxx = 0, syy = 0;
    for (size_t i = 0; i < n; ++i) {
        double dx = static_cast<double>(i) - mx, dy = values[i] - my;
        sxy += dx * dy; sxx += dx * dx; syy += dy * dy;
    }
    if (sxx == 0) { t.intercept = my; return t; }
    t.slope = sxy / sxx; t.intercept = my - t.slope * mx;
    t.r2 = (syy > 0) ? (sxy * sxy) / (sxx * syy) : 0.0;
    return t;
}
void RingBuffer::push(double v) {
    if (cap_ == 0) return;
    buf_[head_] = v; head_ = (head_ + 1) % cap_;
    if (size_ < cap_) ++size_;
}
std::vector<double> RingBuffer::values() const {
    std::vector<double> out; out.reserve(size_);
    size_t start = (head_ + cap_ - size_) % cap_;
    for (size_t i = 0; i < size_; ++i) out.push_back(buf_[(start + i) % cap_]);
    return out;
}
}
