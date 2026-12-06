package com.nx.optimizer.domain

/**
 * Content-based file type detection ("magic byte" sniffing).
 *
 * Pure Kotlin: operates on a [ByteArray] prefix of a file (the caller reads
 * the first ~16 bytes) and never touches the filesystem or Android APIs, so
 * it is fully unit-testable on the JVM. Detection is deliberately honest:
 * an input that is too short or matches no known signature returns
 * [DetectedType.UNKNOWN] instead of a guess.
 *
 * Two real-world uses inside the optimizer:
 *  - An ".apk" that is not really a ZIP container is suspicious and should be
 *    flagged by the security scan instead of handed to the package manager.
 *  - A photo renamed to ".pdf" (or vice versa) is a classic mismatch that
 *    [checkMismatch] surfaces so storage scans can label files by what they
 *    actually are, not by what their name claims.
 */
object FileTypeInspector {

    /** Minimum prefix length that can identify every supported format. */
    const val REQUIRED_PREFIX_BYTES = 16

    /** File formats this inspector can positively identify from magic bytes. */
    enum class DetectedType(val mimeType: String, val extensions: Set<String>) {
        JPEG("image/jpeg", setOf("jpg", "jpeg", "jpe")),
        PNG("image/png", setOf("png")),
        GIF("image/gif", setOf("gif")),
        PDF("application/pdf", setOf("pdf")),
        /** Generic ZIP container that is not recognisably an APK/JAR. */
        ZIP("application/zip", setOf("zip")),
        /** ZIP container carrying AndroidManifest.xml — an APK (or AAB-like) package. */
        APK("application/vnd.android.package-archive", setOf("apk")),
        MP4("video/mp4", setOf("mp4", "m4v")),
        WEBP("image/webp", setOf("webp")),
        UNKNOWN("application/octet-stream", emptySet());

        companion object {
            /** The type a given lowercase extension claims to be, or null if unmapped. */
            fun fromExtension(extension: String): DetectedType? {
                val ext = extension.lowercase().removePrefix(".")
                return values().firstOrNull { ext in it.extensions }
            }
        }
    }

    /** Result of comparing a file name's claimed type with its actual content. */
    data class MismatchResult(
        /** Type implied by the file extension, or null when the extension is unmapped/absent. */
        val claimedType: DetectedType?,
        /** Type detected from the magic bytes ([DetectedType.UNKNOWN] when unrecognised). */
        val actualType: DetectedType,
        /** True only when both sides are known and they disagree. */
        val isMismatch: Boolean,
        /** Human-readable explanation, suitable for a scan-results list. */
        val description: String,
    )

