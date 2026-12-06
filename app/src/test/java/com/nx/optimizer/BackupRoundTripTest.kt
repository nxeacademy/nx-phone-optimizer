package com.nx.optimizer

import com.nx.optimizer.data.backup.BackupData
import com.nx.optimizer.data.backup.BackupFormatException
import com.nx.optimizer.data.backup.BackupJson
import com.nx.optimizer.data.backup.JsonReader
import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.GameEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.data.local.NetworkTestEntity
import com.nx.optimizer.data.local.OptimizationEntity
import com.nx.optimizer.data.local.SecurityAuditEntity
import com.nx.optimizer.data.local.StorageScanEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the PURE layer of BackupManager ([BackupJson] +
 * [JsonReader]). These run off-device precisely because the serializer is
 * string-based and the parser is hand-written: android.jar's org.json is a
 * stub that throws `Stub!` on the JVM (verified locally against
 * platforms/android-36), so any org.json-based format code could not be
 * tested here at all. The Android file layer is not covered by these tests.
 */
class BackupRoundTripTest {

    /** One row per table, with strings chosen to stress the escaper. */
    private fun fixture() = BackupData(
        metrics = listOf(
            DeviceMetricEntity(
                id = 11, timestamp = 1_733_500_000_000, cpuPct = 42.5, ramUsedPct = 63.25,
                storageUsedPct = 71.0, batteryPct = 87, batteryTempC = 33.4,
                thermalStatus = 1, healthScore = 92, charging = 1
            ),
            DeviceMetricEntity(
                id = 12, timestamp = 1_733_500_060_000, cpuPct = 0.0, ramUsedPct = 100.0,
                storageUsedPct = 71.0, batteryPct = 86, batteryTempC = -0.1,
                thermalStatus = 0, healthScore = 91, charging = 0
            )
        ),
        benchmarks = listOf(
            BenchmarkEntity(4, 1_733_499_000_000, 1.5e8, 9.25e7, 12_345.678, 31.0, 44.5)
        ),
        games = listOf(
            GameEntity(
                packageName = "com.example.racer", label = "He said \"hi\"\nNew\tLine — বাংলা 🎮",
                favorite = true, category = "Racing", profile = "Performance"
            ),
            GameEntity(packageName = "com.example.plain", label = "Plain")
        ),
        sessions = listOf(
            GamingSessionEntity(8, "com.example.racer", 1_733_500_100_000, 1_733_503_700_000, "Performance")
        ),
        audits = listOf(
            SecurityAuditEntity(2, 1_733_498_000_000, 132, 3, "3 apps request SMS permission; path C:\\risky\\app")
        ),
        optimizations = listOf(
            OptimizationEntity(6, 1_733_497_000_000, 1_048_576L, "cleared cache\u0001done")
        ),
        networkTests = listOf(
            NetworkTestEntity(9, 1_733_496_000_000, "8.8.8.8", 23L, true),
            NetworkTestEntity(10, 1_733_496_005_000, "unreachable.example", 0L, false)
        ),
        storageScans = listOf(
            StorageScanEntity(1, 1_733_495_000_000, 54_321, 9_876_543_210L, 17, 5)
        )
    )

    @Test fun roundTrip_fullFixtureSurvivesSerializeThenParse() {
        val data = fixture()
        val parsed = BackupJson.deserialize(BackupJson.serialize(data, exportedAtMs = 1_733_600_000_000))
        assertEquals(BackupJson.SCHEMA_VERSION, parsed.schemaVersion)
        assertEquals(1_733_600_000_000L, parsed.exportedAtMs)
        assertEquals(data, parsed.data)
        assertEquals(11, parsed.data.totalRows) // 2 metrics + 1 benchmark + 2 games + 1 session + 1 audit + 1 optimization + 2 network + 1 scan
    }

    @Test fun roundTrip_emptyBackup() {
        val parsed = BackupJson.deserialize(BackupJson.serialize(BackupData(), exportedAtMs = 42L))
        assertEquals(BackupData(), parsed.data)
        assertEquals(42L, parsed.exportedAtMs)
        assertTrue(parsed.data.isEmpty())
    }

