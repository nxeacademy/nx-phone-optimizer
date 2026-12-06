#include "cpu_monitor.h"
#include <cstdio>
#include <sstream>
namespace nx {
bool parseCpuLine(const std::string &line, CpuTimes &out) {
    std::istringstream in(line);
    std::string label;
    unsigned long long u=0,n=0,s=0,i=0,w=0,irq=0,sirq=0,st=0;
    if (!(in >> label >> u >> n >> s >> i >> w >> irq >> sirq >> st)) return false;
    if (label.rfind("cpu", 0) != 0) return false;
    out.user=u; out.nice=n; out.system=s; out.idle=i; out.iowait=w; out.irq=irq; out.softirq=sirq; out.steal=st;
    return true;
}
bool parseAggregateCpu(const std::string &content, CpuTimes &out) {
    std::istringstream in(content);
    std::string line;
    while (std::getline(in, line)) {
        if (line.rfind("cpu ", 0) == 0) return parseCpuLine(line, out);
    }
    return false;
}
static std::string readProcStat() {
    FILE *f = std::fopen("/proc/stat", "r");
    if (!f) return "";
    std::string content; char buf[4096];
    size_t n; while ((n = std::fread(buf, 1, sizeof buf, f)) > 0) content.append(buf, n);
    std::fclose(f);
    return content;
}
bool readCpuTimes(CpuTimes &out) {
    std::string content = readProcStat();
    if (content.empty()) return false;
    return parseAggregateCpu(content, out);
}
std::vector<CpuTimes> readPerCoreTimes() {
    std::vector<CpuTimes> cores;
    std::string content = readProcStat();
    if (content.empty()) return cores;
    std::istringstream in(content);
    std::string line;
    while (std::getline(in, line)) {
        // per-core lines look like "cpu0 ...", aggregate is "cpu  ..."
        if (line.size() > 3 && line.rfind("cpu", 0) == 0 && line[3] >= '0' && line[3] <= '9') {
            CpuTimes t; if (parseCpuLine(line, t)) cores.push_back(t);
        }
    }
    return cores;
}
double cpuUsagePercent(const CpuTimes &prev, const CpuTimes &cur) {
    uint64_t totalDiff = cur.total() - prev.total();
    if (totalDiff == 0) return -1.0;
    uint64_t idleDiff = cur.idleAll() - prev.idleAll();
    return 100.0 * (1.0 - static_cast<double>(idleDiff) / static_cast<double>(totalDiff));
}
std::vector<double> perCoreUsagePercent(const std::vector<CpuTimes> &prev, const std::vector<CpuTimes> &cur) {
    std::vector<double> out;
    size_t n = std::min(prev.size(), cur.size());
    out.reserve(n);
    for (size_t i = 0; i < n; ++i) out.push_back(cpuUsagePercent(prev[i], cur[i]));
    return out;
}
}
