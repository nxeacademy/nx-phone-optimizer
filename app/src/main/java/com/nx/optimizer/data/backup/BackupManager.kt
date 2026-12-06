package com.nx.optimizer.data.backup

import android.content.Context
import com.nx.optimizer.data.NxRepository
import com.nx.optimizer.data.local.BenchmarkEntity
import com.nx.optimizer.data.local.DeviceMetricEntity
import com.nx.optimizer.data.local.GameEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.data.local.NetworkTestEntity
import com.nx.optimizer.data.local.OptimizationEntity
import com.nx.optimizer.data.local.SecurityAuditEntity
import com.nx.optimizer.data.local.StorageScanEntity
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.File

/**
 * Full-database backup / restore as a single JSON document.
 *
 * Format (schema version [BackupJson.SCHEMA_VERSION]):
 * ```
 * {
 *   "schemaVersion": 1,
 *   "exportedAtMs": 1733500000000,
 *   "tables": {
 *     "device_metrics": [ {row}, ... ],
 *     "benchmarks":     [ ... ],
 *     "games":          [ ... ],
 *     "gaming_sessions":[ ... ],
 *     "security_audits":[ ... ],
 *     "optimizations":  [ ... ],
 *     "network_tests":  [ ... ],
 *     "storage_scans":  [ ... ]
 *   }
 * }
 * ```
 * Field names inside a row are exactly the entity property names, and field
 * order is the entity declaration order, so a backup is diff-able by eye.
 *
 * Layering (deliberate, and load-bearing for testability):
 *  - [BackupJson] is PURE Kotlin: serialization is string building, parsing
 *    is a small strict recursive-descent parser ([JsonReader]). It never
 *    touches org.json, because the android.jar copy of org.json is a stub
 *    that throws `Stub!` off-device — pure code is what lets the complete
 *    serialize→parse round trip run in local JVM unit tests.
 *  - [BackupManager] is the thin Android layer: it collects the tables from
 *    [NxRepository], writes/reads the file, and — on device only — runs the
 *    text through org.json once as an independent well-formedness check
 *    before trusting it. org.json is used for nothing else.
 *
 * Restore semantics: [BackupJson.deserialize] returns plain entity lists;
 * inserting them is the caller's job ([BackupManager.restoreInto] is the
 * ready-made caller). Auto-generated primary keys are preserved verbatim
 * from the file, so restore into a database that already contains rows with
 * those ids will hit Room's default ABORT conflict strategy — restore into
 * an empty database (e.g. right after `NxRepository.clearAllData()`), which
 * is the only flow [restoreInto] is used with. Games are the exception:
 * their DAO upserts with REPLACE, keyed by packageName.
 */
data class BackupData(
    val metrics: List<DeviceMetricEntity> = emptyList(),
    val benchmarks: List<BenchmarkEntity> = emptyList(),
    val games: List<GameEntity> = emptyList(),
    val sessions: List<GamingSessionEntity> = emptyList(),
    val audits: List<SecurityAuditEntity> = emptyList(),
    val optimizations: List<OptimizationEntity> = emptyList(),
    val networkTests: List<NetworkTestEntity> = emptyList(),
    val storageScans: List<StorageScanEntity> = emptyList()
) {
    /** Total rows across all eight tables. */
    val totalRows: Int
        get() = metrics.size + benchmarks.size + games.size + sessions.size +
            audits.size + optimizations.size + networkTests.size + storageScans.size

    fun isEmpty(): Boolean = totalRows == 0
}

/** A parsed backup file: header fields plus the entity lists. */
data class ParsedBackup(
    val schemaVersion: Int,
    val exportedAtMs: Long,
    val data: BackupData
)

/** Thrown when backup text is malformed, incomplete, or of an unsupported schema version. */
class BackupFormatException(message: String) : IllegalArgumentException(message)

// ======================================================================
// Pure JSON layer
// ======================================================================

object BackupJson {

