#pragma once
#include <cstddef>
#include <cstdint>
#include <vector>
namespace nx {
/** Signal-series analysis over metric samples (CPU %, temperature, RSS, …).
 * All functions are total: empty or degenerate input yields zeros / empty
 * vectors instead of NaNs, mirroring the contract of statistics.h. */

/** Biased autocorrelation at lag k, normalised so lag 0 == 1 for any
 * non-constant series. Returns 0 for lag >= size, empty input, or a
 * constant (zero-variance) series. */
double autocorrelation(const std::vector<double> &values, size_t lag);

/** Autocorrelations for lags 0..maxLag inclusive (size maxLag+1). */
std::vector<double> autocorrelationSeries(const std::vector<double> &values, size_t maxLag);

/** Z-score of every sample against the series mean / population stddev.
 * A constant series yields all zeros (no sample is anomalous). */
std::vector<double> zScores(const std::vector<double> &values);

/** Indices whose |z-score| >= threshold (default 3 sigma), ascending. */
std::vector<size_t> anomalyIndices(const std::vector<double> &values, double threshold = 3.0);

/** One histogram bucket: [lo, hi) range and the count of samples in it. */
struct HistogramBucket { double lo = 0, hi = 0; size_t count = 0; };

/** Equal-width histogram over [min, max] of the data with `buckets` bins.
 * The maximum sample falls into the last bucket (its hi is inclusive).
 * Empty input or buckets == 0 yields an empty vector; a constant series
 * yields a single bucket spanning [v, v] holding every sample. */
std::vector<HistogramBucket> histogram(const std::vector<double> &values, size_t buckets);

/** Shannon entropy (bits) of the empirical distribution obtained by
 * binning the series into `buckets` equal-width bins. 0 for empty or
 * constant input; at most log2(buckets) for a uniform spread. */
double seriesEntropy(const std::vector<double> &values, size_t buckets);

/** A detected local maximum. */
struct Peak { size_t index = 0; double value = 0; };

/** Local maxima: samples strictly greater than both neighbours, with
 * prominence at least minProminence above the higher of the two valley
 * floors within the window, and at least minDistance samples apart
 * (stronger peaks win when two candidates are too close). Endpoints are
 * never peaks. Results are sorted by index. */
std::vector<Peak> detectPeaks(const std::vector<double> &values,
                              double minProminence = 0.0,
                              size_t minDistance = 1);

/** Mean-bucket downsampling: partitions the series into `targetCount`
 * consecutive groups (sizes differ by at most one) and returns each
 * group's mean. If targetCount >= size, returns a copy of the input. */
std::vector<double> downsampleMean(const std::vector<double> &values, size_t targetCount);

/** Normalised cross-correlation of two series at the given signed lag.
 * Positive lag shifts `b` forward (compares a[i] with b[i - lag]);
 * negative lag shifts `b` backward. Both series are mean-centred and the
 * result is scaled to [-1, 1] by the geometric mean of the energies of
 * the overlapping windows. Returns 0 when there is no overlap or either
 * overlapping window is constant. */
double crossCorrelation(const std::vector<double> &a, const std::vector<double> &b, long lag);

/** Cross-correlations for every lag in [-maxLag, +maxLag]; the returned
 * vector has size 2*maxLag+1 and element i corresponds to lag i - maxLag. */
std::vector<double> crossCorrelationSeries(const std::vector<double> &a,
                                           const std::vector<double> &b, size_t maxLag);

/** Lag in [-maxLag, +maxLag] with the largest cross-correlation, and the
 * correlation value at that lag. Ties resolve to the smallest |lag|. */
struct BestLag { long lag = 0; double correlation = 0; };
BestLag bestCrossCorrelationLag(const std::vector<double> &a,
                                const std::vector<double> &b, size_t maxLag);
}
