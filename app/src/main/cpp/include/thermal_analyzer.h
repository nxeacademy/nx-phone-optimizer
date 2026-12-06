#pragma once
#include <vector>
namespace nx {
double thermalRisk(double batteryTempC, int thermalStatus);
/** Predicts minutes until battery temperature reaches `limitC` given recent samples
 * (least-squares trend). Returns -1 when the trend is flat/falling or data is insufficient. */
double minutesUntilTemp(const std::vector<double> &tempsC, double sampleIntervalSec, double limitC);
/** Classifies a temperature series: 0 stable, 1 rising, 2 falling (by slope thresholds). */
int thermalTrendClass(const std::vector<double> &tempsC, double sampleIntervalSec);
}