    /** Backup schema version written by this build. Bump on any format change. */
    const val SCHEMA_VERSION = 1

    const val TABLE_METRICS = "device_metrics"
    const val TABLE_BENCHMARKS = "benchmarks"
    const val TABLE_GAMES = "games"
    const val TABLE_SESSIONS = "gaming_sessions"
    const val TABLE_AUDITS = "security_audits"
    const val TABLE_OPTIMIZATIONS = "optimizations"
    const val TABLE_NETWORK_TESTS = "network_tests"
    const val TABLE_STORAGE_SCANS = "storage_scans"

    // ------------------------- serialization -------------------------

    /**
     * Serializes [data] to the backup JSON document. [exportedAtMs] is the
     * export instant (epoch millis) stamped into the header; it is a
     * parameter rather than read from the clock so exports are reproducible
     * and testable.
     *
     * @throws IllegalArgumentException if any Double field is NaN or
     * infinite — neither exists in JSON, and silently writing `null` would
     * corrupt the restore.
     */
    fun serialize(data: BackupData, exportedAtMs: Long): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"schemaVersion\": ").append(SCHEMA_VERSION).append(",\n")
        sb.append("  \"exportedAtMs\": ").append(exportedAtMs).append(",\n")
        sb.append("  \"tables\": {\n")

        table(sb, TABLE_METRICS, data.metrics) { m ->
            obj(
                "id" to m.id, "timestamp" to m.timestamp, "cpuPct" to m.cpuPct,
                "ramUsedPct" to m.ramUsedPct, "storageUsedPct" to m.storageUsedPct,
                "batteryPct" to m.batteryPct, "batteryTempC" to m.batteryTempC,
                "thermalStatus" to m.thermalStatus, "healthScore" to m.healthScore,
                "charging" to m.charging
            )
        }
        table(sb, TABLE_BENCHMARKS, data.benchmarks, comma = true) { b ->
            obj(
                "id" to b.id, "timestamp" to b.timestamp, "intOpsPerSec" to b.intOpsPerSec,
                "floatOpsPerSec" to b.floatOpsPerSec, "memMBps" to b.memMBps,
                "tempBeforeC" to b.tempBeforeC, "tempAfterC" to b.tempAfterC
            )
        }
        table(sb, TABLE_GAMES, data.games, comma = true) { g ->
            obj(
                "packageName" to g.packageName, "label" to g.label, "favorite" to g.favorite,
                "category" to g.category, "profile" to g.profile
            )
        }
        table(sb, TABLE_SESSIONS, data.sessions, comma = true) { s ->
            obj(
                "id" to s.id, "packageName" to s.packageName, "startMs" to s.startMs,
                "endMs" to s.endMs, "profile" to s.profile
            )
        }
        table(sb, TABLE_AUDITS, data.audits, comma = true) { a ->
            obj(
                "id" to a.id, "timestamp" to a.timestamp, "appsChecked" to a.appsChecked,
                "warnings" to a.warnings, "summary" to a.summary
            )
        }
        table(sb, TABLE_OPTIMIZATIONS, data.optimizations, comma = true) { o ->
            obj(
                "id" to o.id, "timestamp" to o.timestamp, "freedBytes" to o.freedBytes,
                "actions" to o.actions
            )
        }
        table(sb, TABLE_NETWORK_TESTS, data.networkTests, comma = true) { n ->
            obj(
                "id" to n.id, "timestamp" to n.timestamp, "target" to n.target,
                "latencyMs" to n.latencyMs, "success" to n.success
            )
        }
        table(sb, TABLE_STORAGE_SCANS, data.storageScans, comma = true) { s ->
            obj(
                "id" to s.id, "timestamp" to s.timestamp, "filesScanned" to s.filesScanned,
                "totalBytes" to s.totalBytes, "largeFiles" to s.largeFiles,
                "duplicateGroups" to s.duplicateGroups
            )
        }

        sb.append("\n  }\n}\n")
        return sb.toString()
    }

    /** Writes one `"name": [ row, row ]` table entry (with a leading comma when [comma]). */
    private fun <T> table(sb: StringBuilder, name: String, rows: List<T>, comma: Boolean = false, row: (T) -> String) {
        if (comma) sb.append(",\n")
        sb.append("    \"").append(name).append("\": [")
        rows.forEachIndexed { index, item ->
            if (index > 0) sb.append(", ")
            sb.append(row(item))
        }
        sb.append("]")
    }

    /** Builds one `{ "k": v, ... }` row object from ordered field pairs. */
    private fun obj(vararg fields: Pair<String, Any>): String {
        val sb = StringBuilder("{")
        fields.forEachIndexed { index, (key, value) ->
            if (index > 0) sb.append(", ")
            sb.append('"').append(key).append("\": ").append(jsonValue(value))
        }
        return sb.append('}').toString()
    }

    /** Renders one scalar as JSON text. Only the entity field types are supported. */
    private fun jsonValue(value: Any): String = when (value) {
        is String -> "\"" + escape(value) + "\""
        is Boolean -> value.toString()
        is Int, is Long -> value.toString()
        is Double -> {
            require(value.isFinite()) { "non-finite double $value cannot be represented in JSON" }
            value.toString()
        }
        else -> throw IllegalArgumentException("unsupported backup field type: ${value.javaClass.name}")
    }

    /**
     * JSON string escaping: quote, backslash, the short escapes for the
     * usual control characters, and \uXXXX for every other control character
     * below U+0020. Non-ASCII text passes through raw (the file is UTF-8).
     */
    fun escape(raw: String): String {
        val sb = StringBuilder(raw.length + 8)
        for (c in raw) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    // ------------------------- deserialization -------------------------

    /**
     * Parses backup [json] back into entity lists. Strict: unknown schema
     * versions, missing tables, missing fields and wrong field types all
     * raise [BackupFormatException] rather than producing a half-restored
     * database.
     */
    fun deserialize(json: String): ParsedBackup {
        val root = JsonReader(json).parseDocument() as? Map<*, *>
            ?: throw BackupFormatException("backup root is not a JSON object")
        val version = reqInt(root, "schemaVersion")
        if (version != SCHEMA_VERSION) {
            throw BackupFormatException("unsupported backup schemaVersion $version (this build reads $SCHEMA_VERSION)")
        }
        val exportedAtMs = reqLong(root, "exportedAtMs")
        val tables = root["tables"] as? Map<*, *>
            ?: throw BackupFormatException("backup has no \"tables\" object")

        val data = BackupData(
            metrics = rows(tables, TABLE_METRICS).map { r ->
                DeviceMetricEntity(
                    id = reqLong(r, "id"), timestamp = reqLong(r, "timestamp"),
                    cpuPct = reqDouble(r, "cpuPct"), ramUsedPct = reqDouble(r, "ramUsedPct"),
                    storageUsedPct = reqDouble(r, "storageUsedPct"), batteryPct = reqInt(r, "batteryPct"),
                    batteryTempC = reqDouble(r, "batteryTempC"), thermalStatus = reqInt(r, "thermalStatus"),
                    healthScore = reqInt(r, "healthScore"), charging = reqInt(r, "charging")
                )
            },
            benchmarks = rows(tables, TABLE_BENCHMARKS).map { r ->
                BenchmarkEntity(
                    id = reqLong(r, "id"), timestamp = reqLong(r, "timestamp"),
                    intOpsPerSec = reqDouble(r, "intOpsPerSec"), floatOpsPerSec = reqDouble(r, "floatOpsPerSec"),
                    memMBps = reqDouble(r, "memMBps"), tempBeforeC = reqDouble(r, "tempBeforeC"),
                    tempAfterC = reqDouble(r, "tempAfterC")
                )
            },
            games = rows(tables, TABLE_GAMES).map { r ->
                GameEntity(
                    packageName = reqString(r, "packageName"), label = reqString(r, "label"),
                    favorite = reqBool(r, "favorite"), category = reqString(r, "category"),
                    profile = reqString(r, "profile")
                )
            },
            sessions = rows(tables, TABLE_SESSIONS).map { r ->
                GamingSessionEntity(
                    id = reqLong(r, "id"), packageName = reqString(r, "packageName"),
                    startMs = reqLong(r, "startMs"), endMs = reqLong(r, "endMs"),
                    profile = reqString(r, "profile")
                )
            },
            audits = rows(tables, TABLE_AUDITS).map { r ->
                SecurityAuditEntity(
                    id = reqLong(r, "id"), timestamp = reqLong(r, "timestamp"),
                    appsChecked = reqInt(r, "appsChecked"), warnings = reqInt(r, "warnings"),
                    summary = reqString(r, "summary")
                )
            },
            optimizations = rows(tables, TABLE_OPTIMIZATIONS).map { r ->
                OptimizationEntity(
                    id = reqLong(r, "id"), timestamp = reqLong(r, "timestamp"),
                    freedBytes = reqLong(r, "freedBytes"), actions = reqString(r, "actions")
                )
            },
            networkTests = rows(tables, TABLE_NETWORK_TESTS).map { r ->
                NetworkTestEntity(
                    id = reqLong(r, "id"), timestamp = reqLong(r, "timestamp"),
                    target = reqString(r, "target"), latencyMs = reqLong(r, "latencyMs"),
                    success = reqBool(r, "success")
                )
            },
            storageScans = rows(tables, TABLE_STORAGE_SCANS).map { r ->
                StorageScanEntity(
                    id = reqLong(r, "id"), timestamp = reqLong(r, "timestamp"),
                    filesScanned = reqInt(r, "filesScanned"), totalBytes = reqLong(r, "totalBytes"),
                    largeFiles = reqInt(r, "largeFiles"), duplicateGroups = reqInt(r, "duplicateGroups")
                )
            }
        )
        return ParsedBackup(version, exportedAtMs, data)
    }

    /** Extracts the row-object list of one table, failing loudly when absent or misshapen. */
    private fun rows(tables: Map<*, *>, name: String): List<Map<*, *>> {
        val arr = tables[name] as? List<*>
            ?: throw BackupFormatException("backup is missing table \"$name\" (or it is not an array)")
        return arr.map { element ->
            element as? Map<*, *> ?: throw BackupFormatException("table \"$name\" contains a non-object row")
        }
    }

    private fun field(row: Map<*, *>, key: String): Any =
        row[key] ?: throw BackupFormatException("row is missing field \"$key\": $row")

    private fun reqLong(row: Map<*, *>, key: String): Long = when (val v = field(row, key)) {
        is Long -> v
        is Double -> {
            if (v % 1.0 != 0.0) throw BackupFormatException("field \"$key\" must be an integer, was $v")
            v.toLong()
        }
        else -> throw BackupFormatException("field \"$key\" must be a number, was ${v.javaClass.simpleName}")
    }

    private fun reqInt(row: Map<*, *>, key: String): Int {
        val v = reqLong(row, key)
        if (v < Int.MIN_VALUE || v > Int.MAX_VALUE) throw BackupFormatException("field \"$key\"=$v overflows Int")
        return v.toInt()
    }

    private fun reqDouble(row: Map<*, *>, key: String): Double = when (val v = field(row, key)) {
        is Double -> v
        is Long -> v.toDouble()
        else -> throw BackupFormatException("field \"$key\" must be a number, was ${v.javaClass.simpleName}")
    }

    private fun reqString(row: Map<*, *>, key: String): String =
        field(row, key) as? String ?: throw BackupFormatException("field \"$key\" must be a string")

    private fun reqBool(row: Map<*, *>, key: String): Boolean =
        field(row, key) as? Boolean ?: throw BackupFormatException("field \"$key\" must be a boolean")
}

