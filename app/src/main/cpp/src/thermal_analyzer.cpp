#include "thermal_analyzer.h"
#include "statistics.h"
#include <algorithm>
namespace nx {
double thermalRisk(double batteryTempC, int thermalStatus) {
    double risk = 0.0;
    if (batteryTempC >= 0) {
        risk += std::clamp((batteryTempC - 38.0) / 12.0, 0.0, 1.0) * 0.6;
    }
    if (thermalStatus > 0) {
        risk += std::clamp(thermalStatus / 6.0, 0.0, 1.0) * 0.4;
    }
    return std::clamp(risk, 0.0, 1.0);
}
double minutesUntilTemp(const std::vector<double> &tempsC, double sampleIntervalSec, double limitC) {
    if (tempsC.size() < 3 || sampleIntervalSec <= 0) return -1.0;
    Trend t = linearTrend(tempsC);
    if (t.slope <= 0.0001) return -1.0; // not rising meaningfully
    double current = tempsC.back();
    if (current >= limitC) return 0.0;
    double samplesNeeded = (limitC - current) / t.slope;
    return samplesNeeded * sampleIntervalSec / 60.0;
}
int thermalTrendClass(const std::vector<double> &tempsC, double sampleIntervalSec) {
    if (tempsC.size() < 3 || sampleIntervalSec <= 0) return 0;
    Trend t = linearTrend(tempsC);
    double perMinute = t.slope * (60.0 / sampleIntervalSec);
    if (perMinute > 0.2) return 1;
    if (perMinute < -0.2) return 2;
    return 0;
}
}
