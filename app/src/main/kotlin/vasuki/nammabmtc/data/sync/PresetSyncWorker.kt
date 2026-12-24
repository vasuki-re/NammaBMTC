package vasuki.nammabmtc.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vasuki.nammabmtc.AppContainer

class PresetSyncWorker(
    context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val syncManager = AppContainer.get(applicationContext).syncManager
            val isScheduled = inputData.getBoolean(KEY_IS_SCHEDULED, true)
            val targetMillis = inputData.getLong(KEY_TARGET_TIME_MILLIS, System.currentTimeMillis())

            if (!isScheduled) {
                val targets = syncManager.getScheduledTargets().ifEmpty { syncManager.getPinnedTargets() }
                if (targets.isEmpty()) {
                    syncManager.recordRunStatus(
                        outcome = PrefetchOutcome.SKIPPED,
                        succeededCount = 0,
                        totalCount = 0,
                        message = "No routes or buses selected to prefetch",
                    )
                    return@withContext Result.success()
                }
                return@withContext try {
                    val batch = syncManager.syncPresets(targets, recordStatus = true)
                    if (batch.succeededCount + batch.partialCount > 0) Result.success() else Result.failure()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val detail =
                        e.message
                            ?.takeIf { it.isNotBlank() }
                            ?.let { ": $it" }
                            .orEmpty()
                    syncManager.recordRunStatus(
                        outcome = PrefetchOutcome.FAILED,
                        succeededCount = 0,
                        totalCount = targets.size,
                        message = "Prefetch failed unexpectedly$detail",
                    )
                    Result.failure()
                }
            }

            if (!syncManager.isScheduleEnabled()) {
                return@withContext Result.success()
            }

            val targets = syncManager.getScheduledTargets()
            if (targets.isEmpty()) {
                syncManager.recordRunStatus(
                    outcome = PrefetchOutcome.SKIPPED,
                    succeededCount = 0,
                    totalCount = 0,
                    message = "No scheduled routes or buses to prefetch",
                )
                syncManager.scheduleNextDailyRun(minTargetMillis = targetMillis + NEXT_DAY_BUFFER_MS)
                return@withContext Result.success()
            }

            try {
                val batch = syncManager.syncPresets(targets, recordStatus = false)
                val completed = batch.succeededCount + batch.partialCount
                if (completed > 0) {
                    val outcome =
                        if (completed == batch.totalCount && batch.partialCount == 0) {
                            PrefetchOutcome.SUCCESS
                        } else {
                            PrefetchOutcome.PARTIAL
                        }
                    syncManager.recordRunStatus(
                        outcome = outcome,
                        succeededCount = completed,
                        totalCount = batch.totalCount,
                        message = "$completed of ${batch.totalCount} presets synced",
                    )
                    syncManager.scheduleNextDailyRun(minTargetMillis = targetMillis + NEXT_DAY_BUFFER_MS)
                    Result.success()
                } else {
                    if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
                        syncManager.recordRunStatus(
                            outcome = PrefetchOutcome.FAILED,
                            succeededCount = 0,
                            totalCount = batch.totalCount,
                            message = "Unable to reach BMTC servers",
                        )
                        syncManager.scheduleNextDailyRun(minTargetMillis = targetMillis + NEXT_DAY_BUFFER_MS)
                        Result.failure()
                    } else {
                        Result.retry()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
                    val detail =
                        e.message
                            ?.takeIf { it.isNotBlank() }
                            ?.let { ": $it" }
                            .orEmpty()
                    syncManager.recordRunStatus(
                        outcome = PrefetchOutcome.FAILED,
                        succeededCount = 0,
                        totalCount = targets.size,
                        message = "Prefetch failed unexpectedly$detail",
                    )
                    syncManager.scheduleNextDailyRun(minTargetMillis = targetMillis + NEXT_DAY_BUFFER_MS)
                    Result.failure()
                } else {
                    Result.retry()
                }
            }
        }

    companion object {
        const val WORK_NAME_PREFIX = "daily_preset_prefetch_"
        const val MANUAL_WORK_NAME = "manual_preset_prefetch"
        const val TAG = "preset_sync"
        const val TAG_SCHEDULED = "preset_sync_scheduled"
        const val TAG_MANUAL = "preset_sync_manual"
        const val KEY_IS_SCHEDULED = "is_scheduled_run"
        const val KEY_TARGET_TIME_MILLIS = "target_time_millis"
        private const val MAX_RETRY_ATTEMPTS = 2
        private const val NEXT_DAY_BUFFER_MS = 60_000L
    }
}
