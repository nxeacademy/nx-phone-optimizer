#include "health_scoring.h"
#include <algorithm>
namespace nx {
// Documented weights: start at 100. RAM above 70% used costs 0.8/pt; storage above 75%
// costs 0.9/pt; battery temperature above 38C costs 2.0/degC; Android thermal status
// costs 6/status-level; a battery level at or below 15% costs 5. Result clamped 0..100.
int healthScore(double ramUsedPct, double storageUsedPct, double batteryPct, double batteryTempC, int thermalStatus) {
    double s = 100.0;
    if (ramUsedPct > 70.0) s -= (ramUsedPct - 70.0) * 0.8;
    if (storageUsedPct > 75.0) s -= (storageUsedPct - 75.0) * 0.9;
    if (batteryTempC > 38.0) s -= (batteryTempC - 38.0) * 2.0;
    if (thermalStatus > 0) s -= thermalStatus * 6.0;
    if (batteryPct >= 0.0 && batteryPct <= 15.0) s -= 5.0;
    return static_cast<int>(std::clamp(s, 0.0, 100.0));
}
}
