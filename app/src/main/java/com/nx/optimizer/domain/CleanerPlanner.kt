package com.nx.optimizer.domain

/**
 * Turns a storage scan into a reviewable cleanup plan.
 *
 * Input is the flat [ScannedFile] list produced by [StorageScanner.scan]
 * plus the duplicate groups produced by [StorageScanner.duplicates]
 * (groups whose members share size AND SHA-256, i.e. content-verified
 * copies — that verification is what "verified" means in this file; the
 * planner itself never re-reads or re-hashes any file).
 *
 * The planner is a *planner only*: it never deletes, moves or modifies a
 * file, and nothing in the returned [CleanupPlan] is an instruction to
 * delete. It groups files into review categories so a UI can show the
 * user exactly what could be removed and let them decide item by item.
 *
 * Honesty rules:
 *  - [PlanItem.defaultSelected] is true ONLY for verified-duplicate extra
 *    copies and for zero-byte files. Everything else — large files, APK
 *    installers, downloads — starts unselected because the planner cannot
 *    know the user does not still need it.
 *  - "Safe reclaimable" bytes count ONLY default-selected items. The
 *    larger "total potential" figure (everything a user *could* select
 *    outside the keep-by-default category) is always reported separately,
 *    never merged into the safe figure.
 *  - The first file of each duplicate group is the keeper: it is never
 *    classified as a duplicate and never default-selected as one.
 *  - "Old downloads" is a heuristic and is labelled as one: [ScannedFile]
 *    carries no timestamps, so the planner can only see that a file lives
 *    in a Download folder — it cannot verify the file's age.
 *
 * Classification precedence (each file lands in exactly one category):
 * verified-duplicate extra copy → zero-byte → APK installer → large file
 * → download-folder heuristic → everything else (keep).
 *
 * Pure Kotlin, no Android imports: fully unit-testable on the JVM.
 */
object CleanerPlanner {

    /** Default size above which a file counts as "large": 100 MB. */
    const val LARGE_FILE_THRESHOLD_BYTES: Long = 100L * 1024 * 1024

    /** Review categories, in the order they are considered for a file. */
    enum class Category(val title: String) {
        /** Extra copies of a content-verified duplicate group. */
        VERIFIED_DUPLICATES("Verified duplicates"),

        /** Files containing no data at all. */
        ZERO_BYTE("Zero-byte files"),

        /** .apk packages — may still be needed to reinstall an app. */
        APK_INSTALLERS("APK installers"),

        /** Files strictly larger than [LARGE_FILE_THRESHOLD_BYTES]. */
        LARGE_FILES("Large files"),

        /** Files in a Download folder. Heuristic only — see class docs. */
        OLD_DOWNLOADS("Old downloads"),

        /** No cleanup signal. Kept by default, never counted as reclaimable. */
        KEEP("Everything else"),
    }

    /** One file placed into the plan. */
    data class PlanItem(
        val file: ScannedFile,
        val category: Category,
        /** Human-readable explanation of why the file is in this category. */
        val reason: String,
        /**
         * Whether the UI should pre-check this item. True ONLY for
         * verified-duplicate extra copies and zero-byte files.
         */
        val defaultSelected: Boolean,
    )

    /** All plan items of one category, with honest byte accounting. */
    data class CategoryGroup(
        val category: Category,
        /** Items sorted by size descending, then by path for determinism. */
        val items: List<PlanItem>,
        /** Sum of every item's size in this group. */
        val totalBytes: Long,
        /**
         * Bytes a user could reclaim by selecting every item in this
         * group. Always 0 for [Category.KEEP]: those files are not
         * cleanup candidates.
         */
        val reclaimableBytes: Long,
        /** Bytes reclaimable from default-selected items only. */
        val safeReclaimableBytes: Long,
    ) {
        val itemCount: Int get() = items.size
    }

    /** The complete plan for one scan. */
    data class CleanupPlan(
        /**
         * Non-empty groups only, sorted by [CategoryGroup.reclaimableBytes]
         * descending; ties keep the [Category] declaration order so the
         * output is deterministic.
         */
        val groups: List<CategoryGroup>,
        /** Every scanned file, exactly once, in group order. */
        val items: List<PlanItem>,
        /** Bytes reclaimable from default-selected items only. */
        val safeReclaimableBytes: Long,
        /**
         * Bytes reclaimable if the user selected every candidate outside
         * [Category.KEEP]. Always >= [safeReclaimableBytes].
         */
        val totalPotentialBytes: Long,
        /** Number of files the plan covers (== scanned file count). */
        val totalFiles: Int,
    ) {
        /** Items pre-checked for the user (duplicates' extra copies + zero-byte). */
        val defaultSelectedItems: List<PlanItem> get() = items.filter { it.defaultSelected }

        /** The group for [category], or null when no file fell into it. */
        fun group(category: Category): CategoryGroup? = groups.firstOrNull { it.category == category }
    }

