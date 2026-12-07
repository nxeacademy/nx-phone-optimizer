package com.nx.optimizer.services.monitoring

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.GamingSessionEntity

/**
 * Durably records a finished gaming session.
 *
 * The floating sidebar used to insert from a fire-and-forget coroutine in
 * Service.onDestroy — the process can be killed before that insert lands,
 * silently losing the session. Enqueuing a WorkManager request is a
 * persisted, guaranteed-to-run write: the request survives process death
 * and executes as soon as the app process next runs.
 */
class SessionRecordWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val pkg = inputData.getString(KEY_PACKAGE) ?: return Result.failure()
        val app = applicationContext as? NXOptimizerApp ?: return Result.failure()
        app.repository.sessions.record(
            GamingSessionEntity(
                packageName = pkg,
                startMs = inputData.getLong(KEY_START, 0),
                endMs = inputData.getLong(KEY_END, 0),
                profile = inputData.getString(KEY_PROFILE) ?: "Balanced",
                batteryStartPct = inputData.getInt(KEY_BATT_START, -1).takeIf { it >= 0 },
                batteryEndPct = inputData.getInt(KEY_BATT_END, -1).takeIf { it >= 0 },
                startTempC = inputData.getDouble(KEY_TEMP_START, -1.0).takeIf { it >= 0 },
                endTempC = inputData.getDouble(KEY_TEMP_END, -1.0).takeIf { it >= 0 },
                peakTempC = inputData.getDouble(KEY_TEMP_PEAK, -1.0).takeIf { it >= 0 }
            )
        )
        return Result.success()
    }

    companion object {
        const val KEY_PACKAGE = "pkg"
        const val KEY_START = "start"
        const val KEY_END = "end"
        const val KEY_PROFILE = "profile"
        const val KEY_BATT_START = "batt_start"
        const val KEY_BATT_END = "batt_end"
        const val KEY_TEMP_START = "temp_start"
        const val KEY_TEMP_END = "temp_end"
        const val KEY_TEMP_PEAK = "temp_peak"

        fun enqueue(context: Context, session: GamingSessionEntity) {
            val data = workDataOf(
                KEY_PACKAGE to session.packageName,
                KEY_START to session.startMs,
                KEY_END to session.endMs,
                KEY_PROFILE to session.profile,
                KEY_BATT_START to (session.batteryStartPct ?: -1),
                KEY_BATT_END to (session.batteryEndPct ?: -1),
                KEY_TEMP_START to (session.startTempC ?: -1.0),
                KEY_TEMP_END to (session.endTempC ?: -1.0),
                KEY_TEMP_PEAK to (session.peakTempC ?: -1.0)
            )
            WorkManager.getInstance(context).enqueue(
                OneTimeWorkRequestBuilder<SessionRecordWorker>().setInputData(data).build()
            )
        }
    }
}
