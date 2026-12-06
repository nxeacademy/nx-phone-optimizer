package com.nx.optimizer

import com.nx.optimizer.data.backup.BackupData
import com.nx.optimizer.data.backup.BackupJson
import com.nx.optimizer.data.local.GameEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Edge cases for the pure backup serializer/parser (escaping, strictness). */
class BackupJsonEdgeTest {
    @Test fun escapingRoundTrips() {
        val tricky = "Quote \" backslash \\ newline \n tab \t unicode é ctrl "
        val data = BackupData(games = listOf(GameEntity(packageName = "com.x", label = tricky, profile = "Balanced", category = "General", favorite = true)))
        val parsed = BackupJson.deserialize(BackupJson.serialize(data, 42L))
        assertEquals(tricky, parsed.data.games.single().label)
        assertEquals(42L, parsed.exportedAtMs)
        assertEquals(1, parsed.schemaVersion)
    }
    @Test fun emptyBackupRoundTrips() {
        val parsed = BackupJson.deserialize(BackupJson.serialize(BackupData(), 7L))
        assertTrue(parsed.data.isEmpty())
        assertEquals(0, parsed.data.totalRows)
    }
    @Test fun malformedJsonRejected() {
        for (bad in listOf("", "{", "{\"schemaVersion\":1,", "not json", "[1,2]")) {
            try { BackupJson.deserialize(bad); fail("accepted malformed input: $bad") }
            catch (e: Exception) { /* strict parser must throw */ }
        }
    }
    @Test fun nanDoubleRejectedAtSerialize() {
        // Doubles that JSON cannot represent must fail loudly, never write "NaN".
        val data = BackupData(metrics = listOf(
            com.nx.optimizer.data.local.DeviceMetricEntity(timestamp = 1, cpuPct = Double.NaN, ramUsedPct = 1.0,
                storageUsedPct = 1.0, batteryPct = 1, batteryTempC = 1.0, thermalStatus = 0, healthScore = 1, charging = 0)))
        try { BackupJson.serialize(data, 0L); fail("NaN serialized") }
        catch (e: Exception) { /* expected */ }
    }
}
