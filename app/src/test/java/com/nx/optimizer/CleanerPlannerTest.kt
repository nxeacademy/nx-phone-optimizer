package com.nx.optimizer

import com.nx.optimizer.domain.CleanerPlanner
import com.nx.optimizer.domain.CleanerPlanner.Category
import com.nx.optimizer.domain.ScannedFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanerPlannerTest {

    private val mb = 1024L * 1024

    // ------------------------------------------------------------------
    // Main hand-computed fixture.
    //
    //  keeper      Pictures/photo.jpg        5 MB  Images    (duplicate keeper)
    //  dupA        DCIM/photo_copy.jpg       5 MB  Images    (verified extra copy)
    //  dupB        WhatsApp/photo_copy2.jpg  5 MB  Images    (verified extra copy)
    //  zero        Documents/empty.txt       0 B   Documents (zero-byte)
    //  apk         Download/game.apk        30 MB  APKs      (APK beats Download rule)
    //  large       Movies/movie.mp4        250 MB  Videos    (large)
    //  downloadPdf Download/report.pdf       2 MB  Documents (download heuristic)
    //  song        Music/song.mp3            4 MB  Audio     (keep)
    //
    //  safe reclaimable      = dupA + dupB + zero = 10 MB = 10_485_760
    //  total potential       = 10 + 0 + 30 + 250 + 2 = 292 MB = 306_184_192
    //    (KEEP files — keeper 5 MB + song 4 MB — never count as potential)
    //  group order by reclaimable desc:
    //    LARGE 250 MB, APK 30 MB, DUPLICATES 10 MB, DOWNLOADS 2 MB,
    //    ZERO_BYTE 0, KEEP 0 (tie broken by category declaration order)
    // ------------------------------------------------------------------

    private val keeper = ScannedFile("/storage/emulated/0/Pictures/photo.jpg", "photo.jpg", 5 * mb, "Images")
    private val dupA = ScannedFile("/storage/emulated/0/DCIM/photo_copy.jpg", "photo_copy.jpg", 5 * mb, "Images")
    private val dupB = ScannedFile("/storage/emulated/0/WhatsApp/photo_copy2.jpg", "photo_copy2.jpg", 5 * mb, "Images")
    private val zero = ScannedFile("/storage/emulated/0/Documents/empty.txt", "empty.txt", 0L, "Documents")
    private val apk = ScannedFile("/storage/emulated/0/Download/game.apk", "game.apk", 30 * mb, "APKs")
    private val large = ScannedFile("/storage/emulated/0/Movies/movie.mp4", "movie.mp4", 250 * mb, "Videos")
    private val downloadPdf = ScannedFile("/storage/emulated/0/Download/report.pdf", "report.pdf", 2 * mb, "Documents")
    private val song = ScannedFile("/storage/emulated/0/Music/song.mp3", "song.mp3", 4 * mb, "Audio")

    private val fixtureFiles = listOf(keeper, dupA, dupB, zero, apk, large, downloadPdf, song)
    private val fixtureGroups = listOf(listOf(keeper, dupA, dupB))

    private fun plan() = CleanerPlanner.plan(fixtureFiles, fixtureGroups)

    private fun itemOf(plan: CleanerPlanner.CleanupPlan, file: ScannedFile) =
        plan.items.single { it.file.path == file.path }

    // ------------------------------------------------------------------
    // Duplicate handling
    // ------------------------------------------------------------------

    @Test fun extraCopiesAreVerifiedDuplicatesAndDefaultSelected() {
        val p = plan()
        for (extra in listOf(dupA, dupB)) {
            val item = itemOf(p, extra)
            assertEquals(Category.VERIFIED_DUPLICATES, item.category)
            assertTrue("${extra.name} must be default-selected", item.defaultSelected)
            assertTrue(item.reason.contains("Verified duplicate"))
            assertTrue(item.reason.contains(keeper.path)) // names the keeper that is kept
        }
        val group = p.group(Category.VERIFIED_DUPLICATES)!!
        assertEquals(2, group.itemCount)
        assertEquals(10 * mb, group.totalBytes)
        assertEquals(10 * mb, group.reclaimableBytes)
        assertEquals(10 * mb, group.safeReclaimableBytes)
        // Equal sizes -> deterministic path order: DCIM before WhatsApp.
        assertEquals(listOf(dupA.path, dupB.path), group.items.map { it.file.path })
    }

    @Test fun firstCopyOfDuplicateGroupIsNeverDefaultSelected() {
        val p = plan()
        val keeperItem = itemOf(p, keeper)
        assertFalse(keeperItem.defaultSelected)
        assertEquals(Category.KEEP, keeperItem.category) // no other signal applies to it
        assertFalse(p.group(Category.VERIFIED_DUPLICATES)!!.items.any { it.file.path == keeper.path })
    }

    @Test fun singletonGroupIsNotADuplicate() {
        val p = CleanerPlanner.plan(listOf(song), listOf(listOf(song)))
        assertEquals(Category.KEEP, itemOf(p, song).category)
        assertNull(p.group(Category.VERIFIED_DUPLICATES))
        assertEquals(0L, p.safeReclaimableBytes)
    }

    @Test fun keeperOfOneGroupCannotBeExtraCopyOfAnother() {
        // b keeps group 2, so even though it is a non-first member of
        // group 1 it must not be planned as a removable extra copy.
        val a = ScannedFile("/x/a.bin", "a.bin", mb, "Others")
        val b = ScannedFile("/x/b.bin", "b.bin", mb, "Others")
        val c = ScannedFile("/x/c.bin", "c.bin", mb, "Others")
        val p = CleanerPlanner.plan(listOf(a, b, c), listOf(listOf(a, b), listOf(b, c)))
        assertEquals(Category.KEEP, itemOf(p, a).category)
        assertEquals(Category.KEEP, itemOf(p, b).category)
        assertFalse(itemOf(p, b).defaultSelected)
        assertEquals(Category.VERIFIED_DUPLICATES, itemOf(p, c).category)
        assertTrue(itemOf(p, c).defaultSelected)
        assertEquals(mb, p.safeReclaimableBytes)
    }

    @Test fun extraCopyIsPlannedEvenWhenKeeperWasNotScanned() {
        // The group verifies dupA against a keeper outside this scan;
        // dupA is still an extra copy, the (unscanned) keeper is not planned.
        val p = CleanerPlanner.plan(listOf(dupA), listOf(listOf(keeper, dupA)))
        assertEquals(1, p.totalFiles)
        assertEquals(Category.VERIFIED_DUPLICATES, itemOf(p, dupA).category)
        assertEquals(5 * mb, p.safeReclaimableBytes)
    }

    @Test fun zeroByteDuplicateExtraCopyUsesDuplicateCategory() {
        // Precedence: verified duplicate beats zero-byte. Both files are
        // still default-selected (duplicate rule and zero-byte rule agree).
        val z1 = ScannedFile("/x/z1.txt", "z1.txt", 0L, "Documents")
        val z2 = ScannedFile("/x/z2.txt", "z2.txt", 0L, "Documents")
        val p = CleanerPlanner.plan(listOf(z1, z2), listOf(listOf(z1, z2)))
        assertEquals(Category.ZERO_BYTE, itemOf(p, z1).category) // keeper -> zero-byte rule
        assertEquals(Category.VERIFIED_DUPLICATES, itemOf(p, z2).category)
        assertTrue(itemOf(p, z1).defaultSelected)
        assertTrue(itemOf(p, z2).defaultSelected)
        assertEquals(0L, p.safeReclaimableBytes) // zero bytes reclaim zero bytes
    }

    // ------------------------------------------------------------------
    // Categories
    // ------------------------------------------------------------------

    @Test fun zeroByteFileIsDefaultSelected() {
        val item = itemOf(plan(), zero)
        assertEquals(Category.ZERO_BYTE, item.category)
        assertTrue(item.defaultSelected)
        assertTrue(item.reason.contains("Zero-byte"))
    }

    @Test fun apkInstallerNeedsReviewAndIsNotSelected() {
        val item = itemOf(plan(), apk)
        // APK precedence: the Download-folder rule must not claim it.
        assertEquals(Category.APK_INSTALLERS, item.category)
        assertFalse(item.defaultSelected)
        assertTrue(item.reason.contains("may still be needed"))
    }

    @Test fun apkDetectedByExtensionEvenWithWrongScanCategory() {
        val odd = ScannedFile("/x/tool.apk", "tool.apk", mb, "Others")
        val upper = ScannedFile("/x/tool2.APK", "tool2.APK", mb, "Others")
        val p = CleanerPlanner.plan(listOf(odd, upper))
        assertEquals(Category.APK_INSTALLERS, itemOf(p, odd).category)
        assertEquals(Category.APK_INSTALLERS, itemOf(p, upper).category)
    }

    @Test fun largeFileNeedsReviewAndIsNotSelected() {
        val item = itemOf(plan(), large)
        assertEquals(Category.LARGE_FILES, item.category)
        assertFalse(item.defaultSelected)
        assertTrue(item.reason.contains((250 * mb).toString())) // 262144000 bytes
    }

    @Test fun largeThresholdIsExclusive() {
        val exact = ScannedFile("/x/exact.bin", "exact.bin", CleanerPlanner.LARGE_FILE_THRESHOLD_BYTES, "Others")
        val over = ScannedFile("/x/over.bin", "over.bin", CleanerPlanner.LARGE_FILE_THRESHOLD_BYTES + 1, "Others")
        val p = CleanerPlanner.plan(listOf(exact, over))
        assertEquals(Category.KEEP, itemOf(p, exact).category) // exactly 100 MB is not "over 100 MB"
        assertEquals(Category.LARGE_FILES, itemOf(p, over).category)
    }

    @Test fun customLargeThresholdIsHonoured() {
        val p = CleanerPlanner.plan(listOf(song), emptyList(), largeThresholdBytes = mb)
        assertEquals(Category.LARGE_FILES, itemOf(p, song).category) // 4 MB > 1 MB custom threshold
    }

    @Test fun downloadFolderIsHeuristicAndNotSelected() {
        val item = itemOf(plan(), downloadPdf)
        assertEquals(Category.OLD_DOWNLOADS, item.category)
        assertFalse(item.defaultSelected)
        // The label must admit what it is: a heuristic with no verified age.
        assertTrue(item.reason.contains("Heuristic"))
        assertTrue(item.reason.contains("NOT"))
        assertTrue(item.reason.contains("verified"))
    }

    @Test fun downloadsPluralFolderAlsoMatchesHeuristic() {
        val f = ScannedFile("/storage/emulated/0/Downloads/notes.txt", "notes.txt", 10L, "Documents")
        val p = CleanerPlanner.plan(listOf(f))
        assertEquals(Category.OLD_DOWNLOADS, itemOf(p, f).category)
    }

    @Test fun folderNameContainingDownloadSubstringDoesNotMatch() {
        // Segment matching: "DownloadedSongs" is not a Download folder.
        val f = ScannedFile("/storage/emulated/0/DownloadedSongs/song.mp3", "song.mp3", 4 * mb, "Audio")
        val p = CleanerPlanner.plan(listOf(f))
        assertEquals(Category.KEEP, itemOf(p, f).category)
    }

    @Test fun ordinaryFileIsKeptByDefault() {
        val item = itemOf(plan(), song)
        assertEquals(Category.KEEP, item.category)
        assertFalse(item.defaultSelected)
        val keepGroup = plan().group(Category.KEEP)!!
        assertEquals(9 * mb, keepGroup.totalBytes) // keeper 5 MB + song 4 MB
        assertEquals(0L, keepGroup.reclaimableBytes) // keep-by-default never counts as reclaimable
        assertEquals(0L, keepGroup.safeReclaimableBytes)
    }

    @Test fun onlyDuplicatesAndZeroByteAreEverDefaultSelected() {
        val p = plan()
        val selectedPaths = p.defaultSelectedItems.map { it.file.path }.toSet()
        assertEquals(setOf(dupA.path, dupB.path, zero.path), selectedPaths)
    }

    // ------------------------------------------------------------------
    // Totals and ordering
    // ------------------------------------------------------------------

    @Test fun totalsMatchHandComputedValues() {
        val p = plan()
        assertEquals(8, p.totalFiles)
        assertEquals(10 * mb, p.safeReclaimableBytes) // 10_485_760
        assertEquals(292 * mb, p.totalPotentialBytes) // 306_184_192
        assertTrue(p.totalPotentialBytes >= p.safeReclaimableBytes)
        // Group sums must add back up to the plan totals.
        assertEquals(p.safeReclaimableBytes, p.groups.sumOf { it.safeReclaimableBytes })
        assertEquals(p.totalPotentialBytes, p.groups.sumOf { it.reclaimableBytes })
    }

    @Test fun groupsAreSortedByReclaimableDescending() {
        val p = plan()
        assertEquals(
            listOf(
                Category.LARGE_FILES,        // 250 MB
                Category.APK_INSTALLERS,     // 30 MB
                Category.VERIFIED_DUPLICATES, // 10 MB
                Category.OLD_DOWNLOADS,      // 2 MB
                Category.ZERO_BYTE,          // 0, declared before KEEP
                Category.KEEP,               // 0
            ),
            p.groups.map { it.category },
        )
        val reclaimables = p.groups.map { it.reclaimableBytes }
        assertEquals(reclaimables.sortedDescending(), reclaimables)
    }

    @Test fun everyScannedFileAppearsExactlyOnce() {
        val p = plan()
        assertEquals(fixtureFiles.size, p.items.size)
        assertEquals(fixtureFiles.map { it.path }.toSet(), p.items.map { it.file.path }.toSet())
        assertEquals(p.items, p.groups.flatMap { it.items }) // flat list is the groups, in order
    }

    @Test fun itemsWithinGroupAreSortedBySizeDescending() {
        val small = ScannedFile("/x/small.mp4", "small.mp4", 150 * mb, "Videos")
        val big = ScannedFile("/x/big.mp4", "big.mp4", 300 * mb, "Videos")
        val mid = ScannedFile("/x/mid.mp4", "mid.mp4", 200 * mb, "Videos")
        val p = CleanerPlanner.plan(listOf(small, big, mid))
        assertEquals(
            listOf(big.path, mid.path, small.path),
            p.group(Category.LARGE_FILES)!!.items.map { it.file.path },
        )
    }

    @Test fun emptyScanProducesEmptyPlan() {
        val p = CleanerPlanner.plan(emptyList(), emptyList())
        assertEquals(0, p.totalFiles)
        assertTrue(p.groups.isEmpty())
        assertTrue(p.items.isEmpty())
        assertEquals(0L, p.safeReclaimableBytes)
        assertEquals(0L, p.totalPotentialBytes)
    }

    @Test fun duplicatePathsInInputArePlannedOnce() {
        val p = CleanerPlanner.plan(listOf(song, song))
        assertEquals(1, p.totalFiles)
        assertEquals(1, p.items.size)
    }

    @Test fun missingCategoryGroupReturnsNull() {
        val p = CleanerPlanner.plan(listOf(song))
        assertNull(p.group(Category.APK_INSTALLERS))
        assertNull(p.group(Category.VERIFIED_DUPLICATES))
    }

    @Test fun defaultLargeThresholdIs100Mb() {
        assertEquals(100L * 1024 * 1024, CleanerPlanner.LARGE_FILE_THRESHOLD_BYTES)
    }
}
