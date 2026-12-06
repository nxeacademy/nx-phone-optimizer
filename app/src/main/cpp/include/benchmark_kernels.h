#pragma once
#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>
namespace nx {
/** Deterministic CPU benchmark kernels. Every kernel returns a measured
 * count whose correct value is known analytically, so a caller can both
 * time the kernel and verify the device computed the right answer.
 * Timing is the caller's job; kernels do no clock reads themselves. */

/** Sieve of Eratosthenes: number of primes strictly below n.
 * primeCountBelow(100) == 25, primeCountBelow(1000) == 168. */
uint64_t primeCountBelow(uint32_t n);

/** Sum of all primes strictly below n (fits easily: below 100 -> 1060,
 * below 1000 -> 76127). */
uint64_t primeSumBelow(uint32_t n);

/** Total Mandelbrot escape iterations over a width x height grid spanning
 * x in [-2.0, 0.5], y in [-1.25, 1.25], each point iterated at most
 * maxIter times (points in the set contribute maxIter). Deterministic
 * for fixed grid parameters. The centre of the set, c = -0.5 + 0i, never
 * escapes, so mandelbrotPointIterations(-0.5, 0, k) == k. */
uint64_t mandelbrotGridIterations(int width, int height, int maxIter);
int mandelbrotPointIterations(double cx, double cy, int maxIter);

/** One gravitational N-body step result: total kinetic energy of the
 * system after `steps` semi-implicit Euler steps of size dt under
 * Newtonian gravity with softening eps2. Bodies are equal-mass (mass 1)
 * point particles in 3D; positions/velocities are interleaved xyz. */
struct NBodyState {
    std::vector<double> positions;  // 3 * bodyCount
    std::vector<double> velocities; // 3 * bodyCount
};
/** Deterministic initial condition: bodies on a ring in the z=0 plane
 * with tangential velocities for a near-circular orbit. */
NBodyState nbodyInitialState(size_t bodyCount, double radius, double speed);
void nbodyStep(NBodyState &state, double dt, double eps2);
double nbodyKineticEnergy(const NBodyState &state);
double nbodyTotalEnergy(const NBodyState &state, double eps2);
/** Runs the simulation and returns the final total energy (kinetic +
 * potential), which a correct integrator keeps nearly constant. */
double nbodyRunEnergy(size_t bodyCount, int steps, double dt, double eps2);

/** CRC-32 (IEEE 802.3, reflected, poly 0xEDB88320, init/xorout 0xFFFFFFFF)
 * — the Ethernet/ZIP checksum. crc32("123456789") == 0xCBF43926. */
uint32_t crc32(const uint8_t *data, size_t len);
uint32_t crc32(const std::vector<uint8_t> &data);

/** Throughput helper: CRC32 over the buffer repeated `rounds` times,
 * chaining the register between passes and prefixing each pass with
 * splitmix64 bytes so the work cannot be optimised away. Returns the
 * final checksum; the caller times it and divides rounds*size by the
 * elapsed time for MB/s. */
uint32_t crc32ThroughputRun(const std::vector<uint8_t> &data, int rounds);

/** String-sort benchmark core: generates `count` deterministic
 * pseudo-random lowercase strings of length `length` from `seed`
 * (splitmix64), sorts them lexicographically, and returns a checksum
 * (sum over sorted order of position-weighted first bytes) that pins the
 * exact sorted result. */
uint64_t stringSortChecksum(size_t count, size_t length, uint64_t seed);
/** The generated-and-sorted strings themselves, for verification. */
std::vector<std::string> stringSortSorted(size_t count, size_t length, uint64_t seed);
}