    @Test fun serialize_exactDocumentForOneGame() {
        val data = BackupData(
            games = listOf(GameEntity("com.x", "X", favorite = true, category = "General", profile = "Balanced"))
        )
        val expected = listOf(
            "{",
            "  \"schemaVersion\": 1,",
            "  \"exportedAtMs\": 1000,",
            "  \"tables\": {",
            "    \"device_metrics\": [],",
            "    \"benchmarks\": [],",
            "    \"games\": [{\"packageName\": \"com.x\", \"label\": \"X\", \"favorite\": true, \"category\": \"General\", \"profile\": \"Balanced\"}],",
            "    \"gaming_sessions\": [],",
            "    \"security_audits\": [],",
            "    \"optimizations\": [],",
            "    \"network_tests\": [],",
            "    \"storage_scans\": []",
            "  }",
            "}"
        ).joinToString("\n") + "\n"
        assertEquals(expected, BackupJson.serialize(data, exportedAtMs = 1_000L))
    }

    @Test fun serialize_rejectsNonFiniteDoubles() {
        val bad = BackupData(
            metrics = listOf(
                DeviceMetricEntity(1, 1_000, Double.NaN, 1.0, 1.0, 50, 30.0, 0, 50, 0)
            )
        )
        assertThrows(IllegalArgumentException::class.java) { BackupJson.serialize(bad, 0L) }
        val infinite = BackupData(
            benchmarks = listOf(BenchmarkEntity(1, 1_000, Double.POSITIVE_INFINITY, 1.0, 1.0, 1.0, 1.0))
        )
        assertThrows(IllegalArgumentException::class.java) { BackupJson.serialize(infinite, 0L) }
    }

    @Test fun deserialize_rejectsWrongSchemaVersion() {
        val json = BackupJson.serialize(BackupData(), 0L).replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")
        assertThrows(BackupFormatException::class.java) { BackupJson.deserialize(json) }
    }

    @Test fun deserialize_rejectsMissingTable() {
        val json = BackupJson.serialize(BackupData(), 0L).replace(",\n    \"storage_scans\": []", "")
        val ex = assertThrows(BackupFormatException::class.java) { BackupJson.deserialize(json) }
        assertTrue(ex.message!!.contains("storage_scans"))
    }

    @Test fun deserialize_rejectsMissingField() {
        val json = BackupJson.serialize(fixture(), 0L).replace("\"cpuPct\": 42.5, ", "")
        assertThrows(BackupFormatException::class.java) { BackupJson.deserialize(json) }
    }

    @Test fun deserialize_rejectsMalformedJson() {
        assertThrows(BackupFormatException::class.java) { BackupJson.deserialize("{not json") }
        assertThrows(BackupFormatException::class.java) { BackupJson.deserialize("") }
        assertThrows(BackupFormatException::class.java) { BackupJson.deserialize("[1,2,3]") } // root must be an object
    }

    // ------------------------- escaper / parser units -------------------------

    @Test fun escape_handlesQuotesBackslashAndControls() {
        assertEquals("a\\\"b\\\\c\\nd\\te", BackupJson.escape("a\"b\\c\nd\te"))
        assertEquals("\\u0001", BackupJson.escape("\u0001"))
        assertEquals("plain", BackupJson.escape("plain"))
        // Non-ASCII passes through raw (file is UTF-8).
        assertEquals("বাংলা", BackupJson.escape("বাংলা"))
    }

    @Test fun jsonReader_parsesMixedArrayExactly() {
        val value = JsonReader("[1, 2.5, \"x\", true, false, null, -7, 1.0e3]").parseDocument()
        assertEquals(listOf(1L, 2.5, "x", true, false, null, -7L, 1000.0), value)
    }

    @Test fun jsonReader_parsesNestedObjectsAndUnicodeEscapes() {
        val value = JsonReader("{\"a\": {\"b\": [\"\\u0041\\n\"]}}").parseDocument() as Map<*, *>
        val inner = value["a"] as Map<*, *>
        assertEquals(listOf("A\n"), inner["b"])
    }

    @Test fun jsonReader_rejectsTrailingGarbage() {
        assertThrows(BackupFormatException::class.java) { JsonReader("{} extra").parseDocument() }
        assertThrows(BackupFormatException::class.java) { JsonReader("{\"a\": }").parseDocument() }
    }

    @Test fun roundTrip_doublesAreBitExact() {
        // Double.toString -> parseDouble is guaranteed bit-exact by the JDK;
        // the fixture leans on awkward values (repeating decimals, exponents).
        val data = BackupData(
            benchmarks = listOf(BenchmarkEntity(1, 5, 1.0 / 3.0, 2.5e-4, 123_456.789_012_3, 0.1, 99.99))
        )
        val parsed = BackupJson.deserialize(BackupJson.serialize(data, 7L))
        assertEquals(data, parsed.data)
    }
}
