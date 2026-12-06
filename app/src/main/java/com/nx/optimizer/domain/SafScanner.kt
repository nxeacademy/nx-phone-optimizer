package com.nx.optimizer.domain

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.security.MessageDigest

/**
 * Storage Access Framework (SAF) counterpart of [StorageScanner].
 *
 * Scans a folder the user explicitly picked with the system document picker
 * (ActivityResultContracts.OpenDocumentTree). No storage permission is needed:
 * the picker grant on the returned tree Uri is the only access this class uses,
 * which keeps it fully compatible with scoped storage on every supported API
 * level (min SDK 26+).
 *
 * Every file is reported as the same [ScannedFile] model used by
 * [StorageScanner], with `path` set to the document's content Uri string
 * (there is no real filesystem path for SAF documents). Callers that need to
 * read the content again should parse it back with `Uri.parse(file.path)` and
 * open it through a ContentResolver — never `java.io.File(file.path)`.
 *
 * All functions perform blocking IPC/IO against the DocumentsProvider and
 * MUST be called off the main thread (e.g. `withContext(Dispatchers.IO)`).
 *
 * Requires dependency: androidx.documentfile:documentfile (see
 * research-saf-export.md in the project root).
 */
object SafScanner {

    /** Safety caps so a pathological provider/tree cannot loop forever. */
    const val MAX_DEPTH = 32
    const val MAX_FILES = 20_000

    /**
     * Outcome of a tree scan. [skipped] counts entries that existed but could
     * not be read (permission revoked mid-scan, provider error, vanished
     * document); they are omitted from [files] instead of aborting the scan.
     */
    data class SafScanResult(
        val files: List<ScannedFile>,
        val skipped: Int,
    )

    /**
     * Recursively walks [treeUri] (a tree Uri from OpenDocumentTree) and
     * returns every readable file under it, sorted largest first — the same
     * ordering contract as [StorageScanner.scan].
     *
     * [context] is required by [DocumentFile.fromTreeUri] (a bare
     * ContentResolver cannot build a tree root); content reads for hashing
     * take an explicit ContentResolver in [sha256] / [duplicates].
     */
    fun scan(context: Context, treeUri: Uri): SafScanResult {
        val root = try {
            DocumentFile.fromTreeUri(context, treeUri)
        } catch (e: Exception) {
            null // Bad/foreign Uri, grant already revoked, provider gone.
        } ?: return SafScanResult(emptyList(), skipped = 1)

        val out = mutableListOf<ScannedFile>()
        var skipped = 0

        // Iterative DFS (explicit stack) so deep trees cannot overflow the call stack.
        val stack = ArrayDeque<Pair<DocumentFile, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty()) {
            val (node, depth) = stack.removeLast()

            val isDir = try { node.isDirectory } catch (e: Exception) { false }
            val isFile = try { node.isFile } catch (e: Exception) { false }

            if (isFile) {
                val scanned = toScannedFile(node)
                if (scanned != null) {
                    if (out.size < MAX_FILES) out.add(scanned) else skipped++
                } else {
                    skipped++
                }
                continue
            }
            if (!isDir) { skipped++; continue }
            if (depth >= MAX_DEPTH) { skipped++; continue }

            val children = try {
                node.listFiles()
            } catch (e: Exception) {
                skipped++
                continue
            }
            for (child in children) {
                // listFiles() itself does not throw for unreadable children on
                // most providers; unreadable ones surface as !exists()/!canRead()
                // or fail when their metadata is queried in toScannedFile().
                val readable = try { child.exists() && child.canRead() } catch (e: Exception) { false }
                if (readable) stack.addLast(child to depth + 1) else skipped++
            }
        }
        return SafScanResult(out.sortedByDescending { it.sizeBytes }, skipped)
    }

    /** Converts one document to [ScannedFile], or null if its metadata is unreadable. */
    private fun toScannedFile(doc: DocumentFile): ScannedFile? = try {
        val name = doc.name ?: doc.uri.lastPathSegment?.substringAfterLast('/') ?: "unknown"
        ScannedFile(
            path = doc.uri.toString(),
            name = name,
            sizeBytes = doc.length().coerceAtLeast(0L),
            category = StorageScanner.categoryOf(name),
        )
    } catch (e: Exception) {
        null
    }

    /**
     * SHA-256 (lowercase hex) of the content behind [uri], streamed through
     * [contentResolver] so nothing is copied to disk. Returns null when the
     * stream cannot be opened or read (grant revoked, provider error) instead
     * of throwing — callers treat null as "cannot verify", never as a match.
     */
    fun sha256(contentResolver: ContentResolver, uri: Uri): String? = try {
        contentResolver.openInputStream(uri)?.use { ins ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Duplicate detection for SAF files, mirroring [StorageScanner.duplicates]:
     * group by size first (cheap), then by real content SHA-256 via
     * [contentResolver] streams. Files whose content cannot be hashed are
     * excluded from duplicate groups. Zero-byte files are ignored (every empty
     * file would otherwise "duplicate" every other). First file of each group
     * is the keeper, consistent with the File-based scanner.
     */
    fun duplicates(contentResolver: ContentResolver, files: List<ScannedFile>): List<List<ScannedFile>> =
        files.filter { it.sizeBytes > 0 }
            .groupBy { it.sizeBytes }.values.filter { it.size > 1 }
            .flatMap { sameSize ->
                sameSize.groupBy { sha256(contentResolver, Uri.parse(it.path)) }
                    .entries.filter { it.key != null }
                    .map { it.value }
                    .filter { it.size > 1 }
            }
}
