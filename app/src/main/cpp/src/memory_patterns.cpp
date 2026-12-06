#include "memory_patterns.h"
#include <algorithm>
namespace nx {
namespace {
inline uint64_t patternWord(size_t index, uint64_t seed) {
    // splitmix64 finaliser over (index + seed): decorrelates neighbours.
    uint64_t z = static_cast<uint64_t>(index) + seed + 0x9E3779B97F4A7C15ull;
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
    z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
    return z ^ (z >> 31);
}
inline uint64_t fnvStep(uint64_t h, uint64_t word) {
    // FNV-1a over the 8 bytes of the word, low byte first.
    for (int b = 0; b < 8; ++b) {
        h ^= (word >> (8 * b)) & 0xFFu;
        h *= 1099511628211ull; // FNV prime
    }
    return h;
}
constexpr uint64_t kFnvOffset = 1469598103934665603ull;
uint64_t splitmix64(uint64_t &state) {
    uint64_t z = (state += 0x9E3779B97F4A7C15ull);
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
    z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
    return z ^ (z >> 31);
}
} // namespace

SeqResult sequentialWriteRead(uint64_t *buffer, size_t wordCount, uint64_t seed) {
    SeqResult r;
    if (buffer == nullptr || wordCount == 0) return r;
    for (size_t i = 0; i < wordCount; ++i) buffer[i] = patternWord(i, seed);
    uint64_t h = kFnvOffset;
    for (size_t i = 0; i < wordCount; ++i) h = fnvStep(h, buffer[i]);
    r.checksum = h;
    r.bytesTouched = wordCount * sizeof(uint64_t);
    return r;
}

uint64_t sequentialPatternChecksum(size_t wordCount, uint64_t seed) {
    uint64_t h = kFnvOffset;
    for (size_t i = 0; i < wordCount; ++i) h = fnvStep(h, patternWord(i, seed));
    return h;
}

uint64_t sequentialReadChecksum(const uint64_t *buffer, size_t wordCount) {
    if (buffer == nullptr) return kFnvOffset;
    uint64_t h = kFnvOffset;
    for (size_t i = 0; i < wordCount; ++i) h = fnvStep(h, buffer[i]);
    return h;
}

StrideResult stridedAccess(const uint64_t *buffer, size_t wordCount, size_t strideWords, size_t hops) {
    StrideResult r;
    if (buffer == nullptr || wordCount == 0 || strideWords == 0 || hops == 0) return r;
    size_t idx = 0;
    uint64_t acc = 0;
    for (size_t h = 0; h < hops; ++h) {
        const uint64_t v = buffer[idx];
        acc += v;
        // Next index: fixed stride plus a small data-dependent jitter in
        // [0, stride) so the address stream depends on loaded values.
        const size_t jitter = strideWords > 1 ? static_cast<size_t>(v % strideWords) : 0;
        idx = (idx + strideWords + jitter) % wordCount;
        ++r.hopsDone;
    }
    r.checksum = acc;
    return r;
}

void buildChasePermutation(uint32_t *chase, size_t wordCount, uint64_t seed) {
    if (chase == nullptr || wordCount == 0) return;
    for (size_t i = 0; i < wordCount; ++i) chase[i] = static_cast<uint32_t>(i);
    // Fisher-Yates shuffle, then link the shuffled order into one cycle.
    uint64_t state = seed;
    for (size_t i = wordCount - 1; i > 0; --i) {
        const size_t j = static_cast<size_t>(splitmix64(state) % (i + 1));
        std::swap(chase[i], chase[j]);
    }
    // chase[] currently holds the visit order; convert order -> next map:
    // order[k] is visited at step k, its successor is order[k+1].
    std::vector<uint32_t> order(chase, chase + wordCount);
    for (size_t k = 0; k < wordCount; ++k)
        chase[order[k]] = order[(k + 1) % wordCount];
}

uint64_t chaseWalk(const uint32_t *chase, size_t wordCount, size_t hops) {
    if (chase == nullptr || wordCount == 0) return 0;
    uint64_t sum = 0;
    uint32_t idx = 0;
    for (size_t h = 0; h < hops; ++h) {
        idx = chase[idx];
        sum += idx;
    }
    return sum;
}

WorkingSetPoint sweepPoint(size_t bytes, size_t hops, uint64_t seed) {
    WorkingSetPoint p;
    const size_t slots = bytes / sizeof(uint32_t) / 16; // one chase slot per 64-byte line
    if (slots < 2 || hops == 0) return p;
    std::vector<uint32_t> chase(slots);
    buildChasePermutation(chase.data(), slots, seed);
    p.bytes = slots * 64;
    p.checksum = chaseWalk(chase.data(), slots, hops);
    p.hopsDone = hops;
    return p;
}

std::vector<WorkingSetPoint> workingSetSweep(const std::vector<size_t> &sizesBytes,
                                             size_t hopsPerSize, uint64_t seed) {
    std::vector<WorkingSetPoint> out;
    out.reserve(sizesBytes.size());
    for (size_t bytes : sizesBytes) out.push_back(sweepPoint(bytes, hopsPerSize, seed));
    return out;
}

SeqResult sequentialCopy(uint64_t *dst, const uint64_t *src, size_t wordCount) {
    SeqResult r;
    if (dst == nullptr || src == nullptr || wordCount == 0) return r;
    for (size_t i = 0; i < wordCount; ++i) dst[i] = src[i];
    r.checksum = sequentialReadChecksum(dst, wordCount);
    r.bytesTouched = wordCount * sizeof(uint64_t);
    return r;
}
} // namespace nx
