#include "cpu_monitor.h"
#include <cstdio>
namespace nx {
bool readCpuTimes(CpuTimes &out) {
    FILE *f = std::fopen("/proc/stat", "r");
    if (!f) return false;
    char label[16] = {0};
    unsigned long long u=0,n=0,s=0,i=0,w=0,irq=0,sirq=0,st=0;
    bool ok = false;
    if (std::fscanf(f, "%15s %llu %llu %llu %llu %llu %llu %llu %llu", label, &u, &n, &s, &i, &w, &irq, &sirq, &st) == 9) {
        out.user=u; out.nice=n; out.system=s; out.idle=i; out.iowait=w; out.irq=irq; out.softirq=sirq; out.steal=st; ok = true;
    }
    std::fclose(f);
    return ok;
}
double cpuUsagePercent(const CpuTimes &prev, const CpuTimes &cur) {
    uint64_t totalDiff = cur.total() - prev.total();
    if (totalDiff == 0) return -1.0;
    uint64_t idleDiff = cur.idleAll() - prev.idleAll();
    return 100.0 * (1.0 - static_cast<double>(idleDiff) / static_cast<double>(totalDiff));
}
}
