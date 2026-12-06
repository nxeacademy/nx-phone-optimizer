#include "thermal_analyzer.h"
#include <algorithm>
namespace nx {
double thermalRisk(double batteryTempC, int thermalStatus) {
    double risk = 0.0;
    if (batteryTempC >= 0) { // battery temperature in Celsius; risk grows above 38C
        risk += std::clamp((batteryTempC - 38.0) / 12.0, 0.0, 1.0) * 0.6;
    }
    if (thermalStatus > 0) { // PowerManager status 0..6 (NONE..SHUTDOWN)
        risk += std::clamp(thermalStatus / 6.0, 0.0, 1.0) * 0.4;
    }
    return std::clamp(risk, 0.0, 1.0);
}
}
