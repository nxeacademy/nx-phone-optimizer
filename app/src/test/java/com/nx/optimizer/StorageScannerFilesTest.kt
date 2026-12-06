package com.nx.optimizer

import com.nx.optimizer.domain.ScannedFile
import com.nx.optimizer.domain.StorageScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** File-system level tests for StorageScanner: real temp files, real SHA-256. */
class StorageScannerFilesTest {
    @Test fun duplicatesByContentNotName() {
        val dir = Files.createTempDirectory("nxscan").toFile()
        try {
            val a = File(dir, "a.bin").apply { writeBytes(ByteArray(2048) { 7 }) }
            val b = File(dir, "b.bin").apply { writeBytes(ByteArray(2048) { 7 }) } // same content, different name
            val c = File(dir, "c.bin").apply { writeBytes(ByteArray(2048) { 9 }) } // same size, different content
            val files = listOf(a, b, c).map { ScannedFile(it.absolutePath, it.name, it.length(), "Others") }
            val groups = StorageScanner.duplicates(files)
            assertEquals(1, groups.size)
            assertEquals(setOf(a.absolutePath, b.absolutePath), groups[0].map { it.path }.toSet())
        } finally { dir.deleteRecursively() }
    }
    @Test fun scanFindsFilesRecursively() {
        val dir = Files.createTempDirectory("nxscan2").toFile()
        try {
            File(dir, "top.txt").writeText("hello")
            val sub = File(dir, "sub").apply { mkdirs() }
            File(sub, "photo.jpg").writeBytes(ByteArray(100))
            val scanned = StorageScanner.scan(listOf(dir))
            assertEquals(2, scanned.size)
            assertTrue(scanned.all { it.sizeBytes > 0 })
            assertEquals("photo.jpg", scanned.first().name) // largest first
        } finally { dir.deleteRecursively() }
    }
    @Test fun categoryMapping() {
        assertEquals("Images", StorageScanner.categoryOf("x.png"))
        assertEquals("Videos", StorageScanner.categoryOf("x.mp4"))
        assertEquals("APKs", StorageScanner.categoryOf("x.apk"))
        assertEquals("Audio", StorageScanner.categoryOf("x.mp3"))
        assertEquals("Documents", StorageScanner.categoryOf("x.pdf"))
    }
    @Test fun sha256KnownVector() {
        val dir = Files.createTempDirectory("nxscan3").toFile()
        try {
            val f = File(dir, "v.bin").apply { writeBytes("abc".toByteArray()) }
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", StorageScanner.sha256(f))
        } finally { dir.deleteRecursively() }
    }
}