/**
 * Minimal strict JSON parser (pure Kotlin, no dependencies) producing
 * `Map<String, Any?>` / `List<Any?>` / `String` / `Long` / `Double` /
 * `Boolean` / `null`. Integral numbers parse as [Long] when they fit, so
 * epoch-millis timestamps survive exactly; anything with a fraction or
 * exponent parses as [Double]. It exists because org.json cannot run
 * off-device (android.jar stubs) — and a parser we own can be unit-tested
 * against the serializer it must round-trip with.
 */
class JsonReader(private val text: String) {
    private var pos = 0

    /** Parses a complete document; trailing non-whitespace is an error. */
    fun parseDocument(): Any? {
        val value = parseValue()
        skipWhitespace()
        if (pos != text.length) fail("trailing characters after document")
        return value
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        if (pos >= text.length) fail("unexpected end of input")
        return when (text[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> { expect("true"); true }
            'f' -> { expect("false"); false }
            'n' -> { expect("null"); null }
            else -> parseNumber()
        }
    }

    private fun parseObject(): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        pos++ // consume '{'
        skipWhitespace()
        if (peek() == '}') { pos++; return out }
        while (true) {
            skipWhitespace()
            if (peek() != '"') fail("object key must be a string")
            val key = parseString()
            skipWhitespace()
            if (peek() != ':') fail("expected ':' after object key")
            pos++
            out[key] = parseValue()
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                '}' -> { pos++; return out }
                else -> fail("expected ',' or '}' in object")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        val out = ArrayList<Any?>()
        pos++ // consume '['
        skipWhitespace()
        if (peek() == ']') { pos++; return out }
        while (true) {
            out += parseValue()
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                ']' -> { pos++; return out }
                else -> fail("expected ',' or ']' in array")
            }
        }
    }

