package com.nx.optimizer.services.monitoring

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nx.optimizer.data.NxRepository
import java.util.concurrent.TimeUnit

/**
 * Background retention pruning for the metric history.
 *
 * The dashboard sampler appends one [com.nx.optimizer.data.local.DeviceMetricEntity]
 * row per monitoring tick, forever. Left alone the `device_metrics` table
 * grows without bound and every chart query slows down. This worker runs
 * once a day and deletes metric rows older than the configured retention
 * window (default [DEFAULT_RETENTION_DAYS] days) through the one real prune
 * API the data layer exposes:
 * `MetricRepository.pruneOlderThan(before)` → `MetricDao.prune`
 * (`DELETE FROM device_metrics WHERE timestamp < :before`).
 *
 * Scope limit, stated plainly: ONLY `device_metrics` is pruned. The other
 * DAOs (benchmarks, sessions, audits, optimizations, network tests, storage
 * scans) expose no delete/prune method at all — only insert + recent — so
 * there is no honest way to prune them from here without inventing data-layer
 * APIs. Those tables grow by explicit user actions (a benchmark run, a scan),
 * not by a background sampler, so their growth is orders of magnitude slower;
 * if they ever need retention, the DAOs need a `prune(before)` of their own
 * first (games are keyed by packageName and are user data — never pruned).
 *
 * The retention window is carried in the work request's input data
 * ([KEY_RETENTION_DAYS]) so Settings can change it by re-scheduling, and it
 * is clamped to at least 1 day: a 0/negative window would wipe the whole
 * history including the row the dashboard is about to draw.
 *
 * Failure policy: a failed prune is transient by nature (database locked,
 * process pressure) and the data is not urgent — the next daily run would
 * do — but WorkManager's retry with backoff is still the right answer, so a
 * thrown exception maps to [Result.retry] rather than being swallowed.
 */
class RetentionWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val retentionDays = inputData.getLong(KEY_RETENTION_DAYS, DEFAULT_RETENTION_DAYS)
            .coerceAtLeast(MIN_RETENTION_DAYS)
        val cutoffMs = retentionCutoffMs(System.currentTimeMillis(), retentionDays)
        return try {
            NxRepository.get(applicationContext).metrics.pruneOlderThan(cutoffMs)
            Result.success(
                workDataOf(
                    KEY_CUTOFF_MS to cutoffMs,
                    KEY_RETENTION_DAYS to retentionDays
                )
            )
        } catch (e: Exception) {
            // Room/SQLite failures here are transient (locked db, low storage
            // pressure); let WorkManager retry with its default backoff.
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "nx_retention_worker"

        /** Input/output key carrying the retention window, in days. */
        const val KEY_RETENTION_DAYS = "retention_days"

        /** Output key: the epoch-millis cutoff the last successful run pruned before. */
        const val KEY_CUTOFF_MS = "cutoff_ms"

        /** Default history kept when nobody configured anything: 30 days. */
        const val DEFAULT_RETENTION_DAYS = 30L

        /** Hard floor — never prune more aggressively than "older than a day". */
        const val MIN_RETENTION_DAYS = 1L

        const val DAY_MS = 24L * 60L * 60L * 1000L

        /** Pruning cadence: once a day is plenty for a 30-day window. */
        const val PERIOD_DAYS = 1L

        /**
         * The prune cutoff for a run at [nowMs] keeping [retentionDays] days
         * of history: rows with `timestamp < cutoff` are deleted. Pure and
         * separated from the worker so the arithmetic is unit-testable and
         * the clamp lives in exactly one place.
         */
        fun retentionCutoffMs(nowMs: Long, retentionDays: Long): Long {
            val days = retentionDays.coerceAtLeast(MIN_RETENTION_DAYS)
            return nowMs - days * DAY_MS
        }

        /**
         * Enqueues the daily prune. KEEP means calling this on every app
         * start is safe: an already-scheduled worker (and its existing
         * retention window) is left untouched. To CHANGE the window, call
         * [cancel] first or use [reschedule] — KEEP deliberately ignores new
         * input data, exactly like [WarningWorker.schedule].
         */
        fun schedule(context: Context, retentionDays: Long = DEFAULT_RETENTION_DAYS) {
            val request = PeriodicWorkRequestBuilder<RetentionWorker>(PERIOD_DAYS, TimeUnit.DAYS)
                .setInputData(inputDataFor(retentionDays))
                .addTag(WORK_NAME)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Replaces any existing schedule with one using a new retention window. */
        fun reschedule(context: Context, retentionDays: Long) {
            val request = PeriodicWorkRequestBuilder<RetentionWorker>(PERIOD_DAYS, TimeUnit.DAYS)
                .setInputData(inputDataFor(retentionDays))
                .addTag(WORK_NAME)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.REPLACE, request)
        }

        /** Removes the periodic prune (e.g. a future "keep history forever" setting). */
        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
        }

        private fun inputDataFor(retentionDays: Long): Data =
            workDataOf(KEY_RETENTION_DAYS to retentionDays.coerceAtLeast(MIN_RETENTION_DAYS))
    }
}