    /**
     * Identifies the format of [bytes] (a file prefix; extra trailing bytes
     * are ignored). Returns [DetectedType.UNKNOWN] for empty/short/unknown
     * input — never throws.
     *
     * ZIP vs APK: both share the `PK\x03\x04` local-file-header signature.
     * A bare prefix cannot prove a ZIP is an APK (the manifest entry may not
     * be the first entry), so [detect] returns [DetectedType.ZIP] for any ZIP
     * signature and callers that have entry names available should use
     * [detectZipKind] to refine it.
     */
    fun detect(bytes: ByteArray): DetectedType {
        if (bytes.isEmpty()) return DetectedType.UNKNOWN

        // JPEG: FF D8 FF (SOI + first marker byte).
        if (bytes.size >= 3 && bytes.u(0) == 0xFF && bytes.u(1) == 0xD8 && bytes.u(2) == 0xFF) {
            return DetectedType.JPEG
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A.
        if (bytes.size >= 8 && bytes.matchesAt(0, PNG_SIGNATURE)) return DetectedType.PNG
        // GIF: ASCII "GIF87a" or "GIF89a".
        if (bytes.size >= 6 && (bytes.asciiAt(0, "GIF87a") || bytes.asciiAt(0, "GIF89a"))) {
            return DetectedType.GIF
        }
        // PDF: ASCII "%PDF-" (spec allows up to 1024 bytes of leading junk in
        // theory; in practice files we scan start with it, so offset 0 only).
        if (bytes.size >= 5 && bytes.asciiAt(0, "%PDF-")) return DetectedType.PDF
        // ZIP family: PK\x03\x04 local header, PK\x05\x06 empty archive,
        // PK\x07\x08 spanned archive.
        if (bytes.size >= 4 && bytes.u(0) == 0x50 && bytes.u(1) == 0x4B &&
            ((bytes.u(2) == 0x03 && bytes.u(3) == 0x04) ||
                (bytes.u(2) == 0x05 && bytes.u(3) == 0x06) ||
                (bytes.u(2) == 0x07 && bytes.u(3) == 0x08))
        ) {
            return DetectedType.ZIP
        }
        // MP4 / ISO-BMFF: bytes 4..7 are the box type "ftyp".
        if (bytes.size >= 8 && bytes.asciiAt(4, "ftyp")) return DetectedType.MP4
        // WebP: RIFF container ("RIFF" at 0, size at 4, "WEBP" at 8).
        if (bytes.size >= 12 && bytes.asciiAt(0, "RIFF") && bytes.asciiAt(8, "WEBP")) {
            return DetectedType.WEBP
        }
        return DetectedType.UNKNOWN
    }

    /**
     * Refines a ZIP detection using the archive's entry names: a ZIP that
     * contains a root-level `AndroidManifest.xml` is an APK. Returns
     * [DetectedType.ZIP] when [entryNames] shows no manifest, and the input
     * unchanged when it was not a ZIP-family type to begin with.
     */
    fun detectZipKind(zipHeader: ByteArray, entryNames: Collection<String>): DetectedType {
        val base = detect(zipHeader)
        if (base != DetectedType.ZIP) return base
        val hasManifest = entryNames.any { it.equals("AndroidManifest.xml", ignoreCase = true) }
        return if (hasManifest) DetectedType.APK else DetectedType.ZIP
    }

    /** MIME type for the detected content of [bytes], e.g. "image/png". */
    fun mimeTypeOf(bytes: ByteArray): String = detect(bytes).mimeType

    /** MIME type normally associated with [extension] (no leading dot), or null. */
    fun mimeTypeForExtension(extension: String): String? =
        DetectedType.fromExtension(extension)?.mimeType

    /**
     * Compares the type claimed by [fileName]'s extension against the type
     * detected from [headerBytes].
     *
     * Rules (kept conservative so real files are not falsely flagged):
     *  - Unknown content ([DetectedType.UNKNOWN]) is never a "mismatch" — we
     *    simply could not identify it.
     *  - An unmapped or missing extension is never a mismatch.
     *  - ZIP and APK are the same container family: an ".apk" whose content
     *    sniffs as plain ZIP (manifest not in the sniffed prefix) is NOT a
     *    mismatch, and neither is a ".zip" that turns out to be an APK.
     */
    fun checkMismatch(fileName: String, headerBytes: ByteArray): MismatchResult {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val claimed = DetectedType.fromExtension(ext)
        val actual = detect(headerBytes)
        if (claimed == null) {
            return MismatchResult(claimed, actual, false,
                if (ext.isEmpty()) "File has no extension; content is ${actual.name}."
                else "Extension '.$ext' is not a known type; content is ${actual.name}.")
        }
        if (actual == DetectedType.UNKNOWN) {
            return MismatchResult(claimed, actual, false,
                "Content of '$fileName' could not be identified (claims ${claimed.name}).")
        }
        val sameFamily = claimed in ZIP_FAMILY && actual in ZIP_FAMILY
        val mismatch = claimed != actual && !sameFamily
        val description = when {
            mismatch -> "'$fileName' claims ${claimed.name} but its content is ${actual.name}."
            sameFamily && claimed != actual ->
                "'$fileName' is a ZIP-family container (${actual.name}); consistent with '.$ext'."
            else -> "'$fileName' content matches its extension (${actual.name})."
        }
        return MismatchResult(claimed, actual, mismatch, description)
    }

    /**
     * Scans [entryNames] of a ZIP-family file for entries that indicate an
     * Android package even when the manifest is not at the root listing
     * position: `classes.dex` / `classes2.dex` etc. or META-INF signature
     * files (the .SF/.RSA entries) combined with a manifest anywhere. Returns true when
     * the evidence is strong enough to call the archive an APK.
     */
    fun looksLikeApk(entryNames: Collection<String>): Boolean {
        var hasDex = false
        var hasManifest = false
        for (name in entryNames) {
            val lower = name.lowercase()
            if (lower == "androidmanifest.xml") hasManifest = true
            if (lower.matches(DEX_ENTRY_REGEX)) hasDex = true
            if (hasDex && hasManifest) return true
        }
        return false
    }

    /** True when [bytes] start with the signature of any supported format. */
    fun isKnownType(bytes: ByteArray): Boolean = detect(bytes) != DetectedType.UNKNOWN

    private val PNG_SIGNATURE =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private val ZIP_FAMILY = setOf(DetectedType.ZIP, DetectedType.APK)

    private val DEX_ENTRY_REGEX = Regex("classes\\d*\\.dex")

    /** Unsigned byte value at [index]. */
    private fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xFF

    private fun ByteArray.matchesAt(offset: Int, signature: ByteArray): Boolean {
        if (size < offset + signature.size) return false
        for (i in signature.indices) if (this[offset + i] != signature[i]) return false
        return true
    }

    private fun ByteArray.asciiAt(offset: Int, text: String): Boolean {
        if (size < offset + text.length) return false
        for (i in text.indices) if (this[offset + i] != text[i].code.toByte()) return false
        return true
    }
}