    private fun parseString(): String {
        // Caller guarantees text[pos] == '"'.
        pos++
        val sb = StringBuilder()
        while (true) {
            if (pos >= text.length) fail("unterminated string")
            when (val c = text[pos++]) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) fail("unterminated escape")
                    when (val e = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) fail("truncated \\u escape")
                            val hex = text.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16) ?: fail("invalid \\u escape \"$hex\"")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> fail("invalid escape '\\$e'")
                    }
                }
                else -> sb.append(c)
            }
        }
    }

    private fun parseNumber(): Number {
        val start = pos
        if (peek() == '-') pos++
        while (pos < text.length && (text[pos].isDigit() || text[pos] in ".eE+-")) pos++
        if (start == pos) fail("expected a JSON value")
        val raw = text.substring(start, pos)
        return try {
            if (raw.any { it in ".eE" }) raw.toDouble() else raw.toLong()
        } catch (e: NumberFormatException) {
            // Integral overflow or malformed: fall back to Double before giving up.
            try {
                raw.toDouble()
            } catch (e2: NumberFormatException) {
                fail("invalid number \"$raw\"")
            }
        }
    }

    private fun expect(literal: String) {
        if (!text.startsWith(literal, pos)) fail("expected \"$literal\"")
        pos += literal.length
    }

    private fun peek(): Char = if (pos < text.length) text[pos] else '\u0000'

    private fun skipWhitespace() {
        while (pos < text.length && text[pos] in " \t\n\r") pos++
    }

    private fun fail(message: String): Nothing =
        throw BackupFormatException("JSON parse error at offset $pos: $message")
}

