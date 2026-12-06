package com.nx.optimizer

import com.nx.optimizer.domain.StorageScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StorageScannerTest {
    @Test fun categories() {
        assertEquals("Images", StorageScanner.categoryOf("a.JPG"))
        assertEquals("APKs", StorageScanner.categoryOf("game.apk"))
        assertEquals("Documents", StorageScanner.categoryOf("x.pdf"))
        assertEquals("Others", StorageScanner.categoryOf("noext"))
    }
    @Test fun scanAndDuplicates() {
        val dir = Files.createTempDirectory("nxscan").toFile()
        File(dir, "a.txt").writeText("hello world")
        File(dir, "b.txt").writeText("hello world") // duplicate of a
        File(dir, "big.bin").writeBytes(ByteArray(2048) { 7 })
        val files = StorageScanner.scan(listOf(dir))
        assertEquals(3, files.size)
        assertEquals("big.bin", files.first().name) // sorted by size desc
        val dups = StorageScanner.duplicates(files)
        assertEquals(1, dups.size)
        assertEquals(2, dups.first().size)
        assertTrue(StorageScanner.largeFiles(files, 1024).any { it.name == "big.bin" })
        dir.deleteRecursively()
    }
    @Test fun hashIsStable() {
        val f = Files.createTempFile("nxhash", ".txt").toFile()
        f.writeText("abc")
        // SHA-256("abc") known vector
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", StorageScanner.sha256(f))
        f.delete()
    }
}
