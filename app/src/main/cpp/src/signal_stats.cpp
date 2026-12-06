#include "signal_stats.h"
#include <algorithm>
#include <cmath>
#include <numeric>
namespace nx {
namespace {
double meanOf(const std::vector<double> &v) {
    if (v.empty()) return 0.0;
    return std::accumulate(v.begin(), v.end(), 0.0) / static_cast<double>(v.size());
}
double populationVariance(const std::vector<double> &v, double mean) {
    if (v.empty()) return 0.0;
    double sq = 0.0;
    for (double x : v) sq += (x - mean) * (x - mean);
    return sq / static_cast<double>(v.size());
}
} // namespace

double autocorrelation(const std::vector<double> &values, size_t lag) {
    const size_t n = values.size();
    if (n == 0 || lag >= n) return 0.0;
    const double mean = meanOf(values);
    const double var = populationVariance(values, mean);
    if (var <= 0.0) return 0.0; // constant series: undefined, report 0 (lag 0 included)
    double num = 0.0;
    for (size_t i = 0; i + lag < n; ++i)
        num += (values[i] - mean) * (values[i + lag] - mean);
    // Biased estimator: divide by n (not n - lag) so the sequence decays
    // smoothly and lag 0 is exactly var*n/n / var == 1.
    return (num / static_cast<double>(n)) / var;
}

std::vector<double> autocorrelationSeries(const std::vector<double> &values, size_t maxLag) {
    std::vector<double> out;
    out.reserve(maxLag + 1);
    for (size_t lag = 0; lag <= maxLag; ++lag) out.push_back(autocorrelation(values, lag));
    return out;
}

std::vector<double> zScores(const std::vector<double> &values) {
    std::vector<double> out(values.size(), 0.0);
    if (values.empty()) return out;
    const double mean = meanOf(values);
    const double sd = std::sqrt(populationVariance(values, mean));
    if (sd <= 0.0) return out;
    for (size_t i = 0; i < values.size(); ++i) out[i] = (values[i] - mean) / sd;
    return out;
}

std::vector<size_t> anomalyIndices(const std::vector<double> &values, double threshold) {
    std::vector<size_t> out;
    const std::vector<double> z = zScores(values);
    for (size_t i = 0; i < z.size(); ++i)
        if (std::fabs(z[i]) >= threshold) out.push_back(i);
    return out;
}

std::vector<HistogramBucket> histogram(const std::vector<double> &values, size_t buckets) {
    std::vector<HistogramBucket> out;
    if (values.empty() || buckets == 0) return out;
    const auto mm = std::minmax_element(values.begin(), values.end());
    const double lo = *mm.first, hi = *mm.second;
    if (hi <= lo) { // constant series: one degenerate bucket with everything
        out.push_back(HistogramBucket{lo, hi, values.size()});
        return out;
    }
    out.resize(buckets);
    const double width = (hi - lo) / static_cast<double>(buckets);
    for (size_t b = 0; b < buckets; ++b) {
        out[b].lo = lo + width * static_cast<double>(b);
        out[b].hi = lo + width * static_cast<double>(b + 1);
    }
    for (double v : values) {
        size_t idx = static_cast<size_t>((v - lo) / width);
        if (idx >= buckets) idx = buckets - 1; // v == max lands in the last bucket
        ++out[idx].count;
    }
    return out;
}

double seriesEntropy(const std::vector<double> &values, size_t buckets) {
    if (values.size() < 2 || buckets < 2) return 0.0;
    const std::vector<HistogramBucket> hist = histogram(values, buckets);
    if (hist.size() < 2) return 0.0; // constant series -> single bucket -> H = 0
    const double n = static_cast<double>(values.size());
    double h = 0.0;
    for (const HistogramBucket &b : hist) {
        if (b.count == 0) continue;
        const double p = static_cast<double>(b.count) / n;
        h -= p * std::log2(p);
    }
    return h;
}

std::vector<Peak> detectPeaks(const std::vector<double> &values,
                              double minProminence, size_t minDistance) {
    std::vector<Peak> candidates;
    const size_t n = values.size();
    if (n < 3) return candidates;
    for (size_t i = 1; i + 1 < n; ++i) {
        if (!(values[i] > values[i - 1] && values[i] > values[i + 1])) continue;
        // Prominence: height above the higher of the lowest points reached
        // on each side before a taller sample (or the series edge).
        double leftMin = values[i];
        for (size_t j = i; j-- > 0;) {
            if (values[j] > values[i]) break;
            leftMin = std::min(leftMin, values[j]);
        }
        double rightMin = values[i];
        for (size_t j = i + 1; j < n; ++j) {
            if (values[j] > values[i]) break;
            rightMin = std::min(rightMin, values[j]);
        }
        const double prominence = values[i] - std::max(leftMin, rightMin);
        if (prominence >= minProminence) candidates.push_back(Peak{i, values[i]});
    }
    if (minDistance <= 1 || candidates.size() < 2) return candidates;
    // Greedy suppression, strongest first: a candidate survives only if no
    // already-kept stronger peak lies within minDistance samples.
    std::vector<Peak> byStrength = candidates;
    std::sort(byStrength.begin(), byStrength.end(),
              [](const Peak &a, const Peak &b) { return a.value > b.value; });
    std::vector<Peak> kept;
    for (const Peak &p : byStrength) {
        bool tooClose = false;
        for (const Peak &k : kept) {
            const size_t d = p.index > k.index ? p.index - k.index : k.index - p.index;
            if (d < minDistance) { tooClose = true; break; }
        }
        if (!tooClose) kept.push_back(p);
    }
    std::sort(kept.begin(), kept.end(),
              [](const Peak &a, const Peak &b) { return a.index < b.index; });
    return kept;
}

std::vector<double> downsampleMean(const std::vector<double> &values, size_t targetCount) {
    if (values.empty() || targetCount == 0) return {};
    if (targetCount >= values.size()) return values;
    std::vector<double> out;
    out.reserve(targetCount);
    const size_t n = values.size();
    for (size_t g = 0; g < targetCount; ++g) {
        // Group g covers [g*n/target, (g+1)*n/target): sizes differ by <= 1.
        const size_t begin = g * n / targetCount;
        const size_t end = (g + 1) * n / targetCount;
        double sum = 0.0;
        for (size_t i = begin; i < end; ++i) sum += values[i];
        out.push_back(sum / static_cast<double>(end - begin));
    }
    return out;
}

double crossCorrelation(const std::vector<double> &a, const std::vector<double> &b, long lag) {
    // Overlap: indices i with 0 <= i < a.size() and 0 <= i - lag < b.size().
    const long na = static_cast<long>(a.size());
    const long nb = static_cast<long>(b.size());
    const long iBegin = std::max<long>(0, lag);
    const long iEnd = std::min<long>(na, nb + lag); // exclusive
    if (iEnd - iBegin < 2) return 0.0;
    double ma = 0.0, mb = 0.0;
    const double cnt = static_cast<double>(iEnd - iBegin);
    for (long i = iBegin; i < iEnd; ++i) {
        ma += a[static_cast<size_t>(i)];
        mb += b[static_cast<size_t>(i - lag)];
    }
    ma /= cnt; mb /= cnt;
    double num = 0.0, ea = 0.0, eb = 0.0;
    for (long i = iBegin; i < iEnd; ++i) {
        const double da = a[static_cast<size_t>(i)] - ma;
        const double db = b[static_cast<size_t>(i - lag)] - mb;
        num += da * db; ea += da * da; eb += db * db;
    }
    if (ea <= 0.0 || eb <= 0.0) return 0.0;
    return num / std::sqrt(ea * eb);
}

std::vector<double> crossCorrelationSeries(const std::vector<double> &a,
                                           const std::vector<double> &b, size_t maxLag) {
    std::vector<double> out;
    out.reserve(2 * maxLag + 1);
    for (long lag = -static_cast<long>(maxLag); lag <= static_cast<long>(maxLag); ++lag)
        out.push_back(crossCorrelation(a, b, lag));
    return out;
}

BestLag bestCrossCorrelationLag(const std::vector<double> &a,
                                const std::vector<double> &b, size_t maxLag) {
    BestLag best;
    bool have = false;
    for (long lag = -static_cast<long>(maxLag); lag <= static_cast<long>(maxLag); ++lag) {
        const double c = crossCorrelation(a, b, lag);
        const long absLag = lag < 0 ? -lag : lag;
        const long absBest = best.lag < 0 ? -best.lag : best.lag;
        // Strictly better wins; an (exact) tie keeps the smaller |lag|.
        if (!have || c > best.correlation ||
            (c == best.correlation && absLag < absBest)) {
            best.lag = lag; best.correlation = c; have = true;
        }
    }
    return best;
}
} // namespace nx