// ======================================================================
// Android layer
// ======================================================================

/** Outcome of a file export: where it went, when it was stamped, and how much it holds. */
data class ExportResult(val file: File, val exportedAtMs: Long, val totalRows: Int, val bytesWritten: Long)

/**
 * Thin Android shell around [BackupJson]: gathers the live tables from
 * [NxRepository], writes the JSON document to a file, reads it back, and
 * inserts a parsed backup through the repositories. All format logic lives
 * in the pure layer above.
 */
object BackupManager {

    /** Default export file name inside the app's files directory. */
    const val DEFAULT_FILE_NAME = "nx_optimizer_backup.json"

    /** Collects every table from the repositories into a [BackupData] snapshot. */
    suspend fun collectAll(repo: NxRepository): BackupData = BackupData(
        // recent(limit) is the only read API the DAOs expose; Int.MAX_VALUE
        // asks for the whole table (ORDER BY timestamp DESC LIMIT n).
        metrics = repo.metrics.recent(Int.MAX_VALUE).first(),
        benchmarks = repo.benchmarks.recent(Int.MAX_VALUE).first(),
        games = repo.games.all().first(),
        sessions = repo.sessions.recent(Int.MAX_VALUE).first(),
        audits = repo.audits.recent(Int.MAX_VALUE).first(),
        optimizations = repo.optimizations.recent(Int.MAX_VALUE).first(),
        networkTests = repo.networkTests.recent(Int.MAX_VALUE).first(),
        storageScans = repo.storageScans.recent(Int.MAX_VALUE).first()
    )

