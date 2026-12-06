#pragma once
#include <cstddef>
#include <cstdint>
#include <vector>
namespace nx {
/** Memory-access pattern measurements over caller-owned buffers. These
 * functions perform real reads/writes and return checksums (or counts)
 * derived from the data so the work is verifiable and cannot be
 * optimised away. Timing belongs to the caller: bytes moved are reported
 * through the result structs so the caller can compute bandwidth. */

/** Sequential pass result: checksum of the data observed and the number
 * of bytes actually touched. */
struct SeqResult {
    uint64_t checksum = 0;
    size_t bytesTouched = 0;
};

/** Writes a position-dependent pattern (each 8-byte word gets a value
 * derived from its index and `seed`) across the whole buffer, then reads
 * it back and checksums what was read. If the write and read disagree
 * (memory fault injection, aliased buffer) the checksum differs from
 * sequentialPatternChecksum(size, seed), which computes the expected
 * value without touching memory. */
SeqResult sequentialWriteRead(uint64_t *buffer, size_t wordCount, uint64_t seed);
uint64_t sequentialPatternChecksum(size_t wordCount, uint64_t seed);

/** FNV-1a checksum of the buffer contents without modifying it. */
uint64_t sequentialReadChecksum(const uint64_t *buffer, size_t wordCount);

/** Strided access: visits words at indices 0, stride, 2*stride, ...
 * wrapping modulo wordCount, performing `hops` dependent loads (each
 * loaded value feeds the next index offset by a data-dependent amount
 * smaller than the stride, so loads cannot be prefetched trivially or
 * reordered). Returns the accumulated checksum of loaded values.
 * With stride >= L2 line size in words this approximates cache-miss
 * latency per hop when timed by the caller. */
struct StrideResult {
    uint64_t checksum = 0;
    size_t hopsDone = 0;
};
StrideResult stridedAccess(const uint64_t *buffer, size_t wordCount, size_t strideWords, size_t hops);

/** Builds a pointer-chase permutation over `wordCount` words spaced
 * `strideWords` apart inside the caller's index buffer: chase[i] holds
 * the next index to visit, forming a single cycle through every slot.
 * The buffer must hold wordCount entries. Deterministic for a seed. */
void buildChasePermutation(uint32_t *chase, size_t wordCount, uint64_t seed);
/** Follows the chase permutation for `hops` steps starting at index 0,
 * returning the sum of visited indices (data-dependent walk). */
uint64_t chaseWalk(const uint32_t *chase, size_t wordCount, size_t hops);

/** One point of a working-set sweep: a working set of this many bytes
 * was walked with the chase permutation. */
struct WorkingSetPoint {
    size_t bytes = 0;
    uint64_t checksum = 0;
    size_t hopsDone = 0;
};
/** Working-set sweep: for each requested size (bytes, rounded down to a
 * whole number of 64-byte slots), builds a chase permutation over an
 * internal buffer of that size and walks it for `hopsPerSize` hops.
 * Sizes too small for two slots yield a zero point. Timed by the caller
 * per size (call once per size) — or use sweepPoint for a single size. */
WorkingSetPoint sweepPoint(size_t bytes, size_t hops, uint64_t seed);
std::vector<WorkingSetPoint> workingSetSweep(const std::vector<size_t> &sizesBytes,
                                             size_t hopsPerSize, uint64_t seed);

/** Copy bandwidth core: copies src to dst word by word (not memcpy, so
 * the pattern is visible to the profiler) and returns the checksum of
 * the destination after the copy. bytesTouched == wordCount * 8. */
SeqResult sequentialCopy(uint64_t *dst, const uint64_t *src, size_t wordCount);
}
