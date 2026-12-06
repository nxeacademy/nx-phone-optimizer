package com.nx.optimizer

import com.nx.optimizer.domain.usecases.GetOptimizationAdviceUseCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UseCasesTest {
    private val uc = GetOptimizationAdviceUseCase()
    private fun snap(ram: Double = 50.0, storage: Double = 50.0, batt: Int = 80, temp: Double = 30.0, thermal: Int = 0, charging: Boolean = false, health: Int = 90) =
        GetOptimizationAdviceUseCase.Snapshot(ram, storage, batt, temp, thermal, charging, health)

    @Test fun healthyDeviceGetsPositiveAdvice() {
        val advice = uc.advice(snap())
        assertEquals(1, advice.size); assertTrue(advice[0].contains("healthy"))
    }
    @Test fun hotFullDeviceGetsMultipleWarnings() {
        val advice = uc.advice(snap(ram = 95.0, storage = 95.0, batt = 10, temp = 45.0, thermal = 3, health = 30))
        assertTrue(advice.size >= 4)
        assertTrue(advice.any { it.contains("RAM") }); assertTrue(advice.any { it.contains("Storage") })
        assertTrue(advice.any { it.contains("hot") }); assertTrue(advice.any { it.contains("low") })
    }
    @Test fun chargingSuppressesLowBatteryAdvice() {
        val advice = uc.advice(snap(batt = 10, charging = true))
        assertTrue(advice.none { it.contains("Battery is low") })
    }
}
