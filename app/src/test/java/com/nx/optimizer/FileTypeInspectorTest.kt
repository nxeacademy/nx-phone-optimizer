package com.nx.optimizer

import com.nx.optimizer.domain.FileTypeInspector
import com.nx.optimizer.domain.FileTypeInspector.DetectedType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Magic-byte tests use real format signatures, not approximations. */
class FileTypeInspectorTest {

    // Real headers as produced by actual encoders.
    private val jpeg = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, // JFIF segment
    )
    private val png = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52, // IHDR chunk
    )
    private val gif89 = "GIF89a".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x01, 0x00, 0x01, 0x00)
    private val gif87 = "GIF87a".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x01, 0x00, 0x01, 0x00)
    private val pdf = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII)
    private val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
    private val emptyZip = byteArrayOf(0x50, 0x4B, 0x05, 0x06, 0x00, 0x00, 0x00, 0x00)
    private val mp4 = byteArrayOf(0x00, 0x00, 0x00, 0x18) +
        "ftypisom".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x00, 0x00, 0x02, 0x00)
    private val webp = "RIFF".toByteArray(Charsets.US_ASCII) +
        byteArrayOf(0x24, 0x00, 0x00, 0x00) + "WEBPVP8 ".toByteArray(Charsets.US_ASCII)

    @Test fun detectsJpeg() = assertEquals(DetectedType.JPEG, FileTypeInspector.detect(jpeg))
    @Test fun detectsPng() = assertEquals(DetectedType.PNG, FileTypeInspector.detect(png))
    @Test fun detectsGif89a() = assertEquals(DetectedType.GIF, FileTypeInspector.detect(gif89))
    @Test fun detectsGif87a() = assertEquals(DetectedType.GIF, FileTypeInspector.detect(gif87))
    @Test fun detectsPdf() = assertEquals(DetectedType.PDF, FileTypeInspector.detect(pdf))
    @Test fun detectsZip() = assertEquals(DetectedType.ZIP, FileTypeInspector.detect(zip))
    @Test fun detectsEmptyZip() = assertEquals(DetectedType.ZIP, FileTypeInspector.detect(emptyZip))
    @Test fun detectsMp4() = assertEquals(DetectedType.MP4, FileTypeInspector.detect(mp4))
    @Test fun detectsWebP() = assertEquals(DetectedType.WEBP, FileTypeInspector.detect(webp))

    @Test fun emptyInputIsUnknown() =
        assertEquals(DetectedType.UNKNOWN, FileTypeInspector.detect(ByteArray(0)))

    @Test fun shortInputIsUnknown() =
        assertEquals(DetectedType.UNKNOWN, FileTypeInspector.detect(byteArrayOf(0x50, 0x4B)))

    @Test fun randomBytesAreUnknown() =
        assertEquals(DetectedType.UNKNOWN, FileTypeInspector.detect(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)))

    @Test fun riffWithoutWebpIsNotWebP() {
        val wave = "RIFF".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0x24, 0x00, 0x00, 0x00) + "WAVEfmt ".toByteArray(Charsets.US_ASCII)
        assertEquals(DetectedType.UNKNOWN, FileTypeInspector.detect(wave))
    }

    @Test fun mimeTypes() {
        assertEquals("image/jpeg", FileTypeInspector.mimeTypeOf(jpeg))
        assertEquals("image/png", FileTypeInspector.mimeTypeOf(png))
        assertEquals("application/pdf", FileTypeInspector.mimeTypeOf(pdf))
        assertEquals("video/mp4", FileTypeInspector.mimeTypeOf(mp4))
        assertEquals("application/octet-stream", FileTypeInspector.mimeTypeOf(ByteArray(0)))
        assertEquals("image/webp", FileTypeInspector.mimeTypeForExtension("webp"))
        assertNull(FileTypeInspector.mimeTypeForExtension("xyz"))
    }

    @Test fun zipWithManifestIsApk() {
        val kind = FileTypeInspector.detectZipKind(
            zip, listOf("AndroidManifest.xml", "classes.dex", "res/layout/main.xml"))
        assertEquals(DetectedType.APK, kind)
    }

    @Test fun zipWithoutManifestStaysZip() {
        val kind = FileTypeInspector.detectZipKind(zip, listOf("docs/readme.txt", "a.bin"))
        assertEquals(DetectedType.ZIP, kind)
    }

    @Test fun looksLikeApkNeedsDexAndManifest() {
        assertTrue(FileTypeInspector.looksLikeApk(listOf("classes.dex", "AndroidManifest.xml")))
        assertTrue(FileTypeInspector.looksLikeApk(listOf("classes2.dex", "androidmanifest.xml")))
        assertFalse(FileTypeInspector.looksLikeApk(listOf("classes.dex", "lib/x.so")))
        assertFalse(FileTypeInspector.looksLikeApk(listOf("AndroidManifest.xml")))
        assertFalse(FileTypeInspector.looksLikeApk(emptyList()))
    }

    @Test fun mismatchWhenExtensionLies() {
        val r = FileTypeInspector.checkMismatch("photo.pdf", png)
        assertTrue(r.isMismatch)
        assertEquals(DetectedType.PDF, r.claimedType)
        assertEquals(DetectedType.PNG, r.actualType)
    }

    @Test fun noMismatchWhenExtensionMatches() {
        val r = FileTypeInspector.checkMismatch("photo.png", png)
        assertFalse(r.isMismatch)
        assertEquals(DetectedType.PNG, r.actualType)
    }

    @Test fun apkWithPlainZipHeaderIsNotMismatch() {
        // Sniffed prefix cannot see the manifest; ZIP-family must not flag.
        val r = FileTypeInspector.checkMismatch("game.apk", zip)
        assertFalse(r.isMismatch)
        assertEquals(DetectedType.APK, r.claimedType)
        assertEquals(DetectedType.ZIP, r.actualType)
    }

    @Test fun unknownContentIsNeverMismatch() {
        val r = FileTypeInspector.checkMismatch("photo.png", byteArrayOf(9, 9, 9, 9))
        assertFalse(r.isMismatch)
        assertEquals(DetectedType.UNKNOWN, r.actualType)
    }

    @Test fun unknownExtensionIsNeverMismatch() {
        val r = FileTypeInspector.checkMismatch("archive.xyz", zip)
        assertFalse(r.isMismatch)
        assertNull(r.claimedType)
    }

    @Test fun mp4NamedAsGifIsMismatch() {
        val r = FileTypeInspector.checkMismatch("clip.gif", mp4)
        assertTrue(r.isMismatch)
        assertEquals(DetectedType.MP4, r.actualType)
    }
}
