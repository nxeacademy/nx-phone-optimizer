#pragma once
namespace nx {
int healthScore(double ramUsedPct, double storageUsedPct, double batteryPct, double batteryTempC, int thermalStatus);
/** Per-domain sub-scores (0..100 each) so the UI can explain the overall score. */
struct HealthBreakdown {
    int overall = 0;
    int memoryScore = 100;   // RAM headroom
    int storageScore = 100;  // free-space headroom
    int batteryScore = 100;  // level + temperature
    int thermalScore = 100;  // thermal status + temperature trend risk
};
HealthBreakdown healthBreakdown(double ramUsedPct, double storageUsedPct, double batteryPct,
                                double batteryTempC, int thermalStatus);
}
