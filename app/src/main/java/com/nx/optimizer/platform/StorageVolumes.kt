package com.nx.optimizer.platform

import android.content.Context
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

data class VolumeInfo(val description: String, val path: String, val totalBytes: Long, val freeBytes: Long, val isPrimary: Boolean) {
    val usedBytes get() = totalBytes - freeBytes
    val usedPct get() = if (totalBytes > 0) usedBytes * 100.0 / totalBytes else 0.0
}

/** All storage volumes Android exposes (internal + removable SD/USB where present). */
object StorageVolumes {
    fun list(context: Context): List<VolumeInfo> {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        val out = mutableListOf<VolumeInfo>()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                for (volume in sm.storageVolumes) {
                    val dir: File? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) volume.directory else null
                    val path = dir?.absolutePath ?: continue
                    val sf = StatFs(path)
                    out.add(VolumeInfo(volume.getDescription(context), path, sf.totalBytes, sf.availableBytes, volume.isPrimary))
                }
            }
        } catch (e: Exception) { /* fall through to primary-only */ }
        if (out.isEmpty()) {
            val st = DeviceMetrics.storage()
            out.add(VolumeInfo("Internal storage", android.os.Environment.getDataDirectory().path, st.total, st.free, true))
        }
        return out
    }
}