    /**
     * Builds a [CleanupPlan] from [files] and content-verified
     * [duplicateGroups] (as returned by [StorageScanner.duplicates]).
     *
     * Duplicate handling details:
     *  - Groups with fewer than 2 members are ignored (not duplicates).
     *  - The first member of a group is its keeper and is never treated
     *    as an extra copy, even if it also appears in another group.
     *  - Group members that are not present in [files] are ignored: the
     *    plan only ever talks about files that were actually scanned.
     *  - Files are matched between [files] and the groups by path.
     *  - If [files] itself contains the same path twice, only the first
     *    occurrence is planned, so every path appears exactly once.
     *
     * [largeThresholdBytes] is an exclusive bound: a file counts as large
     * only when it is strictly bigger than the threshold.
     */
    fun plan(
        files: List<ScannedFile>,
        duplicateGroups: List<List<ScannedFile>> = emptyList(),
        largeThresholdBytes: Long = LARGE_FILE_THRESHOLD_BYTES,
    ): CleanupPlan {
        val uniqueFiles = files.distinctBy { it.path }
        val scannedPaths = uniqueFiles.mapTo(HashSet()) { it.path }

        // Keepers first: a file that keeps any group can never be an
        // extra copy of another group.
        val keepers = HashSet<String>()
        val validGroups = duplicateGroups.filter { it.size >= 2 }
        for (group in validGroups) keepers.add(group.first().path)

        // Extra copies: every non-first group member that was scanned
        // and is not itself a keeper. Maps path -> keeper path.
        val extraCopyOf = LinkedHashMap<String, String>()
        for (group in validGroups) {
            val keeperPath = group.first().path
            for (member in group.drop(1)) {
                if (member.path in scannedPaths && member.path !in keepers) {
                    extraCopyOf.putIfAbsent(member.path, keeperPath)
                }
            }
        }

        val items = uniqueFiles.map { file ->
            classify(file, extraCopyOf[file.path], largeThresholdBytes)
        }

        val groups = Category.values().mapNotNull { category ->
            val catItems = items.filter { it.category == category }
                .sortedWith(compareByDescending<PlanItem> { it.file.sizeBytes }.thenBy { it.file.path })
            if (catItems.isEmpty()) {
                null
            } else {
                val total = catItems.sumOf { it.file.sizeBytes }
                CategoryGroup(
                    category = category,
                    items = catItems,
                    totalBytes = total,
                    reclaimableBytes = if (category == Category.KEEP) 0L else total,
                    safeReclaimableBytes = catItems.filter { it.defaultSelected }.sumOf { it.file.sizeBytes },
                )
            }
        }.sortedWith(
            compareByDescending<CategoryGroup> { it.reclaimableBytes }
                .thenBy { it.category.ordinal }
        )

        return CleanupPlan(
            groups = groups,
            items = groups.flatMap { it.items },
            safeReclaimableBytes = groups.sumOf { it.safeReclaimableBytes },
            totalPotentialBytes = groups.sumOf { it.reclaimableBytes },
            totalFiles = items.size,
        )
    }

    /** Places one file into exactly one category, in precedence order. */
    private fun classify(file: ScannedFile, keeperPath: String?, largeThresholdBytes: Long): PlanItem {
        val keeper = keeperPath
        if (keeper != null) {
            return PlanItem(
                file = file,
                category = Category.VERIFIED_DUPLICATES,
                reason = "Verified duplicate: identical size and SHA-256 to ${keeper.substringAfterLast('/')} " +
                    "($keeper), which is kept. This extra copy is not needed to keep the content.",
                defaultSelected = true,
            )
        }
        if (file.sizeBytes == 0L) {
            return PlanItem(
                file = file,
                category = Category.ZERO_BYTE,
                reason = "Zero-byte file: it contains no data, so removing it loses nothing.",
                defaultSelected = true,
            )
        }
        if (isApk(file)) {
            return PlanItem(
                file = file,
                category = Category.APK_INSTALLERS,
                reason = "APK installer package — review before removing: it may still be needed " +
                    "to reinstall the app or install it on another device.",
                defaultSelected = false,
            )
        }
        if (file.sizeBytes > largeThresholdBytes) {
            return PlanItem(
                file = file,
                category = Category.LARGE_FILES,
                reason = "Large file: ${file.sizeBytes} bytes is above the $largeThresholdBytes-byte " +
                    "review threshold. Review it — size alone does not mean it is not needed.",
                defaultSelected = false,
            )
        }
        if (isInDownloadFolder(file.path)) {
            return PlanItem(
                file = file,
                category = Category.OLD_DOWNLOADS,
                reason = "Heuristic: this file sits in a Download folder, where files are often " +
                    "forgotten after use. The scan records no file dates, so its age is NOT " +
                    "verified — review it instead of trusting this label.",
                defaultSelected = false,
            )
        }
        return PlanItem(
            file = file,
            category = Category.KEEP,
            reason = "No cleanup signal found for this file — keep by default.",
            defaultSelected = false,
        )
    }

    /** APK by recorded scan category or by extension (either signal is enough). */
    private fun isApk(file: ScannedFile): Boolean =
        file.category == "APKs" || file.name.substringAfterLast('.', "").equals("apk", ignoreCase = true)

    /**
     * True when any path segment is a Download/Downloads folder. Segment
     * matching (not a raw substring) avoids flagging names that merely
     * contain the word, e.g. "/storage/DownloadedSongs/song.mp3".
     */
    private fun isInDownloadFolder(path: String): Boolean =
        path.split('/').any { it.equals("Download", ignoreCase = true) || it.equals("Downloads", ignoreCase = true) }
}
