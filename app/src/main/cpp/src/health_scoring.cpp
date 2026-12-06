#include "health_scoring.h"
#include <algorithm>
namespace nx {
// Documented weights: start at 100. RAM above 70% used costs 0.8/pt; storage above 75%
// costs 0.9/pt; battery temperature above 38C costs 2.0/degC; Android thermal status
// costs 6/status-level; a battery level at or below 15% costs 5. Result clamped 0..100.
static int clampScore(double s) { return static_cast<int>(std::clamp(s, 0.0, 100.0)); }
int healthScore(double ramUsedPct, double storageUsedPct, double batteryPct, double batteryTempC, int thermalStatus) {
    return healthBreakdown(ramUsedPct, storageUsedPct, batteryPct, batteryTempC, thermalStatus).overall;
}
HealthBreakdown healthBreakdown(double ramUsedPct, double storageUsedPct, double batteryPct, double batteryTempC, int thermalStatus) {
    HealthBreakdown h;
    double mem = 100.0;
    if (ramUsedPct > 70.0) mem -= (ramUsedPct - 70.0) * 0.8;
    if (ramUsedPct > 90.0) mem -= (ramUsedPct - 90.0) * 0.7; // steep extra cost in the last 10%
    h.memoryScore = clampScore(mem);
    double sto = 100.0;
    if (storageUsedPct > 75.0) sto -= (storageUsedPct - 75.0) * 0.9;
    if (storageUsedPct > 95.0) sto -= (storageUsedPct - 95.0) * 1.2; // near-full storage hurts updates/swapping
    h.storageScore = clampScore(sto);
    double bat = 100.0;
    if (batteryTempC > 38.0) bat -= (batteryTempC - 38.0) * 2.0;
    if (batteryPct >= 0.0 && batteryPct <= 15.0) bat -= 5.0;
    if (batteryPct >= 0.0 && batteryPct <= 5.0) bat -= 5.0;
    h.batteryScore = clampScore(bat);
    double the = 100.0;
    if (thermalStatus > 0) the -= thermalStatus * 6.0;
    if (batteryTempC > 42.0) the -= (batteryTempC - 42.0) * 1.5;
    h.thermalScore = clampScore(the);
    // Overall uses the same documented penalties as the original single score for continuity.
    double s = 100.0;
    if (ramUsedPct > 70.0) s -= (ramUsedPct - 70.0) * 0.8;
    if (storageUsedPct > 75.0) s -= (storageUsedPct - 75.0) * 0.9;
    if (batteryTempC > 38.0) s -= (batteryTempC - 38.0) * 2.0;
    if (thermalStatus > 0) s -= thermalStatus * 6.0;
    if (batteryPct >= 0.0 && batteryPct <= 15.0) s -= 5.0;
    h.overall = clampScore(s);
    return h;
}
}
