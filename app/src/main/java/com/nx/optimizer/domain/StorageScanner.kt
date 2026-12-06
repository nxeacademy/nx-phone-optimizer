package com.nx.optimizer.domain

import java.io.File
import java.security.MessageDigest

data class ScannedFile(val path: String, val name: String, val sizeBytes: Long, val category: String)

/** Pure file-scan logic (unit-tested on JVM). Works on any directories the app can legally read. */
object StorageScanner {
    fun categoryOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg", "png", "gif", "webp", "heic" -> "Images"
        "mp4", "mkv", "webm", "avi", "mov" -> "Videos"
        "mp3", "wav", "ogg", "flac", "m4a" -> "Audio"
        "pdf", "doc", "docx", "txt", "xls", "xlsx", "ppt", "pptx" -> "Documents"
        "apk" -> "APKs"
        else -> "Others"
    }

    fun scan(roots: List<File>, largeThresholdBytes: Long = 50L * 1024 * 1024): List<ScannedFile> {
        val out = mutableListOf<ScannedFile>()
        for (root in roots) {
            if (!root.exists()) continue
            root.walkTopDown().filter { it.isFile }.forEach { f ->
                out.add(ScannedFile(f.absolutePath, f.name, f.length(), categoryOf(f.name)))
            }
        }
        return out.sortedByDescending { it.sizeBytes }
    }

    fun largeFiles(files: List<ScannedFile>, thresholdBytes: Long): List<ScannedFile> =
        files.filter { it.sizeBytes >= thresholdBytes }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(8192)
            while (true) { val n = ins.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Groups of files with identical content (same size + same SHA-256). First file of each group is the keeper. */
    fun duplicates(files: List<ScannedFile>): List<List<ScannedFile>> =
        files.groupBy { it.sizeBytes }.values.filter { it.size > 1 }
            .flatMap { sameSize -> sameSize.groupBy { sha256(File(it.path)) }.values.filter { it.size > 1 } }
}
