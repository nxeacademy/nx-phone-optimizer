#include "benchmark_kernels.h"
#include <algorithm>
#include <array>
#include <cmath>
namespace nx {
namespace {
// Odd-only sieve: flags[i] corresponds to the odd number 2*i + 1.
std::vector<char> oddSieve(uint32_t n) {
    if (n < 2) return {};
    const size_t slots = n / 2; // odd numbers 1,3,5,... below n (index 0 == 1); n/2, not (n-1)/2 — the latter under-allocates by one and the marking loop writes isPrime[(n-1)/2] out of bounds (found by CI + ASan)
    std::vector<char> isPrime(slots, 1);
    if (slots > 0) isPrime[0] = 0; // 1 is not prime
    const uint32_t limit = static_cast<uint32_t>(std::sqrt(static_cast<double>(n))) + 1;
    for (uint32_t p = 3; p <= limit; p += 2) {
        if (!isPrime[p / 2]) continue;
        for (uint64_t m = static_cast<uint64_t>(p) * p; m < n; m += 2ull * p)
            isPrime[static_cast<size_t>(m / 2)] = 0;
    }
    return isPrime;
}
uint64_t splitmix64(uint64_t &state) {
    uint64_t z = (state += 0x9E3779B97F4A7C15ull);
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
    z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
    return z ^ (z >> 31);
}
const std::array<uint32_t, 256> &crcTable() {
    static const std::array<uint32_t, 256> table = [] {
        std::array<uint32_t, 256> t{};
        for (uint32_t i = 0; i < 256; ++i) {
            uint32_t c = i;
            for (int k = 0; k < 8; ++k)
                c = (c & 1u) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
            t[i] = c;
        }
        return t;
    }();
    return table;
}
uint32_t crc32Update(uint32_t crc, const uint8_t *data, size_t len) {
    const std::array<uint32_t, 256> &t = crcTable();
    for (size_t i = 0; i < len; ++i)
        crc = t[(crc ^ data[i]) & 0xFFu] ^ (crc >> 8);
    return crc;
}
} // namespace

uint64_t primeCountBelow(uint32_t n) {
    if (n <= 2) return 0;
    const std::vector<char> sieve = oddSieve(n);
    uint64_t count = 1; // the prime 2
    for (char f : sieve) count += f ? 1 : 0;
    return count;
}

uint64_t primeSumBelow(uint32_t n) {
    if (n <= 2) return 0;
    const std::vector<char> sieve = oddSieve(n);
    uint64_t sum = 2;
    for (size_t i = 1; i < sieve.size(); ++i)
        if (sieve[i]) sum += 2 * static_cast<uint64_t>(i) + 1;
    return sum;
}

int mandelbrotPointIterations(double cx, double cy, int maxIter) {
    double x = 0.0, y = 0.0;
    int iter = 0;
    while (x * x + y * y <= 4.0 && iter < maxIter) {
        const double xt = x * x - y * y + cx;
        y = 2.0 * x * y + cy;
        x = xt;
        ++iter;
    }
    return iter;
}

uint64_t mandelbrotGridIterations(int width, int height, int maxIter) {
    if (width <= 0 || height <= 0 || maxIter <= 0) return 0;
    uint64_t total = 0;
    for (int row = 0; row < height; ++row) {
        const double cy = -1.25 + 2.5 * (static_cast<double>(row) + 0.5) / height;
        for (int col = 0; col < width; ++col) {
            const double cx = -2.0 + 2.5 * (static_cast<double>(col) + 0.5) / width;
            total += static_cast<uint64_t>(mandelbrotPointIterations(cx, cy, maxIter));
        }
    }
    return total;
}

NBodyState nbodyInitialState(size_t bodyCount, double radius, double speed) {
    NBodyState s;
    s.positions.assign(3 * bodyCount, 0.0);
    s.velocities.assign(3 * bodyCount, 0.0);
    const double pi = 3.14159265358979323846;
    for (size_t i = 0; i < bodyCount; ++i) {
        const double ang = 2.0 * pi * static_cast<double>(i) / static_cast<double>(bodyCount);
        const double ca = std::cos(ang), sa = std::sin(ang);
        s.positions[3 * i] = radius * ca;
        s.positions[3 * i + 1] = radius * sa;
        // Tangential velocity, counter-clockwise.
        s.velocities[3 * i] = -speed * sa;
        s.velocities[3 * i + 1] = speed * ca;
    }
    return s;
}

void nbodyStep(NBodyState &state, double dt, double eps2) {
    const size_t n = state.positions.size() / 3;
    std::vector<double> acc(3 * n, 0.0);
    for (size_t i = 0; i < n; ++i) {
        const double xi = state.positions[3 * i];
        const double yi = state.positions[3 * i + 1];
        const double zi = state.positions[3 * i + 2];
        double ax = 0.0, ay = 0.0, az = 0.0;
        for (size_t j = 0; j < n; ++j) {
            if (j == i) continue;
            const double dx = state.positions[3 * j] - xi;
            const double dy = state.positions[3 * j + 1] - yi;
            const double dz = state.positions[3 * j + 2] - zi;
            const double r2 = dx * dx + dy * dy + dz * dz + eps2;
            const double inv = 1.0 / (r2 * std::sqrt(r2)); // G = m = 1
            ax += dx * inv; ay += dy * inv; az += dz * inv;
        }
        acc[3 * i] = ax; acc[3 * i + 1] = ay; acc[3 * i + 2] = az;
    }
    // Semi-implicit Euler: velocity first, then position from new velocity.
    for (size_t k = 0; k < 3 * n; ++k) {
        state.velocities[k] += acc[k] * dt;
        state.positions[k] += state.velocities[k] * dt;
    }
}

double nbodyKineticEnergy(const NBodyState &state) {
    double ke = 0.0;
    for (size_t i = 0; i + 2 < state.velocities.size(); i += 3) {
        const double vx = state.velocities[i], vy = state.velocities[i + 1], vz = state.velocities[i + 2];
        ke += 0.5 * (vx * vx + vy * vy + vz * vz); // mass 1 per body
    }
    return ke;
}

double nbodyTotalEnergy(const NBodyState &state, double eps2) {
    double e = nbodyKineticEnergy(state);
    const size_t n = state.positions.size() / 3;
    for (size_t i = 0; i < n; ++i) {
        for (size_t j = i + 1; j < n; ++j) {
            const double dx = state.positions[3 * j] - state.positions[3 * i];
            const double dy = state.positions[3 * j + 1] - state.positions[3 * i + 1];
            const double dz = state.positions[3 * j + 2] - state.positions[3 * i + 2];
            e -= 1.0 / std::sqrt(dx * dx + dy * dy + dz * dz + eps2);
        }
    }
    return e;
}

double nbodyRunEnergy(size_t bodyCount, int steps, double dt, double eps2) {
    if (bodyCount == 0 || steps < 0) return 0.0;
    NBodyState s = nbodyInitialState(bodyCount, 1.0, 0.5);
    for (int i = 0; i < steps; ++i) nbodyStep(s, dt, eps2);
    return nbodyTotalEnergy(s, eps2);
}

uint32_t crc32(const uint8_t *data, size_t len) {
    if (data == nullptr || len == 0) return 0u; // CRC of empty input is 0
    return crc32Update(0xFFFFFFFFu, data, len) ^ 0xFFFFFFFFu;
}

uint32_t crc32(const std::vector<uint8_t> &data) {
    return crc32(data.data(), data.size());
}

uint32_t crc32ThroughputRun(const std::vector<uint8_t> &data, int rounds) {
    if (data.empty() || rounds <= 0) return 0u;
    uint32_t crc = 0xFFFFFFFFu;
    uint64_t rng = 0x243F6A8885A308D3ull; // fixed seed: deterministic runs
    for (int r = 0; r < rounds; ++r) {
        // Prefix each pass with 4 splitmix64 bytes. The prefix cannot be
        // the running CRC's own bytes: feeding a CRC register its own
        // value (before or after the data) drives it to the constant CRC
        // residue, collapsing every round to the same final state. An
        // independent PRNG prefix keeps passes distinct while the CRC
        // state still chains from pass to pass, so no work can be
        // optimised away and the result depends on every byte.
        const uint64_t z = splitmix64(rng);
        const uint8_t seedBytes[4] = {
            static_cast<uint8_t>(z & 0xFFu),
            static_cast<uint8_t>((z >> 8) & 0xFFu),
            static_cast<uint8_t>((z >> 16) & 0xFFu),
            static_cast<uint8_t>((z >> 24) & 0xFFu)};
        crc = crc32Update(crc, seedBytes, sizeof(seedBytes));
        crc = crc32Update(crc, data.data(), data.size());
    }
    return crc ^ 0xFFFFFFFFu;
}

std::vector<std::string> stringSortSorted(size_t count, size_t length, uint64_t seed) {
    std::vector<std::string> out;
    out.reserve(count);
    uint64_t state = seed;
    for (size_t i = 0; i < count; ++i) {
        std::string s;
        s.resize(length);
        for (size_t k = 0; k < length; ++k)
            s[k] = static_cast<char>('a' + (splitmix64(state) % 26));
        out.push_back(std::move(s));
    }
    std::sort(out.begin(), out.end());
    return out;
}

uint64_t stringSortChecksum(size_t count, size_t length, uint64_t seed) {
    if (count == 0 || length == 0) return 0;
    const std::vector<std::string> sorted = stringSortSorted(count, length, seed);
    uint64_t sum = 0;
    for (size_t i = 0; i < sorted.size(); ++i)
        sum += static_cast<uint64_t>(i + 1) * static_cast<uint8_t>(sorted[i][0]);
    return sum;
}
} // namespace nx