    /**
     * Exports the whole database to [target] (default: `filesDir/nx_optimizer_backup.json`).
     * The document is validated with org.json before anything is written, so
     * a serializer bug can never leave a corrupt backup on disk.
     */
    suspend fun exportToFile(
        context: Context,
        target: File = File(context.filesDir, DEFAULT_FILE_NAME),
        exportedAtMs: Long = System.currentTimeMillis()
    ): ExportResult {
        val data = collectAll(NxRepository.get(context))
        val json = BackupJson.serialize(data, exportedAtMs)
        validateWithOrgJson(json)
        target.parentFile?.mkdirs()
        target.writeText(json, Charsets.UTF_8)
        return ExportResult(target, exportedAtMs, data.totalRows, target.length())
    }

    /**
     * Reads and parses a backup file. Pure parsing does the real work; the
     * org.json pass first is an independent well-formedness check (device
     * only — org.json is a stub off-device). Does NOT insert anything; the
     * caller decides when/whether to restore (see [restoreInto]).
     */
    fun importFromFile(file: File): ParsedBackup {
        val json = file.readText(Charsets.UTF_8)
        validateWithOrgJson(json)
        return BackupJson.deserialize(json)
    }

    /**
     * Inserts every row of [data] through the repositories and returns the
     * number of rows written. See the file-level doc: restore into an empty
     * database — preserved auto-generated ids can otherwise collide with
     * existing rows under Room's ABORT conflict strategy.
     */
    suspend fun restoreInto(repo: NxRepository, data: BackupData): Int {
        data.metrics.forEach { repo.metrics.record(it) }
        data.benchmarks.forEach { repo.benchmarks.record(it) }
        data.games.forEach { repo.games.save(it) }
        data.sessions.forEach { repo.sessions.record(it) }
        data.audits.forEach { repo.audits.record(it) }
        data.optimizations.forEach { repo.optimizations.record(it) }
        data.networkTests.forEach { repo.networkTests.record(it) }
        data.storageScans.forEach { repo.storageScans.record(it) }
        return data.totalRows
    }

    /**
     * On-device sanity check: org.json must accept the document and expose
     * the two header fields. Wrapped so a stubbed org.json (local JVM) can
     * never break the pure path — the check is advisory, the parser is not.
     */
    private fun validateWithOrgJson(json: String) {
        try {
            val root = JSONObject(json)
            root.getInt("schemaVersion")
            root.getJSONObject("tables")
        } catch (e: Exception) {
            // RuntimeException("Stub!") off-device, JSONException on a real
            // malformed document. Only the latter is a genuine failure; the
            // pure parser below remains the authority either way, so a stub
            // failure is ignored and a real one surfaces from deserialize().
            if (e.javaClass.simpleName == "JSONException") {
                throw BackupFormatException("org.json rejected the backup document: ${e.message}")
            }
        }
    }
}
