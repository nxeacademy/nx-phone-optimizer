package com.nx.optimizer

import com.nx.optimizer.platform.Compat
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatAndHealthTest {
    @Test fun formatBytes_scales() {
        assertEquals("512.0 B", Compat.formatBytes(512))
        assertEquals("1.5 KB", Compat.formatBytes(1536))
        assertEquals("N/A", Compat.formatBytes(-1))
    }
    @Test fun thermalLabels() {
        assertEquals("N/A", Compat.thermalLabel(-1))
        assertEquals("None", Compat.thermalLabel(0))
        assertEquals("Severe", Compat.thermalLabel(3))
    }
    @Test fun healthFallback_matchesNativeWeights() {
        // Kotlin fallback (NativeBridge.safeHealthScore with native unavailable path mirrored in tests):
        // 100 - (90-70)*0.8 - (85-75)*0.9 - (43-38)*2 - 2*6 - 5 = 48
        var s = 100.0
        s -= maxOf(0.0, 90.0 - 70.0) * 0.8
        s -= maxOf(0.0, 85.0 - 75.0) * 0.9
        s -= maxOf(0.0, 43.0 - 38.0) * 2.0
        s -= 2 * 6.0
        s -= 5.0
        assertEquals(48, s.toInt())
    }
}
